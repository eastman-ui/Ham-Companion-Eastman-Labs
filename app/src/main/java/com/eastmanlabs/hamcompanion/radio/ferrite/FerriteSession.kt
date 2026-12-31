// Ferrite link-protocol session: read, write channels and zones, live status.
// Ported from Blue950 ferrite.js (MIT License, (c) 2026 Manny Gonzalez, https://github.com/gonzalu/Blue950).
package com.eastmanlabs.hamcompanion.radio.ferrite

import com.eastmanlabs.hamcompanion.radio.RadioError
import com.eastmanlabs.hamcompanion.radio.rt950.Rt950Port
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.withLock

private const val HELLO = 0x01; private const val AUTH = 0x04; private const val USED = 0x15; private const val READ_MANY = 0x17
private const val SUBSCRIBE = 0x50; private const val EVENT = 0x51
private const val SLOT = 0x16; private const val SLOT_TUNE = 0x61 // FREQ | VFO | ACTIVE: never power, tones or offset
private const val BEGIN = 0x13; private const val END = 0x14; private const val WRITE_MANY = 0x18; private const val DELETE = 0x12
private const val KEY = 0x30; private const val MORE = 0x32; private const val UI = 0x33; private const val PHASED_IQ = 0x67
private const val KEY_SHORT = 2
/** Hiram's read-only poll for its RAD950 mode. Only the Hiram builds without APRS have that mode, so the answer tells them apart. */
private const val COOP_RX = 0x65
/** Stock keypad codes used to open JS8 and to call CQ or stop a transmission. */
internal const val KEY_BACK = 9; internal const val KEY_1 = 10; internal const val KEY_4 = 14; internal const val KEY_0 = 17
private const val BAUD = 0x20; private val FAST_RATE = byteArrayOf(0, 0xC2.toByte(), 1, 0) // 115200 as a u32
private const val CHANNEL = 2; private const val ZONE = 3
private const val PROTOCOL = 1; private const val LAYOUT = 3; private const val BATCH = 5
private val READS = setOf(HELLO, AUTH, USED, READ_MANY)
private const val READ = 0x10; private const val WRITE = 0x11; private const val APRS = 5; private const val APRS_PART = 200
private val APRS_FREQ_BYTES = setOf(0, 1, 129) // f5k low u16, then its top byte: the only APRS bytes the app may change
private const val FRAME = 0x3B; private const val EV_FRAME = 9; private const val FRAME_PART = 230
private const val MSGS = 0x53; private const val MSG_STOP = 0x55 // reading and stopping only: sending one (0x54) stays refused
private const val MSG_PENDING = 2; private const val MSG_RETRYING = 4
/** The radio tries at most this many of its messages at a time. */
private const val MSG_TRYING_MAX = 4
/** How far back to look for them: the newest are listed first. */
private const val MSG_LOOK_BACK = 100
private val SUB_MASKS = setOf(0, 4, 0x80) // off, Live View, Hybrid frames: never heard/messages/log
private val STATUS = mapOf(1 to "bad frame", 2 to "unknown request", 3 to "bad argument", 4 to "refused", 5 to "the PIN is needed",
    7 to "busy", 8 to "not found", 9 to "invalid", 10 to "cancelled")
/** Live View dictionary version 1 (ferritefw.dev/dev/link-protocol): coded bytes 0x01–0x1F. */
private val DICT = listOf("", "row ", "\" \"", " sel", " dot", " grey", "card ", " active=", " head=\"", "\" state=", " freq=", " name=\"",
    "\" mode=", "\" tone=", "\" shift=", "\" power=", "\" s=", "\" meter=", " rx=", " scan=", " kind=slot", "hints \"", "screen ", "\" title=",
    "bar lock=", " watch=", " inbox=", " battery=", " clock=", "state dark=", " keyed=", "qmenu \"")

class FerriteRead(val version: String, val zones: Map<Int, ByteArray>, val channels: Map<Int, ByteArray>)
/** A slot (A=0, B=1, C=2) as SLOT reports it. [channel] is null on the VFO. Frequencies in Hz. */
data class FerriteSlot(val slot: Int, val active: Boolean, val channel: Int?, val hz: Long, val mode: Int, val power: Int,
    val rxTone: Int, val txTone: Int, val offsetHz: Long, val flags: Int)

internal fun decodeSlot(a: ByteArray): FerriteSlot {
    if (a.size < 19) throw RadioError("Slot: the answer was too short.")
    val ch = a.u16(2)
    return FerriteSlot(a[0].toInt(), a[1].toInt() != 0, if (ch == 0xFFFF) null else ch,
        (a.u16(4).toLong() or (a.u16(6).toLong() shl 16)) * 10, a[8].toInt() and 0xFF, a[9].toInt() and 0xFF,
        a.u16(10), a.u16(12), (a.u16(14) or (a.u16(16) shl 16)).toLong() * 10, a[18].toInt() and 0xFF)
}

/** The APRS record's frequency in Hz (5 kHz units), or null when 0 (the region's default). */
fun aprsHz(rec: ByteArray): Long? = aprsF5k(rec).takeIf { it != 0L }?.times(5_000)
private fun aprsF5k(rec: ByteArray): Long = rec.u16(0).toLong() or (if (rec.size > 129) (rec[129].toLong() and 0xFF) shl 16 else 0)

/**
 * The flavour at the end of a HELLO answer. [rest] starts after the version: build, capabilities, two layout bytes,
 * the lists generation (u32), then only on a flavoured build the model byte and the flavour (length, text).
 */
