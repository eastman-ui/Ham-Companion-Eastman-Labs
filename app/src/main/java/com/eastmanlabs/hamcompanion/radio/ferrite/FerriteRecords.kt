// Ferrite link records (channel 41 bytes, zone 26 bytes). Layout from Blue950 ferrite.js
// parseChannel/encodeFerrite (MIT License, (c) 2026 Manny Gonzalez, https://github.com/gonzalu/Blue950).
package com.eastmanlabs.hamcompanion.radio.ferrite

import com.eastmanlabs.hamcompanion.radio.ChannelSound
import com.eastmanlabs.hamcompanion.radio.RadioChannel
import com.eastmanlabs.hamcompanion.radio.rt950.rtHamTx
import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.gmrsLowerPower
import com.eastmanlabs.hamcompanion.station.gmrsTransmit
import com.eastmanlabs.hamcompanion.station.Tone
import java.util.Locale

const val FE_CHANNEL_LEN = 41
const val FE_ZONE_LEN = 26
const val FE_NO_ZONE = 0xFFFF
const val FE_MAX_CHANNELS = 4000
const val FE_ZONE_MAX = 256
const val FE_NAME_MAX = 16

private fun u(b: Byte) = b.toInt() and 0xFF
internal fun ByteArray.u16(i: Int) = u(this[i]) or (u(this[i + 1]) shl 8)
internal fun ByteArray.put16(i: Int, v: Int) { this[i] = v.toByte(); this[i + 1] = (v shr 8).toByte() }
private fun ByteArray.i32(i: Int) = u16(i) or (u16(i + 2) shl 16)
private fun ByteArray.put32(i: Int, v: Int) { put16(i, v); put16(i + 2, v ushr 16) }

/** Uppercase, only characters Ferrite accepts, at most 16, no trailing spaces. */
internal fun feName(s: String) = s.uppercase().filter { it.isLetterOrDigit() && it.code < 128 || it in " -./_#+&()'!" }.take(FE_NAME_MAX).trim()
private fun ByteArray.putName(at: Int, s: String) { fill(0, at, at + FE_NAME_MAX); s.toByteArray(Charsets.US_ASCII).copyInto(this, at) }
private fun ByteArray.nameAt(at: Int): String {
    val end = (at until at + FE_NAME_MAX).firstOrNull { this[it] == 0.toByte() } ?: (at + FE_NAME_MAX)
    return String(this, at, end - at, Charsets.ISO_8859_1).trim()
}

/** CTCSS in tenths of a hertz; DCS = 0x8000 | code read as octal. */
private fun toneWord(t: Tone): Int = when (t) {
    Tone.None -> 0
    is Tone.Ctcss -> Math.round(t.hz * 10).toInt()
    is Tone.Dcs -> 0x8000 or t.code.toString().toInt(8)
}
private fun toneText(v: Int): String = when {
    v == 0 -> ""
    v and 0x8000 != 0 -> "D%03o".format(v and 0x1FF) + if (v and 0x4000 != 0) "I" else ""
    else -> "%.1f".format(Locale.US, v / 10.0)
}

/**
 * One channel. [number] null = not on the radio yet (the programmer gives it one); [bytes] null = empty slot.
 * [zone] is the group it's shown in; written into the record by the programmer.
 */
class FerriteChannel(val number: Int?, val bytes: ByteArray?, val zone: Int) : RadioChannel {
    override val isEmpty: Boolean get() = bytes == null
    override val rxHz: Long get() = bytes?.let { it.i32(4).toLong() and 0xFFFFFFFFL } ?.times(10) ?: 0
    override val txDisabled: Boolean get() = bytes?.let { u(it[39]) and 4 != 0 } ?: true
    override val txHz: Long get() {
        val b = bytes ?: return 0
        if (txDisabled) return 0
        val off = b.i32(30).toLong() * 10
        return if (u(b[38]) and 2 != 0) off else rxHz + off
    }
    override val toneText: String get() = bytes?.let { toneText(it.u16(28)) } ?: ""
    override val rxToneText: String get() = bytes?.let { toneText(it.u16(26)) } ?: ""
    override val sound: ChannelSound get() = when (bytes?.let { u(it[24]) } ?: 0) {
        0 -> ChannelSound.Fm
        1 -> ChannelSound.NarrowFm
        2 -> ChannelSound.Am
        else -> ChannelSound.Other
    }
    override val nameText: String get() = bytes?.nameAt(8) ?: ""

    /** High power (middle on GMRS 1–7), scan on; keeps the old record's other settings (mode, step, squelch, flags). */
    override fun withStation(s: Station, name: String, txDisable: Boolean, slot: Int): RadioChannel {
        val b = bytes?.copyOf() ?: ByteArray(FE_CHANNEL_LEN).also { it[35] = 10; it[36] = 10 } // 12.5 kHz step, radio's squelch
        val rx = Math.round(s.outputMhz * 1e6)
        val tx = Math.round(s.inputMhz * 1e6)
        val txOn = !txDisable && (rtHamTx(tx) || s.gmrsTransmit)
        b.put32(4, (rx / 10).toInt())
        b.putName(8, feName(name))
        val narrow = s.notes?.contains("Narrow FM") == true
        val mod = if (s.mode.equals("AM", true)) 2 else if (narrow) 1 else 0 // 0 FM, 1 narrow FM, 2 AM
        b[24] = mod.toByte(); b[25] = mod.toByte()
        b.put16(26, toneWord(s.rxTone)); b.put16(28, toneWord(s.txTone))
        val split = Math.abs(tx - rx) >= 20_000_000
        b.put32(30, if (!txOn) 0 else ((if (split) tx else tx - rx) / 10).toInt())
        b[38] = ((u(b[38]) and 2.inv()) or (if (txOn && split) 2 else 0)).toByte()
        b[34] = if (s.gmrsLowerPower) 1 else 2 // middle, high
        b[39] = ((u(b[39]) and (4 or 1 or 0x80).inv()) or (if (txOn) 0 else 4)).toByte()
        return FerriteChannel(number, b, zone)
    }

    /** Empty, but keeps [number] so the programmer knows which record to delete. */
    override fun cleared(slot: Int): RadioChannel = FerriteChannel(number, null, zone)
    /** The moved copy gets a fresh number; the old number now holds what replaced it. */
    override fun movedTo(slot: Int): RadioChannel = FerriteChannel(null, bytes?.copyOf(), zone)
    override fun withName(name: String): RadioChannel = FerriteChannel(number, bytes?.copyOf()?.also { it.putName(8, feName(name)) }, zone)

    override fun equals(other: Any?) = other is FerriteChannel && other.number == number && other.zone == zone &&
        (other.bytes?.contentEquals(bytes) ?: (bytes == null))
    override fun hashCode() = (number ?: -1) * 31 + zone * 7 + (bytes?.contentHashCode() ?: 0)
    override fun toString() = "FerriteChannel($number, zone $zone, $nameText, rx=$rxHz)"
}

class FerriteZone(val number: Int, val bytes: ByteArray) {
    val name: String get() = bytes.nameAt(0)
    fun renamed(name: String) = FerriteZone(number, bytes.copyOf().also { it.putName(0, name.filter { c -> c.code in 32..126 }.take(FE_NAME_MAX).trim()) })
}

/** Settings bytes 16..25 copied from a zone the radio made itself ("Weather" on the author's radio). */
fun newFerriteZone(number: Int, name: String) =
    FerriteZone(number, ByteArray(FE_ZONE_LEN).also { byteArrayOf(0, 1, 0, 0, -1, 0, -1, -1, -1, -1).copyInto(it, 16) }).renamed(name)
