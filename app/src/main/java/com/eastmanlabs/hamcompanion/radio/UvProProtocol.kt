package com.eastmanlabs.hamcompanion.radio

import com.eastmanlabs.hamcompanion.winlink.currentRxMhz

// Protocol from benlink (Kyle Husmann KC3SLD, Apache-2.0): message = u16 group (2 = BASIC), 1-bit is_reply + 15-bit command, body.
// Channel commands live in UvProCommands.kt; the channel record in RfChannel.kt.

class RadioError(message: String, val status: Int? = null) : Exception(message)

/** [RadioError.status] when another part of the app is using the radio; negative so it can't match a radio's own status. */
const val RADIO_BUSY = -3

/** Runs [block] holding the radio as [what]. Refuses if something else holds it, and only ever gives up its own claim. */
internal suspend fun <T> kotlinx.coroutines.flow.MutableStateFlow<String?>.holding(what: String, block: suspend () -> T): T {
    if (!compareAndSet(null, what)) throw RadioError("The radio is busy — wait for the current read or write to finish.", RADIO_BUSY)
    try { return block() } finally { compareAndSet(what, null) }
}

enum class LinkState { Off, Connecting, Connected }

interface RadioLink {
    /** Address of the radio the link is connected to, or null. */
    val connectedAddress: String?
    suspend fun connect(address: String)
    /** Reassembled AX.25 frames heard by the radio (after [startAprsReceive]). */
    val frames: kotlinx.coroutines.flow.Flow<ByteArray>
    val connectionState: kotlinx.coroutines.flow.StateFlow<LinkState>
    /** Asks the radio to report received packets. Receive only. */
    suspend fun startAprsReceive()
    /** The radio's own GPS fix, or null if it has none. */
    suspend fun position(): Pair<Double, Double>?
    /** Sends [msg] and waits for the reply whose command is [replyCommand]; throws [RadioError] on timeout. */
    suspend fun call(msg: ByteArray, replyCommand: Int, timeoutMs: Long = 3_000): ByteArray
    /** Sends [msg] when no reply comes back (SET_REGION, REGISTER_NOTIFICATION). */
    suspend fun send(msg: ByteArray)
    /** Bluetooth signal strength of the connection in dBm, or null if unavailable. */
    suspend fun readRssi(): Int?
    fun close()
    /** Writes raw bytes to the radio's KISS service (only meaningful with KISS TNC on). */
    suspend fun writeKiss(bytes: ByteArray): Unit = throw RadioError("This radio link has no KISS service")
    /** Also takes received frames from the radio's KISS service, for when KISS TNC is on. Receive only. */
    suspend fun startKissReceive() {}
    /** True for a radio whose own KISS TNC setting decides where received packets come out. */
    val hasKissSetting: Boolean get() = false
    /** Tunes this radio for a packet session. Keep the one you get until the radio is put back. */
    fun tuner(): Tuner = UvProTuner(this) { currentRxMhz() }
    /** Keys the radio and sends one AX.25 frame. Null when sent, otherwise what went wrong. Only from a confirmed user action. */
    suspend fun transmitFrame(frame: ByteArray): String? = uvProTransmit(frame)
    /** After [transmitFrame]: null once the radio is seen transmitting (or it can't be checked), otherwise why it stayed silent. */
    suspend fun confirmKeyed(): String? = uvProConfirmKeyed()
}

private const val GROUP_BASIC = 2
// --- Events (benlink: REGISTER_NOTIFICATION = 6, EVENT_NOTIFICATION = 9, DATA_RXD = 2). Receive only: never HT_SEND_DATA (31).
private const val REGISTER_NOTIFICATION = 6
private const val EVENT_NOTIFICATION = 9
const val EVENT_HT_STATUS_CHANGED = 1 // registering this also turns on DATA_RXD
const val EVENT_DATA_RXD = 2

fun encodeRegisterEvent(eventType: Int): ByteArray =
    byteArrayOf(0, GROUP_BASIC.toByte(), 0, REGISTER_NOTIFICATION.toByte(), eventType.toByte())

sealed interface Incoming {
    class Reply(val command: Int, val msg: ByteArray) : Incoming
    class Event(val type: Int, val body: ByteArray) : Incoming
    class Other(val msg: ByteArray) : Incoming
}

fun classify(msg: ByteArray): Incoming {
    if (msg.size < 4) return Incoming.Other(msg)
    val group = ((msg[0].toInt() and 0xFF) shl 8) or (msg[1].toInt() and 0xFF)
    val cmd = ((msg[2].toInt() and 0xFF) shl 8) or (msg[3].toInt() and 0xFF)
    return when {
        group != GROUP_BASIC -> Incoming.Other(msg)
        cmd and 0x8000 != 0 -> Incoming.Reply(cmd, msg)
        cmd == EVENT_NOTIFICATION && msg.size >= 5 -> Incoming.Event(msg[4].toInt() and 0xFF, msg.copyOfRange(5, msg.size))
        else -> Incoming.Other(msg)
    }
}

/** benlink TncDataFragment: bit7 final, bit6 with_channel_id, bits5..0 fragment_id, data, optional trailing channel byte. */
class TncFragment(val isFinal: Boolean, val fragmentId: Int, val data: ByteArray, val channelId: Int?)

fun decodeTncFragment(body: ByteArray): TncFragment {
    if (body.isEmpty()) return TncFragment(false, -1, ByteArray(0), null)
    val h = body[0].toInt() and 0xFF
    val withCh = h and 0x40 != 0
    val end = if (withCh) body.size - 1 else body.size
    if (end < 1) return TncFragment(false, -1, ByteArray(0), null) // header only: nothing to assemble
    return TncFragment(h and 0x80 != 0, h and 0x3F, body.copyOfRange(1, end), if (withCh) body.last().toInt() and 0xFF else null)
}

// --- Radio GPS (benlink GET_POSITION = 76, empty body). Reply: status u8, lat i24, lon i24 in degrees * 60 * 500,
// then altitude/speed/heading/time/accuracy depending on firmware (ignored). Read-only.
private const val GET_POSITION = 76

fun encodeGetPosition(): ByteArray = byteArrayOf(0, GROUP_BASIC.toByte(), 0, GET_POSITION.toByte())

/** Lat/lon from a GET_POSITION reply; null on error, no fix (0,0), or anything else. */
fun decodePositionReply(msg: ByteArray): Pair<Double, Double>? {
    if (msg.size < 11) return null
    val cmd = ((msg[2].toInt() and 0xFF) shl 8) or (msg[3].toInt() and 0xFF)
    if (cmd != (0x8000 or GET_POSITION) || msg[4].toInt() != 0) return null
    fun i24(at: Int): Int {
        val v = ((msg[at].toInt() and 0xFF) shl 16) or ((msg[at + 1].toInt() and 0xFF) shl 8) or (msg[at + 2].toInt() and 0xFF)
        return if (v and 0x800000 != 0) v - 0x1000000 else v
    }
    val lat = i24(5) / 30_000.0
    val lon = i24(8) / 30_000.0
    if ((lat == 0.0 && lon == 0.0) || lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
    return lat to lon
}