internal fun helloFlavour(rest: ByteArray): String {
    val n = rest.getOrNull(9)?.let { it.toInt() and 0xFF } ?: return ""
    return if (10 + n > rest.size) "" else String(rest, 10, n, Charsets.US_ASCII)
}

data class FerriteStatus(val batteryPercent: Int?, val receiving: Boolean)

private class StatusError(what: String, val code: Int, val done: Int, val reason: String, val text: String) :
    Exception("$what: the radio said \"${STATUS[code] ?: code}\".")

private fun same(a: ByteArray?, b: ByteArray?) = if (a == null) b == null else b != null && a.contentEquals(b)
/** Newer firmware ends a zone record with its live channel count, which changes on its own, so it isn't compared. */
private fun sameZone(a: ByteArray?, b: ByteArray?) = same(a?.copyOf(FE_ZONE_LEN), b?.copyOf(FE_ZONE_LEN))

/**
 * One conversation with a Ferrite radio. The never-transmit guard: only the requests in [guard] can be sent.
 * [askPin] is called only if the radio asks for its PIN; the PIN lives in this object only.
 */
class FerriteSession(private val port: Rt950Port, private val askPin: suspend () -> String?, private val quietMs: Long = 4_000) {
    private val part = ArrayList<Byte>()
    private val events = ArrayList<ByteArray>()
    private var seq = 0
    private var writing = false
    /** True only while the JS8 screen holds the link, so key presses and JS8 transmit stay off the programming path. */
    private var js8 = false
    private var pin: String? = null
    private var reopens = 0
    private var reconnecting = false
    private var hybrid = false
    private var lastAprs: ByteArray? = null
    private val lock = kotlinx.coroutines.sync.Mutex()
    private var rxBuf = ByteArray(0)
    private val _frames = kotlinx.coroutines.flow.MutableSharedFlow<ByteArray>(extraBufferCapacity = 64)
    /** AX.25 frames the radio heard, while Hybrid frames are held ([holdFrames]). */
    val frames: kotlinx.coroutines.flow.SharedFlow<ByteArray> = _frames
    var version: String = ""; private set
    /** The build's flavour as HELLO names it ("hiram", "xl"), or [HIRAM_APRS] for a Hiram with APRS; empty on standard Ferrite. */
    var flavour: String = ""; private set
    /** True when a Hiram answered but didn't say clearly whether it has APRS (busy, or a lost answer): ask again later. */
    var hiramUnclear = false; private set

    internal fun guard(type: Int, payload: ByteArray) {
        val ok = type in READS || (type == BAUD && payload.contentEquals(FAST_RATE)) || (type == COOP_RX && payload.isEmpty()) ||
            (type == SUBSCRIBE && payload.isNotEmpty() && (payload[0].toInt() and 0xFF) in SUB_MASKS) ||
            (type == FRAME && hybrid) || (type == MSGS && payload.size == 2) || type == MSG_STOP ||
            (type == READ && payload.size == 6 && payload[0].toInt() == APRS && payload.u16(1) == 0) ||
            (type == WRITE && aprsWriteOk(payload)) ||
            (type == SLOT && (payload.size == 1 || (payload.size == 6 && payload[1].toInt() == SLOT_TUNE))) || (writing && (type == BEGIN || type == END ||
            (type == DELETE && payload.size == 3 && payload[0].toInt() == ZONE) ||
            (type == WRITE_MANY && payload.isNotEmpty() && (payload[0].toInt() == CHANNEL || payload[0].toInt() == ZONE)))) ||
            (js8 && js8Allowed(type, payload))
        if (!ok) throw RadioError("Refusing to send request 0x%02x to the radio".format(type))
    }

    /** JS8 may read the screen, press a keypad key, or use the FT8/JS8 control. Remote PTT stays refused. */
    private fun js8Allowed(type: Int, payload: ByteArray): Boolean = when (type) {
        UI -> payload.isEmpty() || (payload.size == 1 && payload[0].toInt() in 0..4)
        MORE -> payload.isEmpty()
        KEY -> payload.size == 2 && (payload[0].toInt() and 0xFF) in 0..21 && payload[1].toInt() == KEY_SHORT
        PHASED_IQ -> payload.size >= 2 && (
            (payload[0].toInt() == 14 && (
                (payload[1].toInt() == 3 && payload.size in 3..15) || (payload[1].toInt() == 4 && payload.size == 3))) ||
            (payload[0].toInt() == 18 && payload.size == 2 && (payload[1].toInt() and 0xFF) in 0..12))
        else -> false
    }

    fun beginJs8() { js8 = true }
    fun endJs8() { js8 = false }

    /** What the screen shows, as the radio's UI text. */
    suspend fun uiText(): String {
        val out = StringBuilder()
        var part = askOrError("Screen", UI, byteArrayOf(0))
        var pages = 0
        while (true) {
            if (part.isEmpty()) throw RadioError("Screen: the answer was too short.")
            out.append(String(part, 1, part.size - 1, Charsets.UTF_8))
            if (part[0].toInt() == 0) return out.toString()
            if (++pages > 32) throw RadioError("Screen: the radio kept sending.")
            part = askOrError("Screen", MORE, byteArrayOf())
        }
    }

    /** A short keypad press. Does not transmit by itself. */
    suspend fun press(code: Int) {
        askOrError("Key", KEY, byteArrayOf(code.toByte(), KEY_SHORT.toByte()), tries = 4)
    }

