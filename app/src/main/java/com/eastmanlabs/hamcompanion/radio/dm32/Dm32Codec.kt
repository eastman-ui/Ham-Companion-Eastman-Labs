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
import com.eastmanlabs.hamcompanion.staging.SlotChange
import com.eastmanlabs.hamcompanion.station.DmrTarget
import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.Tone
import com.eastmanlabs.hamcompanion.station.dmrTarget
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException

/** Channels in one zone on Baofeng's firmware. The others hold more. */
const val DM32_ZONE_MAX = 64
const val DM32_READ_ONLY = "The app can write to a DM-32UV only on RadioFoundry, once RadioFoundry has channels of its own."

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
internal const val OPEN_CONTACTS_MAX = 1_024
/** One talkgroup or person: name 0-15, number 16-19, kind 20, timeslot 23. */
internal const val OPEN_CONTACT = 24
internal const val OPEN_RECORD = 56
/** Where bank [n]'s list of used channels starts; its 128 records follow 16 bytes later. */
internal fun openBank(n: Int) = if (n == 0) OPEN_BANK_1 else OPEN_BANKS + (n - 1) * OPEN_BANK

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

private fun ByteArray.putHz(at: Int, hz: Long) {
    var v = Math.round(hz / 10.0)
    for (i in 0..3) { val two = (v % 100).toInt(); this[at + i] = ((two / 10 shl 4) or two % 10).toByte(); v /= 100 }
}

private fun ByteArray.put16(at: Int, v: Int) { this[at] = v.toByte(); this[at + 1] = (v shr 8).toByte() }

private fun toneWord(t: Tone): Int = when (t) {
    is Tone.Ctcss -> Math.round(t.hz * 10).toString().toInt(16)
    is Tone.Dcs -> 0x8000 or t.code.toString().toInt(16)
    Tone.None -> 0xFFFF
}

private fun ByteArray.putName(name: String) {
    val b = name.filter { it.code in 32..126 }.trim().take(16).trim().toByteArray(Charsets.US_ASCII)
    fill(-1, 0, 16); b.copyInto(this)
}

/** An FM channel of RadioFoundry's with nothing special set: the radio's own power, time-out and squelch. 0x28 is what its own tools put there. */
private fun newRecord() = ByteArray(OPEN_RECORD).also { it.fill(-1, 0x20, 0x24); it[0x28] = 0x16 }

/** The number in a talkgroup's or person's record. */
private fun callNumber(t: ByteArray) = (16..19).fold(0) { v, i -> v * 100 + (u(t[i]) shr 4) * 10 + (u(t[i]) and 15) }

/** A talkgroup's record, for either timeslot. */
private fun talkgroup(number: Int, name: String) = ByteArray(OPEN_CONTACT).also { b ->
    b.putName(name.filter { it.code in 33..126 }.ifEmpty { null }?.let { name } ?: "TG $number")
    "%08d".format(number).chunked(2).forEachIndexed { i, two -> b[16 + i] = two.toInt(16).toByte() }
    b[23] = 1
}

/** Whether channels on timeslot 2 or 1 ([slot2]) reach the same talkgroup or person with [a] as with [b]. Names don't matter. */
private fun sameCall(a: ByteArray?, b: ByteArray?, slot2: Boolean): Boolean {
    if (a == null || b == null) return a == null && b == null
    fun ByteArray.slot2() = if (u(this[23]) == 0xFF || u(this[23]) and 1 != 0) slot2 else u(this[23]) and 2 != 0
    return a[20] == b[20] && (u(a[20]) == 2 || a.copyOfRange(16, 20).contentEquals(b.copyOfRange(16, 20))) && a.slot2() == b.slot2()
}

/**
 * One channel. [bytes] is the radio's own record. [number] is its place in the radio's list, 0 for a new one. Only
 * RadioFoundry's own can be changed ([foundry]); the rest are [locked]. [talk] is the talkgroup or person it calls, whose place in the
 * radio's list [bytes] has, or 0 there if it isn't in the list yet.
 */
