package com.eastmanlabs.hamcompanion.radio

// Benshi BASIC-group commands for channel programming. Layouts as documented by benlink (Apache-2.0),
// HTCommander (Apache-2.0) and PocketRepeater (MIT, Bub's Garage). HT_SEND_DATA (31) is deliberately absent.
private const val BASIC = 2
private const val GET_DEV_INFO = 4
private const val READ_SETTINGS = 10
const val REPLY_READ_SETTINGS = 0x8000 or READ_SETTINGS
private const val WRITE_SETTINGS = 11
const val REPLY_WRITE_SETTINGS = 0x8000 or WRITE_SETTINGS
private const val READ_STATUS = 5
private const val BATTERY_PERCENT = 4 // benlink PowerStatusType.BATTERY_LEVEL_AS_PERCENTAGE
private const val READ_RF_CH = 13
private const val WRITE_RF_CH = 14
private const val GET_HT_STATUS = 20
private const val READ_FREQ_RANGE = 39
const val FREQ_MODE_GET_STATUS = 36 // benlink BasicCommand; body layout undocumented, read-only probe
private const val SET_REGION = 60
private const val READ_REGION_NAME = 73

const val REPLY_DEV_INFO = 0x8000 or GET_DEV_INFO
const val REPLY_READ_STATUS = 0x8000 or READ_STATUS
const val REPLY_HT_STATUS = 0x8000 or GET_HT_STATUS
const val REPLY_FREQ_RANGE = 0x8000 or READ_FREQ_RANGE
const val REPLY_REGION_NAME = 0x8000 or READ_REGION_NAME
const val REPLY_FREQ_MODE_STATUS = 0x8000 or FREQ_MODE_GET_STATUS
const val REPLY_READ_RF_CH = 0x8000 or READ_RF_CH
const val REPLY_WRITE_RF_CH = 0x8000 or WRITE_RF_CH

data class DevInfo(val firmware: String, val groupCount: Int, val channelCount: Int)
/** [channel] = current channel index (0-based) in the current group; low 4 bits only on radios without the extended reply. */
data class HtStatus(val currentGroup: Int?, val channel: Int? = null, val transmitting: Boolean = false, val hearing: Boolean = false)
data class TxBand(val lowMhz: Int, val highMhz: Int)

private fun cmd(command: Int, body: ByteArray = ByteArray(0)) =
    byteArrayOf(0, BASIC.toByte(), (command shr 8).toByte(), command.toByte()) + body

/** Body after the 4-byte header when this is a status-0 reply to [reply]; else null. */
private fun okBody(msg: ByteArray, reply: Int): ByteArray? {
    if (msg.size < 5) return null
    val c = ((msg[2].toInt() and 0xFF) shl 8) or (msg[3].toInt() and 0xFF)
    if (c != reply || msg[4].toInt() != 0) return null
    return msg.copyOfRange(5, msg.size)
}

fun encodeGetDevInfo() = cmd(GET_DEV_INFO, byteArrayOf(3))
fun encodeReadSettings() = cmd(READ_SETTINGS)
/** The whole settings block as read. Only channel A, dual watch and scan may differ from what the radio sent (see UvProTune). */
fun encodeWriteSettings(body: ByteArray) = cmd(WRITE_SETTINGS, body)
fun decodeSettingsBody(msg: ByteArray): ByteArray? = okBody(msg, REPLY_READ_SETTINGS)

/** The radio settings that decide how, and whether, a packet is sent. */
data class RadioSettings(val squelch: Int, val kissOn: Boolean, val pttLock: Boolean = false, val dualWatch: Boolean = false)

/** Bit layout from benlink's Settings: double_channel is bits 10–11, squelch 12–15, ptt_lock 61, kiss_en 70. */
fun decodeRadioSettings(msg: ByteArray): RadioSettings? {
    val b = okBody(msg, REPLY_READ_SETTINGS)?.takeIf { it.size >= 9 } ?: return null
    val r = BitReader(b)
    r.take(10)
    val dual = r.take(2) != 0L
    val squelch = r.take(4).toInt()
    r.take(45)
    val lock = r.take(1) == 1L
    r.take(8)
    return RadioSettings(squelch, kissOn = r.take(1) == 1L, pttLock = lock, dualWatch = dual)
}
fun encodeGetHtStatus() = cmd(GET_HT_STATUS)
fun encodeFreqModeStatus() = cmd(FREQ_MODE_GET_STATUS)
fun encodeReadFreqRange() = cmd(READ_FREQ_RANGE, byteArrayOf(0))
fun encodeSetRegion(group: Int) = cmd(SET_REGION, byteArrayOf(group.toByte()))
fun encodeReadRegionName(group: Int) = cmd(READ_REGION_NAME, byteArrayOf(group.toByte()))

