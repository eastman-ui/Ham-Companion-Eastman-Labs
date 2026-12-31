// Baofeng's and RadioFoundry's memory layouts are from RadioFoundry's specifications (https://github.com/RadioFoundry/RadioFoundry),
// MIT. WaveX's record follows its published description (https://github.com/uv32-wavex/wavex-dm32); none of its code is here. See THIRD-PARTY-NOTICES.md.
package com.eastmanlabs.hamcompanion.radio.dm32

import com.eastmanlabs.hamcompanion.radio.AIRBAND_HZ
import com.eastmanlabs.hamcompanion.radio.ChannelSound
import com.eastmanlabs.hamcompanion.radio.RadioChannel
import com.eastmanlabs.hamcompanion.radio.RadioError
import com.eastmanlabs.hamcompanion.radio.RadioGroup
import com.eastmanlabs.hamcompanion.radio.RadioModel
import com.eastmanlabs.hamcompanion.radio.RadioSnapshot
import com.eastmanlabs.hamcompanion.radio.ferrite.FE_NO_ZONE
import com.eastmanlabs.hamcompanion.station.Station
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException

/** Channels in one zone on Baofeng's firmware. The others hold more. */
const val DM32_ZONE_MAX = 64
const val DM32_READ_ONLY = "The app can read this radio but can't write to it yet."

// Baofeng's firmware: numbered blocks of 4 KB.
internal const val CHANNELS = 0x12
internal const val TX_CONTACTS = 0x42
internal const val CONTACTS = 0x44
internal const val ZONES = 0x5C

// RadioFoundry: addresses as sent over the cable.
/** On the DM-32UV its list starts here. The other OPEN_ places count from it. Below is Baofeng's, which RadioFoundry leaves alone. */
internal const val OPEN_START = 0x700000
internal const val OPEN_BANK = 0x1C10
internal const val OPEN_BANK_1 = 0x3780
internal const val OPEN_BANKS = 0x9B1B0
internal const val OPEN_ZONES = 0x8010
internal const val OPEN_ZONES_SIZE = 0x20 + 68 * 0xB0
internal const val OPEN_CONTACTS = 0xA7620

// WaveX: the sizes of what it answers with.
internal const val WAVEX_ZONE = 22
internal const val WAVEX_RECORD = 40

private val PLAUSIBLE = 18_000_000L..1_300_000_000L

internal fun u(b: Byte) = b.toInt() and 0xFF
private fun u16(b: ByteArray, at: Int) = u(b[at]) or (u(b[at + 1]) shl 8)
internal fun int32(b: ByteArray, at: Int) = u16(b, at) or (u16(b, at + 2) shl 16)

/** How many channels Baofeng's firmware says it has, at most what its blocks hold. */
internal fun factoryCount(first: ByteArray) = u16(first, 0).coerceAtMost(84 + 47 * 85)

private fun text(b: ByteArray, at: Int, n: Int): String {
    val end = (at until at + n).firstOrNull { u(b[it]) == 0 || u(b[it]) == 0xFF } ?: (at + n)
    return String(b, at, end - at, Charsets.ISO_8859_1).trim()
}

/** Eight decimal digits, in tens of hertz. 0 for none, or for bytes that aren't a frequency. */
private fun hz(b: ByteArray, at: Int): Long {
    var v = 0L
    for (i in 3 downTo 0) { val x = u(b[at + i]); if (x shr 4 > 9 || x and 15 > 9) return 0; v = v * 100 + (x shr 4) * 10 + (x and 15) }
    return v * 10
}

private fun tone(w: Int): String = when {
    w == 0 || w == 0xFFFF -> ""
    w and 0x8000 != 0 -> "D%03X".format(w and 0xFFF) + if (w and 0x4000 != 0) "I" else ""
    else -> "%X".format(w and 0x3FFF).padStart(2, '0').let { it.dropLast(1) + "." + it.last() }
}

/** What the radio runs, in the order files number them. Only add at the end. */
internal enum class Dm32Firmware { Baofeng, RadioFoundry, WaveX }

