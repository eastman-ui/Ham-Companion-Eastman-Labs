package com.eastmanlabs.hamcompanion.radio

import com.eastmanlabs.hamcompanion.aprs.Hop
import com.eastmanlabs.hamcompanion.aprs.RawPacket
import com.eastmanlabs.hamcompanion.aprs.Via
import com.eastmanlabs.hamcompanion.aprs.encodeAx25

// benlink HT_SEND_DATA = 31, used when KISS TNC is off (with it on, frames go to the KISS service). Body: one TncDataFragment, same header byte as DATA_RXD
// (bit7 final, bit6 with-channel-id = 0 here, bits5..0 fragment id), then raw AX.25 bytes without FCS.
private const val HT_SEND_DATA = 31
const val REPLY_SEND_DATA = 0x8000 or HT_SEND_DATA

// benlink sends at most 50 data bytes, always as one fragment. Splitting longer frames into ids 0, 1, 2…
// mirrors what the radio does on receive; unverified on hardware until the long transmit test passes.
private const val FRAGMENT_MAX = 50

private val SEND_STATUS = listOf("SUCCESS", "NOT_SUPPORTED", "NOT_AUTHENTICATED", "INSUFFICIENT_RESOURCES",
    "AUTHENTICATING", "INVALID_PARAMETER", "INCORRECT_STATE", "IN_PROGRESS")

fun sendDataMessages(frame: ByteArray): List<ByteArray> {
    val chunks = frame.toList().chunked(FRAGMENT_MAX).map { it.toByteArray() }
    require(chunks.size <= 64) { "Frame too long for the radio (${frame.size} bytes)" }
    return chunks.mapIndexed { i, c ->
        val header = (if (i == chunks.lastIndex) 0x80 else 0) or i
        byteArrayOf(0, 2, 0, HT_SEND_DATA.toByte(), header.toByte()) + c
    }
}

/**
 * Keys the radio and sends one AX.25 frame on its current channel. Null when the radio accepted every fragment,
 * otherwise what went wrong. Only call this from a user action the user confirmed: it transmits.
 */
suspend fun RadioLink.transmit(frame: ByteArray): String? = transmitFrame(frame)

/** True if the radio's KISS TNC is on; false if it's off, unknown, or the radio has no such setting. */
suspend fun RadioLink.kissIsOn(): Boolean = hasKissSetting &&
    try { decodeRadioSettings(call(encodeReadSettings(), REPLY_READ_SETTINGS))?.kissOn == true }
    catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { false }

/** Asks the radio for the packets it hears, with its KISS TNC on or off. Every packet listener starts here. Returns [kissIsOn]. Never transmits. */
suspend fun RadioLink.startPacketReceive(): Boolean {
    startAprsReceive()
    return kissIsOn().also { if (it) startKissReceive() }
}

/**
 * Notices KISS TNC being turned on while already listening, and takes packets from there too. [kissOn] is what
 * [startPacketReceive] returned. Asks only while [busy] is null, and stops asking once it is on.
 */
suspend fun RadioLink.followKiss(kissOn: Boolean, busy: kotlinx.coroutines.flow.StateFlow<String?>) {
    if (!hasKissSetting || kissOn) return
    while (true) {
        kotlinx.coroutines.delay(60_000)
        if (busy.value == null && kissIsOn()) return startKissReceive()
    }
}

/** The UV-Pro path: KISS service when KISS TNC is on, else HT_SEND_DATA. */
internal suspend fun RadioLink.uvProTransmit(frame: ByteArray): String? {
    // With KISS TNC on, the radio's own modem sends the frame and handles channel access, so squelch 0 doesn't block it.
    val settings = try { decodeRadioSettings(call(encodeReadSettings(), REPLY_READ_SETTINGS)) } catch (e: RadioError) { null }
    if (settings?.kissOn == true) { writeKiss(kissFrame(frame)); return null }
    for (m in sendDataMessages(frame)) {
        val r = call(m, REPLY_SEND_DATA)
        val status = r.getOrNull(4)?.toInt()?.and(0xFF) ?: return "The radio didn't answer the send."
        if (status != 0) {
            val why = SEND_STATUS.getOrElse(status) { "status $status" }
            return if (settings?.squelch == 0) "Squelch is 0, so the radio treats the channel as busy and won't send ($why). Set squelch to 1 or more, or turn KISS TNC on."
                else "The radio refused to send ($why). Is the channel busy?"
        }
    }
    return null
}

/**
 * The radio accepts a packet over Bluetooth even when it won't send it, so watch its status for the transmit flag.
 * Returns what the radio looks like when it never keys, so the cause can be found.
 */
