// Baofeng UV-5R Mini memory map and 32-byte channel records.
// Facts from the published UV-5R Mini clone layout (CHIRP baofeng_uv17Pro / UV5RMini):
// 999 channels, names 12 characters, little-endian BCD frequencies, TX 0xFF = duplex off.
// This is not the classic UV-5R map, and it is not shared with the RT-950 Pro or UV-Pro.
package com.eastmanlabs.hamcompanion.radio.uv5rmini

import com.eastmanlabs.hamcompanion.radio.AIRBAND_HZ
import com.eastmanlabs.hamcompanion.radio.ChannelSound
import com.eastmanlabs.hamcompanion.radio.RadioChannel
import com.eastmanlabs.hamcompanion.radio.RadioError
import com.eastmanlabs.hamcompanion.radio.RadioGroup
import com.eastmanlabs.hamcompanion.radio.RadioModel
import com.eastmanlabs.hamcompanion.radio.RadioSnapshot
import com.eastmanlabs.hamcompanion.radio.TxBand
import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.gmrsTransmit
import com.eastmanlabs.hamcompanion.station.Tone
import java.util.Locale

const val MINI_CH_SIZE = 32
const val MINI_CHANNELS = 999
const val MINI_NAME_MAX = 12
const val MINI_PER_GROUP = 100
const val MINI_READ_BLOCK = 0x40
const val MINI_WRITE_BLOCK = 0x80
const val MINI_IMAGE = 0x8240
const val MINI_CHANNEL_BYTES = MINI_CHANNELS * MINI_CH_SIZE // 0x7CE0
/** Channel bytes end here. A write still uploads the rest of the clone, with settings unchanged. */
const val MINI_CHANNEL_END = MINI_CHANNEL_BYTES

val MINI_REGIONS = listOf(0x0000 to 0x8040, 0x9000 to 0x0040, 0xA000 to 0x01C0)

/** Fixed clone key for this family (symbol index 1). */
internal val MINI_KEY = "CO 7".toByteArray(Charsets.US_ASCII)

val MINI_DCS: List<Int> = listOf(
    23, 25, 26, 31, 32, 36, 43, 47, 51, 53, 54, 65, 71, 72, 73, 74, 114, 115, 116, 122, 125, 131, 132, 134,
    143, 145, 152, 155, 156, 162, 165, 172, 174, 205, 212, 223, 225, 226, 243, 244, 245, 246, 251, 252, 255,
    261, 263, 265, 266, 271, 274, 306, 311, 315, 325, 331, 332, 343, 346, 351, 356, 364, 365, 371, 411, 412,
    413, 423, 431, 432, 445, 446, 452, 454, 455, 462, 464, 465, 466, 503, 506, 516, 523, 526, 532, 546, 565,
    606, 612, 624, 627, 631, 632, 645, 654, 662, 664, 703, 712, 723, 731, 732, 734, 743, 754,
)

private fun u(b: Byte) = b.toInt() and 0xFF

/** Its own inverse. A space in the key, or a 0x00 / 0xFF data byte, is left alone. */
fun miniXor(data: ByteArray, key: ByteArray = MINI_KEY): ByteArray = ByteArray(data.size) { i ->
    val v = u(data[i]); val k = u(key[i % key.size])
    (if (k == 0x20 || v == 0 || v == 0xFF || v == k || v == (k xor 0xFF)) v else v xor k).toByte()
}

fun miniPackedOffset(addr: Int): Int = when (addr) {
    in 0x0000 until 0x8040 -> addr
    in 0x9000 until 0x9040 -> 0x8040 + (addr - 0x9000)
    in 0xA000 until 0xA1C0 -> 0x8080 + (addr - 0xA000)
    else -> throw RadioError("Address %04x is outside the UV-5R Mini clone".format(addr))
}

