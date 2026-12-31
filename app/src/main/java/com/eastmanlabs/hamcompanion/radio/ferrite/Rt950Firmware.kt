package com.eastmanlabs.hamcompanion.radio.ferrite

import android.content.Context
import com.eastmanlabs.hamcompanion.radio.ChannelProgrammer
import com.eastmanlabs.hamcompanion.radio.RadioError
import com.eastmanlabs.hamcompanion.radio.RadioFiles
import com.eastmanlabs.hamcompanion.radio.RadioModel
import com.eastmanlabs.hamcompanion.radio.RadioSnapshot
import com.eastmanlabs.hamcompanion.radio.WriteResult
import com.eastmanlabs.hamcompanion.radio.rt950.Rt950Port
import com.eastmanlabs.hamcompanion.staging.SlotChange
import kotlinx.coroutines.CancellationException

const val FW_FERRITE = "ferrite"
const val FW_STOCK = "stock"

/** Which firmware each RT-950 (by Bluetooth address) answered with last time. */
interface FirmwareMemory {
    fun get(address: String): String?
    fun set(address: String, firmware: String?)
}

class Rt950Prefs(ctx: Context) : FirmwareMemory {
    private val p = ctx.getSharedPreferences("rt950", Context.MODE_PRIVATE)
    override fun get(address: String) = p.getString("fw:$address", null)
    override fun set(address: String, firmware: String?) {
        p.edit().apply { putString("fw:$address", firmware); if (firmware == FW_STOCK) remove("flavour:$address") }.apply()
    }

    /** The Ferrite build each RT-950 last answered as ([HIRAM], [HIRAM_APRS]); empty for standard Ferrite, null if it never answered. */
    fun flavour(address: String): String? = p.getString("flavour:$address", null)
    fun setFlavour(address: String, flavour: String) { p.edit().putString("flavour:$address", flavour).apply() }

    /** The APRS record to put back after a Winlink session, kept across app restarts. */
    val aprsRestore = object : AprsRestoreMemory {
        override fun get(address: String) = p.getString("aprs:$address", null)?.chunked(2)?.map { it.toInt(16).toByte() }?.toByteArray()
        override fun set(address: String, rec: ByteArray?) {
            p.edit().apply { if (rec == null) remove("aprs:$address") else putString("aprs:$address", rec.joinToString("") { "%02x".format(it) }) }.commit()
        }
    }
}

/** Writes one zone record (after the screen's confirm) and returns the snapshot with it. */
/** Slot read and tune (Ferrite only). */
interface SlotTuner {
    suspend fun slots(): List<FerriteSlot>
    suspend fun tune(slot: Int, hz: Long): FerriteSlot
}

/** The slots as last read or tuned, for the Tune card and the call log. */
object FerriteSlots { val last = kotlinx.coroutines.flow.MutableStateFlow<List<FerriteSlot>>(emptyList()) }

interface ZoneWriter {
    suspend fun writeZone(snapshot: RadioSnapshot, zone: FerriteZone): RadioSnapshot
    /** Removes a zone, with its channels or leaving them in no zone. Returns the updated snapshot. */
    suspend fun deleteZone(snapshot: RadioSnapshot, zone: Int, deleteChannels: Boolean, progress: (String) -> Unit = {}): RadioSnapshot
}

/**
 * True if a Ferrite HELLO is answered on [port] (a link opened without the stock FF31 unlock), including when the
 * radio wants its PIN; no PIN is sent. A stock radio ignores the frame.
 */
suspend fun probeFerrite(port: Rt950Port, quietMs: Long = 2_500): Boolean = try {
    FerriteSession(port, askPin = { null }, quietMs = quietMs).hello(); true
} catch (e: CancellationException) { throw e } catch (e: RadioError) {
    !(e.message ?: "").contains("didn't answer") && e.message != "The radio dropped the Bluetooth link."
} finally { (port as? AutoCloseable)?.close() }

/** An RT-950 Pro on either firmware: reads with the one it remembers (or detects), writes with the one the snapshot came from. */
class Rt950Auto(
    private val address: String,
    private val memory: FirmwareMemory,
    private val probeFerrite: suspend () -> Boolean,
    private val ferrite: () -> FerriteProgrammer,
    private val stock: () -> ChannelProgrammer,
) : ChannelProgrammer, ZoneWriter, SlotTuner, Js8Radio {
    /** The programmer held from [js8Open] until [js8Close]. Each [ferrite] call opens a new Bluetooth link. */
    private var js8Live: Js8Radio? = null

    private suspend fun ferriteForJs8(): Js8Radio {
        js8Live?.let { return it }
        // A remembered "stock" answer is checked again: the radio may have been flashed to Hiram since.
        if (memory.get(address) != FW_FERRITE) {
            if (!probeFerrite()) {
                memory.set(address, FW_STOCK)
                throw RadioError("JS8 needs Hiram firmware, which answers over Bluetooth the way Ferrite does.")
            }
            memory.set(address, FW_FERRITE)
        }
        return ferrite()
    }

    override suspend fun js8Open() {
        if (js8Live != null) throw RadioError("JS8 is already open.")
        val radio = ferriteForJs8()
        radio.js8Open()
        js8Live = radio
    }
    private fun live() = js8Live ?: throw RadioError("Watch JS8 first.")
    override suspend fun js8Snapshot() = live().js8Snapshot()
    override suspend fun js8OpenMode() = live().js8OpenMode()
    override suspend fun js8Send(text: String) = live().js8Send(text)
    override suspend fun js8Answer(index: Int) = live().js8Answer(index)
    override suspend fun js8Cq() = live().js8Cq()
    override suspend fun js8Halt() = live().js8Halt()
    override suspend fun js8Band(index: Int) = live().js8Band(index)
    override suspend fun js8Close() {
        val radio = js8Live
        js8Live = null
        radio?.js8Close()
    }

    private fun tuner(): FerriteProgrammer =
        if (memory.get(address) == FW_FERRITE) ferrite() else throw RadioError("Tuning needs the Ferrite firmware.")
    override suspend fun slots() = tuner().slots()
    override suspend fun tune(slot: Int, hz: Long) = tuner().tune(slot, hz)

    override suspend fun readAll(progress: (String) -> Unit): RadioSnapshot {
        val remembered = memory.get(address)
        val fw = remembered ?: run { progress("Checking the radio's firmware…"); if (probeFerrite()) FW_FERRITE else FW_STOCK }
        try {
            val s = (if (fw == FW_FERRITE) ferrite() else stock()).readAll(progress)
            memory.set(address, fw)
            return s
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            if (remembered != null && (e as? RadioError)?.status != com.eastmanlabs.hamcompanion.radio.RADIO_BUSY) memory.set(address, null) // maybe reflashed: detect again next time
            throw e
        }
    }

    override suspend fun write(snapshot: RadioSnapshot, changes: List<SlotChange>, files: RadioFiles, progress: (String) -> Unit): WriteResult =
        (if (snapshot.model == RadioModel.Ferrite) ferrite() else stock()).write(snapshot, changes, files, progress)

    override suspend fun writeZone(snapshot: RadioSnapshot, zone: FerriteZone) = ferrite().writeZone(snapshot, zone)
    override suspend fun deleteZone(snapshot: RadioSnapshot, zone: Int, deleteChannels: Boolean, progress: (String) -> Unit) =
        ferrite().deleteZone(snapshot, zone, deleteChannels, progress)
}
