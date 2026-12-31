package com.eastmanlabs.hamcompanion.radio.ferrite

import com.eastmanlabs.hamcompanion.radio.ChannelProgrammer
import com.eastmanlabs.hamcompanion.radio.RadioError
import com.eastmanlabs.hamcompanion.radio.RadioFiles
import com.eastmanlabs.hamcompanion.radio.RadioSnapshot
import com.eastmanlabs.hamcompanion.radio.SlotResult
import com.eastmanlabs.hamcompanion.radio.WriteResult
import com.eastmanlabs.hamcompanion.radio.rt950.Rt950Health
import com.eastmanlabs.hamcompanion.radio.rt950.Rt950Port
import com.eastmanlabs.hamcompanion.staging.SlotChange
import com.eastmanlabs.hamcompanion.radio.holding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.IOException

/** RT-950 Pro on Ferrite firmware: channels and zones over the link protocol. */
/** JS8 on an RT-950 running Hiram: read the decoded lines, and transmit when the user taps Send, Answer or CQ. */
interface Js8Radio {
    suspend fun js8Open()
    suspend fun js8Snapshot(): Js8Snapshot
    suspend fun js8OpenMode()
    suspend fun js8Send(text: String)
    suspend fun js8Answer(index: Int)
    suspend fun js8Cq()
    suspend fun js8Halt()
    suspend fun js8Band(index: Int): Long
    suspend fun js8Close()
}

