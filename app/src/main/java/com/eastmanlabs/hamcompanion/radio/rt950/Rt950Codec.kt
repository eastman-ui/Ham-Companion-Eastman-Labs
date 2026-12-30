// RT-950 Pro memory format, ported from Blue950 rt950.js (MIT, (c) 2026 Manny Gonzalez,
// https://github.com/gonzalu/Blue950). Protocol and memory format follow the MIT-licensed work of
// Nivin Goonesekera VK3NWG (c) 2026 and Nathan G. Barguss 2E0NBS (c) 2025.
package com.eastmanlabs.hamcompanion.radio.rt950

import com.eastmanlabs.hamcompanion.radio.AIRBAND_HZ
import com.eastmanlabs.hamcompanion.radio.ChannelSound
import com.eastmanlabs.hamcompanion.radio.RadioChannel
import com.eastmanlabs.hamcompanion.radio.RadioError
import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.gmrsLowerPower
import com.eastmanlabs.hamcompanion.station.gmrsTransmit
import com.eastmanlabs.hamcompanion.station.Tone
import java.util.Locale

const val RT_BLOCK = 0x80
const val RT_CH_SIZE = 32
const val RT_WRITABLE = 0x7800 // 960 channels; nothing from here up is ever written
const val RT_SECTOR = 0x1000
const val RT_MEMORY = 0x10000
const val RT_PLAIN = 0xF000 // from here up the radio sends data unscrambled
const val RT_ZONES = 10
const val RT_PER_ZONE = 99 // shortcut: firmware 0.24+ layout only (10 x 99); older radios use 15 x 64
const val RT_NAME_MAX = 12

val RT_KEYS: List<ByteArray> = listOf("BHT ", "CO 7", "A ES", " EIY", "M PQ", "XN Y", "RVB ", " HQP", "W RC", "MS N",
    " SAT", "K DH", "ZO R", "C SL", "6RB ", " JCG", "PN V", "J PK", "EK L", "I LZ").map { it.toByteArray(Charsets.US_ASCII) }

/** The SEND frame carries 19 random key numbers; its mode byte says which one counts. */
fun rtKeyFromFrame(frame: ByteArray): ByteArray {
    val code = frame[4].toInt() and 0xFF
    val idx = (if (code and 0x20 != 0) (code - 0x20) * 2 + 1 else (code - 0x10) * 2) + 1
    if (idx !in 1 until frame.size || frame[4 + idx].toInt() !in RT_KEYS.indices)
        throw RadioError("RT-950 refused the key exchange (%02x)".format(code))
    return RT_KEYS[frame[4 + idx].toInt()]
}

/** Its own inverse, so the same function scrambles and unscrambles. */
fun rtXor(data: ByteArray, key: ByteArray): ByteArray = ByteArray(data.size) { i ->
    val v = data[i].toInt() and 0xFF
    val k = key[i % key.size].toInt() and 0xFF
    (if (k == 0x20 || v == 0 || v == 0xFF || v == k || v == (k xor 0xFF)) v else v xor k).toByte()
}

/**
 * Blocks to send, in order. The radio's flash only clears bits unless the write starts a 4 KB section, which erases
 * that section first (seen on stock v0.29, Dec 23). So a block that needs any bit set again, or that starts a section,
 * is sent as its whole section from the first block; a block that only clears bits (an empty slot filled) goes alone.
 * The last section also holds memory that's never written, so it can only take bit-clearing changes.
 */
fun rtWritePlan(before: ByteArray, after: ByteArray): List<Int> {
    val out = sortedSetOf<Int>()
    for (a in changedBlocks(before, after)) {
        val clearsOnly = (a until a + RT_BLOCK).all { (before[it].toInt() and after[it].toInt()) == after[it].toInt() }
        val s = a - a % RT_SECTOR
        if (clearsOnly && a != s) { out += a; continue }
        if (s + RT_SECTOR > RT_WRITABLE) {
            val first = s / RT_CH_SIZE + 1
            throw RadioError("Channels $first–${RT_WRITABLE / RT_CH_SIZE} share their memory with radio settings, so the app can only fill empty slots there. Change these on the radio itself. Nothing was written.")
        }
        out += (s until s + RT_SECTOR step RT_BLOCK)
    }
    return out.toList()
}

/** Addresses of the 128-byte blocks below [RT_WRITABLE] that differ. */
fun changedBlocks(before: ByteArray, after: ByteArray): List<Int> = (0 until RT_WRITABLE step RT_BLOCK).filter { a ->
    (a until a + RT_BLOCK).any { before[it] != after[it] }
}

val RT_DCS: List<String> = ("023 025 026 031 032 036 043 047 051 053 054 065 071 072 073 074 114 115 116 122 125 131 132 134 143 145 " +
    "152 155 156 162 165 172 174 205 212 223 225 226 243 244 245 246 251 252 255 261 263 265 266 271 274 306 311 315 " +
    "325 331 332 343 346 351 356 364 365 371 411 412 413 423 431 432 445 446 452 454 455 462 464 465 466 503 506 516 " +
    "523 526 532 546 565 606 612 624 627 631 632 645 654 662 664 703 712 723 731 732 734 743 754").split(" ")

private fun u(b: Byte) = b.toInt() and 0xFF

/** Packed BCD, lowest digits first, 10 Hz steps. 0 = empty (all 00/FF), -1 = not a frequency. */
internal fun rtFreq(b: ByteArray, at: Int): Long {
    if ((at until at + 4).all { u(b[it]) == 0 || u(b[it]) == 0xFF }) return 0
    var v = 0L
    for (i in at + 3 downTo at) {
        val x = u(b[i]); if (x shr 4 > 9 || x and 15 > 9) return -1
        v = v * 100 + (x shr 4) * 10 + (x and 15)
    }
    return v * 10
}