    /** Arms a JS8 free-text transmission. The radio keys on its next 15-second slot. */
    suspend fun js8Send(text: String) {
        val body = js8Text(text)
        if (body.isEmpty()) throw RadioError("Type a JS8 message first.")
        try { ask("JS8 message", PHASED_IQ, byteArrayOf(14, 3) + body.toByteArray(Charsets.US_ASCII), tries = 3) }
        catch (e: StatusError) { throw RadioError(js8Why(e), e.code) }
    }

    /** Moves JS8 to [index] in [JS8_BANDS]. Stops a transmission already in progress. Returns the new dial in Hz. */
    suspend fun js8Band(index: Int): Long {
        if (index !in 0..12) throw RadioError("That JS8 band isn't on the radio.")
        val a = try { ask("JS8 band", PHASED_IQ, byteArrayOf(18, index.toByte()), tries = 3) }
        catch (e: StatusError) { throw RadioError(js8Why(e), e.code) }
        if (a.size < 4) throw RadioError("JS8 band: the answer was too short.")
        return (a[0].toLong() and 0xFF) or ((a[1].toLong() and 0xFF) shl 8) or ((a[2].toLong() and 0xFF) shl 16) or ((a[3].toLong() and 0xFF) shl 24)
    }

    /** Answers the decoded row at [index]. */
    suspend fun js8Answer(index: Int) {
        if (index !in 0..7) throw RadioError("That JS8 line isn't on the radio's list.")
        try { ask("JS8 answer", PHASED_IQ, byteArrayOf(14, 4, index.toByte()), tries = 3) }
        catch (e: StatusError) { throw RadioError(js8Why(e), e.code) }
    }

    private fun js8Why(e: StatusError) = when (e.code) {
        3 -> "Open JS8 on the radio first. This control works with Hiram's JS8 screen."
        4 -> "The radio refused to transmit. Check the band, the antenna, and that JS8 is open."
        else -> e.message ?: "JS8 failed"
    }

    /** A WRITE part of the APRS record that changes nothing but the frequency bytes versus the record last read. */
    private fun aprsWriteOk(p: ByteArray): Boolean {
        val base = lastAprs ?: return false
        if (p.size < 7 || p[0].toInt() != APRS || p.u16(1) != 0 || p.u16(5) != base.size) return false
        val off = p.u16(3)
        for (i in 7 until p.size) {
            val at = off + i - 7
            if (at >= base.size || (at !in APRS_FREQ_BYTES && p[i] != base[at])) return false
        }
        return true
    }

    /** The radio's APRS settings record. */
    suspend fun readAprs(): ByteArray {
        var rec = ByteArray(0)
        while (true) {
            val a = askOrError("APRS settings", READ, byteArrayOf(APRS.toByte(), 0, 0, rec.size.toByte(), (rec.size shr 8).toByte(), APRS_PART.toByte()))
            if (a.size < 2) throw RadioError("APRS settings: the answer was too short.")
            val total = a.u16(0)
            rec += a.copyOfRange(2, a.size)
            if (rec.size >= total) return rec.copyOf(total).also { lastAprs = it }
            if (a.size == 2) throw RadioError("APRS settings: the radio stopped partway.")
        }
    }

    /** Writes only the APRS frequency (onto [base], the record just read), then reads it back. Doesn't transmit. */
    suspend fun setAprsHz(base: ByteArray, hz: Long): ByteArray {
        if (hz % 5_000 != 0L || hz < 0) throw RadioError("That gateway isn't on a 5 kHz step, so the RT-950 can't use it for Winlink.")
        val f5k = hz / 5_000
        if (base.size <= 129 && f5k > 0xFFFF) throw RadioError("This Ferrite version can't store that frequency for APRS.")
        val rec = base.copyOf()
        rec.put16(0, (f5k and 0xFFFF).toInt())
        if (rec.size > 129) rec[129] = (f5k shr 16).toByte()
        var off = 0
        while (off < rec.size) {
            val part = rec.copyOfRange(off, minOf(off + APRS_PART, rec.size))
            askOrError("APRS frequency", WRITE, byteArrayOf(APRS.toByte(), 0, 0, off.toByte(), (off shr 8).toByte(), rec.size.toByte(), (rec.size shr 8).toByte()) + part, tries = 3)
            off += part.size
        }
        val back = readAprs()
        if (!back.contentEquals(rec)) throw RadioError("The radio's APRS frequency didn't read back as written. Check it on the radio.")
        return back
    }

    /** Sends once; the answer payload (status first), or null if it didn't come whole. */
    private suspend fun exchange(type: Int, payload: ByteArray): ByteArray? = lock.withLock { exchangeLocked(type, payload) }

    private suspend fun exchangeLocked(type: Int, payload: ByteArray): ByteArray? {
        guard(type, payload)
        part.clear() // what's left of a broken answer would spoil this one
        seq = (seq + 1) and 0xFF
        val mySeq = seq
        port.write(byteArrayOf(0) + encodeFrame(type, mySeq, payload)) // the 0 ends anything half received
        // One deadline for the whole answer: noise with no frame end can't keep this waiting forever.
        return withTimeoutOrNull(quietMs * 3) { awaitAnswer(type, mySeq) }
    }

