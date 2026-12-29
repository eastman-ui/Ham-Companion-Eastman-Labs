package com.eastmanlabs.hamcompanion.radio

import com.eastmanlabs.hamcompanion.staging.NOTE_MOVED_PREFIX
import com.eastmanlabs.hamcompanion.staging.SlotChange
import java.io.File
import java.io.IOException

data class SlotResult(val group: Int, val slot: Int, val ok: Boolean, val message: String)

/** [snapshot]: what the radio holds after the write, when the programmer knows it (Ferrite). */
data class WriteResult(val results: List<SlotResult>, val backup: File?, val error: String?, val note: String? = null,
                       val snapshot: com.eastmanlabs.hamcompanion.radio.RadioSnapshot? = null) {
    val allOk: Boolean get() = error == null && results.all { it.ok }
}

private fun where(g: Int, s: Int) = "Group ${g + 1} channel ${s + 1}"

/**
 * Check → backup → write → read back, one group at a time, stopping at the first failure.
 * Nothing is written unless every touched slot still matches [snapshot] and the backup saved and re-read.
 */
internal suspend fun RadioProgrammer.writeUvPro(
    snapshot: RadioSnapshot, changes: List<SlotChange>, files: RadioFiles, progress: (String) -> Unit = {},
): WriteResult {
    if (!snapshot.writable) return WriteResult(emptyList(), null, "Writing is off for this radio. ${snapshot.notes.joinToString(" ")}".trim())
    if (changes.isEmpty()) return WriteResult(emptyList(), null, null)
    // Move destinations first, so a moved channel is never only in the backup.
    val byGroup = changes.sortedBy { if (it.note?.startsWith(NOTE_MOVED_PREFIX) == true) 0 else 1 }.groupBy { it.group }.toSortedMap()
    return whileBusy("writing radio") {
        val start = currentGroup() ?: return@whileBusy WriteResult(emptyList(), null, "The radio doesn't report its group; nothing was written.")
        val results = mutableListOf<SlotResult>()
        var failed: String? = null
        var backup: File? = null
        try {
            // Fresh full read: the backup is the radio as it is now, and every touched slot is checked against the plan.
            progress("Reading the radio for the backup…")
            val fresh = readAllNow(progress)
            if (!fresh.writable) return@whileBusy WriteResult(emptyList(), null, "Writing is off for this radio. ${fresh.notes.joinToString(" ")}".trim())
            for ((g, list) in byGroup) {
                val now = fresh.groups.firstOrNull { it.index == g }
                    ?: return@whileBusy WriteResult(emptyList(), null, "The radio didn't confirm switching to group ${g + 1}; nothing was written.")
                for (c in list) if (now.channels.getOrNull(c.slot) != c.before)
                    return@whileBusy WriteResult(emptyList(), null, "${where(g, c.slot)} changed on the radio since it was read. Read the radio again.")
            }
            progress("Saving backup…")
            backup = try { files.saveBackup(fresh) } catch (e: IOException) {
                return@whileBusy WriteResult(emptyList(), null, e.message ?: "Backup didn't save")
            }
            for ((g, list) in byGroup) {
                if (failed == null && !switchTo(g)) failed = "The radio didn't confirm switching to group ${g + 1}."
                for (c in list) {
                    if (failed != null) { results += SlotResult(g, c.slot, false, "not attempted"); continue }
                    progress("Writing ${where(g, c.slot).lowercase()}…")
                    val msg = try {
                        val ok = writeOk(link.call(encodeWriteRfCh(c.after as RfChannel), REPLY_WRITE_RF_CH))
                        val back = decodeReadRfCh(link.call(encodeReadRfCh(c.slot), REPLY_READ_RF_CH))
                        when {
                            !ok -> "the radio refused the write"
                            back != c.after && !(c.after.isEmpty && back?.isEmpty == true) -> "read-back didn't match" // a cleared slot may read back with leftover bits
                            else -> null
                        }
                    } catch (e: RadioError) { e.message ?: "radio error" }
                    results += SlotResult(g, c.slot, msg == null, msg ?: "written and checked")
                    if (msg != null) failed = "Stopped at ${where(g, c.slot).lowercase()}: $msg."
                }
            }
        } finally {
            if (!restoreGroup(start)) failed = listOfNotNull(failed, switchBackNote(start)).joinToString(" ")
        }
        WriteResult(results, backup, failed?.let { f -> backup?.let { "$f Your backup is saved as ${it.name}." } ?: f })
    }
}

/** Slots whose bytes differ between [current] and [backup], set back to the backup's bytes. */
fun restoreChanges(current: RadioSnapshot, backup: RadioSnapshot): List<SlotChange> =
    backup.groups.flatMap { bg ->
        val cg = current.groups.firstOrNull { it.index == bg.index } ?: return@flatMap emptyList()
        bg.channels.indices.filter { it < cg.channels.size && cg.channels[it] != bg.channels[it] }
            .map { SlotChange(bg.index, it, cg.channels[it], bg.channels[it], "restore", null) }
    }