internal suspend fun RadioLink.uvProConfirmKeyed(waitMs: Long = 4_000): String? {
    var polls = 0; var hearing = 0; var last: HtStatus? = null
    kotlinx.coroutines.withTimeoutOrNull(waitMs) {
        while (true) {
            val s = try { decodeHtStatus(call(encodeGetHtStatus(), REPLY_HT_STATUS)) } catch (e: RadioError) { null }
            if (s != null) { last = s; polls++; if (s.hearing) hearing++; if (s.transmitting) break }
            kotlinx.coroutines.delay(50)
        }
    }
    val s = last ?: return null // status can't be read: nothing to go on
    if (s.transmitting) return null
    val set = try { decodeRadioSettings(call(encodeReadSettings(), REPLY_READ_SETTINGS)) } catch (e: RadioError) { null }
    val ch = s.channel?.let { c -> try { decodeReadRfCh(call(encodeReadRfCh(c), REPLY_READ_RF_CH)) } catch (e: RadioError) { null } }
    val why = when {
        ch?.txDisabled == true -> "Transmit is turned off for this channel."
        set?.pttLock == true -> "PTT lock is on. Turn it off on the radio."
        hearing * 2 > polls -> "It hears a signal, so it may be waiting for a clear channel. Try a higher squelch."
        // Seen on a real UV-Pro (Dec 27 2026): in VFO mode it answers "success" and drops the packet, KISS on or off.
        else -> "If the radio is in VFO (frequency) mode, switch it to a saved channel: it doesn't send packets in VFO mode."
    }
    val facts = listOfNotNull(
        ch?.let { "last channel ${it.id + 1} ${it.nameText}, sends on ${"%.3f".format(java.util.Locale.US, it.txHz / 1e6)}" } ?: "last channel ${s.channel?.plus(1)} (unreadable)",
        s.currentGroup?.let { "group ${it + 1}" }, set?.let { "squelch ${it.squelch}" }, set?.let { "KISS ${if (it.kissOn) "on" else "off"}" },
        set?.let { "PTT lock ${if (it.pttLock) "on" else "off"}" }, set?.let { "dual watch ${if (it.dualWatch) "on" else "off"}" }, "signal heard $hearing of $polls checks")
    return "The radio took the packet but didn't transmit. $why (${facts.joinToString("; ")})".also { RadioLog.note(it) }
}

private const val FEND = 0xC0.toByte()
private const val FESC = 0xDB.toByte()

/** One KISS data frame (port 0) around an AX.25 frame without FCS. */
fun kissFrame(ax25: ByteArray): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    out.write(0xC0); out.write(0)
    for (b in ax25) when (b) {
        FEND -> { out.write(0xDB); out.write(0xDC) }
        FESC -> { out.write(0xDB); out.write(0xDD) }
        else -> out.write(b.toInt() and 0xFF)
    }
    out.write(0xC0)
    return out.toByteArray()
}

/** Splits a KISS byte stream into frames; a frame may arrive in several pieces. Only data frames are returned. */
class KissDecoder {
    private val buf = java.io.ByteArrayOutputStream()
    private var esc = false
    fun feed(bytes: ByteArray): List<ByteArray> {
        val out = mutableListOf<ByteArray>()
        for (b in bytes) when {
            b == FEND -> {
                val f = buf.toByteArray(); buf.reset(); esc = false
                if (f.size > 1 && f[0].toInt() and 0x0F == 0) out += f.copyOfRange(1, f.size)
            }
            esc -> { esc = false; buf.write(when (b.toInt() and 0xFF) { 0xDC -> 0xC0; 0xDD -> 0xDB; else -> b.toInt() }) }
            b == FESC -> esc = true
            buf.size() < 2_000 -> buf.write(b.toInt())
        }
        return out
    }
}

/**
 * With KISS TNC on the radio may report one received frame both ways. Drops the second copy: to AX.25 it would look
 * like a repeat and set off resends. The same frame twice on one way is a real repeat and passes.
 */
class TwoWayFilter(private val windowMs: Long = 2_000, private val now: () -> Long) {
    private val recent = ArrayDeque<Triple<Boolean, ByteArray, Long>>()
    @Synchronized fun isNew(kiss: Boolean, frame: ByteArray): Boolean {
        val t = now()
        recent.removeAll { t - it.third > windowMs }
        val twin = recent.firstOrNull { it.first != kiss && it.second.contentEquals(frame) }
        if (twin != null) { recent.remove(twin); return false }
        recent.addLast(Triple(kiss, frame, t))
        return true
    }
}

/** APRS status packet from [call] (with its SSID) via WIDE1-1; APZHC0 = experimental software id. */
fun testStatusFrame(call: String, text: String): ByteArray =
    encodeAx25(RawPacket(call, "APZHC0", listOf(Hop("WIDE1-1", false)), ">$text", Via.RF))

/**
 * Sends [frame] on the radio's current channel: claims the radio (refuses if it's busy), connects to [address] if
 * needed, and closes the link afterwards unless [keepOpen] (APRS listening uses it). Null on success.
 */
suspend fun sendNow(
    link: RadioLink, address: String?, frame: ByteArray,
    busy: kotlinx.coroutines.flow.MutableStateFlow<String?> = Radio.busy, keepOpen: Boolean,
): String? {
    busy.value?.let { return "The radio is busy ($it). Try again in a moment." }
    if (!busy.compareAndSet(null, "transmitting")) return "The radio is busy. Try again in a moment."
    val opened = link.connectionState.value != LinkState.Connected
    return try {
        if (opened) link.connect(address ?: return "Choose your radio first: turn on Radio in Messages → APRS once.")
        link.transmit(frame) ?: link.confirmKeyed()
    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
        "Send failed: ${e.message}"
    } finally {
        busy.compareAndSet("transmitting", null)
        if (opened && !keepOpen) link.close()
    }
}