    private suspend fun awaitAnswer(type: Int, mySeq: Int): ByteArray? {
        while (true) {
            val chunk = try { withTimeoutOrNull(quietMs) { port.incoming.receive() } }
            catch (e: ClosedReceiveChannelException) { throw RadioError("The radio dropped the Bluetooth link.") } ?: return null
            for (b in chunk) {
                if (b != 0.toByte()) { if (part.size < 600) part += b else part.clear(); continue }
                if (part.isEmpty()) continue
                val f = decodeFrame(part.toByteArray()); part.clear()
                when {
                    f == null -> port.log("A piece of a message was lost.")
                    f.type == EVENT -> onEvent(f.payload)
                    f.type == (type or 0x80) && f.seq == mySeq -> return f.payload
                } // anything else: a late answer to a request already asked again
            }
        }
    }

    private fun onEvent(p: ByteArray) {
        if (p.isEmpty() || p[0].toInt() != EV_FRAME) { events += p; return }
        if (p.size < 5) return
        val total = p.u16(1); val off = p.u16(3)
        if (off == 0) rxBuf = ByteArray(0)
        if (off != rxBuf.size) { rxBuf = ByteArray(0); return } // a part went missing: drop the half frame
        rxBuf += p.copyOfRange(5, p.size)
        if (rxBuf.size >= total) { _frames.tryEmit(rxBuf.copyOf(total)); rxBuf = ByteArray(0) }
    }

    /** Reads what the radio pushes for [ms] (Hybrid frames, events) when nothing else is asking. */
    suspend fun listen(ms: Long) = lock.withLock {
        withTimeoutOrNull(ms) { awaitAnswer(-1, -1) }
        Unit
    }

    /** Claims the radio's frames for this session: the radio's own APRS goes quiet and frames come to [frames]. */
    suspend fun holdFrames() {
        // SUBSCRIBE's refusal text follows the status byte directly; only the writes put a count before it.
        try { ask("Hybrid mode", SUBSCRIBE, byteArrayOf(0x80.toByte()), tries = 3) }
        catch (e: StatusError) { throw RadioError(if (e.text.isNotBlank()) "The radio refused Hybrid mode: ${e.text.trim()}" else e.message ?: "Hybrid mode refused", e.code) }
        hybrid = true
    }

    /** Keeps the claim alive; the radio drops it after 10 s without traffic. */
    suspend fun renewFrames() = askOrError("Hybrid mode", SUBSCRIBE, byteArrayOf(0x80.toByte()), tries = 3)

    /** Gives the frames back to the radio's own APRS. */
    suspend fun releaseFrames() { hybrid = false; askOrError("Hybrid mode", SUBSCRIBE, byteArrayOf(0), tries = 2) }

    /** The radio's own APRS messages it is still trying to send, newest first. */
    suspend fun waitingMessages(): List<WaitingMessage> {
        val found = ArrayList<WaitingMessage>()
        var at = 0
        while (at < MSG_LOOK_BACK && found.size < MSG_TRYING_MAX) {
            val a = try { ask("Messages", MSGS, byteArrayOf(at.toByte(), (at shr 8).toByte()), tries = 3) }
            catch (e: StatusError) { if (e.code == 2) return emptyList(); throw RadioError(e.message ?: "Messages", e.code) } // firmware without the list
            if (a.size < 2) throw RadioError("Messages: the answer was too short.")
            val total = a.u16(0)
            var i = 2; val before = at
            // Each: to us (1) or ours (0), state, tries, age (u32), then the station and the text, each a length and its bytes.
            while (i < a.size) {
                val peerEnd = if (i + 8 <= a.size) i + 8 + (a[i + 7].toInt() and 0xFF) else a.size
                val end = if (peerEnd < a.size) peerEnd + 1 + (a[peerEnd].toInt() and 0xFF) else a.size + 1
                if (end > a.size) throw RadioError("Messages: the answer was cut short.")
                val state = a[i + 1].toInt()
                if (a[i].toInt() == 0 && (state == MSG_PENDING || state == MSG_RETRYING)) found += WaitingMessage(
                    String(a, i + 8, peerEnd - i - 8, Charsets.ISO_8859_1), String(a, peerEnd + 1, end - peerEnd - 1, Charsets.ISO_8859_1))
                i = end; at++
            }
            if (at >= total || at == before) break
        }
        return found
    }

    /** Cancels one of the radio's own waiting messages, as Stop sending does on the radio. Doesn't transmit. */
    suspend fun stopMessage(m: WaitingMessage) {
        val to = m.to.toByteArray(Charsets.ISO_8859_1); val text = m.text.toByteArray(Charsets.ISO_8859_1)
        try { ask("Stop sending", MSG_STOP, byteArrayOf(to.size.toByte()) + to + byteArrayOf(text.size.toByte()) + text, tries = 3) }
        catch (e: StatusError) { if (e.code != 9) throw RadioError(e.message ?: "Stop sending", e.code) } // 9: it isn't being sent any more
    }

    /** Sends one AX.25 frame (no FCS) through Hybrid mode, in parts; transmits. Only for frames the user's action produced. */
    suspend fun sendFrame(ax25: ByteArray) {
        if (!hybrid) throw RadioError("Hybrid mode isn't on, so nothing was sent.")
        var off = 0; var busy = 0; var misses = 0
        while (off < ax25.size) {
            val part = ax25.copyOfRange(off, minOf(off + FRAME_PART, ax25.size))
            val a = exchange(FRAME, byteArrayOf(ax25.size.toByte(), (ax25.size shr 8).toByte(), off.toByte(), (off shr 8).toByte()) + part)
            if (a == null || a.isEmpty()) { if (++misses > 3) throw RadioError("The radio didn't answer while sending a packet."); continue }
            when (val st = a[0].toInt() and 0xFF) {
                0 -> off = if (a.size >= 3) a.u16(1) else off + part.size
                7 -> { if (++busy > 50) throw RadioError("The radio is still sending the last packet."); delay(100) }
                else -> throw RadioError("The radio refused the packet (${STATUS[st] ?: st}).", st)
            }
        }
    }