class FerriteProgrammer(
    private val port: Rt950Port,
    private val address: String,
    private val busy: MutableStateFlow<String?>,
    askPin: suspend () -> String?,
    private val now: () -> Long = System::currentTimeMillis,
    quietMs: Long = 4_000,
    private val restore: AprsRestoreMemory? = null,
) : ChannelProgrammer, ZoneWriter, SlotTuner, Js8Radio {
    private val session = FerriteSession(port, askPin, quietMs)

    private suspend fun <T> whileBusy(what: String, block: suspend () -> T): T =
        busy.holding(what) { try { block() } finally { (port as? AutoCloseable)?.close() } }

    /** Puts back an APRS frequency a Winlink session left changed (the app died before restoring it). */
    private suspend fun restorePending() {
        val saved = restore?.get(address) ?: return
        try { session.setAprsHz(session.readAprs(), aprsHz(saved) ?: 0); restore.set(address, null); port.log("Put the APRS frequency back after Winlink.") }
        catch (e: CancellationException) { throw e } catch (e: Exception) { port.log("APRS frequency not put back yet: ${e.message}") }
    }

    /** Battery from Live View; a status that doesn't come never fails the read or write. */
    private suspend fun health() {
        val st = try { session.liveStatus() } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        st?.batteryPercent?.let { b -> Rt950Health.update { it.copy(batteryPercent = b) } }
    }

    override suspend fun readAll(progress: (String) -> Unit): RadioSnapshot = whileBusy("reading radio") {
        val r = session.readAll { i, n -> progress("Reading the RT-950 (Ferrite)… ${if (n == 0) 100 else i * 100 / n}%") }
        restorePending()
        health()
        try { FerriteSlots.last.value = session.slots() } catch (e: CancellationException) { throw e } catch (e: Exception) { port.log("Slots not read: ${e.message}") }
        ferriteSnapshot(address, r, now())
    }

    override suspend fun slots(): List<FerriteSlot> = whileBusy("reading radio") {
        session.hello(); session.slots().also { FerriteSlots.last.value = it }
    }

    override suspend fun tune(slot: Int, hz: Long): FerriteSlot = whileBusy("tuning radio") {
        session.hello()
        restorePending()
        session.tune(slot, hz).also { session.slots().let { s -> FerriteSlots.last.value = s } }
    }

    override suspend fun js8Open() {
        // The screen claims the radio as JS8 before opening it, so that claim is ours too.
        if (busy.value != "JS8" && !busy.compareAndSet(null, "JS8")) throw RadioError("The radio is busy — wait for the current read or write to finish.", com.eastmanlabs.hamcompanion.radio.RADIO_BUSY)
        try {
            session.hello()
            restorePending()
            session.beginJs8()
        } catch (e: CancellationException) {
            session.endJs8(); busy.compareAndSet("JS8", null); (port as? AutoCloseable)?.close(); throw e
        } catch (e: Exception) {
            session.endJs8(); busy.compareAndSet("JS8", null); (port as? AutoCloseable)?.close(); throw e
        }
    }

    override suspend fun js8Snapshot(): Js8Snapshot = try { parseJs8Ui(session.uiText()) }
    catch (e: RadioError) {
        if ((e.message ?: "").contains("unknown request")) throw RadioError("This radio isn't showing Hiram. JS8 needs Hiram firmware. Standard Ferrite is still there for APRS.")
        throw e
    }

    override suspend fun js8OpenMode() {
        repeat(5) {
            val now = js8Snapshot()
            if (now.onJs8) return
            if (!now.hiram) throw RadioError("JS8 needs Hiram firmware. On Hiram, press 4 on the Hub.")
            session.press(if (now.onHub) KEY_4 else KEY_BACK)
            kotlinx.coroutines.delay(400)
        }
        if (!js8Snapshot().onJs8) throw RadioError("Couldn't open JS8. On the radio, press 4 on the Hiram Hub, then watch again.")
    }

    override suspend fun js8Send(text: String) { requireJs8(); session.js8Send(text) }
    override suspend fun js8Answer(index: Int) { requireJs8(); session.js8Answer(index) }
    override suspend fun js8Cq() { requireJs8(); session.press(KEY_1) }
    override suspend fun js8Halt() { requireJs8(); session.press(KEY_0) }
    override suspend fun js8Band(index: Int): Long { requireJs8(); return session.js8Band(index) }

    private suspend fun requireJs8() {
        if (!js8Snapshot().onJs8) throw RadioError("Open JS8 on the radio first. This control works with Hiram's JS8 screen.")
    }

    override suspend fun js8Close() {
        session.endJs8()
        busy.compareAndSet("JS8", null)
        (port as? AutoCloseable)?.close()
    }

    /** Writes one zone record (rename or new), after the screen's confirm. Returns the updated snapshot. */
    override suspend fun writeZone(snapshot: RadioSnapshot, zone: FerriteZone): RadioSnapshot = whileBusy("writing radio") {
        session.writeZone(zone, ferriteRecords(snapshot).zones[zone.number])
        ferriteWithZone(snapshot, zone)
    }

    override suspend fun deleteZone(snapshot: RadioSnapshot, zone: Int, deleteChannels: Boolean, progress: (String) -> Unit): RadioSnapshot = whileBusy("writing radio") {
        val base = ferriteRecords(snapshot)
        val want = base.withoutZone(zone, deleteChannels)
        progress("Deleting the zone…")
        val zones = session.deleteZone(base, want) { i, n -> progress("Deleting the zone… ${i * 100 / n}%") }
        ferriteSnapshot(snapshot.address, FerriteRead(base.version, zones, want.channels), snapshot.readAt)
    }

    override suspend fun write(snapshot: RadioSnapshot, changes: List<SlotChange>, files: RadioFiles, progress: (String) -> Unit): WriteResult = whileBusy("writing radio") {
        if (changes.isEmpty()) return@whileBusy WriteResult(emptyList(), null, null)
        val r = ferriteRecords(snapshot)
        val want = LinkedHashMap<Int, ByteArray?>()
        val numberOf = HashMap<SlotChange, Int>()
        val fresh = ArrayList<Pair<SlotChange, FerriteChannel>>()
        for (c in changes) {
            val a = c.after as FerriteChannel; val b = c.before as FerriteChannel
            when {
                a.isEmpty -> b.number?.let { numberOf[c] = it }
                a.number != null -> { want[a.number] = a.record(a.number); numberOf[c] = a.number }
                else -> fresh += c to a
            }
        }
        // A number whose old channel left its slot is deleted, unless another change writes that number.
        for (c in changes) {
            val a = c.after as FerriteChannel; val b = c.before as FerriteChannel
            if (b.number != null && (a.isEmpty || a.number != b.number)) want.putIfAbsent(b.number, null)
        }
        // New channels get numbers after the last one; never a number on the radio (Blue950: it would inherit that one's GPS position).
        var next = (r.channels.keys + want.keys).maxOrNull()?.plus(1) ?: 0
        for ((c, a) in fresh) {
            while (next in r.channels || next in want) next++
            val n = if (next < FE_MAX_CHANNELS) next else (0 until FE_MAX_CHANNELS).firstOrNull { it !in r.channels && it !in want }
                ?: return@whileBusy WriteResult(emptyList(), null, "The radio has no free channel numbers left; nothing was written.")
            want[n] = a.record(n); numberOf[c] = n
        }
        val after = r.channels.toMutableMap().apply { want.forEach { (n, b) -> if (b == null) remove(n) else put(n, b) } }
        after.values.groupingBy { it.u16(2) }.eachCount().entries.firstOrNull { it.key != FE_NO_ZONE && it.value > FE_ZONE_MAX }?.let { (z, n) ->
            return@whileBusy WriteResult(emptyList(), null, "Zone ${z + 1} would hold $n channels; Ferrite allows $FE_ZONE_MAX. Nothing was written.")
        }
        progress("Saving backup…")
        val backup = try { files.saveBackup(snapshot) } catch (e: IOException) {
            return@whileBusy WriteResult(emptyList(), null, e.message ?: "Backup didn't save")
        }
        val zoneNames = r.zones.mapValues { (n, b) -> FerriteZone(n, b).name }
        progress("Writing the RT-950 (Ferrite)…")
        val bad = try { session.writeChannels(r.channels, want, zoneNames) } catch (e: CancellationException) { throw e } catch (e: RadioError) {
            return@whileBusy WriteResult(changes.map { SlotResult(it.group, it.slot, false, "not confirmed") }, backup,
                "${e.message} Your edits are kept; the backup is ${backup.name}.")
        }
        health()
        val results = changes.map { c ->
            val n = numberOf[c]
            val ok = n == null || n !in bad
            SlotResult(c.group, c.slot, ok, if (ok) "written" else "read-back didn't match")
        }
        WriteResult(results, backup, if (bad.isEmpty()) null else "Some channels didn't read back as written.",
            snapshot = ferriteApplied(snapshot, want.filterKeys { it !in bad }))
    }
}

/** The record to write as channel [n] in this channel's zone. */
private fun FerriteChannel.record(n: Int) = bytes!!.copyOf().also { it.put16(0, n); it.put16(2, zone) }
