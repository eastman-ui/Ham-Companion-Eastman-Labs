package com.eastmanlabs.hamcompanion.radio

import com.eastmanlabs.hamcompanion.station.isAmateur
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import java.util.Locale

// Puts the UV-Pro on a frequency by selecting a saved channel. Not VFO mode: there it accepts packets and never sends them.
// Method (channel A, dual watch and scan off, all put back after) as HTCommander does it (Apache-2.0); layout from benlink.

private const val SETTINGS_MIN = 10
private const val POLL_MS = 200L
private const val POLLS = 10

/** What tuning would do. Making one changes nothing on the radio. */
sealed interface TunePlan {
    /** Already there. */
    data class OnIt(val hz: Long) : TunePlan
    data class Use(val hz: Long, val group: Int, val slot: Int, val name: String) : TunePlan
    /** No saved channel has it, so one goes in an empty slot and stays on the radio. */
    data class Add(val hz: Long, val group: Int, val slot: Int) : TunePlan
    /** Set the frequency itself: for radios where that needs no channel. */
    data class Set(val hz: Long) : TunePlan
    data class Cannot(val why: String) : TunePlan
}

/** Where the radio was before the app moved it, and where it was put. */
class RadioSpot internal constructor(internal val group: Int, internal val slot: Int?, internal val settings: ByteArray, internal val toGroup: Int, internal val toSlot: Int) {
    /** Where it was put, in words. */
    val at get() = "channel ${toSlot + 1} in group ${toGroup + 1}"

    /** This starting place, now that the radio has moved on to where [later] went. */
    fun movedTo(later: RadioSpot) = RadioSpot(group, slot, settings, later.toGroup, later.toSlot)
}

private fun mhz(hz: Long) = "%.3f".format(Locale.US, hz / 1e6)
fun tuneLabel(p: TunePlan): String = when (p) {
    is TunePlan.OnIt -> "The radio is on ${mhz(p.hz)} MHz."
    is TunePlan.Use -> "channel ${p.slot + 1} ${p.name} in group ${p.group + 1}, ${mhz(p.hz)} MHz"
    is TunePlan.Add -> "new channel ${p.slot + 1} in group ${p.group + 1}, ${mhz(p.hz)} MHz"
    is TunePlan.Set -> "${mhz(p.hz)} MHz"
    is TunePlan.Cannot -> p.why
}

/** Simplex on [hz], FM, no transmit tone, allowed to transmit. */
private fun RfChannel.fits(hz: Long) = rxHz == hz && txHz == hz && txMod == 0 && rxMod == 0 && txSub == 0 && !txDisabled

private suspend fun RadioLink.status() = decodeHtStatus(call(encodeGetHtStatus(), REPLY_HT_STATUS))
private suspend fun RadioLink.channelAt(slot: Int) = decodeReadRfCh(call(encodeReadRfCh(slot), REPLY_READ_RF_CH))
private suspend fun RadioLink.settings() = decodeSettingsBody(call(encodeReadSettings(), REPLY_READ_SETTINGS))?.takeIf { it.size >= SETTINGS_MIN }
/**
 * The channel the radio is on, from its settings (252 is VFO). The one in its status is old after a change until a
 * signal is heard (HTCommander found the same), so it only stands in when the settings can't be read.
 */
suspend fun RadioLink.currentChannel(): Int? = settings()?.let { if ((it[1].toInt() shr 4) and 3 == 2) it.channelB() else it.channelA() } ?: status()?.channel

private suspend fun RadioLink.goToGroup(g: Int) = RadioProgrammer(this, "", MutableStateFlow(null)).switchTo(g)

private fun ByteArray.channelA() = (this[9].toInt() and 0xF0) or ((this[0].toInt() and 0xF0) shr 4)
private fun ByteArray.channelB() = ((this[9].toInt() and 0x0F) shl 4) or (this[0].toInt() and 0x0F)
private fun ByteArray.withChannelB(slot: Int) = copyOf().also {
    it[0] = ((it[0].toInt() and 0xF0) or (slot and 0x0F)).toByte()
    it[9] = ((it[9].toInt() and 0xF0) or (slot shr 4 and 0x0F)).toByte()
}
private fun ByteArray.withChannelA(slot: Int) = copyOf().also {
    it[0] = ((slot and 0x0F shl 4) or (it[0].toInt() and 0x0F)).toByte()
    it[9] = ((slot and 0xF0) or (it[9].toInt() and 0x0F)).toByte()
    it[1] = (it[1].toInt() and 0x4F).toByte() // scan and dual watch off: the radio only changes the selected side
}
/** These settings with both channels, scan and dual watch from [old]; everything else as it is now. */
private fun ByteArray.withSpotOf(old: ByteArray) = withChannelA(old.channelA()).withChannelB(old.channelB()).also { it[1] = (it[1].toInt() or (old[1].toInt() and 0xB0)).toByte() }