    /** Asks until answered; only for requests safe to repeat. Returns the payload after the status byte. */
    private suspend fun ask(what: String, type: Int, payload: ByteArray, tries: Int = 8, reconnect: Boolean = true): ByteArray {
        var busy = 0
        var i = 1
        while (i <= tries) {
            val a = exchange(type, payload)
            if (a != null && a.isNotEmpty()) {
                val st = a[0].toInt() and 0xFF
                if (st == 0) return a.copyOfRange(1, a.size)
                if (st == 7 && busy++ < 40) { delay(100); continue }
                // Bad frame: the request was damaged on the way, so the radio never acted on it. Safe to send again.
                if (st == 1 && i < tries) { port.log("$what: damaged on the way, try $i of $tries."); i++; delay(100); continue }
                throw StatusError(what, st, if (a.size > 1) a[1].toInt() and 0xFF else 0, String(a, minOf(2, a.size), maxOf(0, a.size - 2), Charsets.ISO_8859_1),
                    String(a, 1, a.size - 1, Charsets.ISO_8859_1))
            }
            port.log("$what: no answer, try $i of $tries.")
            if (reconnect && i % 5 == 0 && !reconnecting && reopens < 3) reconnect()
            i++
        }
        throw RadioError("$what: the radio didn't answer.")
    }

    private suspend fun reconnect() {
        reopens++; reconnecting = true
        try { port.log("Connecting again, then carrying on."); port.reopen(); part.clear(); hello() } finally { reconnecting = false }
    }

    private suspend fun askOrError(what: String, type: Int, payload: ByteArray, tries: Int = 8): ByteArray =
        try { ask(what, type, payload, tries) } catch (e: StatusError) { throw RadioError(e.message ?: what, e.code) }

    /** Slots A, B and C as the radio has them now. */
    suspend fun slots(): List<FerriteSlot> = (0..2).map { decodeSlot(askOrError("Slot", SLOT, byteArrayOf(it.toByte()))) }

    /** Moves [slot] to its VFO on [hz] and makes it active. Doesn't transmit; never touches power, tones or offset. */
    suspend fun tune(slot: Int, hz: Long): FerriteSlot {
        require(slot in 0..2)
        val f = (hz / 10).toInt()
        val p = byteArrayOf(slot.toByte(), SLOT_TUNE.toByte(), f.toByte(), (f shr 8).toByte(), (f shr 16).toByte(), (f shr 24).toByte())
        return try { decodeSlot(ask("Tune", SLOT, p, tries = 3)) }
        catch (e: StatusError) { throw RadioError(if (e.reason.isNotBlank()) "The radio refused: ${e.reason.trim()}" else e.message ?: "Tune refused", e.code) }
    }

    /** The Ferrite version; asks for the PIN if the radio wants it. */
    suspend fun hello(): String {
        val a = askOrError("Hello", HELLO, byteArrayOf(PROTOCOL.toByte(), 0, 0, 0, 0, 0, 0, 0, 0) + "HamCompanion".toByteArray(), tries = 4)
        if (a.size < 4) throw RadioError("Hello: the answer was too short.")
        val n = a[3].toInt() and 0xFF
        version = String(a, 4, minOf(n, a.size - 4), Charsets.ISO_8859_1)
        val rest = a.copyOfRange(minOf(4 + n, a.size), a.size)
        port.log("Ferrite $version, protocol ${a[0]}.")
        if (a[0].toInt() != PROTOCOL) throw RadioError("This radio runs Ferrite $version, which speaks protocol ${a[0]}. The app knows protocol $PROTOCOL only, so it stopped.")
        if (rest.size < 4 || rest[2].toInt() != LAYOUT) throw RadioError("Ferrite $version stores channels in a way the app doesn't know yet, so it stopped.")
        if (rest[3] != rest[2]) throw RadioError("This radio is partway through a Ferrite update. Finish it in Ferrite Console first.")
        flavour = helloFlavour(rest)
        if (flavour != HIRAM) port.flavour(flavour)
        if (a[2].toInt() == 0) unlock()
        if (flavour == HIRAM) {
            val has = hiramHasAprs()
            hiramUnclear = has == null
            if (has == true) flavour = HIRAM_APRS
            if (has != null) port.flavour(flavour)
        }
        if (flavour.isNotEmpty()) port.log("Flavour: $flavour.")
        return version
    }

