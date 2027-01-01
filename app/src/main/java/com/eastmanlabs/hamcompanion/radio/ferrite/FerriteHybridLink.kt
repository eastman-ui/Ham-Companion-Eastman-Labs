package com.eastmanlabs.hamcompanion.radio.ferrite

import com.eastmanlabs.hamcompanion.packet.PACKET_BUSY
import com.eastmanlabs.hamcompanion.radio.LinkState
import com.eastmanlabs.hamcompanion.radio.RadioError
import com.eastmanlabs.hamcompanion.radio.RadioLink
import com.eastmanlabs.hamcompanion.radio.RadioSnapshot
import com.eastmanlabs.hamcompanion.radio.RfChannel
import com.eastmanlabs.hamcompanion.radio.TunePlan
import com.eastmanlabs.hamcompanion.radio.Tuner
import com.eastmanlabs.hamcompanion.radio.packetBandProblem
import com.eastmanlabs.hamcompanion.radio.tuneLabel
import com.eastmanlabs.hamcompanion.radio.rt950.Rt950Health
import com.eastmanlabs.hamcompanion.radio.rt950.Rt950Port
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.withLock

/** Where the APRS record to put back is kept, so an app that dies mid-Winlink still restores it on the next connection. */
interface AprsRestoreMemory {
    fun get(address: String): ByteArray?
    fun set(address: String, rec: ByteArray?)
}

/** Ferrite's status for "the PIN is needed". */
const val FE_PIN_NEEDED = 5
/** [RadioError.status] when the firmware has no packet engine (some Hiram builds); negative so it can't match a Ferrite status. */
const val FE_NO_PACKET = -2
private const val HIRAM_NO_PACKET = "This RT-950 runs a Hiram build without APRS, so APRS and Winlink by radio can't work on it. " +
    "Update to the newest standard Hiram, or use standard Ferrite. JS8 and Winlink over the internet still work."
private const val KISS_ON = "The radio is in KISS mode, so the app can't use APRS. On the radio, set APRS mode (MENU 0 5 3) to On instead of KISS."
private const val NO_HELLO = "The RT-950 connected but didn't answer. On the radio, check that APRS mode (MENU 0 5 3) isn't on KISS, " +
    "and that it runs Ferrite."
/** Radio.busy labels that use this link rather than taking the radio away from it. */
private val SHARES_LINK = setOf("transmitting", "winlink", PACKET_BUSY)

/**
 * The RT-950 Pro on Ferrite as an APRS radio: a held Bluetooth connection in Hybrid mode. The app's own APRS and
 * Winlink code hears every frame the radio hears and sends raw AX.25 frames; the radio's own APRS engine stays quiet.
 * Programming the radio ([busy] set by a read, write or tune) closes this link; the APRS service reconnects after.
 */
