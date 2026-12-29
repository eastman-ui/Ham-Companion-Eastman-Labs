package com.eastmanlabs.hamcompanion.packet

import android.os.SystemClock
import com.eastmanlabs.hamcompanion.radio.LinkState
import com.eastmanlabs.hamcompanion.radio.REPLY_READ_SETTINGS
import com.eastmanlabs.hamcompanion.radio.RadioLink
import com.eastmanlabs.hamcompanion.radio.RadioSnapshot
import com.eastmanlabs.hamcompanion.radio.RadioSpot
import com.eastmanlabs.hamcompanion.radio.TunePlan
import com.eastmanlabs.hamcompanion.radio.applyTune
import com.eastmanlabs.hamcompanion.radio.decodeRadioSettings
import com.eastmanlabs.hamcompanion.radio.encodeReadSettings
import com.eastmanlabs.hamcompanion.radio.planTune
import com.eastmanlabs.hamcompanion.radio.restoreSpot
import com.eastmanlabs.hamcompanion.radio.tuneLabel
import com.eastmanlabs.hamcompanion.winlink.RadioTransport
import com.eastmanlabs.hamcompanion.winlink.SessionLog
import com.eastmanlabs.hamcompanion.winlink.core.Ax25Frame
import com.eastmanlabs.hamcompanion.winlink.core.Ax25Link
import com.eastmanlabs.hamcompanion.winlink.currentRxMhz
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

enum class Phase { Off, Opening, Listening, Connecting, Connected, Retrying, Disconnecting }

/** [waiting]: bytes typed but not yet sent. [note]: how the last call ended, or why the radio isn't listening. */
data class PacketStatus(
    val phase: Phase = Phase.Off, val remote: String = "", val tries: Int = 0, val maxTries: Int = 0,
    val waiting: Int = 0, val note: String? = null,
) {
    val inSession get() = phase in setOf(Phase.Connecting, Phase.Connected, Phase.Retrying, Phase.Disconnecting)
    val canType get() = phase == Phase.Connected || phase == Phase.Retrying
}

/** A station heard on the packet frequency. [via]: the digipeaters it was heard through, in the order to call back. */
data class HeardPacket(val call: String, val via: List<String>, val text: String, val at: Long, val count: Int)

/** TNC settings: SSID for our side, bytes per frame, unanswered frames allowed, tries. */
data class PacketSettings(val ssid: Int = DEFAULT_SSID, val paclen: Int = 128, val maxframe: Int = 2, val retries: Int = 10)

/** Never 0 (Winlink over the radio) or the APRS SSID (beacons and messages), so their packets can't be mixed up with a session. */
const val DEFAULT_SSID = 5

/** Radio.busy label while the terminal holds the radio: APRS pauses, so no beacon goes out on the packet frequency. */
const val PACKET_BUSY = "packet terminal"

/**
 * One packet radio session (AX.25 connected mode) typed by hand, plus a list of stations heard. Listening never
 * transmits; only [connect], [send] and [disconnect] do, and only from a tap.
 */
