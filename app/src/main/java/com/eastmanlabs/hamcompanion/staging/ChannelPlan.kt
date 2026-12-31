package com.eastmanlabs.hamcompanion.staging

import com.eastmanlabs.hamcompanion.export.Channel
import com.eastmanlabs.hamcompanion.radio.RadioSnapshot
import com.eastmanlabs.hamcompanion.radio.RadioChannel
import com.eastmanlabs.hamcompanion.radio.RadioModel
import com.eastmanlabs.hamcompanion.station.DmrTarget
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.dmrNote
import com.eastmanlabs.hamcompanion.station.dmrTarget
import com.eastmanlabs.hamcompanion.station.gmrsCanSend
import com.eastmanlabs.hamcompanion.station.gmrsHalfWatt
import com.eastmanlabs.hamcompanion.station.gmrsTxAsked
import com.eastmanlabs.hamcompanion.station.isAmateur
import com.eastmanlabs.hamcompanion.station.isGmrs
import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.Tone
import com.eastmanlabs.hamcompanion.station.withGmrsTransmit
import java.time.LocalDate

const val NOTE_GMRS = "receive only — GMRS transmit is off"
const val NOTE_GMRS_HALF_WATT = "receive only — GMRS channels 8 to 14 are limited to half a watt"
const val NOTE_GMRS_OTHER = "receive only — not a GMRS transmit frequency"
const val NOTE_NOT_HAM = "receive only — not a ham frequency"
const val NOTE_SAVED_RX = "receive only — it was receive only on the radio it was saved from"
const val NOTE_MOVED_PREFIX = "moved from channel"
const val NOTE_OUT_OF_BAND = "receive only — outside this radio's transmit bands"

const val NOTE_ODD_OFFSET = "receive only — the public list gives this repeater a 0.6 MHz offset, which is wrong for 70 cm. Edit it here once you know the right one"
const val NOTE_TG_GUESS = "talkgroup 9 on timeslot 2 is a guess: check with the repeater's owner"

/** What happens to the channel already in a slot that's being replaced. */
sealed interface OldChannel {
    data object Delete : OldChannel
    data class MoveTo(val slot: Int) : OldChannel
}

data class SlotChange(val group: Int, val slot: Int, val before: RadioChannel, val after: RadioChannel, val note: String?, val stagedIndex: Int?)

/** Planned slot changes against one radio read. Nothing here touches the radio. */
class ChannelPlan(val snapshot: RadioSnapshot) {
    private val planned = mutableMapOf<Pair<Int, Int>, SlotChange>()
    private val movedTo = mutableMapOf<Pair<Int, Int>, Pair<Int, Int>>() // replaced slot → where its old channel went

    val changes: List<SlotChange> get() = planned.values.sortedWith(compareBy({ it.group }, { it.slot }))

    private fun slots(group: Int) = snapshot.groups.first { it.index == group }.channels
    fun current(group: Int, slot: Int): RadioChannel = planned[group to slot]?.after ?: slots(group)[slot]

    /** Why [c] can't go on this radio at all, or null. */
    fun blocker(c: Channel): String? {
        val mode = c.station.mode.uppercase()
        // AM (airband) only on Ferrite, whose channel record has a modulation byte; written receive-only.
        val am = mode == "AM" && (snapshot.model == RadioModel.Ferrite || snapshot.model == RadioModel.Uv5rMini)
        val dmr = mode == "DMR" && snapshot.model == RadioModel.Dm32
        if (dmr && dmrTarget(c.station) == null) return "DMR — no talkgroup"
        if (mode !in setOf("FM", "PACKET") && !am && !dmr) return "$mode — not for this radio"
        // Only the receive side can block: a transmit frequency outside the bands just makes the channel receive-only.
        val out = c.station.outputMhz
        val ok = when (snapshot.model) {
            RadioModel.UvPro -> out in 136.0..174.0 || out in 400.0..520.0
            RadioModel.Uv5rMini -> com.eastmanlabs.hamcompanion.radio.uv5rmini.miniInRange(out)
            // Ferrite keeps shortwave channels too and opens HF mode on them; receive only (outside its transmit bands).
            RadioModel.Ferrite -> out in 108.0..180.0 || out in 200.0..260.0 || out in 350.0..520.0 || mode == "AM" && out in 1.8..30.0
            RadioModel.Dm32 -> out in 136.0..174.0 || out in 400.0..480.0
            else -> out in 108.0..180.0 || out in 200.0..260.0 || out in 350.0..520.0
        }
        return if (ok) null else "Out of ${snapshot.model.label} range"
    }