/**
 * How to get to [hz]: the current channel, one in this group, one in another group from the last full read ([saved]),
 * or a new one in an empty slot, in this group if it has one. Read-only.
 */
suspend fun RadioLink.planTune(hz: Long, saved: RadioSnapshot?): TunePlan {
    if (!isAmateur(hz / 1e6)) return TunePlan.Cannot("${mhz(hz)} MHz isn't a ham frequency.")
    if (hz !in 136_000_000..174_000_000 && hz !in 400_000_000..520_000_000) return TunePlan.Cannot("${mhz(hz)} MHz is outside the UV-Pro's bands.")
    val st = status()
    val group = st?.currentGroup ?: return TunePlan.Cannot("The radio doesn't say which channel it's on, so the app can't change it.")
    val count = decodeDevInfo(call(encodeGetDevInfo(), REPLY_DEV_INFO))?.channelCount?.takeIf { it > 0 } ?: return TunePlan.Cannot("The radio didn't give its channel count.")
    // Past the last channel means VFO mode.
    val on = currentChannel()
    if (on != null && on < count && channelAt(on)?.fits(hz) == true) return TunePlan.OnIt(hz)
    var empty: Int? = null
    for (i in 0 until count) {
        val c = channelAt(i) ?: continue
        if (c.fits(hz)) return TunePlan.Use(hz, group, i, c.nameText)
        if (c.isEmpty) empty = i // the last one, out of the way
    }
    val others = saved?.takeIf { it.model == RadioModel.UvPro && it.address == connectedAddress }?.groups?.filter { it.index != group }
    others?.forEach { g ->
        val i = g.channels.indexOfFirst { (it as? RfChannel)?.fits(hz) == true }
        if (i >= 0) return TunePlan.Use(hz, g.index, i, g.channels[i].nameText)
    }
    empty?.let { return TunePlan.Add(hz, group, it) }
    // This group is full. The last read may be old, so applyTune looks at the slot itself before writing.
    others?.forEach { g ->
        val i = g.channels.indexOfLast { it.isEmpty }
        if (i >= 0) return TunePlan.Add(hz, g.index, i)
    }
    return TunePlan.Cannot("No saved channel has ${mhz(hz)} MHz, and " + if (others.isNullOrEmpty())
        "group ${group + 1} is full. Read the radio on the Radio tab so the app can look in the other groups." else "every group is full. Clear a channel to make room.")
}

/**
 * Carries out [plan] and checks the radio really is there. Returns where it was, or null if nothing moved.
 * Throws [RadioError] if it isn't confirmed, after putting things back. Never transmits.
 * The plan may come from an old read, so the group is looked at again: the slot used can differ from the planned one.
 * [learned] gets a group's channels as they are after adding one. [trace] gets the radio's own answers at each step,
 * for working out a failure later.
 */
suspend fun RadioLink.applyTune(plan: TunePlan, learned: (Int, List<RfChannel>) -> Unit = { _, _ -> }, trace: (String) -> Unit = {}): RadioSpot? {
    val (hz, group, planned) = when (plan) {
        is TunePlan.Cannot -> throw RadioError(plan.why)
        is TunePlan.Set -> throw RadioError("That isn't a plan for the UV-Pro.")
        is TunePlan.OnIt -> {
            if (currentChannel()?.let { channelAt(it) }?.fits(plan.hz) != true) throw RadioError("The radio moved off ${mhz(plan.hz)} MHz. Try again.")
            return null
        }
        is TunePlan.Use -> Triple(plan.hz, plan.group, plan.slot)
        is TunePlan.Add -> Triple(plan.hz, plan.group, plan.slot)
    }
    return withContext(NonCancellable) { // never left halfway
        val from = status()?.currentGroup ?: throw RadioError("The radio doesn't say which channel it's on.")
        val before = settings() ?: throw RadioError("The radio's settings couldn't be read.")
        val slotBefore = currentChannel()
        trace("before: ${look()}")
        try {
            if (!goToGroup(group)) throw RadioError("The radio didn't switch to group ${group + 1}.")
            val slot = if (plan is TunePlan.Use && channelAt(planned)?.fits(hz) == true) planned else {
                val count = decodeDevInfo(call(encodeGetDevInfo(), REPLY_DEV_INFO))?.channelCount ?: 0
                val all = (0 until count).map { channelAt(it) ?: throw RadioError("Channel ${it + 1} in group ${group + 1} couldn't be read.") }
                var seen = all
                (all.firstOrNull { it.fits(hz) }?.id ?: run {
                    if (plan !is TunePlan.Add) throw RadioError("Group ${group + 1} no longer has ${mhz(hz)} MHz. Read the radio on the Radio tab, then try again.")
                    val free = all.getOrNull(planned)?.takeIf { it.isEmpty } ?: all.lastOrNull { it.isEmpty }
                        ?: throw RadioError("Group ${group + 1} has no empty channel left. Read the radio on the Radio tab, then try again.")
                    val new = addChannel(hz, free)
                    seen = all.map { if (it.id == new.id) new else it }
                    free.id
                }).also { runCatching { learned(group, seen) } } // only the saved copy: never stops the tuning
            }
            trace("in group ${group + 1}: ${look()}")
            val here = settings() ?: throw RadioError("The radio's settings couldn't be read.")
            writeSettings(here.withChannelA(slot).withChannelB(slot)) // both sides, so either one is right
            val there = arrived(group, slot)
            trace("to channel ${slot + 1}: ${look()}")
            if (!there) throw RadioError("The radio didn't switch to channel ${slot + 1}. Change it on the radio.")
            RadioSpot(from, slotBefore, before, group, slot)
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
            val back = runCatching { putBack(from, slotBefore, before) }.getOrDefault(false)
            trace("put back ($back): ${runCatching { look() }.getOrNull()}")
            throw RadioError((e.message ?: "Radio error") + if (back) "" else " Check which channel the radio is on.")
        }
    }
}