class Dm32Channel internal constructor(
    val number: Int, val bytes: ByteArray, override val nameText: String, override val rxHz: Long, tx: Long,
    override val toneText: String, override val rxToneText: String, override val sound: ChannelSound, override val digitalText: String,
    private val foundry: Boolean = false, internal val talk: ByteArray? = null,
) : RadioChannel {
    override val locked get() = !foundry
    override val isEmpty get() = rxHz == 0L && nameText.isEmpty()
    override val txHz = tx
    override val txDisabled get() = txHz == 0L

    internal val slot2 get() = bytes.size == OPEN_RECORD && foundrySlot2(bytes)
    /** What a DMR channel is set to, to edit it. Talkgroup 0 when it calls a person, everyone or nobody. */
    val dmr: DmrTarget? get() = if (!foundry || digitalText.isEmpty()) null else DmrTarget(u(bytes[0x2C]) and 15, if (slot2) 2 else 1,
        talk?.takeIf { u(it[20]) == 0 }?.let(::callNumber) ?: 0, talk?.let { text(it, 0, 16) }.orEmpty(), false)

    private fun changed(talk: ByteArray?, how: ByteArray.() -> Unit): Dm32Channel =
        if (!foundry) throw UnsupportedOperationException(DM32_READ_ONLY) else foundryChannel(number, bytes.copyOf().apply(how), talk)
    /** The same channel as number [n], with what it calls at [contact] in the radio's list. */
    internal fun placed(contact: Int) = bytes.copyOf().apply { if (foundryDigital(this)) put16(0x2E, contact) }

    /** FM, or DMR for a station with a [dmrTarget], whose talkgroup 0 keeps what the channel calls now. Keeps the other settings of a channel of the same kind. */
    override fun withStation(s: Station, name: String, txDisable: Boolean, slot: Int): RadioChannel =
        dmrTarget(s).let { to ->
            if (!foundry) throw UnsupportedOperationException(DM32_READ_ONLY)
            val base = if (isEmpty || digitalText.isNotEmpty() != (to != null)) foundryChannel(number, newRecord(), null) else this
            val calls = when { to == null -> null; to.tg == 0 -> base.talk; else -> talkgroup(to.tg, to.name) }
            val same = to != null && sameCall(base.talk, calls, to.slot == 2)
            base.changed(if (same) base.talk else calls) {
                putName(name)
                putHz(0x10, Math.round(s.outputMhz * 1e6)); putHz(0x14, Math.round(s.inputMhz * 1e6))
                this[0x18] = if (to != null) 1 else 0
                put16(0x20, if (to != null) 0xFFFF else toneWord(s.rxTone)); put16(0x22, if (to != null) 0xFFFF else toneWord(s.txTone))
                if (to != null) {
                    this[0x2C] = to.colorCode.toByte()
                    this[0x31] = (u(this[0x31]) and 0x40.inv() or (if (to.slot == 2) 0x40 else 0)).toByte()
                }
                if (!same) put16(0x2E, 0)
                val wide = to == null && s.notes?.contains("Narrow FM") != true
                this[0x33] = ((u(this[0x33]) and 6.inv()) or (if (wide) 2 else 0) or (if (txDisable) 4 else 0)).toByte()
            }
        }
    override fun cleared(slot: Int): RadioChannel = if (foundry) emptyOpenChannel(number) else throw UnsupportedOperationException(DM32_READ_ONLY)
    /** Keeps its number: RadioFoundry files a channel's other settings under it. */
    override fun movedTo(slot: Int): RadioChannel = this
    override fun withName(name: String): RadioChannel = changed(talk) { putName(name) }

    /** Two DMR channels that call the same talkgroup are the same wherever it is in the list. */
    override fun equals(other: Any?) = other is Dm32Channel && other.number == number && other.nameText == nameText && other.foundry == foundry && when {
        !foundry || digitalText.isEmpty() || other.digitalText.isEmpty() || talk == null || other.talk == null -> other.digitalText == digitalText && other.bytes.contentEquals(bytes)
        else -> sameCall(talk, other.talk, slot2) && other.placed(0).contentEquals(placed(0))
    }
    override fun hashCode() = number * 31 + nameText.hashCode()
    override fun toString() = "Dm32Channel($number, $nameText, rx=$rxHz)"
}

private fun sound(rx: Long, digital: Boolean, wide: Boolean) = when {
    digital -> ChannelSound.Other
    rx in AIRBAND_HZ -> ChannelSound.Am
    wide -> ChannelSound.Fm
    else -> ChannelSound.NarrowFm
}

