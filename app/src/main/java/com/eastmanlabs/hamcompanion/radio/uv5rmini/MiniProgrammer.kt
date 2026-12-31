package com.eastmanlabs.hamcompanion.radio.uv5rmini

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

const val MINI_AFTER_WRITE = "The radio may restart. On stock firmware, turn MENU → Wireless CPS ON again before the next read or write."

class MiniProgrammer(
    private val port: MiniPort,
    private val address: String,
    private val busy: MutableStateFlow<String?>,
    private val now: () -> Long = System::currentTimeMillis,
) : ChannelProgrammer {
    private val session = MiniSession(port)

    private suspend fun <T> whileBusy(what: String, block: suspend () -> T): T =
        busy.holding(what) { try { block() } finally { (port as? AutoCloseable)?.close() } }

    override suspend fun readAll(progress: (String) -> Unit): RadioSnapshot = whileBusy("reading radio") {
        val began = now()
        val (model, image) = session.readAll { i, n -> if (i % 8 == 0 || i == n) progress("Reading the UV-5R Mini… ${i * 100 / n}%") }
        port.log("Read in ${(now() - began) / 1000} s")
        miniSnapshot(address, model, image, now())
    }

    override suspend fun write(snapshot: RadioSnapshot, changes: List<SlotChange>, files: RadioFiles, progress: (String) -> Unit): WriteResult = whileBusy("writing radio") {
        if (changes.isEmpty()) return@whileBusy WriteResult(emptyList(), null, null)
        val image = snapshot.image ?: return@whileBusy WriteResult(emptyList(), null, "Read the radio first; nothing was written.")
        if (image.size != MINI_IMAGE) return@whileBusy WriteResult(emptyList(), null, "This backup isn't a UV-5R Mini image; nothing was written.")
        val before = image.copyOf()
        val after = before.copyOf()
        for (c in changes) {
            val ch = c.after as? MiniChannel ?: return@whileBusy WriteResult(emptyList(), null, "These changes aren't for the UV-5R Mini; nothing was written.")
            if (ch.index !in 0 until MINI_CHANNELS) return@whileBusy WriteResult(emptyList(), null, "Channel ${ch.index + 1} isn't on this radio; nothing was written.")
            ch.bytes.copyInto(after, ch.index * MINI_CH_SIZE)
        }
        val blockOf = changes.associateWith { (it.after as MiniChannel).index * MINI_CH_SIZE / MINI_WRITE_BLOCK * MINI_WRITE_BLOCK }
        progress("Saving backup…")
        val backup: File = try { files.saveBackup(snapshot) } catch (e: IOException) {
            return@whileBusy WriteResult(emptyList(), null, e.message ?: "Backup didn't save")
        }
        var writeError: String? = null
        val began = now()
        val report = { i: Int, n: Int -> progress("Writing the UV-5R Mini… ${i * 100 / n}%") }
        try {
            session.write(before, after, report)
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            writeError = e.message ?: "The write stopped."
            if (!session.writeAttempted) return@whileBusy WriteResult(
                changes.map { SlotResult(it.group, it.slot, false, "not written") }, backup,
                "$writeError Your edits are kept; the backup is ${backup.name}.")
        }
        val blocks = blockOf.values.distinct()
        val wrong = try {
            if (port.inPlace) {
                progress("Checking what was written…")
                val missed = session.verifyNow(after, blocks)
                if (missed.isEmpty()) missed else {
                    // Firmware that saves only a complete upload after all.
                    port.log("${missed.size} blocks weren't saved; sending everything")
                    session.writeChannels(before, after, report)
                    session.verifyAfterRestart(after, blocks)
                }
            } else {
                progress("Reconnecting to check what was written…")
                session.verifyAfterRestart(after, blocks)
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            return@whileBusy WriteResult(changes.map { SlotResult(it.group, it.slot, false, "couldn't check") }, backup,
                "The radio may have written the channels, but couldn't be checked: ${e.message}. Read the radio again before retrying. Backup: ${backup.name}.")
        }
        port.log("Written and checked in ${(now() - began) / 1000} s")
        val results = changes.map { c ->
            val bad = blockOf.getValue(c) in wrong
            SlotResult(c.group, c.slot, !bad, if (bad) "read-back didn't match" else "written")
        }
        val error = when {
            results.any { !it.ok } -> "Some channels didn't read back as written."
            wrong.isNotEmpty() -> "Channels next to the ones written read back differently. Read the radio and compare with the backup."
            else -> null
        }
        WriteResult(results, backup, error,
            if (writeError != null && error == null) "The radio restarted; read-back confirmed the changes."
            else if (port.inPlace) null else MINI_AFTER_WRITE,
            if (error == null) miniApplied(snapshot, changes) else null)
    }
}