    /**
     * [hello], then the fast Bluetooth rate for the long jobs (about 1.6 KB/s instead of 0.3). The radio agrees first,
     * then its Bluetooth chip is switched, then a second hello proves it: without one the radio goes back to the normal
     * rate by itself after 3 s, and the hello's own retries find it there. Never fails a job the normal rate can do.
     */
    private suspend fun helloFast(): String {
        val v = hello()
        if (!port.canSpeedUp) return v
        val answer = exchange(BAUD, FAST_RATE)?.firstOrNull()?.toInt()
        if (answer != null && answer != 0) { port.log("Bluetooth stays at the normal rate: ${STATUS[answer] ?: answer}."); return v }
        if (answer == 0) {
            delay(150) // the radio changes its own rate once this answer has left
            try { port.speedUp(); dropChipAnswer(); port.log("Asked for fast Bluetooth.") }
            catch (e: RadioError) { port.log("Fast Bluetooth: ${e.message}") }
        } // no answer: the radio may have switched alone, and hello waits until it is back
        return try { hello() } catch (e: RadioError) {
            port.log("After the rate change: ${e.message}")
            port.reopen(); part.clear(); hello()
        }
    }

    /** The Bluetooth chip answers the switch itself ("!!!!" and 16 bytes) on the data channel; it must not run into the next frame. */
    private suspend fun dropChipAnswer() {
        var got = 0
        withTimeoutOrNull(1_500) {
            try { while (got < 20) got += port.incoming.receive().size }
            catch (e: ClosedReceiveChannelException) { throw RadioError("The radio dropped the Bluetooth link.") }
        }
        part.clear()
    }

    /**
     * Whether this Hiram has the APRS engine. Hiram brought it back on Dec 28, 2026 in its standard build only, and both
     * builds name themselves "hiram" with the same version. Null when the radio gave no clear answer.
     */
    private suspend fun hiramHasAprs(): Boolean? =
        when (val st = exchange(COOP_RX, byteArrayOf())?.firstOrNull()?.toInt()) {
            0 -> false
            2 -> true // unknown request: no RAD950 mode, so this is the build with APRS
            else -> { port.log("Hiram: couldn't tell if it has APRS (${st ?: "no answer"})."); null }
        }

    /** One AUTH per PIN typed: Ferrite counts wrong PINs and locks. */
    private suspend fun unlock() {
        val p = pin ?: askPin() ?: throw RadioError("The radio needs its Bluetooth PIN before the app can read it.")
        if (!Regex("\\d{4,6}").matches(p)) throw RadioError("The PIN is 4 to 6 digits.")
        val a = exchange(AUTH, p.toByteArray(Charsets.US_ASCII))
        when (a?.getOrNull(0)?.toInt()) {
            0 -> pin = p
            4 -> throw RadioError("That PIN is wrong. The radio locks for a while after too many tries.")
            7 -> throw RadioError("The radio is locked after wrong PINs. Wait 30 seconds, then try again.")
            else -> throw RadioError("The radio didn't answer after the PIN. Try again.")
        }
    }

    private suspend fun used(what: Int, name: String): List<Int> {
        val out = ArrayList<Int>()
        var first = 0; var total = 1
        while (first < total) {
            val a = askOrError(name, USED, byteArrayOf(what.toByte(), first.toByte(), (first shr 8).toByte()))
            total = a.u16(0)
            val at = a.u16(2); val n = minOf(total - at, (a.size - 4) * 8)
            if (at != first || n <= 0) throw RadioError("$name: that answer doesn't make sense.")
            for (i in 0 until n) if ((a[4 + (i shr 3)].toInt() shr (i and 7)) and 1 == 1) out += at + i
            first = at + n
        }
        return out
    }

    private suspend fun records(what: Int, name: String, want: List<Int>, mayBeEmpty: Boolean = false, got: (Int) -> Unit = {}): Map<Int, ByteArray> {
        val out = HashMap<Int, ByteArray>()
        var k = 0
        while (k < want.size) {
            val first = want[k]; val count = want[minOf(k + BATCH, want.size) - 1] + 1 - first
            val a = askOrError(name, READ_MANY, byteArrayOf(what.toByte(), first.toByte(), (first shr 8).toByte(), count.toByte(), (count shr 8).toByte()))
            val next = a.u16(0)
            var i = 2
            while (i + 3 <= a.size) {
                val at = a.u16(i); val n = a[i + 2].toInt() and 0xFF
                if (i + 3 + n > a.size) throw RadioError("$name: a record was cut short.")
                out[at] = a.copyOfRange(i + 3, i + 3 + n); i += 3 + n
            }
            if (next <= first) throw RadioError("$name: that answer doesn't make sense.")
            while (k < want.size && want[k] < next) k++
            got(out.size)
        }
        val missing = want.count { it !in out }
        if (missing > 0 && !mayBeEmpty) throw RadioError("$name: $missing of ${want.size} didn't arrive. Try again, and leave the radio alone while it reads.")
        return out
    }

    suspend fun readAll(progress: (Int, Int) -> Unit = { _, _ -> }): FerriteRead {
        val v = helloFast()
        val zl = used(ZONE, "Zone list"); val cl = used(CHANNEL, "Channel list")
        port.log("${cl.size} channels and ${zl.size} zones in use.")
        val total = zl.size + cl.size
        val zones = records(ZONE, "Zones", zl) { progress(it, total) }
        val channels = records(CHANNEL, "Channels", cl) { progress(zl.size + it, total) }
        return FerriteRead(v, zones, channels)
    }