private fun dmr(color: Int, slot2: Boolean, contact: String?) = listOfNotNull("DMR", "CC $color", "TS ${if (slot2) 2 else 1}", contact).joinToString(" · ")

/** Room for a channel in one of RadioFoundry's zones. [number]: the channel that was there. */
internal fun emptyOpenChannel(number: Int = 0) = Dm32Channel(number, ByteArray(0), "", 0, 0, "", "", ChannelSound.Fm, "", foundry = true)

/** Baofeng's 48-byte record. Its receive-only setting isn't known for sure, so only a missing transmit frequency counts. */
private fun factoryChannel(n: Int, b: ByteArray, contact: String?): Dm32Channel {
    val digital = factoryDigital(b); val rx = hz(b, 0x10)
    return Dm32Channel(n, b, text(b, 0, 16), rx, hz(b, 0x14), if (digital) "" else tone(u16(b, 0x23)), if (digital) "" else tone(u16(b, 0x21)),
        sound(rx, digital, u(b[0x19]) and 0x80 != 0), if (digital) dmr(u(b[0x1D]) and 15, u(b[0x1D]) and 0x10 != 0, contact) else "")
}
private fun factoryDigital(b: ByteArray) = u(b[0x18]) and 0x10 != 0

/** RadioFoundry's 56-byte record. */
private fun foundryChannel(n: Int, b: ByteArray, talk: ByteArray?): Dm32Channel {
    val digital = foundryDigital(b); val rx = hz(b, 0x10); val flags = u(b[0x33])
    return Dm32Channel(n, b, text(b, 0, 16), rx, if (flags and 4 != 0) 0 else hz(b, 0x14), if (digital) "" else tone(u16(b, 0x22)), if (digital) "" else tone(u16(b, 0x20)),
        sound(rx, digital, flags and 2 != 0), if (digital) dmr(u(b[0x2C]) and 15, foundrySlot2(b), talk?.let { text(it, 0, 16) }) else "", foundry = true, talk)
}
private fun foundrySlot2(b: ByteArray) = u(b[0x31]) and 0x40 != 0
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

    /** RadioFoundry's talkgroup or person [n], null for none. */
    private fun talk(n: Int): ByteArray? = parts[OPEN_CONTACTS]?.takeIf { n > 0 && n * OPEN_CONTACT <= it.size }?.copyOfRange((n - 1) * OPEN_CONTACT, n * OPEN_CONTACT)
        ?.takeIf { text(it, 0, 16).isNotEmpty() && u(it[20]) <= 2 }

    private fun contactName(n: Int): String? = if (n < 1) null else block(CONTACTS + (n - 1) / 170)?.let { text(it, (n - 1) % 170 * 24 + 2, 16) }?.ifEmpty { null }

    /** This with the radio's whole talkgroup list, which a read leaves out. */
    fun withContacts(all: ByteArray) = Dm32Image(firmware, parts + (OPEN_CONTACTS to all))

    /**
     * RadioFoundry's talkgroups, with what points at each. Needs [withContacts], and the radio's [vfos] and receive [lists]. A channel in another
     * mode counts too: some of those use the same list.
     */
    fun talkgroups(vfos: ByteArray, lists: ByteArray): List<Dm32Talkgroup> {
        val uses = mutableMapOf<Int, MutableList<String>>()
        fun used(n: Int, by: String) { uses.getOrPut(n) { mutableListOf() }.let { if (by !in it) it += by } }
        records().forEach { (n, r) -> used(u16(r, 0x2E), text(r, 0, 16).ifEmpty { "channel $n" }) }
        listOf("VFO A", "VFO B").forEachIndexed { i, v -> used(u16(vfos, i * OPEN_RECORD + 0x2E), v) }
        for (i in 0 until OPEN_LISTS_MAX) if (u(lists[i]) != 0 && u(lists[i]) != 0xFF) {
            val at = 0x80 + i * OPEN_LIST
            for (k in 0 until 32) used(u16(lists, at + 16 + k * 2), "receive list " + text(lists, at, 16).ifEmpty { "${i + 1}" })
        }
        return (1..OPEN_CONTACTS_MAX).mapNotNull { n -> talk(n)?.let { r ->
            Dm32Talkgroup(n, r, text(r, 0, 16), if (u(r[20]) == 2) null else callNumber(r), u(r[20]) == 1, uses[n].orEmpty())
        } }
    }

    private fun zones(): List<Triple<Int, String, List<Int>>> = if (!foundry) {
        val head = block(ZONES)
        (0 until (head?.let { u(it[0]) } ?: 0)).mapNotNull { i ->
            val r = record(ZONES, i, 145, 28, 28) ?: return@mapNotNull null
            Triple(i, text(r, 0, 16), List(u(r[16]).coerceAtMost(64)) { u16(r, 17 + it * 2) })
        }
    } else parts[OPEN_ZONES]?.let { b ->
        (0 until 68).filter { u(b[it / 8]) shr (it % 8) and 1 == 1 }.map { i ->
            val at = 0x20 + i * (16 + holds * 2)
            Triple(i, text(b, at, 16), List(holds) { u16(b, at + 16 + it * 2) }.takeWhile { it != 0 })
        }
    }.orEmpty()

    /** Channels a RadioFoundry zone holds. Older codeplugs have 16. There this byte belongs to a name, here to a channel number. */
    private val holds: Int get() = if (u(parts.getValue(OPEN_ZONES)[0x5F]) <= 4) 80 else 16

    /** Whether the app can change this: only channels RadioFoundry keeps itself. */
    val writable: Boolean get() = foundry && parts[OPEN_ZONES] != null

    private fun wavexGroups(): List<RadioGroup> = (parts[0] ?: ByteArray(0)).toList().chunked(WAVEX_ZONE).mapIndexed { z, e ->
        val b = parts[z + 1] ?: return@mapIndexed null
        RadioGroup(z, text(e.toByteArray(), 4, 18), (0 until b.size / WAVEX_RECORD).map { wavexChannel(it + 1, b.copyOfRange(it * WAVEX_RECORD, (it + 1) * WAVEX_RECORD)) })
    }.filterNotNull()

    /** Zones in the radio's order, then the channels no zone has. */
    fun groups(): List<RadioGroup> {
        val groups = if (firmware == Dm32Firmware.WaveX) wavexGroups() else {
            val byNumber = records().map { (n, r) ->
                val contact = if (isDigital(r)) contactOf(n, r) else 0
                if (foundry) foundryChannel(n, r, talk(contact)) else factoryChannel(n, r, contactName(contact))
            }.filterNot { it.rxHz == 0L }.associateBy { it.number }
            fun room(n: Int) = List(if (writable) n else 0) { emptyOpenChannel() }
            val zones = zones().map { (i, name, list) -> RadioGroup(i, name, list.mapNotNull(byNumber::get) + room(if (writable) holds - list.size else 0)) }
            val used = zones.flatMap { z -> z.channels.map { (it as Dm32Channel).number } }.toSet()
            val rest = byNumber.values.filter { it.number !in used }
            if (rest.isEmpty()) zones else zones + RadioGroup(FE_NO_ZONE, "No zone", rest + room(16))
        }
        // Asking for the wrong place would give bytes that look like nothing at all.
        val nonsense = if (firmware == Dm32Firmware.WaveX) groups.flatMap { it.channels }.let { all -> all.isNotEmpty() && all.none { it.rxHz in PLAUSIBLE } } else evidence().let { (good, bad) -> good == 0 && bad > 0 }
        if (nonsense) throw RadioError("What the radio sent doesn't look like channels, so the app isn't showing it. The radio log has the details.")
        return groups.ifEmpty { listOf(RadioGroup(FE_NO_ZONE, "No zone", emptyList())) }
    }

    /** Whether both hold the same channels, zones and talkgroups. A read leaves out empty banks and talkgroups no channel uses, so either may be missing here. */
    fun sameAs(other: Dm32Image): Boolean = firmware == other.firmware && (parts.keys + other.parts.keys).all { k ->
        val a = parts[k]; val b = other.parts[k]
        if (a != null && b != null) minOf(a.size, b.size).let { n -> (k == OPEN_CONTACTS || a.size == b.size) && a.copyOf(n).contentEquals(b.copyOf(n)) }
        else foundry && (k == OPEN_CONTACTS || (a ?: b)!!.take(16).all { it == 0.toByte() })
    }

    /** Whether [other] has a bank of channels this doesn't. */
    fun lacksPartOf(other: Dm32Image) = other.parts.keys.any { it !in parts }

    /** What to send to a RadioFoundry radio holding this so that it holds [changes] too. Throws, before anything is sent, if they can't go together. */
    fun planned(changes: List<SlotChange>): Dm32Changes {
        check(writable)
        val records = records().toMap()
        val shown = records.filterValues { hz(it, 0x10) != 0L }.keys
        val lists = zones().associate { (i, _, list) -> i to list }.toMutableMap()
        val inZones = lists.values.flatten().toSet()
        val loose = shown.filterTo(sortedSetOf()) { it !in inZones }
        val wanted = sortedMapOf<Int, Dm32Channel>()
        fun Any.dm() = this as Dm32Channel

        // A channel keeps its number. One from the list, or one with none, gets a number nothing uses.
        fun keeps(c: SlotChange) = !c.after.isEmpty && c.stagedIndex == null && c.after.dm().number != 0
        for (c in changes.filter(::keeps)) {
            val a = c.after.dm()
            if (wanted.getOrPut(a.number) { a } != a) throw RadioError("${a.nameText} is in two places with different changes. Undo one of them. Nothing was written.")
        }
        val before = changes.map { it.before.dm().number }.toSet()
        val taken = records.filterValues { r -> r.any { it != 0xFF.toByte() } }.keys + wanted.keys
        val free = (1..1_024).asSequence().filter { it !in taken }.iterator()
        val numbers = changes.associateWith { c -> when {
            c.after.isEmpty -> 0
            keeps(c) -> c.after.dm().number
            !free.hasNext() -> throw RadioError("The radio has no room for more channels. Nothing was written.")
            else -> free.next().also { wanted[it] = c.after.dm() }
        } }

        val contacts = sortedMapOf<Int, ByteArray>()
        val put = wanted.mapValues { (_, c) -> c.placed(contactFor(c, contacts, records)) }
        put.forEach { (n, b) -> if (n !in before && records[n]?.contentEquals(b) == false) throw RadioError("Channel $n on the radio belongs to something else now. Nothing was written.") }

        for ((g, list) in changes.groupBy { it.group }) {
            if (g == FE_NO_ZONE) { loose -= list.map { it.before.dm().number }.toSet(); loose += list.map(numbers::getValue).filter { it != 0 }; continue }
            val was = lists[g] ?: throw RadioError("A zone is gone from the radio. Read it again. Nothing was written.")
            val slots = arrayOfNulls<Int>(holds)
            was.filter { it in shown }.forEachIndexed { i, n -> slots[i] = n }
            list.forEach { slots[it.slot] = numbers.getValue(it).takeIf { n -> n != 0 } }
            // Entries the app doesn't show stay, at the end.
            val now = slots.filterNotNull() + was.filter { it !in shown }
            if (now.size > holds) throw RadioError("A zone would hold ${now.size} channels, and this radio allows $holds. Nothing was written.")
            lists[g] = now
        }
        val stay = lists.values.flatten().toSet() + loose
        val gone = before.filter { it != 0 && it !in stay }

        val after = parts.mapValuesTo(sortedMapOf()) { it.value.copyOf() }
        val steps = mutableListOf<List<Pair<Int, ByteArray>>>()
        fun step(what: MutableList<Pair<Int, ByteArray>>.() -> Unit) { mutableListOf<Pair<Int, ByteArray>>().apply(what).takeIf { it.isNotEmpty() }?.let(steps::add) }
        fun MutableList<Pair<Int, ByteArray>>.set(part: Int, at: Int, b: ByteArray) {
            val p = after.getOrPut(part) { ByteArray(OPEN_BANK) } // a bank not read is one with no channels
            if (p.copyOfRange(at, at + b.size).contentEquals(b)) return
            b.copyInto(p, at); add(part + at to b)
        }
        fun MutableList<Pair<Int, ByteArray>>.mark(n: Int, used: Boolean) {
            val part = openBank((n - 1) / 128); val i = (n - 1) % 128; val was = after[part]?.let { u(it[i / 8]) } ?: 0
            set(part, i / 8, byteArrayOf((if (used) was or (1 shl i % 8) else was and (1 shl i % 8).inv()).toByte()))
        }
        // In this order a write that stops partway never leaves a channel or zone pointing at nothing.
        step { contacts.forEach { (n, b) -> set(OPEN_CONTACTS, (n - 1) * OPEN_CONTACT, b) } }
        step { put.forEach { (n, b) -> set(openBank((n - 1) / 128), 16 + (n - 1) % 128 * OPEN_RECORD, b) } }
        step { put.keys.forEach { mark(it, true) } }
        val were = zones().associate { (i, _, list) -> i to list }
        // Only the entries in use and the 0 that ends them.
        step { lists.filter { (z, list) -> list != were[z] }.forEach { (z, list) -> set(OPEN_ZONES, 0x20 + z * (16 + holds * 2) + 16, ByteArray(minOf(holds, maxOf(list.size, were.getValue(z).size) + 1) * 2).also { b -> list.forEachIndexed { i, n -> b.put16(i * 2, n) } }) } }
        step { gone.forEach { mark(it, false) } }
        return Dm32Changes(steps, Dm32Image(firmware, after))
    }

    /** Where in the radio's list what [c] calls is, or will be once [added] is written. A channel from a backup may have been made for another list. */
    private fun contactFor(c: Dm32Channel, added: MutableMap<Int, ByteArray>, records: Map<Int, ByteArray>): Int {
        val want = c.talk ?: return u16(c.bytes, 0x2E)
        fun suits(n: Int) = sameCall(added[n] ?: talk(n), want, c.slot2)
        u16(c.bytes, 0x2E).let { if (it > 0 && suits(it)) return it }
        val list = parts[OPEN_CONTACTS]
        check(list != null && list.size == OPEN_CONTACTS_MAX * OPEN_CONTACT) { "the whole talkgroup list is needed" }
        (1..OPEN_CONTACTS_MAX).firstOrNull(::suits)?.let { return it }
        val used = records.values.filter(::foundryDigital).map { u16(it, 0x2E) }.toSet() + added.keys
        // After the last one if there's room: a gap may still be in one of the radio's lists of talkgroups to hear.
        val empty = (1..OPEN_CONTACTS_MAX).filter { n -> n !in used && ((n - 1) * OPEN_CONTACT).let { at -> text(list, at, 16).isEmpty() || u(list[at + 20]) == 0xFF } }
        val last = (1..OPEN_CONTACTS_MAX).lastOrNull { it !in empty } ?: 0
        val n = empty.firstOrNull { it > last } ?: empty.firstOrNull() ?: throw RadioError("The radio's talkgroup list is full. Nothing was written.")
        added[n] = want
        return n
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
    readAt = readAt, writable = image.writable, notes = when {
        image.writable -> emptyList()
        firmware.startsWith("RadioFoundry") -> listOf(DM32_READ_ONLY)
        else -> listOf("Experimental: not tried on a real radio with this firmware. $DM32_READ_ONLY")
    }, model = RadioModel.Dm32, image = image.pack(),
)

/** Bytes to send, as address and value, in [steps] to finish one after the other, and what the radio then holds. */
internal class Dm32Changes(val steps: List<List<Pair<Int, ByteArray>>>, val after: Dm32Image)

/** Zones were added, deleted or renamed between [backup] and [now], so channels put back by zone could land in the wrong one. */
internal fun dm32ZonesMoved(backup: RadioSnapshot, now: RadioSnapshot): Boolean {
    fun zones(s: RadioSnapshot) = s.groups.filter { it.index != FE_NO_ZONE }.map { it.index to it.name }
    return zones(backup) != zones(now)
}

/** [s] with room for every channel [other] has, so both can be compared place by place. Channels in no zone have no list of their own on the radio. */
internal fun dm32SameSize(s: RadioSnapshot, other: RadioSnapshot): RadioSnapshot = s.copy(groups = other.groups.map { o ->
    val g = s.groups.firstOrNull { it.index == o.index } ?: RadioGroup(o.index, o.name, emptyList())
    g.copy(channels = g.channels + List(maxOf(0, o.channels.size - g.channels.size)) { emptyOpenChannel() })
} + s.groups.filter { g -> other.groups.none { it.index == g.index } })