/** Packed BCD, lowest digits first, value × 10 = Hz. First byte 0xFF means empty. */
internal fun miniFreq(b: ByteArray, at: Int): Long {
    if (u(b[at]) == 0xFF) return 0
    if ((at until at + 4).all { u(b[it]) == 0 }) return 0
    var v = 0L
    for (i in at + 3 downTo at) {
        val x = u(b[i]); if (x shr 4 > 9 || x and 15 > 9) return -1
        v = v * 100 + (x shr 4) * 10 + (x and 15)
    }
    return v * 10
}

internal fun miniBcd(hz: Long): ByteArray {
    var v = hz / 10
    return ByteArray(4) { val d = (v % 100).toInt(); v /= 100; ((d / 10) shl 4 or (d % 10)).toByte() }
}

private fun toneWord(b: ByteArray, at: Int) = u(b[at]) or (u(b[at + 1]) shl 8)

internal fun miniToneText(word: Int): String {
    if (word == 0 || word == 0xFFFF) return ""
    if (word >= 0x0258) return "%.1f".format(Locale.US, word / 10.0)
    val rev = word > 0x69
    val idx = if (rev) word - 0x6A else word - 1
    val code = MINI_DCS.getOrNull(idx) ?: return ""
    return "D%03d".format(code) + if (rev) "I" else ""
}

internal fun miniToneWord(t: Tone): Int = when (t) {
    Tone.None -> 0
    is Tone.Ctcss -> Math.round(t.hz * 10).toInt()
    is Tone.Dcs -> MINI_DCS.indexOf(t.code).let { if (it < 0) 0 else it + 1 }
}

private fun putWord(b: ByteArray, at: Int, word: Int) {
    b[at] = word.toByte(); b[at + 1] = (word shr 8).toByte()
}

fun miniHamTx(hz: Long) = hz in 144_000_000..148_000_000 || hz in 420_000_000..450_000_000

fun miniInRange(mhz: Double) = mhz in 108.0..174.0 || mhz in 350.0..390.0 || mhz in 400.0..520.0

/** One 32-byte record. [index] is the radio channel number minus one (0..998). */
class MiniChannel(val index: Int, val bytes: ByteArray) : RadioChannel {
    init { require(bytes.size == MINI_CH_SIZE) }
    override val isEmpty: Boolean get() = u(bytes[0]) == 0xFF
    override val rxHz: Long get() = if (isEmpty) 0 else miniFreq(bytes, 0).coerceAtLeast(0)
    override val txDisabled: Boolean get() = isEmpty || (0 until 4).all { u(bytes[4 + it]) == 0xFF } || (0 until 4).all { u(bytes[4 + it]) == 0 }
    override val txHz: Long get() = if (txDisabled) 0 else miniFreq(bytes, 4).coerceAtLeast(0)
    override val toneText: String get() = if (isEmpty) "" else miniToneText(toneWord(bytes, 10))
    override val rxToneText: String get() = if (isEmpty) "" else miniToneText(toneWord(bytes, 8))
    // The record has no AM setting: the radio itself uses AM on the airband.
    override val sound: ChannelSound get() = when {
        rxHz in AIRBAND_HZ -> ChannelSound.Am
        u(bytes[15]) and 0x40 != 0 -> ChannelSound.NarrowFm
        else -> ChannelSound.Fm
    }
    override val nameText: String get() {
        if (isEmpty) return ""
        val end = (20 until 32).firstOrNull { u(bytes[it]) == 0 || u(bytes[it]) == 0xFF } ?: 32
        return String(bytes, 20, end - 20, Charsets.ISO_8859_1).trim()
    }