    /**
     * Makes the radio's channels match [want] (number → record, null = delete) where it differs from [base], the last read.
     * Refuses with nothing written if the radio changed since. Each record is written whole, so running it again after a
     * stop finishes the job. Returns the numbers that didn't read back as wanted.
     */
    suspend fun writeChannels(base: Map<Int, ByteArray>, want: Map<Int, ByteArray?>, zoneNames: Map<Int, String>): Set<Int> {
        helloFast()
        val all = want.keys.sorted()
        val zonesUsed = want.values.filterNotNull().map { it.u16(2) }.filter { it != FE_NO_ZONE }.toSet()
        if (zonesUsed.isNotEmpty()) {
            val now = records(ZONE, "Zones", used(ZONE, "Zone list"))
            if (zonesUsed.any { z -> now[z]?.let { FerriteZone(z, it).name } != zoneNames[z] })
                throw RadioError("The zones on the radio changed since you read it. Nothing was written. Tap Read radio, then try again.")
        }
        val now = records(CHANNEL, "Checking first", all, mayBeEmpty = true)
        val todo = ArrayList<Int>()
        for (n in all) {
            if (same(now[n], want[n])) continue // done by an earlier try
            if (!same(now[n], base[n])) throw RadioError("Channel ${n + 1} was changed on the radio since you read it. Nothing was written. Tap Read radio, then try again.")
            todo += n
        }
        todo.sortWith(compareBy({ want[it] != null }, { it })) // deleting first makes room in a full zone
        if (todo.isNotEmpty()) inWrite(todo.size) { sendChannels(todo, want) }
        val after = records(CHANNEL, "Checking", all, mayBeEmpty = true)
        return all.filter { !same(after[it], want[it]) }.toSet()
    }

    /** Sends the [want] records of channels [todo] in that order (null = delete). Inside [inWrite] only. */
    private suspend fun sendChannels(todo: List<Int>, want: Map<Int, ByteArray?>, sent: (Int) -> Unit = {}) {
        var done = 0
        for (chunk in todo.chunked(BATCH)) {
            var body = byteArrayOf(CHANNEL.toByte())
            for (n in chunk) { val b = want[n] ?: ByteArray(0); body += byteArrayOf(n.toByte(), (n shr 8).toByte(), b.size.toByte()) + b }
            try { ask("Writing", WRITE_MANY, body) } catch (e: StatusError) {
                val n = chunk.getOrElse(e.done) { chunk[0] } + 1
                throw RadioError(when (e.code) {
                    9 -> "The radio refused channel $n${if (e.reason.isNotBlank()) ": ${e.reason.trim()}" else ""}. Fix it, then tap Write again."
                    7 -> "Channel $n is open on the radio. Close it there, then tap Write again."
                    10 -> "Stopped on the radio. Tap Write again to finish."
                    else -> e.message ?: "Writing failed"
                }, e.code)
            }
            done += chunk.size; sent(done)
        }
    }

    /**
     * Takes zone [z] out: [base] is the last read, [want] is [withoutZone] of it. The radio can only drop its last zone
     * (an earlier one stays behind blank), so later zones and their channels move down one number first, as Blue950 does.
     * Refuses with nothing written if the radio changed since [base]. Whatever is already as wanted is skipped, so running
     * it again after a stop finishes the job. Returns the zones as the radio has them afterwards.
     */
    suspend fun deleteZone(base: FerriteRead, want: FerriteRead, progress: (Int, Int) -> Unit = { _, _ -> }): Map<Int, ByteArray> {
        helloFast()
        fun changed(): Nothing = throw RadioError("The radio's zones or channels changed since you read it. Nothing was written. Tap Read, then try again.")
        val zones = records(ZONE, "Zones", used(ZONE, "Zone list"))
        for (n in zones.keys + base.zones.keys) if (!sameZone(zones[n], base.zones[n]) && !sameZone(zones[n], want.zones[n])) changed()
        val onRadio = used(CHANNEL, "Channel list")
        if (onRadio.any { it !in base.channels }) changed() // a channel added at the radio could sit in a zone that is about to move
        val all = base.channels.keys.filter { !same(base.channels[it], want.channels[it]) }.sorted()
        val now = records(CHANNEL, "Checking first", all, mayBeEmpty = true)
        val todo = all.filter { n ->
            if (same(now[n], want.channels[n])) return@filter false // done by an earlier try
            // Dropping a zone puts its channels in no zone; an earlier try may have got that far.
            val loose = base.channels.getValue(n).copyOf().also { it.put16(2, FE_NO_ZONE) }
            if (!same(now[n], base.channels[n]) && !same(now[n], loose)) changed()
            true
        }.sortedWith(compareBy({ base.channels.getValue(it).u16(2) }, { it })) // zone by zone, so each has emptied before the next moves in
        val put = want.zones.keys.sorted().filter { !sameZone(zones[it], want.zones[it]) }
        val gone = base.zones.keys.filter { it !in want.zones && it in zones }.sortedDescending()
        val steps = put.size + todo.size + gone.size
        if (steps > 0) inWrite(steps) {
            for (n in put) {
                zoneStep(n, WRITE_MANY, byteArrayOf(ZONE.toByte(), n.toByte(), (n shr 8).toByte(), FE_ZONE_LEN.toByte()) + want.zones.getValue(n).copyOf(FE_ZONE_LEN))
                used(ZONE, "Zone list") // the radio takes the next one only once this is stored
            }
            sendChannels(todo, want.channels) { progress(put.size + it, steps) }
            for (n in gone) zoneStep(n, DELETE, byteArrayOf(ZONE.toByte(), n.toByte(), (n shr 8).toByte()))
        }
        val after = records(CHANNEL, "Checking", all, mayBeEmpty = true)
        val left = records(ZONE, "Checking zones", used(ZONE, "Zone list"))
        if (all.any { !same(after[it], want.channels[it]) } || (left.keys + want.zones.keys).any { !sameZone(left[it], want.zones[it]) })
            throw RadioError("The zones didn't match after deleting.")
        return left
    }