private fun bcd(hz: Long?): ByteArray {
    var v = (hz ?: return ByteArray(4) { 0xFF.toByte() }) / 10
    return ByteArray(4) { val d = (v % 100).toInt(); v /= 100; ((d / 10) shl 4 or d % 10).toByte() }
}

private fun toneText(lo: Int, hi: Int): String {
    val v = hi shl 8 or lo
    if (v == 0 || v == 0xFFFF) return ""
    if (hi != 0) return "%.1f".format(Locale.US, v / 10.0)
    if (lo > RT_DCS.size * 2) return ""
    return "D" + RT_DCS[(lo - 1) % RT_DCS.size] + if (lo > RT_DCS.size) "I" else ""
}

private fun toneBytes(t: Tone): ByteArray = when (t) {
    Tone.None -> byteArrayOf(0, 0)
    is Tone.Ctcss -> Math.round(t.hz * 10).toInt().let { byteArrayOf(it.toByte(), (it shr 8).toByte()) }
    is Tone.Dcs -> RT_DCS.indexOf("%03d".format(t.code)).let { i -> if (i < 0) byteArrayOf(0, 0) else byteArrayOf((i + 1).toByte(), 0) }
}

/** Transmit allowed only inside the US ham bands the radio is sold for. */
fun rtHamTx(hz: Long) = hz in 144_000_000..148_000_000 || hz in 222_000_000..225_000_000 || hz in 420_000_000..450_000_000

/** One 32-byte channel record; [index] counts from 0 across all zones (zone * 99 + slot). */
class Rt950Channel(val index: Int, val bytes: ByteArray) : RadioChannel {
    override val rxHz: Long get() = rtFreq(bytes, 0)
    override val txHz: Long get() = if (txDisabled) 0 else rtFreq(bytes, 4)
    override val isEmpty: Boolean get() = rxHz == 0L
    override val txDisabled: Boolean get() = u(bytes[15]) and 0x02 == 0
    override val toneText: String get() = toneText(u(bytes[10]), u(bytes[11]))
    override val rxToneText: String get() = toneText(u(bytes[8]), u(bytes[9]))
    // The record has no AM setting: the radio itself uses AM on the airband.
    override val sound: ChannelSound get() = when {
        rxHz in AIRBAND_HZ -> ChannelSound.Am
        u(bytes[15]) and 0x40 != 0 -> ChannelSound.NarrowFm
        else -> ChannelSound.Fm
    }
    override val nameText: String get() {
        val end = (20 until 32).firstOrNull { u(bytes[it]) == 0 || u(bytes[it]) == 0xFF } ?: 32
        return String(bytes, 20, end - 20, Charsets.ISO_8859_1).trim()
    }
    override val locked: Boolean get() = index >= RT_WRITABLE / RT_CH_SIZE

    /** High power (lower on GMRS 1–7), scan on, wide unless the station is narrow; keeps the old record's other settings. */
    override fun withStation(s: Station, name: String, txDisable: Boolean, slot: Int): RadioChannel {
        val b = if (!isEmpty) bytes.copyOf() else ByteArray(RT_CH_SIZE) { 0xFF.toByte() }.also { it.fill(0, 12, 16) }
        val tx = Math.round(s.inputMhz * 1e6)
        val txOn = !txDisable && (rtHamTx(tx) || s.gmrsTransmit)
        bcd(Math.round(s.outputMhz * 1e6)).copyInto(b, 0)
        bcd(if (txOn) tx else null).copyInto(b, 4)
        toneBytes(s.rxTone).copyInto(b, 8)
        toneBytes(s.txTone).copyInto(b, 10)
        b[14] = ((u(b[14]) and 0xF0) or (if (s.gmrsLowerPower) 1 else 0)).toByte() // 0 is high, 10 W; 1 is lower, 5 W at most
        val narrow = s.notes?.contains("Narrow FM") == true
        b[15] = ((u(b[15]) and 0xB8) or (if (narrow) 0x40 else 0) or 0x04 or (if (txOn) 0x02 else 0)).toByte()
        b.fill(0xFF.toByte(), 20, 32)
        name.uppercase().filter { it.code in 32..126 }.take(RT_NAME_MAX).toByteArray(Charsets.US_ASCII).copyInto(b, 20)
        return Rt950Channel(index, b)
    }

    override fun cleared(slot: Int): RadioChannel = Rt950Channel(index, ByteArray(RT_CH_SIZE) { 0xFF.toByte() })
    // Its flash section also holds radio settings, so it can only be filled, never emptied (see rtWritePlan).
    override val pinned: Boolean get() = index * RT_CH_SIZE >= RT_WRITABLE / RT_SECTOR * RT_SECTOR
    override fun holding(other: RadioChannel): RadioChannel = Rt950Channel(index, (other as Rt950Channel).bytes.copyOf())
    override fun movedTo(slot: Int): RadioChannel = Rt950Channel(index - index % RT_PER_ZONE + slot, bytes.copyOf())
    override fun withName(name: String): RadioChannel = Rt950Channel(index, bytes.copyOf().also { b ->
        b.fill(0xFF.toByte(), 20, 32)
        name.uppercase().filter { it.code in 32..126 }.take(RT_NAME_MAX).toByteArray(Charsets.US_ASCII).copyInto(b, 20)
    })

    override fun equals(other: Any?) = other is Rt950Channel && other.index == index && other.bytes.contentEquals(bytes)
    override fun hashCode() = index * 31 + bytes.contentHashCode()
    override fun toString() = "Rt950Channel($index, $nameText, rx=$rxHz)"
}