    override fun withStation(s: Station, name: String, txDisable: Boolean, slot: Int): RadioChannel {
        val b = if (!isEmpty) bytes.copyOf() else ByteArray(MINI_CH_SIZE) { 0xFF.toByte() }.also {
            it.fill(0, 0, 16)
            it[12] = 1 // first DTMF code, matching a newly programmed slot
        }
        val rx = Math.round(s.outputMhz * 1e6)
        val tx = Math.round(s.inputMhz * 1e6)
        val txOn = !txDisable && (miniHamTx(tx) || s.gmrsTransmit)
        miniBcd(rx).copyInto(b, 0)
        if (txOn) miniBcd(tx).copyInto(b, 4) else b.fill(0xFF.toByte(), 4, 8)
        putWord(b, 8, miniToneWord(s.rxTone))
        putWord(b, 10, miniToneWord(s.txTone))
        b[14] = (u(b[14]) and 0xFC).toByte() // High power, 5 W: also right for GMRS 1–7
        val narrow = s.notes?.contains("Narrow", ignoreCase = true) == true || s.notes?.contains("narrow") == true
        // On this family the wide bit is inverted: 1 = narrow, 0 = wide. Scan stays on.
        b[15] = ((u(b[15]) and 0xBB) or (if (narrow) 0x40 else 0) or 0x04).toByte()
        b.fill(0xFF.toByte(), 20, 32)
        name.uppercase().filter { it.code in 32..126 }.take(MINI_NAME_MAX).toByteArray(Charsets.US_ASCII).copyInto(b, 20)
        return MiniChannel(index, b)
    }

    override fun cleared(slot: Int): RadioChannel = MiniChannel(index, ByteArray(MINI_CH_SIZE) { 0xFF.toByte() })
    override fun holding(other: RadioChannel): RadioChannel = MiniChannel(index, (other as MiniChannel).bytes.copyOf())
    override fun movedTo(slot: Int): RadioChannel = MiniChannel(index - index % MINI_PER_GROUP + slot, bytes.copyOf())
    override fun withName(name: String): RadioChannel = MiniChannel(index, bytes.copyOf().also { b ->
        b.fill(0xFF.toByte(), 20, 32)
        name.uppercase().filter { it.code in 32..126 }.take(MINI_NAME_MAX).toByteArray(Charsets.US_ASCII).copyInto(b, 20)
    })

    override fun equals(other: Any?) = other is MiniChannel && other.index == index && other.bytes.contentEquals(bytes)
    override fun hashCode() = index * 31 + bytes.contentHashCode()
    override fun toString() = "MiniChannel($index, $nameText, rx=$rxHz)"
}

fun miniChannel(image: ByteArray, index: Int) =
    MiniChannel(index, image.copyOfRange(index * MINI_CH_SIZE, index * MINI_CH_SIZE + MINI_CH_SIZE))

fun miniSnapshot(address: String, firmware: String, image: ByteArray, readAt: Long): RadioSnapshot {
    if (image.size != MINI_IMAGE) throw RadioError("UV-5R Mini image has the wrong size")
    val groups = (0 until MINI_CHANNELS step MINI_PER_GROUP).map { start ->
        val end = minOf(start + MINI_PER_GROUP, MINI_CHANNELS)
        val last = end // channel numbers are 1-based
        RadioGroup(start / MINI_PER_GROUP, "${start + 1}–$last", (start until end).map { miniChannel(image, it) })
    }
    return RadioSnapshot(
        address = address, firmware = firmware, groups = groups, startGroup = 0,
        txBands = listOf(TxBand(144, 148), TxBand(420, 450)),
        readAt = readAt, writable = true,
        notes = listOf("$MINI_READY Wireless CPS turns off when the radio restarts."),
        model = RadioModel.Uv5rMini, image = image,
    )
}

fun miniApplied(s: RadioSnapshot, written: List<com.eastmanlabs.hamcompanion.staging.SlotChange>): RadioSnapshot {
    val img = (s.image ?: return s).copyOf()
    written.forEach { c -> (c.after as MiniChannel).let { it.bytes.copyInto(img, it.index * MINI_CH_SIZE) } }
    return miniSnapshot(s.address, s.firmware, img, s.readAt)
}