    private suspend fun zoneStep(n: Int, type: Int, payload: ByteArray) {
        try { ask("Writing zone", type, payload) } catch (e: StatusError) {
            if (type == DELETE && e.code == 8) return // not found: deleted by a try whose answer was lost
            throw RadioError(when (e.code) {
                9 -> "The radio refused zone ${n + 1}${if (e.reason.isNotBlank()) ": ${e.reason.trim()}" else ""}."
                7 -> "Zone ${n + 1} is open on the radio. Close it there first."
                10 -> "Stopped on the radio."
                else -> e.message ?: "Writing the zone failed"
            }, e.code)
        }
    }

    private suspend fun inWrite(count: Int, body: suspend () -> Unit) {
        writing = true
        try {
            askOrError("Starting", BEGIN, byteArrayOf(count.toByte(), (count shr 8).toByte()))
            body()
        } finally {
            // Leaves the radio's progress screen; it answers once everything is stored.
            withContext(NonCancellable) {
                try { ask("Finishing", END, byteArrayOf(), tries = 4, reconnect = false) } catch (e: Exception) { port.log(e.message ?: "Finishing failed") }
            }
            writing = false
        }
    }

    /**
     * The zone record at [n], or null when that number isn't on the radio.
     * READ_MANY of a zone past the radio's zone count answers with next = first and no records, which is not a usable read.
     */
    private suspend fun zoneOrNull(n: Int, name: String): ByteArray? {
        if (n !in used(ZONE, "Zone list")) return null
        return records(ZONE, name, listOf(n))[n]
    }

    /** Writes one zone record whole, then reads it back. Refuses if that zone on the radio isn't [base] (null = no zone there). */
    suspend fun writeZone(z: FerriteZone, base: ByteArray?) {
        hello()
        val now = zoneOrNull(z.number, "Checking zone first")
        if (!sameZone(now, base)) throw RadioError("Zone ${z.number + 1} was changed on the radio since you read it. Nothing was written. Tap Read radio, then try again.")
        inWrite(1) {
            try { ask("Writing zone", WRITE_MANY, byteArrayOf(ZONE.toByte(), z.number.toByte(), (z.number shr 8).toByte(), z.bytes.size.toByte()) + z.bytes) }
            catch (e: StatusError) {
                throw RadioError(when (e.code) {
                    9 -> "The radio refused zone ${z.number + 1}${if (e.reason.isNotBlank()) ": ${e.reason.trim()}" else ""}."
                    7 -> "Zone ${z.number + 1} is open on the radio. Close it there, then try again."
                    10 -> "Stopped on the radio. Try again to finish."
                    else -> e.message ?: "Writing the zone failed"
                }, e.code)
            }
        }
        // The radio takes the next zone only once this one is stored (Blue950 waits the same way).
        used(ZONE, "Zone list")
        val back = zoneOrNull(z.number, "Checking zone")
        if (!sameZone(back, z.bytes)) throw RadioError("Zone ${z.number + 1} didn't match after writing. Tap Read radio to see what's there.")
    }

    /** Battery and receive state from one Live View update; null if none came. Subscribes, then unsubscribes. */
    suspend fun liveStatus(waitMs: Long = 10_000, restartMs: Long = 3_500): FerriteStatus? {
        hello()
        events.clear()
        val text = StringBuilder()
        var updates = 0; var broken = 0; var asks = 0
        withTimeoutOrNull(waitMs) {
            // Over Bluetooth the big first update can lose a piece; later updates are only changes. So ask for the whole state again.
            while ("battery=" !in text) {
                asks++
                askOrError("Status", SUBSCRIBE, byteArrayOf(4), tries = 2)
                withTimeoutOrNull(restartMs) {
                    while (true) {
                        events.forEach { e -> if (e.isNotEmpty() && e[0].toInt() == 4) { updates++; text.append(liveText(e)) } }
                        events.clear()
                        if ("battery=" in text) break
                        val chunk = try { port.incoming.receive() } catch (e: ClosedReceiveChannelException) { break }
                        for (b in chunk) {
                            if (b != 0.toByte()) { if (part.size < 600) part += b else part.clear(); continue }
                            if (part.isEmpty()) continue
                            val f = decodeFrame(part.toByteArray()); part.clear()
                            if (f == null) broken++ else if (f.type == EVENT) events += f.payload
                        }
                    }
                }
            }
        }
        try { ask("Status off", SUBSCRIBE, byteArrayOf(0), tries = 2, reconnect = false) } catch (e: Exception) { port.log(e.message ?: "") }
        val battery = Regex("battery=(\\d{1,3})").find(text)?.groupValues?.get(1)?.toInt()
        port.log("Status: ${battery?.let { "battery $it%" } ?: "no battery"} from $updates updates ($broken lost on the way, asked $asks times).")
        if (text.isEmpty()) return null
        return FerriteStatus(battery, Regex(" rx=1").containsMatchIn(text))
    }

    // shortcut: decodes the whole update (op and length bytes too) as text and only searches it; parse ops if more fields are needed.
    private fun liveText(e: ByteArray) = buildString {
        for (i in 6 until e.size) { val c = e[i].toInt() and 0xFF; if (c in 1..31) append(DICT[c]) else if (c >= 32) append(c.toChar()) else append(' ') }
    }
}