class PacketTerminal(
    private val link: RadioLink,
    private val busy: MutableStateFlow<String?>,
    val log: SessionLog,
    private val scope: CoroutineScope,
    private val keepLinkOpen: () -> Boolean,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    private val time: () -> Long = System::currentTimeMillis,
    /** Keeps the raw frames of the last use, so a session in the field can be looked at later. */
    private val framesFile: File? = null,
    /** The last full read of the radio, for finding channels in its other groups. */
    private val saved: () -> RadioSnapshot? = { null },
    /** Takes a group as just seen, to keep that read current. */
    private val learned: (Int, List<com.eastmanlabs.hamcompanion.radio.RfChannel>) -> Unit = { _, _ -> },
) {
    private val _status = MutableStateFlow(PacketStatus())
    val status: StateFlow<PacketStatus> = _status.asStateFlow()
    private val _heard = MutableStateFlow<List<HeardPacket>>(emptyList())
    /** Newest first. */
    val heard: StateFlow<List<HeardPacket>> = _heard.asStateFlow()
    private val _frames = MutableStateFlow(framesFile?.takeIf { it.exists() }?.let { f -> runCatching { f.readText().split("\n\n").filter { it.isNotBlank() } }.getOrNull() }.orEmpty())
    /** Every frame heard (<) and sent (>), decoded and in hex, oldest first. */
    val frames: StateFlow<List<String>> = _frames.asStateFlow()
    private val _partial = MutableStateFlow("")
    val partial: StateFlow<String> = _partial.asStateFlow()
    private val _mhz = MutableStateFlow<Double?>(null)
    /** The radio's receive frequency when last read; null if it couldn't be read. */
    val mhz: StateFlow<Double?> = _mhz.asStateFlow()

    private val _tuning = MutableStateFlow(false)
    val tuning: StateFlow<Boolean> = _tuning.asStateFlow()
    private val _tuneNote = MutableStateFlow<String?>(null)
    /** Why the last [tune] didn't work. */
    val tuneNote: StateFlow<String?> = _tuneNote.asStateFlow()
    private val _askAdd = MutableStateFlow<TunePlan.Add?>(null)
    /** No saved channel has the frequency: waiting for a yes to add one. */
    val askAdd: StateFlow<TunePlan.Add?> = _askAdd.asStateFlow()
    /** Where the radio was before the terminal first moved it. */
    @Volatile private var spot: RadioSpot? = null
    private var tuner: Job? = null

    private var listening: Job? = null
    private var session: Job? = null
    private var leaving: Job? = null
    @Volatile private var transport: RadioTransport? = null

    /** Takes the radio and listens. Never transmits. */
    @Synchronized fun open(address: String?) {
        leaving?.cancel()
        if (listening?.isActive == true) return
        if (address == null) { _status.value = PacketStatus(note = "Choose your radio first: turn on Radio listening in the APRS tab once."); return }
        if (!busy.compareAndSet(null, PACKET_BUSY)) {
            _status.value = PacketStatus(note = "The radio is busy (${busy.value ?: "just now"}). Try again in a moment."); return
        }
        _status.value = PacketStatus(Phase.Opening)
        listening = scope.launch {
            var why: String? = null
            try {
                if (link.connectionState.value != LinkState.Connected) link.connect(address)
                val kiss = try { decodeRadioSettings(link.call(encodeReadSettings(), REPLY_READ_SETTINGS))?.kissOn == true }
                    catch (e: CancellationException) { throw e } catch (e: Exception) { false }
                val frames = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { link.frames.collect(::onFrame) }
                link.startAprsReceive()
                if (kiss) link.startKissReceive()
                _status.value = PacketStatus(Phase.Listening)
                refreshFrequency()
                link.connectionState.first { it == LinkState.Off }
                why = "Bluetooth connection lost"
                frames.cancel()
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { why = "Radio error: ${e.message}"
            } finally {
                withContext(NonCancellable) {
                    tuner?.join()
                    _askAdd.value = null; _tuneNote.value = null
                    session?.join() // it sees the lost link too, and says how it ended
                    spot?.let { s -> link.restoreSpot(s)?.let { why = listOfNotNull(why, it).joinToString(". ") } }
                    spot = null
                    _status.value = PacketStatus(note = why)
                    saveFrames()
                    if (!keepLinkOpen()) link.close()
                    busy.compareAndSet(PACKET_BUSY, null)
                }
            }
        }
    }

    /** Gives the radio back. Hang up first: this drops a session without telling the other station. */
    @Synchronized fun close() { session?.cancel(); listening?.cancel() }

    /** Leaving the screen: hangs up properly if there's a session, then gives the radio back. */
    @Synchronized fun leave() {
        leaving?.cancel()
        leaving = scope.launch { transport?.hangUp(); withTimeoutOrNull(20_000) { session?.join() }; close() }
    }

    private fun saveFrames() { framesFile?.let { f -> runCatching { f.parentFile?.mkdirs(); f.writeText(_frames.value.joinToString("\n\n")) } } }

    suspend fun refreshFrequency() {
        _mhz.value = try { link.currentRxMhz() } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
    }

    /** Puts the radio on [mhz] by picking a saved channel, or asks through [askAdd] if there is none. Never transmits. */
    fun tune(mhz: Double) = tuneJob {
        when (val p = link.planTune(Math.round(mhz * 1e6), saved())) {
            is TunePlan.Add -> _askAdd.value = p
            else -> moveTo(p)
        }
    }

    /** The answer to [askAdd]. */
    fun answerAdd(yes: Boolean) {
        val p = _askAdd.value ?: return
        _askAdd.value = null
        if (yes) tuneJob { moveTo(p) }
    }

    private suspend fun moveTo(p: TunePlan) = withContext(NonCancellable) {
        val steps = mutableListOf<String>()
        val was = try { link.applyTune(p, learned) { steps += it } } finally {
            if (steps.isNotEmpty()) { _frames.update { (it + "${clockTime()} * Tuning: ${tuneLabel(p)}\n${steps.joinToString("\n")}").takeLast(MAX_FRAMES) }; saveFrames() }
        } ?: return@withContext
        spot = spot?.movedTo(was) ?: was // closing goes back to the first place, not the last
        _heard.value = emptyList() // those were on the other frequency
    }

    @Synchronized private fun tuneJob(block: suspend () -> Unit) {
        if (_status.value.phase != Phase.Listening || session?.isActive == true || _tuning.value) return
        _tuning.value = true; _tuneNote.value = null
        tuner = scope.launch {
            try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { _tuneNote.value = e.message ?: "Radio error" }
            finally { withContext(NonCancellable) { refreshFrequency() }; _tuning.value = false }
        }
    }

    /** Calls [to]. Transmits. Returns why it can't, or null once calling has started. */
    @Synchronized fun connect(myCall: String, to: String, via: String, set: PacketSettings = PacketSettings()): String? {
        if (_status.value.phase != Phase.Listening || session?.isActive == true) return "The radio isn't ready yet."
        if (_tuning.value) return "Wait until the radio is tuned."
        val target = packetCall(to) ?: return "Enter a callsign or node name, like KE6ONV-2."
        val digis = packetVia(via) ?: return "Via must be callsigns separated by commas, like N6BFG-1."
        val me = packetCall(if (set.ssid == 0) myCall else "$myCall-${set.ssid}") ?: return "Set your callsign in More first."
        if (target == me) return "That's your own callsign."
        log.start(if (digis.isEmpty()) target else "$target via ${digis.joinToString()}")
        val lines = LineAssembler()
        val ended = kotlinx.coroutines.CompletableDeferred<String>()
        val t = RadioTransport(link, scope, log, now = clock, via = digis, refusalEndsLink = false, confirmCalls = true, backOff = true,
            setup = { paclen = set.paclen.coerceIn(16, 255); maxframe = set.maxframe.coerceIn(1, 7); retries = set.retries.coerceIn(1, 20) },
            onSent = { note('>', it) }, onEnd = { ended.complete(it) },
            onData = { data -> lines.feed(data).forEach { log.add('<', it) }; _partial.value = lines.partial })
        transport = t
        _status.value = PacketStatus(Phase.Connecting, target, 1, set.retries)
        session = scope.launch {
            val watch = launch { while (true) { show(t, target, set.retries); delay(POLL_MS) } }
            var reason = "Stopped"
            try {
                reason = try { t.connect(me, target); ended.await() }
                    catch (e: CancellationException) { throw e } catch (e: IOException) { e.message ?: "Radio error" }
            } finally {
                watch.cancel()
                _status.update { it.copy(phase = Phase.Disconnecting, waiting = 0) } // never "connected" once the link has ended
                withContext(NonCancellable) {
                    runCatching { t.close() } // lets the last frame go out
                    transport = null
                    lines.flush()?.let { log.add('<', it) }
                    _partial.value = ""
                    val text = endText(target, reason, set.retries)
                    runCatching { log.finish(text) }
                    saveFrames()
                    _status.value = PacketStatus(Phase.Listening, note = text)
                }
            }
        }
        return null
    }

    private fun show(t: RadioTransport, target: String, max: Int) {
        val phase = when (t.state()) {
            Ax25Link.State.CONNECTING -> Phase.Connecting
            Ax25Link.State.CONNECTED -> Phase.Connected
            Ax25Link.State.TIMER_RECOVERY -> Phase.Retrying
            Ax25Link.State.DISCONNECTING -> Phase.Disconnecting
            else -> return
        }
        _status.value = PacketStatus(phase, target, t.tries(), max, t.queuedBytes())
    }

    /** Sends what was typed, one or more lines. False if there's no session. */
    fun send(text: String): Boolean {
        val t = transport ?: return false
        if (!t.isUp()) return false
        text.replace("\r\n", "\n").removeSuffix("\n").split('\n').forEach { log.add('>', it) }
        t.write(outgoingLines(text))
        return true
    }

    /** Hangs up, or stops calling. */
    fun disconnect() { transport?.let { t -> scope.launch { t.hangUp() } } }

    private fun onFrame(raw: ByteArray) {
        note('<', raw)
        val f = Ax25Frame.parse(raw) ?: return
        val used = f.digipeaters.filterIndexed { i, _ -> f.digiRepeated[i] }.reversed()
        val text = if (f.kind == Ax25Frame.Kind.UI) f.infoText().trim().replace(Regex("\\s+"), " ").take(120) else ""
        _heard.update { old ->
            val was = old.firstOrNull { it.call == f.source }
            (listOf(HeardPacket(f.source, used, text.ifEmpty { was?.text.orEmpty() }, time(), (was?.count ?: 0) + 1)) + old.filter { it.call != f.source }).take(MAX_HEARD)
        }
    }

    private fun clockTime() = java.time.Instant.ofEpochMilli(time()).atZone(java.time.ZoneId.systemDefault()).toLocalTime().withNano(0)

    private fun note(dir: Char, raw: ByteArray) {
        val f = Ax25Frame.parse(raw)
        val head = f?.let { it.header() + it.infoText().trim().let { t -> if (t.isEmpty()) "" else " " + t.replace(Regex("\\s+"), " ") } } ?: "(not AX.25)"
        val at = clockTime()
        _frames.update { (it + "$at $dir $head\n${raw.joinToString(" ") { b -> "%02x".format(b) }}").takeLast(MAX_FRAMES) }
    }

    private companion object { const val POLL_MS = 250L; const val MAX_HEARD = 50; const val MAX_FRAMES = 300 }
}
