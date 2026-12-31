package com.eastmanlabs.hamcompanion.radio.dm32

import com.eastmanlabs.hamcompanion.radio.ChannelProgrammer
import com.eastmanlabs.hamcompanion.radio.RadioError
import com.eastmanlabs.hamcompanion.radio.RadioFiles
import com.eastmanlabs.hamcompanion.radio.RadioLog
import com.eastmanlabs.hamcompanion.radio.RadioSnapshot
import com.eastmanlabs.hamcompanion.radio.WriteResult
import com.eastmanlabs.hamcompanion.radio.holding
import com.eastmanlabs.hamcompanion.staging.SlotChange
import com.eastmanlabs.hamcompanion.winlink.CABLE_IN_USE
import com.eastmanlabs.hamcompanion.winlink.RadioCable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import java.io.IOException

/** Stands in for a Bluetooth address: a radio on a cable has none. */
const val DM32_ADDRESS = "cable"

/** The DM-32UV over its programming cable, on Baofeng's firmware, RadioFoundry or WaveX. */
class Dm32Programmer(private val open: () -> RadioCable, private val busy: MutableStateFlow<String?>) : ChannelProgrammer {
    override suspend fun readAll(progress: (String) -> Unit): RadioSnapshot = busy.holding("reading radio") {
        withContext(Dispatchers.IO) {
            if (!CABLE_IN_USE.compareAndSet(false, true)) throw RadioError("Winlink or JS8 is using the USB cable. Stop it first.")
            val began = System.currentTimeMillis()
            try {
                open().use { cable ->
                    val (firmware, image) = Dm32Session(Dm32Line(cable, RadioLog::add), RadioLog::note).read(progress)
                    RadioLog.note("Read $firmware in ${(System.currentTimeMillis() - began) / 1000} s")
                    dm32Snapshot(DM32_ADDRESS, firmware, image, System.currentTimeMillis())
                }
            } catch (e: IOException) {
                throw RadioError(e.message.orEmpty().replaceFirstChar { it.uppercase() }.trimEnd('.') + ".")
            } finally { CABLE_IN_USE.set(false) }
        }
    }

    override suspend fun write(snapshot: RadioSnapshot, changes: List<SlotChange>, files: RadioFiles, progress: (String) -> Unit) = WriteResult(emptyList(), null, DM32_READ_ONLY)
}