    fun firstFree(group: Int): Int? = slots(group).indices.firstOrNull { isFree(group, it) }
    private fun isFree(group: Int, slot: Int): Boolean {
        val original = slots(group).getOrNull(slot) ?: return false
        return !original.locked && current(group, slot).isEmpty
    }

    fun place(stagedIndex: Int, c: Channel, group: Int, slot: Int, old: OldChannel?): Result<Unit> = runCatching {
        blocker(c)?.let { error(it) }
        val before = slots(group)[slot]
        val effective = current(group, slot)
        if (before.locked) error("Channel ${slot + 1} can't be changed")
        if (!effective.isEmpty && old == null) error("Choose what happens to ${effective.nameText}")
        if (old is OldChannel.MoveTo) {
            if (old.slot == slot || !isFree(group, old.slot) || slots(group)[old.slot].locked) error("Channel ${old.slot + 1} isn't free")
        }
        undo(group, slot)
        val s = c.station
        val note = noteFor(s)
        // On the DM-32UV a channel's own settings include lists of what it hears, which don't suit another station.
        val base = if (snapshot.model == RadioModel.Dm32) before.cleared(slot) else before
        planned[group to slot] = SlotChange(group, slot, before, base.withStation(s, c.name, txDisable = note != null, slot = slot), note ?: NOTE_TG_GUESS.takeIf { dmrTarget(s)?.guess == true }, stagedIndex)
        if (old is OldChannel.MoveTo) {
            planned[group to old.slot] = SlotChange(group, old.slot, slots(group)[old.slot], effective.movedTo(old.slot), "$NOTE_MOVED_PREFIX ${slot + 1}", null)
            movedTo[group to slot] = group to old.slot
        }
    }

    /** Why a channel for [s] must be receive-only, or null if it may transmit. */
    private fun noteFor(s: Station): String? = when {
        s.isGmrs -> when {
            !s.gmrsTxAsked -> NOTE_GMRS
            gmrsHalfWatt(s.inputMhz) -> NOTE_GMRS_HALF_WATT
            !gmrsCanSend(s.inputMhz) -> NOTE_GMRS_OTHER
            // Only the UV-Pro reports its own bands; the others' lists are just the ham bands.
            snapshot.model == RadioModel.UvPro && outOfBand(s) -> NOTE_OUT_OF_BAND
            else -> null
        }
        !isAmateur(s.inputMhz) -> NOTE_NOT_HAM
        outOfBand(s) -> NOTE_OUT_OF_BAND
        oddOffset(s) -> NOTE_ODD_OFFSET
        s.savedReceiveOnly -> NOTE_SAVED_RX
        else -> null
    }

    /** A 2 m offset on a 70 cm repeater: about 200 in HearHam's list have one, and would transmit where nothing listens. */
    private fun oddOffset(s: Station) = s.source == "hearham" && s.outputMhz in 420.0..450.0 && kotlin.math.abs(kotlin.math.abs(s.inputMhz - s.outputMhz) - 0.6) < 0.001

    private fun outOfBand(s: Station) = snapshot.txBands.isNotEmpty() && snapshot.txBands.none { s.inputMhz >= it.lowMhz && s.inputMhz <= it.highMhz }

    /**
     * Hand-entered channel for this slot (edits what's there, or adds one to an empty slot): FM, receive [rxMhz],
     * transmit rxMhz + [offsetMhz], transmit [tone] ("" none, "100.0" CTCSS, "D023" DCS). No receive tone.
     * With [dmr] it's a DMR channel (DM-32UV only); talkgroup 0 keeps what the channel calls now.
     */
    fun edit(group: Int, slot: Int, name: String, rxMhz: Double, offsetMhz: Double, tone: String, gmrsTx: Boolean = false, dmr: DmrTarget? = null): Result<Unit> = runCatching {
        if (name.isBlank()) error("Enter a name")
        val before = slots(group)[slot]
        if (before.locked) error("Channel ${slot + 1} can't be changed")
        val t = parseTone(tone) ?: error("Tone should be blank, like 100.0, or like D023")
        val s = Station("manual", StationKind.Repeater, null, rxMhz, rxMhz + offsetMhz, t, Tone.None, if (dmr != null) "DMR" else "FM", 0.0, 0.0, null, dmr?.let(::dmrNote), "manual", LocalDate.now()).withGmrsTransmit(gmrsTx)
        blocker(Channel(name, s))?.let { error(it) }
        val note = noteFor(s)
        val base = planned[group to slot]?.after ?: before
        if (dmr != null) {
            if (dmr.colorCode !in 0..15) error("The color code is 0 to 15")
            if (dmr.tg !in 0..16_777_214 || dmr.tg == 0 && base.digitalText.isEmpty()) error("Enter the talkgroup's number")
        }
        val after = (if (base.isEmpty) before.cleared(slot) else base).withStation(s, name.trim(), txDisable = note != null, slot = slot)
        val old = planned[group to slot]
        planned[group to slot] = old?.copy(after = after, note = note) ?: SlotChange(group, slot, before, after, note, null)
    }