private const val WRITE_REGION_NAME = 59 // benlink; body assumed to mirror the READ_REGION_NAME reply: group, 10-byte name
const val REPLY_WRITE_REGION_NAME = 0x8000 or WRITE_REGION_NAME
fun encodeWriteRegionName(group: Int, name: String) = cmd(WRITE_REGION_NAME,
    byteArrayOf(group.toByte()) + name.uppercase().filter { it.code in 32..126 }.take(com.eastmanlabs.hamcompanion.station.UV_PRO_NAME_MAX).toByteArray(Charsets.US_ASCII).copyOf(10))

/** Renames a group and reads the name back. Null when the radio now shows [name]; otherwise what went wrong. */
suspend fun RadioLink.renameGroup(group: Int, name: String): String? {
    val r = call(encodeWriteRegionName(group, name), REPLY_WRITE_REGION_NAME)
    if (r.getOrNull(4)?.toInt() != 0) return "The radio refused the group name (status ${r.getOrNull(4)?.toInt()?.and(0xFF)})."
    val back = decodeRegionName(call(encodeReadRegionName(group), REPLY_REGION_NAME))
    val want = name.uppercase().filter { it.code in 32..126 }.take(com.eastmanlabs.hamcompanion.station.UV_PRO_NAME_MAX).trim()
    return if (back == want) null else "The radio now shows \"${back ?: "?"}\" for group ${group + 1}, not \"$want\"."
}
fun encodeReadRfCh(index: Int) = cmd(READ_RF_CH, byteArrayOf(index.toByte()))
fun encodeWriteRfCh(ch: RfChannel) = cmd(WRITE_RF_CH, ch.encode())

fun decodeDevInfo(msg: ByteArray): DevInfo? {
    val b = okBody(msg, REPLY_DEV_INFO)?.takeIf { it.size >= 9 } ?: return null
    val r = BitReader(b)
    r.take(8); r.take(16); r.take(8)
    val soft = r.take(16).toInt()
    r.take(6)
    val groups = r.take(6).toInt()
    r.take(4)
    return DevInfo("${soft shr 8}.${soft and 0xFF}", groups, r.take(8).toInt())
}

fun decodeHtStatus(msg: ByteArray): HtStatus? {
    val b = okBody(msg, REPLY_HT_STATUS)?.takeIf { it.size >= 2 } ?: return null
    val low = (b[1].toInt() and 0xFF) shr 4
    // benlink Status, first byte: power on, in TX, squelch open, in RX, …
    val tx = b[0].toInt() and 0x40 != 0; val rx = b[0].toInt() and 0x30 != 0
    if (b.size < 4) return HtStatus(null, low, tx, rx)
    val r = BitReader(b, 16 + 4)
    val group = r.take(6).toInt()
    return HtStatus(group, (r.take(4).toInt() shl 4) or low, tx, rx)
}

/** Transmit-capable bands only (capability 2). */
fun decodeTxBands(msg: ByteArray): List<TxBand>? {
    val b = okBody(msg, REPLY_FREQ_RANGE) ?: return null
    val out = mutableListOf<TxBand>()
    var i = 0
    while (i + 3 < b.size) {
        val lo = ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)
        val hi = ((b[i + 2].toInt() and 0xFF) shl 8) or (b[i + 3].toInt() and 0xFF)
        val loMhz = lo and 0x3FFF; val hiMhz = hi and 0x3FFF
        if (loMhz == 0 || hiMhz == 0) break
        if ((lo shr 14) and 3 == 2 && loMhz != hiMhz) out += TxBand(loMhz, hiMhz)
        i += 4
    }
    return out
}

fun decodeRegionName(msg: ByteArray): String? {
    val b = okBody(msg, REPLY_REGION_NAME)?.takeIf { it.isNotEmpty() } ?: return null
    return b.copyOfRange(1, b.size).takeWhile { it != 0.toByte() }.toByteArray().toString(Charsets.UTF_8).trim()
}

fun decodeReadRfCh(msg: ByteArray): RfChannel? = okBody(msg, REPLY_READ_RF_CH)?.let(::decodeRfChannel)

fun writeOk(msg: ByteArray): Boolean = okBody(msg, REPLY_WRITE_RF_CH) != null

/** READ_STATUS with a 16-bit status type (benlink power_status.py). */
fun encodeReadBatteryPercent() = cmd(READ_STATUS, byteArrayOf(0, BATTERY_PERCENT.toByte()))

/** Reply: status, type (16 bits), percentage (8 bits). Null unless it's a valid percentage. */
fun decodeBatteryPercent(msg: ByteArray): Int? {
    val b = okBody(msg, REPLY_READ_STATUS)?.takeIf { it.size >= 3 } ?: return null
    if (((b[0].toInt() and 0xFF) shl 8 or (b[1].toInt() and 0xFF)) != BATTERY_PERCENT) return null
    return (b[2].toInt() and 0xFF).takeIf { it <= 100 }
}

/** Phone-to-radio Bluetooth signal, in plain words. */
fun signalLabel(rssiDbm: Int): String = when {
    rssiDbm >= -70 -> "Strong"
    rssiDbm >= -85 -> "OK"
    else -> "Weak"
}