/** One channel as read. Read only for now, so it is [locked]. [bytes] is the radio's own record. */
class Dm32Channel internal constructor(
    val number: Int, val bytes: ByteArray, override val nameText: String, override val rxHz: Long, tx: Long,
    override val toneText: String, override val rxToneText: String, override val sound: ChannelSound, override val digitalText: String,
) : RadioChannel {
    override val locked get() = true
    override val isEmpty get() = rxHz == 0L && nameText.isEmpty()
    override val txHz = tx
    override val txDisabled get() = txHz == 0L

    override fun withStation(s: Station, name: String, txDisable: Boolean, slot: Int) = readOnly()
    override fun cleared(slot: Int) = readOnly()
    override fun movedTo(slot: Int) = readOnly()
    override fun withName(name: String) = readOnly()
    private fun readOnly(): RadioChannel = throw UnsupportedOperationException(DM32_READ_ONLY)

    override fun equals(other: Any?) = other is Dm32Channel && other.number == number && other.digitalText == digitalText && other.bytes.contentEquals(bytes)
    override fun hashCode() = number * 31 + bytes.contentHashCode()
    override fun toString() = "Dm32Channel($number, $nameText, rx=$rxHz)"
}

private fun sound(rx: Long, digital: Boolean, wide: Boolean) = when {
    digital -> ChannelSound.Other
    rx in AIRBAND_HZ -> ChannelSound.Am
    wide -> ChannelSound.Fm
    else -> ChannelSound.NarrowFm
}

private fun dmr(color: Int, slot2: Boolean, contact: String?) = listOfNotNull("DMR", "CC $color", "TS ${if (slot2) 2 else 1}", contact).joinToString(" · ")

/** Baofeng's 48-byte record. Its receive-only setting isn't known for sure, so only a missing transmit frequency counts. */
private fun factoryChannel(n: Int, b: ByteArray, contact: String?): Dm32Channel {
    val digital = factoryDigital(b); val rx = hz(b, 0x10)
    return Dm32Channel(n, b, text(b, 0, 16), rx, hz(b, 0x14), if (digital) "" else tone(u16(b, 0x23)), if (digital) "" else tone(u16(b, 0x21)),
        sound(rx, digital, u(b[0x19]) and 0x80 != 0), if (digital) dmr(u(b[0x1D]) and 15, u(b[0x1D]) and 0x10 != 0, contact) else "")
}
private fun factoryDigital(b: ByteArray) = u(b[0x18]) and 0x10 != 0

/** RadioFoundry's 56-byte record. */
private fun foundryChannel(n: Int, b: ByteArray, contact: String?): Dm32Channel {
    val digital = foundryDigital(b); val rx = hz(b, 0x10); val flags = u(b[0x33])
    return Dm32Channel(n, b, text(b, 0, 16), rx, if (flags and 4 != 0) 0 else hz(b, 0x14), if (digital) "" else tone(u16(b, 0x22)), if (digital) "" else tone(u16(b, 0x20)),
        sound(rx, digital, flags and 2 != 0), if (digital) dmr(u(b[0x2C]) and 15, u(b[0x31]) and 0x40 != 0, contact) else "")
}
private fun foundryDigital(b: ByteArray) = u(b[0x18]) and 3 == 1

private val WAVEX_MODES = listOf("", "DMR", "NXDN", "P25", "NXDN 9600", "dPMR", "YSF", "M17", "D-STAR")

/** WaveX's 40-byte record, as it answers with. Characters 15 and 16 of a name are apart from the rest. */
private fun wavexChannel(n: Int, b: ByteArray): Dm32Channel {
    val mode = u(b[27]); val rx = int32(b, 14).toLong() and 0xFFFFFFFFL; val flags = u(b[26])
    val name = text(b, 0, 14).let { if (u(b[13]) == 0) it else it + text(b, 35, 2) }
    fun t(at: Int): String { val w = u16(b, at); return when {
        mode != 0 || w == 0 -> ""
        w and 0x8000 != 0 -> "D%03o".format(w and 0x1FF) + if (w and 0x4000 != 0) "I" else ""
        else -> "${w / 10}.${w % 10}"
    } }
    val id = int32(b, 30)
    return Dm32Channel(n, b, name, rx, int32(b, 18).toLong() and 0xFFFFFFFFL, t(24), t(22),
        when { mode != 0 || flags and 8 != 0 -> ChannelSound.Other; flags and 4 != 0 -> ChannelSound.Am; else -> sound(rx, false, flags and 1 != 0) },
        when (mode) {
            0 -> if (flags and 8 != 0) "SSB" else ""
            1 -> dmr(u(b[28]) and 15, u(b[28]) and 0x10 != 0, id.takeIf { it != 0 }?.let { "${if (flags and 2 != 0) "TG" else "ID"} $it" })
            else -> WAVEX_MODES.getOrNull(mode) ?: "Digital"
        })
}