    /** Renames what this slot will hold (the radio's channel or a planned one); renaming back to the original drops the change. */
    fun rename(group: Int, slot: Int, name: String): Result<Unit> = runCatching {
        if (name.isBlank()) error("Enter a name")
        val before = slots(group)[slot]
        if (before.locked) error("Channel ${slot + 1} can't be changed")
        val now = current(group, slot)
        if (now.isEmpty) error("Channel ${slot + 1} is empty")
        val after = now.withName(name.trim())
        val old = planned[group to slot]
        when {
            old != null -> planned[group to slot] = old.copy(after = after)
            after == before -> Unit
            else -> planned[group to slot] = SlotChange(group, slot, before, after, null, null)
        }
        planned[group to slot]?.let { if (it.after == before && it.stagedIndex == null && (group to slot) !in movedTo.values) planned.remove(group to slot) }
    }

    /** Puts back a change from a plan for the same radio (group names changed, channels didn't). */
    internal fun restore(c: SlotChange) { planned[c.group to c.slot] = c }

    /** Plans an empty channel in this slot (no-op if it's already empty and unplanned). */
    fun clear(group: Int, slot: Int) {
        undo(group, slot)
        val before = slots(group)[slot]
        if (before.isEmpty || before.locked) return
        planned[group to slot] = SlotChange(group, slot, before, before.cleared(slot), null, null)
    }

    /** Drops the change at this slot, and its paired move (either end). */
    fun undo(group: Int, slot: Int) {
        val key = group to slot
        movedTo.remove(key)?.let { planned.remove(it) }
        movedTo.entries.firstOrNull { it.value == key }?.let { movedTo.remove(it.key); planned.remove(it.key) }
        planned.remove(key)
    }
}

/**
 * Deleting [group] on a radio with a fixed set of groups: each later group's channels move up one group and the last is emptied.
 * In group order, so a write that stops halfway still has every other channel on the radio. Pinned channels stay put.
 */
fun groupDeleteChanges(s: RadioSnapshot, group: Int): List<SlotChange> {
    val later = s.groups.sortedBy { it.index }.dropWhile { it.index != group }
    return later.flatMapIndexed { i, g ->
        val next = later.getOrNull(i + 1)
        g.channels.mapIndexedNotNull { slot, c ->
            val from = next?.channels?.getOrNull(slot)?.takeUnless { it.pinned || it.isEmpty }
            when {
                c.pinned || (c.isEmpty && from == null) -> null
                else -> (from?.let { c.holding(it) } ?: c.cleared(slot)).takeIf { it != c }?.let { SlotChange(g.index, slot, c, it, null, null) }
            }
        }
    }
}

/** UV-Pro group names after deleting [group]: they move up with their channels; numbered names get their new number. */
fun groupDeleteNames(s: RadioSnapshot, group: Int): Map<Int, String> {
    val later = s.groups.sortedBy { it.index }.dropWhile { it.index != group }
    return later.mapIndexed { i, g ->
        val moved = later.getOrNull(i + 1)?.name?.trim().orEmpty()
        g to if (moved.isEmpty() || Regex("(?i)group \\d+").matches(moved)) "GROUP ${g.index + 1}" else moved
    }.filter { (g, n) -> !g.name.equals(n, ignoreCase = true) }.associate { (g, n) -> g.index to n }
}

/** "" → no tone, "100.0" → CTCSS, "D023" → DCS; null when it's neither. */
internal fun parseTone(text: String): Tone? {
    val t = text.trim().uppercase()
    if (t.isEmpty()) return Tone.None
    if (t.startsWith("D")) return t.drop(1).removeSuffix("N").toIntOrNull()?.takeIf { it in 1..777 }?.let { Tone.Dcs(it) }
    return t.toDoubleOrNull()?.takeIf { it in 60.0..260.0 }?.let { Tone.Ctcss(it) }
}
