package com.eastmanlabs.hamcompanion.radio.dm32

import com.eastmanlabs.hamcompanion.radio.ChannelProgrammer
import com.eastmanlabs.hamcompanion.radio.RadioError
import com.eastmanlabs.hamcompanion.radio.RadioFiles
import com.eastmanlabs.hamcompanion.radio.RadioLog
import com.eastmanlabs.hamcompanion.radio.RadioSnapshot
import com.eastmanlabs.hamcompanion.radio.SlotResult
import com.eastmanlabs.hamcompanion.radio.WriteResult
import com.eastmanlabs.hamcompanion.radio.holding
import com.eastmanlabs.hamcompanion.staging.SlotChange
import com.eastmanlabs.hamcompanion.winlink.CABLE_IN_USE
import com.eastmanlabs.hamcompanion.winlink.RadioCable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import java.io.IOException

/** Stands in for a Bluetooth address: a radio on a cable has none. */
const val DM32_ADDRESS = "cable"

/** The DM-32UV over its programming cable, on Baofeng's firmware, RadioFoundry or WaveX. */
class Dm32Programmer(
    private val open: () -> RadioCable, private val busy: MutableStateFlow<String?>,
    private val now: () -> Long = System::currentTimeMillis, private val pause: suspend (Long) -> Unit = { delay(it) },
) : ChannelProgrammer, TalkgroupWriter {
    override suspend fun readAll(progress: (String) -> Unit): RadioSnapshot = onCable("reading radio") { it.snapshot(progress) }

    private suspend fun Dm32Session.snapshot(progress: (String) -> Unit): RadioSnapshot {
        val began = System.currentTimeMillis()
        val (firmware, image) = read(progress)
        RadioLog.note("Read $firmware in ${(System.currentTimeMillis() - began) / 1000} s")
        return dm32Snapshot(DM32_ADDRESS, firmware, image, System.currentTimeMillis())
    }

    private suspend fun <T> onCable(what: String, work: suspend (Dm32Session) -> T): T = busy.holding(what) {
        withContext(Dispatchers.IO) {
            if (!CABLE_IN_USE.compareAndSet(false, true)) throw RadioError("Winlink or JS8 is using the USB cable. Stop it first.")
            try {
                open().use { cable -> work(Dm32Session(Dm32Line(cable, RadioLog::add, now), RadioLog::note, pause)) }
            } catch (e: IOException) {
                throw RadioError(e.message.orEmpty().replaceFirstChar { it.uppercase() }.trimEnd('.') + ".")
            } finally { CABLE_IN_USE.set(false) }
        }
    }

    private suspend fun Dm32Session.withTalkgroups(progress: (String) -> Unit): Pair<RadioSnapshot, List<Dm32Talkgroup>> {
        val now = snapshot(progress)
        if (!now.writable) throw RadioError(DM32_READ_ONLY)
        progress("Reading talkgroups…")
        val image = Dm32Image.unpack(now.image!!).withContacts(contacts())
        val (vfos, lists) = talkgroupUsers()
        return dm32Snapshot(DM32_ADDRESS, now.firmware, image, now.readAt) to image.talkgroups(vfos, lists)
    }

    override suspend fun talkgroups(progress: (String) -> Unit) = onCable("reading radio") { it.withTalkgroups(progress) }

    override suspend fun deleteTalkgroups(gone: List<Dm32Talkgroup>, files: RadioFiles, progress: (String) -> Unit) = onCable("writing radio") { session ->
        val (now, list) = session.withTalkgroups(progress)
        val blanks = talkgroupDeletes(list, gone)
        progress("Saving backup…")
        val backup = try { files.saveBackup(now) } catch (e: IOException) { throw RadioError("${e.message ?: "Backup didn't save"}. Nothing was written.") }
        withContext(NonCancellable) {
            try { session.change(listOf(blanks), progress) } catch (e: IOException) {
                throw RadioError(e.message.orEmpty().trimEnd('.') + if (session.touched) ". Some may be gone. Open the list again to see. The backup is ${backup.name}." else ". Nothing was written.")
            }
        }
        session.withTalkgroups(progress)
    }

    /** Reads the radio again first: the backup is what it holds now, and if that isn't what the changes were made for, nothing is written. */
    override suspend fun write(snapshot: RadioSnapshot, changes: List<SlotChange>, files: RadioFiles, progress: (String) -> Unit): WriteResult {
        if (!snapshot.writable) return WriteResult(emptyList(), null, DM32_READ_ONLY)
        if (changes.isEmpty()) return WriteResult(emptyList(), null, null)
        return onCable("writing radio") { session ->
            val now = session.snapshot(progress)
            var image = Dm32Image.unpack(now.image!!)
            if (now.firmware != snapshot.firmware || !image.sameAs(Dm32Image.unpack(snapshot.image!!)))
                return@onCable WriteResult(emptyList(), null, "The radio's channels changed since they were read. Read the radio again. Nothing was written.")
            if (changes.any { it.after.digitalText.isNotEmpty() }) { progress("Reading talkgroups…"); image = image.withContacts(session.contacts()) }
            val plan = try { image.planned(changes) } catch (e: RadioError) { return@onCable WriteResult(emptyList(), null, e.message) }
            progress("Saving backup…")
            val backup = try { files.saveBackup(now) } catch (e: IOException) { return@onCable WriteResult(emptyList(), null, e.message ?: "Backup didn't save") }
            // Closing the screen partway must not leave half a change behind.
            val error = withContext(NonCancellable) {
                try { session.change(plan.steps, progress); null }
                catch (e: RadioError) { e.message } catch (e: IOException) { e.message.orEmpty().replaceFirstChar { it.uppercase() }.trimEnd('.') + "." }
            }
            when {
                error == null -> WriteResult(changes.map { SlotResult(it.group, it.slot, true, "written and checked") }, backup, null,
                    // In a bank that was empty, the app doesn't know what the unused records hold.
                    snapshot = if (image.lacksPartOf(plan.after)) session.snapshot(progress) else dm32Snapshot(DM32_ADDRESS, now.firmware, plan.after, System.currentTimeMillis()))
                !session.touched -> WriteResult(emptyList(), null, "$error Nothing was written.")
                else -> WriteResult(changes.map { SlotResult(it.group, it.slot, false, "not confirmed") }, backup, "$error Some changes may be on the radio. Your edits are kept; the backup is ${backup.name}.")
            }
        }
    }
}