/** The parts of the radio's memory that hold channels, zones and talkgroups, by address. WaveX answers with lists instead, so there part 0 is its zones and part n the channels of zone n - 1. */
internal class Dm32Image(private val firmware: Dm32Firmware, private val parts: Map<Int, ByteArray>) {
    private val foundry = firmware == Dm32Firmware.RadioFoundry

    fun pack(): ByteArray = ByteArrayOutputStream().also { o ->
        DataOutputStream(o).run { writeByte(firmware.ordinal); parts.toSortedMap().forEach { (a, b) -> writeInt(a); writeInt(b.size); write(b) } }
    }.toByteArray()

    private fun block(n: Int) = parts[n * 0x1000]

    /** [size] bytes of record [i] (from 0) in a list whose first block has a 16-byte heading and room for [first] records, and the others for [rest]. */
    private fun record(list: Int, i: Int, size: Int, first: Int, rest: Int): ByteArray? {
        val n = blockOf(i, first, rest)
        val at = if (n == 0) 0x10 + i * size else (i - first) % rest * size
        return block(list + n)?.copyOfRange(at, at + size)
    }

    private fun records(): List<Pair<Int, ByteArray>> = if (!foundry) {
        val head = block(CHANNELS) ?: return emptyList()
        (0 until factoryCount(head)).mapNotNull { i -> record(CHANNELS, i, 48, 84, 85)?.let { i + 1 to it } }
    } else (0..7).flatMap { bank ->
        val b = parts[if (bank == 0) OPEN_BANK_1 else OPEN_BANKS + (bank - 1) * OPEN_BANK] ?: return@flatMap emptyList()
        (0 until 128).filter { u(b[it / 8]) shr (it % 8) and 1 == 1 }.map { bank * 128 + it + 1 to b.copyOfRange(16 + it * 56, 72 + it * 56) }
    }

    /** How many records look like channels, and how many don't. Erased ones are neither. */
    private fun evidence(): Pair<Int, Int> = records().filterNot { (_, r) -> r.all { it == 0xFF.toByte() } }
        .partition { (_, r) -> hz(r, 0x10) in PLAUSIBLE && text(r, 0, 16).let { t -> t.isNotEmpty() && t.none(Char::isISOControl) } }.let { (good, bad) -> good.size to bad.size }

    /** Whether RadioFoundry has channels here, by its own rule: at least four good records for each bad one. */
    fun hasChannels(): Boolean = evidence().let { (good, bad) -> good > 0 && bad * 4 <= good }

    /** The number of the talkgroup or person channel [n] calls, 0 for none. */
    private fun contactOf(n: Int, r: ByteArray): Int = if (foundry) u16(r, 0x2E) else {
        val b = block(TX_CONTACTS + (n - 1) / 2047); val at = (n - 1) % 2047 * 2
        if (b == null) 0 else (u(b[at]) shr 4 shl 8) or u(b[at + 1])
    }

    private fun isDigital(r: ByteArray) = if (foundry) foundryDigital(r) else factoryDigital(r)

    fun contactsUsed(): Set<Int> = records().filter { isDigital(it.second) }.map { (n, r) -> contactOf(n, r) }.filter { it in 1..(if (foundry) 1_024 else 4_080) }.toSet()

    private fun contactName(n: Int): String? = when {
        n < 1 -> null
        foundry -> parts[OPEN_CONTACTS]?.takeIf { n * 24 <= it.size }?.let { text(it, (n - 1) * 24, 16) }
        else -> block(CONTACTS + (n - 1) / 170)?.let { text(it, (n - 1) % 170 * 24 + 2, 16) }
    }?.ifEmpty { null }

