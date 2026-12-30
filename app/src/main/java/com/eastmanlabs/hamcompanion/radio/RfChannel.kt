package com.eastmanlabs.hamcompanion.radio

import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.Tone
import com.eastmanlabs.hamcompanion.station.UV_PRO_NAME_MAX
import com.eastmanlabs.hamcompanion.station.gmrsFiveWatts
import com.eastmanlabs.hamcompanion.station.gmrsLowerPower
import com.eastmanlabs.hamcompanion.station.gmrsTransmit
import kotlin.math.roundToInt
import kotlin.math.roundToLong

// Channel record (benlink RfCh; layout as documented by PocketRepeater, MIT): 25 bytes, 27 on DMR firmware.
// id 8 | tx_mod 2 | tx_freq 30 | rx_mod 2 | rx_freq 30 | tx_sub 16 | rx_sub 16 | 12 flags | pad 4 | name 10 bytes | [dmr 2 bytes]
const val RF_CH_LEN = 25
const val RF_CH_LEN_DMR = 27
const val FLAG_TALKAROUND = 1 shl 9
const val FLAG_WIDE = 1 shl 8
const val FLAG_HIGH_POWER = 1 shl 10
const val FLAG_MIDDLE_POWER = 1 shl 5 // neither: low
const val FLAG_TX_DISABLE = 1 shl 4

/** Big-endian MSB-first bit reader. */
internal class BitReader(private val bytes: ByteArray, private var pos: Int = 0) {
    fun take(n: Int): Long {
        var v = 0L
        repeat(n) { v = (v shl 1) or ((bytes[pos / 8].toInt() shr (7 - pos % 8)) and 1).toLong(); pos++ }
        return v
    }
}

/** Big-endian MSB-first bit writer. */
internal class BitWriter {
    private val out = java.io.ByteArrayOutputStream()
    private var acc = 0
    private var n = 0
    fun put(v: Long, bits: Int) = apply {
        for (i in bits - 1 downTo 0) {
            acc = (acc shl 1) or ((v shr i) and 1).toInt(); n++
            if (n == 8) { out.write(acc); acc = 0; n = 0 }
        }
    }
    fun bytes(): ByteArray = out.toByteArray()
}

class RfChannel(
    val id: Int, val txMod: Int, override val txHz: Long, val rxMod: Int, override val rxHz: Long, val txSub: Int, val rxSub: Int,
    val flags: Int, val pad: Int, val name: ByteArray, val dmrTail: ByteArray?,
) : RadioChannel {
    override val isEmpty: Boolean get() = rxHz == 0L
    override val txDisabled: Boolean get() = flags and FLAG_TX_DISABLE != 0
    override val toneText: String get() = subText(txSub)
    override val rxToneText: String get() = subText(rxSub)
    private fun subText(sub: Int) = when {
        sub == 0 -> ""
        sub < 6700 -> "D%03d".format(sub)
        else -> "%.1f".format(java.util.Locale.US, sub / 100.0)
    }
    override val sound: ChannelSound get() = when (rxMod) { // 0 FM, 1 AM, 2 DMR
        0 -> if (flags and FLAG_WIDE != 0) ChannelSound.Fm else ChannelSound.NarrowFm
        1 -> ChannelSound.Am
        else -> ChannelSound.Other
    }
    override fun withStation(s: Station, name: String, txDisable: Boolean, slot: Int): RadioChannel = copy(id = slot).withStation(s, name, txDisable)
    override fun cleared(slot: Int): RadioChannel =
        copy(id = slot, txHz = 0, rxHz = 0, txSub = 0, rxSub = 0, txMod = 0, rxMod = 0, flags = 0, name = ByteArray(name.size))
    override fun holding(other: RadioChannel): RadioChannel = (other as RfChannel).copy(id = id)
    override fun movedTo(slot: Int): RadioChannel = copy(id = slot)
    override fun withName(name: String): RadioChannel =
        copy(name = name.uppercase().filter { it.code in 32..126 }.take(UV_PRO_NAME_MAX).toByteArray(Charsets.US_ASCII).copyOf(10))
    override val nameText: String get() = name.takeWhile { it != 0.toByte() }.toByteArray().toString(Charsets.UTF_8).trim()

    fun encode(): ByteArray {
        val w = BitWriter().put(id.toLong(), 8).put(txMod.toLong(), 2).put(txHz, 30).put(rxMod.toLong(), 2).put(rxHz, 30)
            .put(txSub.toLong(), 16).put(rxSub.toLong(), 16).put(flags.toLong(), 12).put(pad.toLong(), 4)
        name.forEach { w.put((it.toInt() and 0xFF).toLong(), 8) }
        dmrTail?.forEach { w.put((it.toInt() and 0xFF).toLong(), 8) }
        return w.bytes()
    }

    fun copy(id: Int = this.id, txHz: Long = this.txHz, rxHz: Long = this.rxHz, txSub: Int = this.txSub, rxSub: Int = this.rxSub,
             txMod: Int = this.txMod, rxMod: Int = this.rxMod, flags: Int = this.flags, name: ByteArray = this.name) =
        RfChannel(id, txMod, txHz, rxMod, rxHz, txSub, rxSub, flags, pad, name, dmrTail)

    override fun equals(other: Any?) = other is RfChannel && encode().contentEquals(other.encode())
    override fun hashCode() = encode().contentHashCode()
    override fun toString() = "RfChannel(${id}, $nameText, rx=$rxHz, tx=$txHz)"
}

