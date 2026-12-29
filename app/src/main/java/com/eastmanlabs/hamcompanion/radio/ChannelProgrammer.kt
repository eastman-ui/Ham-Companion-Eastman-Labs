package com.eastmanlabs.hamcompanion.radio

import com.eastmanlabs.hamcompanion.staging.SlotChange

/** Reads and writes one radio's channels; one per radio model. */
interface ChannelProgrammer {
    suspend fun readAll(progress: (String) -> Unit = {}): RadioSnapshot
    suspend fun write(snapshot: RadioSnapshot, changes: List<SlotChange>, files: RadioFiles, progress: (String) -> Unit = {}): WriteResult
}
