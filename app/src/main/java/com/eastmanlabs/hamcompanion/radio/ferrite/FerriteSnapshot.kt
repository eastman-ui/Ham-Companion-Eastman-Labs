package com.eastmanlabs.hamcompanion.radio.ferrite

import com.eastmanlabs.hamcompanion.radio.RadioGroup
import com.eastmanlabs.hamcompanion.radio.RadioModel
import com.eastmanlabs.hamcompanion.radio.RadioSnapshot
import com.eastmanlabs.hamcompanion.radio.TxBand

// shortcut: a fixed number of empty slots per zone; add an "add slot" button if a zone needs more at once.
/** Empty slots shown after a zone's last used one. */
const val FE_FREE_SLOTS = 16

/** How many of a Ferrite zone's [total] slots to show: up to the last used one, then [FE_FREE_SLOTS] empty. */
fun ferriteSlotsShown(total: Int, lastUsed: Int): Int = minOf(total, lastUsed + 1 + FE_FREE_SLOTS)

/** Records packed as [kind u8 (3 zone, 2 channel), number u16, length u8, bytes]…, kept in RadioSnapshot.image. */
private fun FerriteRead.pack(): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    fun put(kind: Int, m: Map<Int, ByteArray>) = m.toSortedMap().forEach { (n, b) ->
        out.write(kind); out.write(n and 0xFF); out.write(n shr 8); out.write(b.size); out.write(b)
    }
    put(3, zones); put(2, channels)
    return out.toByteArray()
}

/** The records a Ferrite snapshot was built from. */
fun ferriteRecords(s: RadioSnapshot): FerriteRead {
    val img = s.image ?: error("Ferrite snapshot without its records")
    val zones = HashMap<Int, ByteArray>(); val channels = HashMap<Int, ByteArray>()
    var i = 0
    while (i + 4 <= img.size) {
        val n = img.u16(i + 1); val len = img[i + 3].toInt() and 0xFF
        (if (img[i].toInt() == 3) zones else channels)[n] = img.copyOfRange(i + 4, i + 4 + len)
        i += 4 + len
    }
    return FerriteRead(s.firmware, zones, channels)
}

/** Each zone is a group (index = zone number) of its channels in number order, then empty slots. */
fun ferriteSnapshot(address: String, read: FerriteRead, readAt: Long): RadioSnapshot {
    val byZone = read.channels.entries.groupBy { (_, b) -> b.u16(2).let { if (it in read.zones) it else FE_NO_ZONE } }
    fun group(z: Int, name: String): RadioGroup {
        val used = byZone[z].orEmpty().sortedBy { it.key }.map { (n, b) -> FerriteChannel(n, b, z) }
        // Every free slot up to Ferrite's zone limit, so Fill zone isn't capped; the screen shows only FE_FREE_SLOTS of them.
        return RadioGroup(z, name, used + List(maxOf(0, FE_ZONE_MAX - used.size)) { FerriteChannel(null, null, z) })
    }
    val groups = read.zones.keys.sorted().map { group(it, FerriteZone(it, read.zones.getValue(it)).name) } +
        (if (FE_NO_ZONE in byZone) listOf(group(FE_NO_ZONE, "No zone")) else emptyList())
    return RadioSnapshot(address = address, firmware = read.version, groups = groups, startGroup = groups.firstOrNull()?.index ?: 0,
        txBands = listOf(TxBand(144, 148), TxBand(222, 225), TxBand(420, 450)), readAt = readAt, writable = true,
        notes = emptyList(), model = RadioModel.Ferrite, image = read.pack())
}

/** [s] after [written] (number → record, null = deleted) reached the radio. */
fun ferriteApplied(s: RadioSnapshot, written: Map<Int, ByteArray?>): RadioSnapshot {
    val r = ferriteRecords(s)
    val ch = r.channels.toMutableMap()
    written.forEach { (n, b) -> if (b == null) ch.remove(n) else ch[n] = b }
    return ferriteSnapshot(s.address, FerriteRead(r.version, r.zones, ch), s.readAt)
}

/**
 * This read without zone [z]: later zones move down one number and take their channels along. Its own channels are
 * deleted too, or kept in no zone. Priority channels that point at a deleted channel are cleared.
 */
fun FerriteRead.withoutZone(z: Int, deleteChannels: Boolean): FerriteRead {
    fun down(n: Int) = if (n != FE_NO_ZONE && n > z) n - 1 else n
    val ch = channels.filterValues { !deleteChannels || it.u16(2) != z }
        .mapValues { (_, b) -> val from = b.u16(2); b.copyOf().also { it.put16(2, if (from == z) FE_NO_ZONE else down(from)) } }
    val zs = zones.filterKeys { it != z }.entries.associate { (n, b) ->
        down(n) to b.copyOf().also { for (at in listOf(22, 24)) { val p = it.u16(at); if (p in channels && p !in ch) it.put16(at, 0xFFFF) } }
    }
    return FerriteRead(version, zs, ch)
}

/**
 * True if zones were deleted or renumbered between [backup] and [now]. Channels go back by zone number, so restoring
 * would put them in the wrong zones. Renamed or added zones are fine.
 */
fun ferriteZonesMoved(backup: RadioSnapshot, now: RadioSnapshot): Boolean {
    fun names(s: RadioSnapshot) = ferriteRecords(s).zones.mapValues { (n, b) -> FerriteZone(n, b).name }
    val was = names(backup); val cur = names(now)
    return was.any { (n, name) -> n !in cur || (cur[n] != name && name in cur.values) }
}

/** [s] with [z] written (renamed or added). */
fun ferriteWithZone(s: RadioSnapshot, z: FerriteZone): RadioSnapshot {
    val r = ferriteRecords(s)
    return ferriteSnapshot(s.address, FerriteRead(r.version, r.zones + (z.number to z.bytes), r.channels), s.readAt)
}