/** Null unless [bytes] is a 25- or 27-byte channel record. */
fun decodeRfChannel(bytes: ByteArray): RfChannel? {
    if (bytes.size != RF_CH_LEN && bytes.size != RF_CH_LEN_DMR) return null
    val r = BitReader(bytes)
    return RfChannel(
        id = r.take(8).toInt(), txMod = r.take(2).toInt(), txHz = r.take(30), rxMod = r.take(2).toInt(), rxHz = r.take(30),
        txSub = r.take(16).toInt(), rxSub = r.take(16).toInt(), flags = r.take(12).toInt(), pad = r.take(4).toInt(),
        name = bytes.copyOfRange(15, 25), dmrTail = if (bytes.size == RF_CH_LEN_DMR) bytes.copyOfRange(25, 27) else null,
    )
}

private fun Tone.subAudio(): Int = when (this) {
    Tone.None -> 0
    is Tone.Dcs -> code
    is Tone.Ctcss -> (hz * 100).roundToInt()
}

/** This slot reprogrammed for [s]: FM, frequencies, tones, wide unless the station is narrow, name; talkaround off, power for GMRS; every other flag keeps the radio's own value. */
fun RfChannel.withStation(s: Station, name: String, txDisable: Boolean): RfChannel {
    val n = name.uppercase().filter { it.code in 32..126 }.take(UV_PRO_NAME_MAX).toByteArray(Charsets.US_ASCII).copyOf(10)
    // Talkaround would transmit on the repeater's output: never carry it into a repeater channel.
    val width = if (s.notes?.contains("narrow", ignoreCase = true) == true) flags and FLAG_WIDE.inv() else flags or FLAG_WIDE
    val f = width.and(FLAG_TALKAROUND.inv()).let { if (txDisable) it or FLAG_TX_DISABLE else it and FLAG_TX_DISABLE.inv() }.let {
        // Middle on GMRS 1–7, and back to high when something else takes such a channel's place.
        val none = it and (FLAG_HIGH_POWER or FLAG_MIDDLE_POWER).inv()
        if (s.gmrsLowerPower) none or FLAG_MIDDLE_POWER else if (s.gmrsTransmit || flags and FLAG_MIDDLE_POWER != 0 && gmrsFiveWatts(txHz / 1e6)) none or FLAG_HIGH_POWER else it
    }
    return copy(txMod = 0, rxMod = 0, rxHz = (s.outputMhz * 1e6).roundToLong(), txHz = (s.inputMhz * 1e6).roundToLong(),
        txSub = s.txTone.subAudio(), rxSub = s.rxTone.subAudio(), flags = f, name = n)
}
