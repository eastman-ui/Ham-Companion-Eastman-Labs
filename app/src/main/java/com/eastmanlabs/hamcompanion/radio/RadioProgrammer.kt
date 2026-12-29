package com.eastmanlabs.hamcompanion.radio

import com.eastmanlabs.hamcompanion.staging.SlotChange
import kotlinx.coroutines.delay
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

private const val SWITCH_POLL_MS = 400L
private const val SWITCH_POLLS = 16
private const val DEFAULT_CHANNELS = 30

internal fun switchBackNote(start: Int) = "The radio didn't switch back to group ${start + 1} — switch it back on the radio."

/** Reads and writes channels over [link]. Always leaves the radio on the group it started on. */
class RadioProgrammer(
    internal val link: RadioLink,
    private val address: String,
    private val busy: MutableStateFlow<String?>,
    private val now: () -> Long = System::currentTimeMillis,
) : ChannelProgrammer {
    override suspend fun readAll(progress: (String) -> Unit): RadioSnapshot = whileBusy("reading radio") { readAllNow(progress) }
    override suspend fun write(snapshot: RadioSnapshot, changes: List<SlotChange>, files: RadioFiles, progress: (String) -> Unit): WriteResult =
        writeUvPro(snapshot, changes, files, progress)

    /** Full read without touching [busy]; callers hold it. */
    internal suspend fun readAllNow(progress: (String) -> Unit): RadioSnapshot {
        val info = decodeDevInfo(link.call(encodeGetDevInfo(), REPLY_DEV_INFO)) ?: throw RadioError("Unexpected device info reply")
        val start = currentGroup()
        val bands = decodeTxBands(link.call(encodeReadFreqRange(), REPLY_FREQ_RANGE)).orEmpty()
        val count = info.channelCount.takeIf { it > 0 } ?: DEFAULT_CHANNELS
        val notes = mutableListOf<String>()
        val groups = mutableListOf<RadioGroup>()
        var writable = true
        val indices = if (start == null) {
            notes += "The radio doesn't report its group, so only the current group was read."
            listOf(0)
        } else (0 until maxOf(1, info.groupCount)).toList()
        try {
            for (g in indices) {
                progress("Reading group ${g + 1} of ${indices.size}…")
                if (start != null && !switchTo(g)) { notes += "The radio didn't switch to group ${g + 1}; it was skipped."; writable = false; continue }
                val name = if (start == null) "Current group"
                    else decodeRegionName(link.call(encodeReadRegionName(g), REPLY_REGION_NAME)) ?: "Group ${g + 1}"
                val channels = (0 until count).map { i ->
                    val raw = link.call(encodeReadRfCh(i), REPLY_READ_RF_CH)
                    val body = raw.copyOfRange(minOf(5, raw.size), raw.size)
                    val ch = decodeReadRfCh(raw)
                    if (ch == null || !ch.encode().contentEquals(body)) {
                        writable = false
                        notes += "Group ${g + 1} channel ${i + 1} couldn't be decoded exactly — writing is off for this radio."
                    }
                    // Best effort for display only; writing is off whenever this path is taken.
                    ch ?: body.takeIf { it.size >= RF_CH_LEN }?.let { decodeRfChannel(it.copyOf(RF_CH_LEN)) }
                        ?: RfChannel(i, 0, 0, 0, 0, 0, 0, 0, 0, ByteArray(10), null)
                }
                groups += RadioGroup(if (start == null) 0 else g, name, channels)
            }
        } finally {
            if (start != null && !restoreGroup(start)) notes += switchBackNote(start)
        }
        return RadioSnapshot(address, info.firmware, groups, start ?: 0, bands, now(), writable && start != null, notes)
    }

    /** Puts the radio back on [start], even if the caller was cancelled. False if the radio didn't confirm. */
    internal suspend fun restoreGroup(start: Int): Boolean =
        withContext(NonCancellable) { runCatching { switchTo(start) }.getOrDefault(false) }

    internal suspend fun currentGroup(): Int? = decodeHtStatus(link.call(encodeGetHtStatus(), REPLY_HT_STATUS))?.currentGroup

    /** SET_REGION has no reply; the switch counts only once GET_HT_STATUS reports [group]. */
    internal suspend fun switchTo(group: Int): Boolean {
        if (currentGroup() == group) return true
        link.send(encodeSetRegion(group))
        repeat(SWITCH_POLLS) {
            delay(SWITCH_POLL_MS)
            if (currentGroup() == group) return true
        }
        return false
    }

    internal suspend fun <T> whileBusy(what: String, block: suspend () -> T): T {
        busy.value = what
        try { return block() } finally { busy.value = null }
    }
}
