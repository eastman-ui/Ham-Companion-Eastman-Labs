package com.eastmanlabs.hamcompanion.radio.rt950

import com.eastmanlabs.hamcompanion.radio.ChannelProgrammer
import com.eastmanlabs.hamcompanion.radio.RadioFiles
import com.eastmanlabs.hamcompanion.radio.RadioSnapshot
import com.eastmanlabs.hamcompanion.radio.SlotResult
import com.eastmanlabs.hamcompanion.radio.WriteResult
import com.eastmanlabs.hamcompanion.staging.SlotChange
import com.eastmanlabs.hamcompanion.radio.holding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.io.IOException

const val RT_AFTER_WRITE = "Restart the radio if another app needs its APRS feed."

class Rt950Programmer(
    private val port: Rt950Port,
    private val address: String,
    private val busy: MutableStateFlow<String?>,
    private val now: () -> Long = System::currentTimeMillis,
) : ChannelProgrammer {
    private val session = Rt950Session(port)

    private suspend fun <T> whileBusy(what: String, block: suspend () -> T): T =
        busy.holding(what) { try { block() } finally { (port as? AutoCloseable)?.close() } }

    override suspend fun readAll(progress: (String) -> Unit): RadioSnapshot = whileBusy("reading radio") {
        val img = session.readAll { i, n -> if (i % 16 == 0 || i == n) progress("Reading the RT-950… ${i * 100 / n}%") }
        rt950Snapshot(address, img, now())
    }

    override suspend fun write(snapshot: RadioSnapshot, changes: List<SlotChange>, files: RadioFiles, progress: (String) -> Unit): WriteResult = whileBusy("writing radio") {
        if (changes.isEmpty()) return@whileBusy WriteResult(emptyList(), null, null)
        val image = snapshot.image ?: return@whileBusy WriteResult(emptyList(), null, "Read the radio first; nothing was written.")
        val before = image.copyOf(RT_MEMORY)
        val after = before.copyOf()
        for (c in changes) {
            val ch = c.after as Rt950Channel
            if (ch.locked || ch.index * RT_CH_SIZE + RT_CH_SIZE > RT_WRITABLE) return@whileBusy WriteResult(emptyList(), null, "Channel ${ch.index + 1} can't be changed; nothing was written.")
            ch.bytes.copyInto(after, ch.index * RT_CH_SIZE)
        }
        val blockOf = changes.associateWith { (it.after as Rt950Channel).index * RT_CH_SIZE / RT_BLOCK * RT_BLOCK }
        // The backup is the image this plan was made from; the session refuses to write if the radio no longer matches it.
        progress("Saving backup…")
        val backup: File = try { files.saveBackup(snapshot) } catch (e: IOException) {
            return@whileBusy WriteResult(emptyList(), null, e.message ?: "Backup didn't save")
        }
        var writeError: String? = null
        try {
            session.writeChannels(snapshot.firmware, before, after) { i, n -> progress("Writing the RT-950… ${i * 100 / n}%") }
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            writeError = e.message ?: "The write stopped."
            if (!session.writeAttempted) return@whileBusy WriteResult(
                changes.map { SlotResult(it.group, it.slot, false, "not written") }, backup,
                "$writeError Your edits are kept; the backup is ${backup.name}.")
        }
        // The last ACK or the end command can be followed by a radio reset. Check on a new link.
        progress("Reconnecting to check what was written…")
        val wrong = try {
            session.verifyAfterRestart(after, blockOf.values.distinct())
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            return@whileBusy WriteResult(changes.map { SlotResult(it.group, it.slot, false, "couldn't check") }, backup,
                "The radio may have written the channels, but couldn't be checked: ${e.message}. Read the radio again before retrying. Backup: ${backup.name}.")
        }
        val results = changes.map { c ->
            val bad = blockOf.getValue(c) in wrong
            SlotResult(c.group, c.slot, !bad, if (bad) "read-back didn't match" else "written")
        }
        val error = when {
            results.any { !it.ok } -> "Some channels didn't read back as written."
            wrong.isNotEmpty() -> "Channels next to the ones written read back differently. Read the radio and compare with the backup."
            else -> null
        }
        WriteResult(results, backup, error, if (writeError != null && error == null) "The radio restarted; read-back confirmed the changes." else RT_AFTER_WRITE)
    }
}