class FerriteHybridLink(
    private val port: (address: String) -> Rt950Port,
    private val busy: StateFlow<String?>,
    private val scope: CoroutineScope,
    private val renewMs: Long = 5_000,
    private val quietMs: Long = 4_000,
    private val restore: AprsRestoreMemory = object : AprsRestoreMemory {
        private val m = HashMap<String, ByteArray>()
        override fun get(address: String) = m[address]
        override fun set(address: String, rec: ByteArray?) { if (rec == null) m.remove(address) else m[address] = rec }
    },
) : RadioLink, WaitingMessages {
    private val state = MutableStateFlow(LinkState.Off)
    override val connectionState: StateFlow<LinkState> = state.asStateFlow()
    @Volatile override var connectedAddress: String? = null; private set
    private val _frames = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64)
    override val frames: SharedFlow<ByteArray> = _frames
    @Volatile private var session: FerriteSession? = null
    @Volatile private var lastAddress: String? = null
    @Volatile private var open: Rt950Port? = null
    private val jobs = java.util.Collections.synchronizedList(mutableListOf<Job>())
    private val connectLock = kotlinx.coroutines.sync.Mutex()
    /** The in-flight close, so JS8 can wait until this Bluetooth link is actually gone. */
    private var closing: kotlinx.coroutines.Job? = null
    /** The radio's APRS frequency in MHz (Hybrid frames go out on it); null until read. */
    @Volatile var aprsMhz: Double? = null; internal set

    // One connect at a time: APRS listening, a Winlink session and its restore all share this link.
    override suspend fun connect(address: String) = connectLock.withLock { connectLocked(address) }

    private suspend fun connectLocked(address: String) {
        if (state.value == LinkState.Connected && connectedAddress == address) return
        close()
        state.value = LinkState.Connecting
        val p = port(address)
        // No PIN prompt from a background listener: a radio with a PIN refuses here.
        val s = FerriteSession(p, { null }, quietMs)
        try {
            s.hello()
            // A Hiram without APRS accepts Hybrid frames but never sends or hears any: its packet task isn't in the build.
            if (s.hiramUnclear) throw RadioError("The radio was busy and didn't say whether its Hiram has APRS.") // tried again by the APRS service
            if (s.flavour == HIRAM) throw RadioError(HIRAM_NO_PACKET, FE_NO_PACKET)
            s.holdFrames()
        } catch (e: Exception) {
            (p as? AutoCloseable)?.close(); state.value = LinkState.Off
            if (e is CancellationException) throw e
            if (e is RadioError && (e.status == FE_PIN_NEEDED || e.message?.contains("PIN") == true))
                throw RadioError("The RT-950 has a Bluetooth PIN, so APRS can't listen through it. Remove the PIN in the radio's menu to use it.", FE_PIN_NEEDED)
            if (e is RadioError && e.message?.contains("KISS on") == true) throw RadioError(KISS_ON, e.status)
            if (e is RadioError && e.message == "Hello: the radio didn't answer.") throw RadioError(NO_HELLO)
            throw e
        }
        try {
            restore.get(address)?.let { restoreWith(s, address, it) } // left changed by a Winlink session that didn't finish
            aprsMhz = aprsHz(s.readAprs())?.div(1e6)
        } catch (e: CancellationException) {
            (p as? AutoCloseable)?.close(); state.value = LinkState.Off // [open] isn't set yet, so close() couldn't
            throw e
        } catch (e: Exception) { p.log("APRS frequency: ${e.message}") }
        open = p; session = s; connectedAddress = address; lastAddress = address
        state.value = LinkState.Connected
        jobs += scope.launch { s.frames.collect { _frames.emit(it) } }
        jobs += scope.launch {
            var renewed = System.currentTimeMillis()
            try {
                while (isActive) {
                    s.listen(200)
                    if (System.currentTimeMillis() - renewed >= renewMs) {
                        s.renewFrames(); renewed = System.currentTimeMillis()
                        // A restore that failed after Winlink: keep trying while nothing else uses the radio.
                        restore.get(address)?.let { saved -> if (busy.value == null) runCatching { restoreWith(s, address, saved) }.onFailure { e -> if (e is CancellationException) throw e } }
                    }
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { p.log("APRS link lost: ${e.message}"); close() }
        }
        jobs += scope.launch { busy.first { it != null && it !in SHARES_LINK }; close() }
    }

    /** Moves the radio's APRS frequency (where Hybrid frames go out) to [hz] for a Winlink session. Saves the old record first. */
    suspend fun useFrequency(hz: Long) {
        val s = session ?: throw RadioError("The RT-950 isn't connected.")
        val address = connectedAddress ?: throw RadioError("The RT-950 isn't connected.")
        if (hz % 5_000 != 0L) throw RadioError("That isn't on a 5 kHz step, so the RT-950 can't use it for packets.")
        val base = s.readAprs()
        if (restore.get(address) == null) restore.set(address, base) // keep the original if an earlier swap is still pending
        aprsMhz = null // until the radio says so
        aprsMhz = aprsHz(s.setAprsHz(base, hz))?.div(1e6)
    }

    override fun tuner() = object : Tuner {
        override val how get() = "Moves the radio's APRS frequency here, because that's the one it sends packets on. Closing the terminal puts it back."
        override suspend fun mhz() = aprsMhz
        override suspend fun plan(hz: Long, saved: RadioSnapshot?): TunePlan = packetBandProblem(hz, 5_000, "RT-950")?.let { TunePlan.Cannot(it) }
            ?: TunePlan.Set(hz)
        override suspend fun go(plan: TunePlan, learned: (Int, List<RfChannel>) -> Unit, trace: (String) -> Unit): String? {
            val hz = when (plan) { is TunePlan.Set -> plan.hz; is TunePlan.Cannot -> throw RadioError(plan.why); else -> throw RadioError("That isn't a plan for the RT-950.") }
            useFrequency(hz)
            if (aprsMhz?.let { Math.round(it * 1e6) } != hz) throw RadioError("The RT-950 didn't change frequency.")
            return tuneLabel(plan)
        }
        /** Connecting puts it back by itself, so a lost link is only opened again. */
        override suspend fun back(): String? {
            val address = connectedAddress ?: lastAddress ?: return null
            if (!restorePending(address)) return null
            return try { if (state.value != LinkState.Connected) connect(address) else restoreFrequency(); null } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
                .let { if (restorePending(address)) "The RT-950's APRS frequency couldn't be put back yet. The app tries again the next time it connects." else null }
        }
    }

    /** True while a frequency [useFrequency] changed on [address] still has to be put back. */
    fun restorePending(address: String): Boolean = restore.get(address) != null

    /** Puts back the APRS frequency saved by [useFrequency]; other APRS settings stay as they are now. */
    suspend fun restoreFrequency() {
        val s = session ?: return
        val address = connectedAddress ?: return
        restore.get(address)?.let { restoreWith(s, address, it) }
    }

    private suspend fun restoreWith(s: FerriteSession, address: String, saved: ByteArray) {
        val back = s.setAprsHz(s.readAprs(), aprsHz(saved) ?: 0)
        restore.set(address, null)
        aprsMhz = aprsHz(back)?.div(1e6)
    }

    override suspend fun waitingMessages(): List<WaitingMessage> = session?.waitingMessages().orEmpty()

    override suspend fun stopMessages(list: List<WaitingMessage>) {
        val s = session ?: throw RadioError("The app lost the radio before it could stop the messages.")
        list.forEach { s.stopMessage(it) }
        repeat(10) { if (s.waitingMessages().none { it in list }) return; kotlinx.coroutines.delay(200) }
        throw RadioError("The radio didn't confirm that it stopped. On the radio, open Messages (MENU 0 5 2), hold MENU on the message and choose Stop sending.")
    }

    override suspend fun startAprsReceive() {} // Hybrid frames already come while held
    override suspend fun position(): Pair<Double, Double>? = null
    override suspend fun call(msg: ByteArray, replyCommand: Int, timeoutMs: Long): ByteArray = throw RadioError("Not on the RT-950.")
    override suspend fun send(msg: ByteArray) = throw RadioError("Not on the RT-950.")
    override suspend fun readRssi(): Int? = Rt950Health.last.value?.rssi

    /** Transmits one AX.25 frame on the radio's APRS frequency. Null when sent, else why not. */
    override suspend fun transmitFrame(frame: ByteArray): String? {
        val s = session ?: return "The RT-950 isn't connected."
        // Outside a Winlink session the APRS frequency must be back first, or this would go out on the gateway's.
        if (busy.value != "winlink" && busy.value != PACKET_BUSY && connectedAddress?.let { restore.get(it) } != null)
            return "The RT-950's APRS frequency is still where the last Winlink or packet session put it, not on APRS. The app is putting it back. Try again in a moment."
        return try { s.sendFrame(frame); null } catch (e: RadioError) { e.message ?: "The RT-950 didn't send it." }
    }

    override suspend fun confirmKeyed(): String? = null // the radio reports a refused frame itself

    override fun close() {
        val s = session; val p = open
        session = null; open = null; connectedAddress = null
        synchronized(jobs) { jobs.forEach { it.cancel() }; jobs.clear() }
        state.value = LinkState.Off
        closing = if (p == null) null else scope.launch {
            withContext(NonCancellable) {
                if (s != null) withTimeoutOrNull(2_000) { runCatching { s.releaseFrames() } } // hand APRS back to the radio
                (p as? AutoCloseable)?.close()
            }
        }
    }

    /** Closes the APRS link and waits until the radio's Bluetooth connection has been released. */
    suspend fun closeAndWait() {
        close()
        closing?.join()
    }
}