    private fun zones(): List<Triple<Int, String, List<Int>>> = if (!foundry) {
        val head = block(ZONES)
        (0 until (head?.let { u(it[0]) } ?: 0)).mapNotNull { i ->
            val r = record(ZONES, i, 145, 28, 28) ?: return@mapNotNull null
            Triple(i, text(r, 0, 16), List(u(r[16]).coerceAtMost(64)) { u16(r, 17 + it * 2) })
        }
    } else parts[OPEN_ZONES]?.let { b ->
        // Older codeplugs have 16 channels to a zone. There this byte belongs to a name, here to a channel number.
        val holds = if (u(b[0x5F]) <= 4) 80 else 16
        (0 until 68).filter { u(b[it / 8]) shr (it % 8) and 1 == 1 }.map { i ->
            val at = 0x20 + i * (16 + holds * 2)
            Triple(i, text(b, at, 16), List(holds) { u16(b, at + 16 + it * 2) }.takeWhile { it != 0 })
        }
    }.orEmpty()

    private fun wavexGroups(): List<RadioGroup> = (parts[0] ?: ByteArray(0)).toList().chunked(WAVEX_ZONE).mapIndexed { z, e ->
        val b = parts[z + 1] ?: return@mapIndexed null
        RadioGroup(z, text(e.toByteArray(), 4, 18), (0 until b.size / WAVEX_RECORD).map { wavexChannel(it + 1, b.copyOfRange(it * WAVEX_RECORD, (it + 1) * WAVEX_RECORD)) })
    }.filterNotNull()

    /** Zones in the radio's order, then the channels no zone has. */
    fun groups(): List<RadioGroup> {
        val groups = if (firmware == Dm32Firmware.WaveX) wavexGroups() else {
            val byNumber = records().map { (n, r) ->
                val contact = if (isDigital(r)) contactName(contactOf(n, r)) else null
                if (foundry) foundryChannel(n, r, contact) else factoryChannel(n, r, contact)
            }.filterNot { it.rxHz == 0L }.associateBy { it.number }
            val zones = zones().map { (i, name, list) -> RadioGroup(i, name, list.mapNotNull(byNumber::get)) }
            val used = zones.flatMap { z -> z.channels.map { (it as Dm32Channel).number } }.toSet()
            val rest = byNumber.values.filter { it.number !in used }
            if (rest.isEmpty()) zones else zones + RadioGroup(FE_NO_ZONE, "No zone", rest)
        }
        // Asking for the wrong place would give bytes that look like nothing at all.
        val nonsense = if (firmware == Dm32Firmware.WaveX) groups.flatMap { it.channels }.let { all -> all.isNotEmpty() && all.none { it.rxHz in PLAUSIBLE } } else evidence().let { (good, bad) -> good == 0 && bad > 0 }
        if (nonsense) throw RadioError("What the radio sent doesn't look like channels, so the app isn't showing it. The radio log has the details.")
        return groups.ifEmpty { listOf(RadioGroup(FE_NO_ZONE, "No zone", emptyList())) }
    }

    companion object {
        fun unpack(b: ByteArray): Dm32Image = try {
            val i = DataInputStream(b.inputStream())
            val firmware = Dm32Firmware.entries.getOrNull(i.readUnsignedByte()) ?: throw IOException("This DM-32UV file is from a newer version of the app")
            val parts = sortedMapOf<Int, ByteArray>()
            while (i.available() > 0) {
                val a = i.readInt(); val n = i.readInt()
                if (n !in 0..i.available()) throw IOException("DM-32UV file is cut short")
                parts[a] = ByteArray(n).also(i::readFully)
            }
            Dm32Image(firmware, parts)
        } catch (e: java.io.EOFException) { throw IOException("DM-32UV file is cut short", e) }
    }
}

internal fun dm32Snapshot(address: String, firmware: String, image: Dm32Image, readAt: Long) = RadioSnapshot(
    address = address, firmware = firmware, groups = image.groups(), startGroup = 0, txBands = emptyList(),
    readAt = readAt, writable = false, notes = listOf(if (firmware.startsWith("RadioFoundry")) DM32_READ_ONLY else "Experimental: not tried on a real radio with this firmware. $DM32_READ_ONLY"), model = RadioModel.Dm32, image = image.pack(),
)