/** Puts the radio back where it was. Leaves it alone if someone has changed the channel since. Null when fine, else what went wrong. */
suspend fun RadioLink.restoreSpot(spot: RadioSpot): String? = withContext(NonCancellable) {
    val failed = "The radio couldn't be put back on its earlier channel. Change it on the radio before using APRS."
    try {
        val st = status()
        if (st == null) failed
        else if (st.currentGroup != spot.toGroup || currentChannel() != spot.toSlot) null
        else if (putBack(spot.group, spot.slot, spot.settings)) null else failed
    } catch (e: CancellationException) { throw e } catch (e: Exception) { failed }
}

/** Raw status and the start of the settings (the rest can hold a location, so it isn't kept). */
private suspend fun RadioLink.look(): String {
    fun hex(b: ByteArray, n: Int) = b.drop(4).take(n).joinToString("") { "%02x".format(it) }
    return "status " + hex(call(encodeGetHtStatus(), REPLY_HT_STATUS), 5) + " settings " + hex(call(encodeReadSettings(), REPLY_READ_SETTINGS), 11)
}

/** True once the radio itself shows [slot] in [group] again. */
private suspend fun RadioLink.putBack(group: Int, slot: Int?, old: ByteArray): Boolean {
    if (!goToGroup(group)) return false
    val here = settings() ?: return false
    // Two steps: the radio only changes the side in front, so the channels go first and dual watch after.
    writeSettings(here.withChannelA(old.channelA()).withChannelB(old.channelB()))
    val want = here.withSpotOf(old)
    if (old[1].toInt() and 0xB0 != 0) writeSettings(want)
    val now = settings() ?: return false
    return (slot == null || arrived(group, slot)) && now[1].toInt() and 0xB0 == want[1].toInt() and 0xB0
}

private suspend fun RadioLink.writeSettings(body: ByteArray) {
    val r = call(encodeWriteSettings(body), REPLY_WRITE_SETTINGS)
    if (r.getOrNull(4)?.toInt() != 0) throw RadioError("The radio refused to change channel (status ${r.getOrNull(4)?.toInt()?.and(0xFF)}).")
}

private suspend fun RadioLink.arrived(group: Int, slot: Int): Boolean {
    repeat(POLLS) {
        if (status()?.currentGroup == group && currentChannel() == slot) return true
        delay(POLL_MS)
    }
    return false
}

/** Writes [hz] into [old], an empty slot as just read, and returns the channel as the radio saved it. */
private suspend fun RadioLink.addChannel(hz: Long, old: RfChannel): RfChannel {
    val c = old.copy(txMod = 0, rxMod = 0, txHz = hz, rxHz = hz, txSub = 0, rxSub = 0,
        flags = (old.flags or FLAG_WIDE or FLAG_HIGH_POWER) and (FLAG_TX_DISABLE or FLAG_TALKAROUND).inv(), // the rest stay the radio's
        name = "PKT${mhz(hz)}".toByteArray(Charsets.US_ASCII).copyOf(10))
    // The radio may change flags or the name itself; what matters is the frequency, no tone, and that it may transmit.
    if (!writeOk(call(encodeWriteRfCh(c), REPLY_WRITE_RF_CH))) throw RadioError("The new channel didn't save.")
    return channelAt(old.id)?.takeIf { it.fits(hz) } ?: throw RadioError("The new channel didn't save.")
}
