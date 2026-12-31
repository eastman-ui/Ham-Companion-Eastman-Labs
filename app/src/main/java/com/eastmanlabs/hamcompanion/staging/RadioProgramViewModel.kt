package com.eastmanlabs.hamcompanion.staging

import com.eastmanlabs.hamcompanion.radio.ferrite.FE_ZONE_MAX
import com.eastmanlabs.hamcompanion.radio.ferrite.FerriteZone
import com.eastmanlabs.hamcompanion.radio.ferrite.ZoneWriter
import com.eastmanlabs.hamcompanion.radio.ferrite.ferriteRecords
import com.eastmanlabs.hamcompanion.radio.ferrite.WaitingChoice
import com.eastmanlabs.hamcompanion.radio.ferrite.WaitingMessage
import com.eastmanlabs.hamcompanion.radio.ferrite.WaitingMessages
import com.eastmanlabs.hamcompanion.radio.ferrite.newFerriteZone
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.eastmanlabs.hamcompanion.export.Channel
import com.eastmanlabs.hamcompanion.radio.ChannelProgrammer
import com.eastmanlabs.hamcompanion.radio.LinkState
import com.eastmanlabs.hamcompanion.radio.RadioModel
import com.eastmanlabs.hamcompanion.radio.RadioError
import com.eastmanlabs.hamcompanion.radio.rt950.rt950Applied
import com.eastmanlabs.hamcompanion.radio.renameGroup
import com.eastmanlabs.hamcompanion.radio.RadioFiles
import com.eastmanlabs.hamcompanion.radio.RadioLink
import com.eastmanlabs.hamcompanion.radio.RadioProgrammer
import com.eastmanlabs.hamcompanion.radio.RadioSnapshot
import com.eastmanlabs.hamcompanion.radio.WriteResult
import com.eastmanlabs.hamcompanion.radio.restoreChanges
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Radio tab: read the radio, place staged stations into slots, review, write, restore. */
class RadioProgramViewModel(
    private val link: RadioLink,
    private val files: RadioFiles,
    private val staging: StagingViewModel,
    private val busy: MutableStateFlow<String?>,
    private val keepLinkOpen: () -> Boolean,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val model: MutableStateFlow<RadioModel> = MutableStateFlow(RadioModel.UvPro),
    private val rt950: (address: String, askPin: suspend () -> String?) -> ChannelProgrammer = { _, _ -> error("RT-950 isn't set up") },
    private val mini: (address: String) -> ChannelProgrammer = { error("UV-5R Mini isn't set up") },
    private val dm32: () -> ChannelProgrammer = { error("DM-32UV isn't set up") },
    /** Lets go of the APRS link before JS8 opens its own connection. */
    private val beforeJs8: suspend () -> Unit = {},
    /** The radio's own unsent messages, which it may transmit once the APRS link lets go. */
    private val waitingMessages: WaitingMessages? = null,
    /** True if the saved RT-950 last answered as Ferrite or Hiram, whose zones hold more. */
    private val rt950Ferrite: () -> Boolean = { false },
) : ViewModel() {
    val radioModel: StateFlow<RadioModel> = model.asStateFlow()
    private val _snapshot = MutableStateFlow<RadioSnapshot?>(null)
    val snapshot: StateFlow<RadioSnapshot?> = _snapshot.asStateFlow()
    /** False once the radio that was read stops answering. Its channels are hidden, not dropped, so planned changes survive. */
    val reachable = MutableStateFlow(true)
    private val _changes = MutableStateFlow<List<SlotChange>>(emptyList())
    val changes: StateFlow<List<SlotChange>> = _changes.asStateFlow()
    private val _restoring = MutableStateFlow(false)
    val restoring: StateFlow<Boolean> = _restoring.asStateFlow()
    private val _pendingOld = MutableStateFlow<Pair<Int, Int>?>(null)
    val pendingOld: StateFlow<Pair<Int, Int>?> = _pendingOld.asStateFlow()
    private val _result = MutableStateFlow<WriteResult?>(null)
    val result: StateFlow<WriteResult?> = _result.asStateFlow()
    private val _needsRead = MutableStateFlow(false)
    val needsRead: StateFlow<Boolean> = _needsRead.asStateFlow()
    private val _backups = MutableStateFlow<List<File>>(emptyList())
    val backups: StateFlow<List<File>> = _backups.asStateFlow()
    val selectedGroup = MutableStateFlow(0)
    val selectedStaged = MutableStateFlow<Int?>(null)
    val message = MutableStateFlow<String?>(null)
    val progress = MutableStateFlow<String?>(null)
    val busyText: StateFlow<String?> = busy
    private val _working = MutableStateFlow(false)
    /** True from the tap until the read/write finishes, including connecting. */
    val working: StateFlow<Boolean> = _working.asStateFlow()

    private val _placedAt = MutableStateFlow<Map<Channel, Pair<Int, Int>>>(emptyMap())
    /** Where each staged station is planned to go (group, slot). */
    val placedAt: StateFlow<Map<Channel, Pair<Int, Int>>> = _placedAt.asStateFlow()

    /** Staged station names by list index, for the "Tap a channel for …" hint. */
    val stagedNames: StateFlow<List<String>> = staging.items.map { l -> l.map { it.channel.name } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    var plan: ChannelPlan? = null; private set
    private val placed = mutableMapOf<Pair<Int, Int>, Channel>()

    init {
        viewModelScope.launch {
            // Channels show only after a read in this session: a saved list may not match what is on the radio now.
            _backups.value = withContext(io) { files.backups() }
        }
    }

    /** Slots A/B/C of a Ferrite radio, as last read or tuned. */
    val slots: StateFlow<List<com.eastmanlabs.hamcompanion.radio.ferrite.FerriteSlot>> = com.eastmanlabs.hamcompanion.radio.ferrite.FerriteSlots.last
    /** The active slot's frequency in MHz, from the last read or tune; null if unknown. */
    val lastKnownMhz: StateFlow<Double?> = slots.map { l -> l.firstOrNull { it.active }?.let { it.hz / 1e6 } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _js8 = MutableStateFlow<com.eastmanlabs.hamcompanion.radio.ferrite.Js8Snapshot?>(null)
    /** Decoded JS8 lines while [js8Watching]. */
    val js8: StateFlow<com.eastmanlabs.hamcompanion.radio.ferrite.Js8Snapshot?> = _js8.asStateFlow()
    private val _js8Watching = MutableStateFlow(false)
    val js8Watching: StateFlow<Boolean> = _js8Watching.asStateFlow()
    private var js8Job: Job? = null
    private var js8Link: com.eastmanlabs.hamcompanion.radio.ferrite.Js8Radio? = null
    private val js8Queue = ArrayDeque<String>()
    private var js8SawTx = false
    private var js8Parts = 0

    /** Holds the RT-950 and shows JS8 activity. Opening JS8 does not transmit. */
    fun js8Watch(address: String) {
        if (model.value != RadioModel.Rt950) { message.value = "JS8 needs the RT-950 on Hiram firmware."; return }
        if (_js8Watching.value || _working.value || busy.value != null) {
            message.value = "The radio is busy — wait for the current read or write to finish."
            return
        }
        _js8Watching.value = true
        message.value = null
        progress.value = "Opening JS8…"
        js8Job = viewModelScope.launch {
            try {
                if (!clearToLetGo()) return@launch
                // Claim the radio before connecting. APRS holds the RT-950 link until this is set, and the
                // radio only talks to one Bluetooth connection at a time.
                if (!busy.compareAndSet(null, "JS8")) throw RadioError("The radio is busy — wait for the current read or write to finish.")
                beforeJs8()
                val radio = programmer(address) as? com.eastmanlabs.hamcompanion.radio.ferrite.Js8Radio
                    ?: throw RadioError("JS8 needs the RT-950 on Hiram firmware.")
                js8Link = radio
                radio.js8Open()
                radio.js8OpenMode()
                progress.value = null
                while (isActive) {
                    val snap = radio.js8Snapshot()
                    _js8.value = snap
                    if (snap.stage.isNotEmpty() && snap.stage != "idle") js8SawTx = true
                    if (js8Queue.isNotEmpty() && js8SawTx && snap.stage == "idle") {
                        val next = js8Queue.removeFirst()
                        radio.js8Send(next)
                        js8SawTx = false
                        val left = js8Queue.size
                        message.value = if (left == 0) "Last JS8 part armed." else "JS8 part armed, $left left."
                    }
                    delay(1_500)
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                message.value = e.message ?: "Something went wrong talking to the radio."
            } finally {
                progress.value = null
                withContext(NonCancellable) { runCatching { js8Link?.js8Close() } }
                busy.compareAndSet("JS8", null)
                js8Link = null
                js8Queue.clear(); js8SawTx = false; js8Parts = 0
                _js8.value = null
                _js8Watching.value = false
            }
        }
    }

    fun js8Stop() { js8Job?.cancel() }

    /** Arms the typed text. The screen confirms first. Each 13-character part goes out on its own 15-second slot. */
    fun js8Send(text: String) = js8Do {
        val chunks = com.eastmanlabs.hamcompanion.radio.ferrite.js8Chunks(text)
        if (chunks.isEmpty()) throw RadioError("Type a JS8 message first.")
        js8Queue.clear()
        js8Queue.addAll(chunks.drop(1))
        js8Parts = chunks.size
        js8SawTx = false
        it.js8Send(chunks.first())
        message.value = if (chunks.size == 1) "JS8 message armed. The radio transmits on the next 15-second slot."
            else "JS8 part 1 of ${chunks.size} armed. The rest follow on later 15-second slots."
    }

    /** Changes the JS8 dial. Does not transmit, and stops a transmission already running. */
    fun js8Band(index: Int) = js8Do {
        val hz = it.js8Band(index)
        message.value = "JS8 dial ${"%.3f".format(java.util.Locale.US, hz / 1e6)} MHz."
        _js8.value = it.js8Snapshot()
    }

    fun js8Answer(index: Int) = js8Do {
        it.js8Answer(index)
        message.value = "JS8 answer armed. The radio transmits on the next 15-second slot."
    }

    fun js8Cq() = js8Do {
        it.js8Cq()
        message.value = "JS8 CQ armed. The radio transmits on the next 15-second slot."
    }

    /** Stops a JS8 transmission. Key 0 only does that while the JS8 screen is open. */
    fun js8Halt() = js8Do {
        js8Queue.clear(); js8SawTx = false
        it.js8Halt()
        message.value = "JS8 transmission stopped."
    }

    private fun js8Do(block: suspend (com.eastmanlabs.hamcompanion.radio.ferrite.Js8Radio) -> Unit) {
        val radio = js8Link
        if (!_js8Watching.value || radio == null) { message.value = "Watch JS8 first."; return }
        viewModelScope.launch {
            try { block(radio) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                message.value = e.message ?: "Something went wrong talking to the radio."
            }
        }
    }

    /** Tunes slot A/B/C to [mhzText] MHz (VFO). Doesn't transmit. */
    fun tune(address: String, slot: Int, mhzText: String) {
        if (model.value != RadioModel.Rt950) { message.value = "Tuning needs the RT-950 Pro on Ferrite."; return }
        val mhz = mhzText.trim().toDoubleOrNull()
        if (mhz == null || mhz <= 0 || mhz > 1300) { message.value = "Type a frequency in MHz."; return } // also keeps hz/10 inside the SLOT u32
        op(address) {
            val t = programmer(address) as? com.eastmanlabs.hamcompanion.radio.ferrite.SlotTuner ?: throw RadioError("Tuning needs the RT-950 Pro on Ferrite.")
            t.tune(slot, Math.round(mhz * 1e6))
        }
    }

    fun read(address: String) = op(address) {
        val s = programmer(address).readAll { progress.value = it }
        withContext(io) { files.saveSnapshot(s); files.saveBackup(s) }
        _backups.value = withContext(io) { files.backups() }
        setSnapshot(s)
    }

    private fun programmer(address: String): ChannelProgrammer = when (model.value) {
        RadioModel.Rt950 -> rt950(address, ::askPin)
        RadioModel.Uv5rMini -> mini(address)
        RadioModel.Dm32 -> dm32()
        else -> RadioProgrammer(link, address, busy)
    }

    private val _pinRequest = MutableStateFlow(false)
    /** True while a Ferrite radio waits for its Bluetooth PIN; answer with [answerPin]. */
    val pinRequest: StateFlow<Boolean> = _pinRequest.asStateFlow()
    private var pinAnswer: kotlinx.coroutines.CompletableDeferred<String?>? = null

    /** Asks the screen for the PIN; it passes straight to the radio session and is never saved. */
    private suspend fun askPin(): String? {
        val d = kotlinx.coroutines.CompletableDeferred<String?>().also { pinAnswer = it }
        _pinRequest.value = true
        try { return d.await() } finally { _pinRequest.value = false; pinAnswer = null }
    }

    /** The PIN typed on the screen, or null to give up. */
    fun answerPin(pin: String?) { pinAnswer?.complete(pin) }

    private val _waitingRequest = MutableStateFlow<List<WaitingMessage>?>(null)
    /** Messages the radio may transmit if the app goes on (empty: the check failed); answer with [answerWaiting]. Null when nothing is asked. */
    val waitingRequest: StateFlow<List<WaitingMessage>?> = _waitingRequest.asStateFlow()
    private var waitingAnswer: kotlinx.coroutines.CompletableDeferred<WaitingChoice>? = null

    fun answerWaiting(choice: WaitingChoice) { waitingAnswer?.complete(choice) }

    /** Call before anything that closes the APRS link. False when the user chose not to go on. */
    private suspend fun clearToLetGo(): Boolean {
        val source = waitingMessages ?: return true
        val list = try { source.waitingMessages().ifEmpty { return true } }
            catch (e: CancellationException) { throw e } catch (e: Exception) { com.eastmanlabs.hamcompanion.radio.RadioLog.note("Waiting messages: ${e.message}"); emptyList() }
        val d = kotlinx.coroutines.CompletableDeferred<WaitingChoice>().also { waitingAnswer = it }
        _waitingRequest.value = list
        val choice = try { d.await() } finally { _waitingRequest.value = null; waitingAnswer = null }
        if (choice == WaitingChoice.Cancel) { message.value = "Cancelled. The radio wasn't read or changed."; return false }
        if (choice == WaitingChoice.Stop) source.stopMessages(list)
        // Something else, such as Winlink, may have taken the radio while the question was open.
        if (busy.value != null) throw RadioError("The radio is busy — wait for the current read or write to finish.")
        return true
    }

    /** Switches radios; a plan made for the other radio can't carry over. [another]: a different radio, even of the same kind. */
    fun selectModel(m: RadioModel, another: Boolean = false, wasNamed: String? = null) {
        if (m == model.value && !another || _working.value) return
        js8Stop()
        val dropped = _changes.value.isNotEmpty()
        val was = model.value
        model.value = m
        setSnapshot(null)
        message.value = if (dropped) "Changes for ${wasNamed ?: was.label} were dropped." else null
        _needsRead.value = false
    }

    /** Plans a new name for what this slot holds; written with the other changes. */
    fun renameSlot(group: Int, slot: Int, name: String) {
        val p = plan ?: return
        if (_restoring.value) { message.value = "Write or cancel the restore first."; return }
        p.rename(group, slot, name).onFailure { message.value = it.message }.onSuccess { message.value = null }
        refresh()
    }

    /** Plans a hand-entered channel for this slot (edit or add); written with the other changes. */
    fun editSlot(group: Int, slot: Int, name: String, rxMhz: Double, offsetMhz: Double, tone: String, gmrsTx: Boolean = false, dmr: com.eastmanlabs.hamcompanion.station.DmrTarget? = null, rxOnly: Boolean = false) {
        val p = plan ?: return
        if (_restoring.value) { message.value = "Write or cancel the restore first."; return }
        p.edit(group, slot, name, rxMhz, offsetMhz, tone, gmrsTx, dmr, rxOnly).onFailure { message.value = it.message }.onSuccess { message.value = null }
        refresh()
    }

    /** Adds an empty zone to a Ferrite radio straight away (after the screen's confirm) and reads it back. */
    fun addZone(address: String, name: String) {
        val s = _snapshot.value ?: return
        if (s.model != RadioModel.Ferrite) return
        if (s.address != address) { message.value = "Read this radio first."; return }
        val used = ferriteRecords(s).zones.keys
        val n = (0 until FE_ZONE_MAX).firstOrNull { it !in used } ?: run { message.value = "The radio has no room for another zone."; return }
        writeZone(address, s, newFerriteZone(n, name))
    }

    private fun writeZone(address: String, s: RadioSnapshot, z: FerriteZone) {
        if (_needsRead.value) { message.value = "Read the radio again before changing zones."; return }
        if (_restoring.value) { message.value = "Write or cancel the restore first."; return }
        writeZoneNow(address, s, z)
    }

    private fun writeZoneNow(address: String, s: RadioSnapshot, z: FerriteZone) = op(address) {
        val w = programmer(address) as? ZoneWriter ?: run { message.value = "This radio can't change zones."; return@op }
        keepPlanOn(w.writeZone(s, z))
    }

    /**
     * Deletes a Ferrite zone straight away (after the screen's confirm), with a backup first. Later zones move down a number,
     * so planned changes must be written or undone before.
     */
    fun deleteZone(address: String, zone: Int, deleteChannels: Boolean) {
        val s = _snapshot.value ?: return
        if (s.model != RadioModel.Ferrite) { message.value = "This radio has a fixed set of groups, so they can only be cleared."; return }
        if (s.address != address) { message.value = "Read this radio first."; return }
        if (_needsRead.value) { message.value = "Read the radio again before changing zones."; return }
        if (_restoring.value) { message.value = "Write or cancel the restore first."; return }
        if (_changes.value.isNotEmpty()) { message.value = "Write or undo your channel changes first. Deleting a zone renumbers the ones after it."; return }
        val name = s.groups.firstOrNull { it.index == zone && zone in ferriteRecords(s).zones }?.name ?: run { message.value = "That zone isn't on the radio."; return }
        op(address) {
            val w = programmer(address) as? ZoneWriter ?: run { message.value = "This radio can't change zones."; return@op }
            withContext(io) { files.saveBackup(s) }
            _backups.value = withContext(io) { files.backups() }
            val updated = try { w.deleteZone(s, zone, deleteChannels) { progress.value = it } } catch (e: RadioError) {
                val why = e.message.orEmpty()
                throw if ("Nothing was written" in why) e
                    else RadioError("$why The zone may be partly deleted. Tap Delete zone again to finish.")
            }
            withContext(io) { files.saveSnapshot(updated) }
            setSnapshot(updated)
            // Stay where the user was: the zone that moved up into this place, or the new last one.
            val left = updated.groups.map { it.index }.filter { it != com.eastmanlabs.hamcompanion.radio.ferrite.FE_NO_ZONE }
            selectedGroup.value = left.lastOrNull { it <= zone } ?: left.firstOrNull() ?: 0
            message.value = "Deleted zone $name."
        }
    }

    private val _talkgroups = MutableStateFlow<List<com.eastmanlabs.hamcompanion.radio.dm32.Dm32Talkgroup>?>(null)
    /** The radio's talkgroup list while it's open on the screen. */
    val talkgroups: StateFlow<List<com.eastmanlabs.hamcompanion.radio.dm32.Dm32Talkgroup>?> = _talkgroups.asStateFlow()
    fun closeTalkgroups() { _talkgroups.value = null }

    /** Reads the radio and opens its talkgroup list. */
    fun openTalkgroups(address: String) = changeTalkgroups(address) { w -> w.talkgroups { progress.value = it } }

    /** Deletes [gone] straight away (after the screen's confirm), with a backup first. */
    fun deleteTalkgroups(address: String, gone: List<com.eastmanlabs.hamcompanion.radio.dm32.Dm32Talkgroup>) = changeTalkgroups(address) { w ->
        w.deleteTalkgroups(gone, files) { progress.value = it }.also { message.value = if (gone.size == 1) "Deleted ${gone[0].name}." else "Deleted ${gone.size} talkgroups." }
    }

    private fun changeTalkgroups(address: String, work: suspend (com.eastmanlabs.hamcompanion.radio.dm32.TalkgroupWriter) -> Pair<RadioSnapshot, List<com.eastmanlabs.hamcompanion.radio.dm32.Dm32Talkgroup>>) {
        _talkgroups.value = null
        if (_restoring.value) { message.value = "Write or cancel the restore first."; return }
        if (_changes.value.isNotEmpty()) { message.value = "Write or undo your channel changes first."; return }
        op(address) {
            val w = programmer(address) as? com.eastmanlabs.hamcompanion.radio.dm32.TalkgroupWriter ?: run { message.value = "The app can't change this radio's talkgroups."; return@op }
            val group = selectedGroup.value
            val (now, list) = try { work(w) } finally { _backups.value = withContext(io) { files.backups() } }
            withContext(io) { files.saveSnapshot(now) }
            setSnapshot(now)
            if (now.groups.any { it.index == group }) selectedGroup.value = group
            _talkgroups.value = list
        }
    }

    /**
     * Deletes a group on a radio with a fixed set of groups, straight away (after the screen's confirm), with a backup first:
     * later groups move up one and the last ends up empty.
     */
    fun deleteGroup(address: String, group: Int) {
        val s = _snapshot.value ?: return
        val g = s.groups.firstOrNull { it.index == group } ?: return
        if (s.model == RadioModel.Ferrite) return // deleteZone
        if (s.model == RadioModel.Dm32) { message.value = "The app can't delete this radio's zones yet."; return }
        if (s.address != address) { message.value = "Read this radio first."; return }
        if (_needsRead.value) { message.value = "Read the radio again before deleting a group."; return }
        if (_restoring.value) { message.value = "Write or cancel the restore first."; return }
        if (_changes.value.isNotEmpty()) { message.value = "Write or undo your channel changes first. Deleting a group moves the ones after it."; return }
        if (!s.writable) { message.value = "Writing is off for this radio. ${s.notes.joinToString(" ")}".trim(); return }
        if (g.channels.any { it.pinned && !it.locked && !it.isEmpty }) {
            message.value = "Some channels in this group share memory with radio settings, so the app can't delete them. Clear them on the radio itself."; return
        }
        val list = groupDeleteChanges(s, group)
        val names = if (s.model == RadioModel.UvPro) groupDeleteNames(s, group) else emptyMap()
        if (list.isEmpty() && names.isEmpty()) { message.value = "This group and the ones after it are already empty."; return }
        op(address) {
            var now = s
            if (list.isNotEmpty()) {
                val (r, updated) = writeList(address, s, list)
                if (updated == null) {
                    if (r.backup != null) {
                        _result.value = r
                        message.value = "The group may be partly deleted. Read the radio and restore the backup before you delete it again."
                    }
                    return@op
                }
                now = updated
            } else withContext(io) { files.saveBackup(s) }
            _backups.value = withContext(io) { files.backups() }
            var nameError: String? = null
            for ((i, n) in names) {
                progress.value = "Naming group ${i + 1}…"
                nameError = try { link.renameGroup(i, n) } catch (e: RadioError) { e.message ?: "radio error" }
                if (nameError != null) break
                now = now.copy(groups = now.groups.map { if (it.index == i) it.copy(name = shownName(n)) else it })
            }
            withContext(io) { files.saveSnapshot(now) }
            setSnapshot(now)
            selectedGroup.value = group // the group that moved up into this place
            val what = if (s.model == RadioModel.Uv5rMini) g.name else "${group + 1} ${g.name}"
            message.value = if (nameError == null) "Deleted group $what."
                else "Deleted group $what, but the group names didn't all move: $nameError Use Edit group → Rename group to fix them."
        }
    }

    private fun shownName(name: String) =
        name.uppercase().filter { it.code in 32..126 }.take(com.eastmanlabs.hamcompanion.station.UV_PRO_NAME_MAX).trim()

    /** Shows [updated] (same channels, new zone names) and keeps the planned changes. */
    private suspend fun keepPlanOn(updated: RadioSnapshot) {
        withContext(io) { files.saveSnapshot(updated) }
        val kept = plan?.changes.orEmpty()
        _snapshot.value = updated
        plan = ChannelPlan(updated).also { np -> kept.forEach { c -> np.restore(c) } }
        refresh()
    }

    /** Writes a UV-Pro group name straight away (after the screen's confirm) and reads it back. */
    fun renameGroup(address: String, group: Int, name: String) {
        val s = _snapshot.value ?: return
        if (s.model == RadioModel.Ferrite) {
            if (s.address != address) { message.value = "Read this radio first."; return }
            val rec = ferriteRecords(s).zones[group] ?: run { message.value = "That zone isn't on the radio."; return }
            writeZone(address, s, FerriteZone(group, rec).renamed(name)); return
        }
        if (model.value != RadioModel.UvPro) { message.value = "Zone names can't be changed on the RT-950 yet."; return }
        if (s.address != address) { message.value = "Read this radio first."; return }
        op(address) {
            val err = link.renameGroup(group, name)
            if (err != null) { message.value = err; return@op }
            val shown = shownName(name)
            keepPlanOn(s.copy(groups = s.groups.map { if (it.index == group) it.copy(name = shown) else it }))
        }
    }

    private val savedPresets = com.eastmanlabs.hamcompanion.staging.SavedPresets(files.presets)
    private val _presets = MutableStateFlow<List<PresetSet>>(emptyList())
    /** The user's own presets, offered in Add channels. */
    val presets: StateFlow<List<PresetSet>> = _presets.asStateFlow()
    private fun presetOp(done: String? = null, op: () -> List<PresetSet>) = viewModelScope.launch {
        try { _presets.value = withContext(io) { op() }; if (done != null) message.value = done }
        catch (e: java.io.IOException) { message.value = e.message ?: "Couldn't save the preset." }
    }
    init { presetOp { savedPresets.load() } }

    /** Saves [group]'s channels as they show now (only [slots], if given) under [name], for any radio. */
    fun savePreset(name: String, group: Int, slots: Set<Int>? = null) = savePreset(name, listOf(group), slots)

    /** Saves every one of [groups] in one preset, which remembers which channels were together. */
    fun savePreset(name: String, groups: Collection<Int>, slots: Set<Int>? = null) {
        val p = plan ?: return
        val parts = p.snapshot.groups.filter { it.index in groups }.map { g ->
            g to channelsToSave(g.channels.indices.filter { slots == null || it in slots }.map { p.current(g.index, it) })
        }
        val channels = parts.flatMap { it.second.channels }; val leftOut = parts.flatMap { it.second.leftOut }
        val split = parts.filter { it.second.channels.isNotEmpty() }.map { (g, saved) -> PresetGroup(groupLabel(p.snapshot, g), saved.channels.size) }
        val skipped = if (leftOut.isEmpty()) "" else " Left out: ${leftOut.joinToString("; ")}."
        if (channels.isEmpty()) { message.value = "No channels to save.$skipped"; return }
        presetOp("Saved ${channels.size} channel${if (channels.size == 1) "" else "s"} as $name. Find it in + Add channels.$skipped") { savedPresets.save(name, channels, split) }
    }

    /** Groups with something in them, as (index, name, channels), planned changes included. */
    fun filledGroups(): List<Triple<Int, String, Int>> {
        val p = plan ?: return emptyList()
        return p.snapshot.groups.map { g -> Triple(g.index, groupLabel(p.snapshot, g), g.channels.indices.count { !p.current(g.index, it).isEmpty }) }.filter { it.third > 0 }
    }

    private fun groupLabel(s: RadioSnapshot, g: com.eastmanlabs.hamcompanion.radio.RadioGroup) =
        g.name.trim().ifEmpty { "${if (s.model == RadioModel.Ferrite || s.model == RadioModel.Dm32) "Zone" else "Group"} ${g.index + 1}" }

    /**
     * Adds a preset of several groups, each to its own group's empty channels, from [start] on. What doesn't fit, or
     * everything when no radio has been read, waits in To add. Nothing is written.
     */
    fun addPreset(preset: PresetSet, start: Int) {
        if (_restoring.value) { message.value = "Write or cancel the restore first."; return }
        val first = staging.items.value.size
        staging.addAll(preset.channels)
        val p = plan ?: run {
            message.value = "Added ${preset.channels.size} to the list. To put them back in ${preset.groups.size} groups, read the radio first, then add the preset."; return
        }
        val targets = p.snapshot.groups.filter { it.index != com.eastmanlabs.hamcompanion.radio.ferrite.FE_NO_ZONE }.dropWhile { it.index != start }
        var at = first; var waiting = 0
        val done = mutableListOf<String>()
        preset.split.forEachIndexed { n, (_, channels) ->
            val g = targets.getOrNull(n); var placedHere = 0
            channels.forEach { c ->
                val free = g?.takeIf { p.blocker(c) == null }?.let { p.firstFree(it.index) }
                if (free == null) waiting++ else { place(at, g.index, free, null); placedHere++ }
                at++
            }
            if (placedHere > 0) done += "$placedHere in ${groupLabel(p.snapshot, g!!)}"
        }
        message.value = listOfNotNull(
            done.takeIf { it.isNotEmpty() }?.let { "Ready to write: ${it.joinToString()}." },
            waiting.takeIf { it > 0 }?.let { "$it didn't fit or can't go on this radio, and ${if (it == 1) "is" else "are"} still in To add." },
        ).joinToString(" ")
    }

    /** Saves channels read from a file under [name]. */
    fun importPreset(name: String, from: PresetImport) {
        presetOp("Saved ${from.summary.replaceFirst(".", " as $name.")}") { savedPresets.save(name, from.channels) }
    }

    fun deletePreset(name: String) { presetOp { savedPresets.delete(name) } }

    /** Plans every used channel in [group] as empty (locked ones are skipped). */
    fun clearGroup(group: Int) {
        val g = plan?.snapshot?.groups?.firstOrNull { it.index == group } ?: return
        clearSlots(group, g.channels.indices.filter { plan?.current(group, it)?.isEmpty == false }.toSet())
    }

    /** Clears the waiting list and its unwritten placements without touching the radio. */
    fun clearStaged() {
        if (_working.value || _restoring.value) {
            message.value = "Finish the current radio operation or restore first."
            return
        }
        plan?.let { p ->
            p.changes.filter { it.stagedIndex != null }.forEach { p.undo(it.group, it.slot) }
        }
        selectedStaged.value = null
        _pendingOld.value = null
        staging.clear()
        refresh()
    }

    fun selectStaged(i: Int) { selectedStaged.value = if (selectedStaged.value == i) null else i }

    fun tapSlot(group: Int, slot: Int) {
        val p = plan ?: return
        if (readOnly()) return
        if (_restoring.value) { message.value = "Write or cancel the restore first."; return }
        val i = selectedStaged.value ?: run { message.value = "Tap a station in To add first, then a channel."; return }
        if (p.current(group, slot).isEmpty) return place(i, group, slot, null)
        // Keep the old channel by moving it to a free slot; ask only when the group is full.
        val free = p.firstFree(group)
        if (free != null) place(i, group, slot, OldChannel.MoveTo(free)) else _pendingOld.value = group to slot
    }

    /** Plans empty channels in these slots. */
    fun clearSlots(group: Int, slots: Set<Int>) {
        val p = plan ?: return
        if (readOnly()) return
        if (_restoring.value) { message.value = "Write or cancel the restore first."; return }
        slots.forEach { p.clear(group, it); placed.remove(group to it) }
        refresh()
    }

    /** Room in [group]: from the radio's own channels once it's read, otherwise what this model holds. */
    fun room(group: Int): ZoneRoom {
        val s = _snapshot.value
        val g = s?.groups?.firstOrNull { it.index == group }
        val p = plan
        if (g == null || p == null || s.model == RadioModel.Dm32 && !s.writable) return ZoneRoom(model.value.label, zoneMax(model.value, rt950Ferrite()), null)
        val usable = g.channels.indices.filter { !g.channels[it].locked }
        val waiting = staging.items.value.count { it.channel !in _placedAt.value && p.blocker(it.channel) == null }
        val word = if (s.model == RadioModel.Ferrite || s.model == RadioModel.Dm32) "Zone" else "Group"
        return ZoneRoom("$word ${group + 1}", usable.size, (usable.count { p.current(group, it).isEmpty } - waiting).coerceAtLeast(0))
    }

    /** Puts every unplaced, allowed station (or only those in [only]) into [group]'s empty slots, in list order. */
    fun fillGroup(group: Int, only: Set<Int>? = null) {
        val p = plan ?: run { message.value = "Read the radio first."; return }
        if (readOnly()) return
        if (_restoring.value) { message.value = "Write or cancel the restore first."; return }
        val (waiting, refused) = staging.items.value.withIndex()
            .filter { (i, r) -> (only == null || i in only) && r.channel !in _placedAt.value }.partition { p.blocker(it.value.channel) == null }
        // The list doesn't mark these, so say they were passed over.
        val outside = refused.count { p.blocker(it.value.channel)!!.startsWith("Out of ") }
        val skipped = if (outside == 0) null else "$outside channel${if (outside == 1) " is" else "s are"} outside this radio's range and ${if (outside == 1) "was" else "were"} skipped."
        var left = waiting.size
        for ((i, _) in waiting) {
            val free = p.firstFree(group) ?: break
            place(i, group, free, null)
            left--
        }
        message.value = when {
            skipped != null && left == 0 -> skipped
            waiting.isEmpty() -> "Nothing left to place."
            left > 0 -> "$left station${if (left == 1) "" else "s"} didn't fit — ${groupWord(p.snapshot.model)} ${group + 1} is full." + if (skipped != null) " $skipped" else ""
            else -> null
        }
    }

    fun confirmOld(old: OldChannel) {
        val (g, s) = _pendingOld.value ?: return
        _pendingOld.value = null
        selectedStaged.value?.let { place(it, g, s, old) }
    }

    fun cancelOld() { _pendingOld.value = null }

    private fun place(i: Int, group: Int, slot: Int, old: OldChannel?) {
        val c = staging.items.value.getOrNull(i)?.channel ?: return
        plan?.place(i, c, group, slot, old)
            ?.onSuccess { placed[group to slot] = c; selectedStaged.value = null; message.value = null }
            ?.onFailure { message.value = it.message }
        refresh()
    }

    fun undo(group: Int, slot: Int) {
        if (_restoring.value) { cancelRestore(); return }
        plan?.undo(group, slot); placed.remove(group to slot)
        refresh()
    }

    /** True, with the reason on screen, for a radio the app can only read. */
    private fun readOnly(): Boolean = _snapshot.value.let { it?.model == RadioModel.Dm32 && !it.writable }.also { if (it) message.value = com.eastmanlabs.hamcompanion.radio.dm32.DM32_READ_ONLY }

    fun restore(file: File) {
        val s = _snapshot.value ?: run { message.value = "Read the radio first."; return }
        if (readOnly()) return
        viewModelScope.launch {
            val b = try { withContext(io) { files.loadBackup(file) } } catch (e: Exception) {
                message.value = "Couldn't read that backup: ${e.message}"; return@launch
            }
            if (b.address != s.address) { message.value = "That backup is from another radio."; return@launch }
            if (b.model != s.model) { message.value = "That backup is from a ${b.model.label}, so it can't be restored onto this radio."; return@launch }
            if (s.model == RadioModel.Ferrite && com.eastmanlabs.hamcompanion.radio.ferrite.ferriteZonesMoved(b, s)) {
                message.value = "The radio's zones were deleted or renumbered since that backup, so its channels would land in the wrong zones. Put the same zones back in the same order first."; return@launch
            }
            if (s.model == RadioModel.Dm32 && com.eastmanlabs.hamcompanion.radio.dm32.dm32ZonesMoved(b, s)) {
                message.value = "The radio's zones were added, deleted or renamed since that backup, so its channels could land in the wrong zones. Put the same zones back first."; return@launch
            }
            if (s.model == RadioModel.Dm32 && !b.writable) { message.value = "That backup is from other firmware, so it can't be restored onto RadioFoundry."; return@launch }
            val list = if (s.model != RadioModel.Dm32) restoreChanges(s, b) else com.eastmanlabs.hamcompanion.radio.dm32.dm32SameSize(s, b).let { now ->
                restoreChanges(now, com.eastmanlabs.hamcompanion.radio.dm32.dm32SameSize(b, now))
            }
            if (list.isEmpty()) { message.value = "The radio already matches this backup."; return@launch }
            _restoring.value = true
            _changes.value = list
        }
    }

    fun cancelRestore() { _restoring.value = false; refresh() }

    fun dismissResult() { _result.value = null }

    fun writeAll(address: String) {
        val s = _snapshot.value ?: return
        if (_needsRead.value) { message.value = "Read the radio again before writing."; return }
        val list = _changes.value
        if (list.isEmpty()) return
        if (s.address != address) { message.value = "These channels were read from a different radio. Read this radio first."; return }
        op(address) {
            val (r, updated) = writeList(address, s, list)
            _result.value = r
            if (updated == null) return@op
            staging.removeWritten(list.filter { it.stagedIndex != null }.mapNotNull { placed[it.group to it.slot] })
            withContext(io) { files.saveSnapshot(updated) }
            _backups.value = withContext(io) { files.backups() }
            setSnapshot(updated)
        }
    }

    /** Writes [list] with the needs-a-read marker around it. The snapshot is what the radio holds now, or null if the write didn't fully succeed. */
    private suspend fun writeList(address: String, s: RadioSnapshot, list: List<SlotChange>): Pair<WriteResult, RadioSnapshot?> {
        // Persist the stale marker before starting, including if the app is interrupted mid-write.
        withContext(io) { files.markNeedsRead(s.model) }
        _needsRead.value = true
        val r = programmer(address).write(s, list, files) { progress.value = it }
        if (r.backup == null) {
            withContext(io) { files.clearNeedsRead(s.model) }
            _needsRead.value = false
            message.value = r.error
            return r to null
        }
        // A failed check can follow a successful write and radio restart. Keep the plan
        // visible until a fresh read establishes the actual contents of the radio.
        if (!r.allOk) {
            _backups.value = withContext(io) { files.backups() }
            return r to null
        }
        val written = list.associateBy { it.group to it.slot }
        return r to (r.snapshot ?: when {
            s.model == RadioModel.Uv5rMini -> com.eastmanlabs.hamcompanion.radio.uv5rmini.miniApplied(s, list)
            s.image != null -> rt950Applied(s, list)
            else -> s.copy(groups = s.groups.map { g -> g.copy(channels = g.channels.mapIndexed { i, c -> written[g.index to i]?.after ?: c }) })
        })
    }

    private fun setSnapshot(s: RadioSnapshot?) {
        _needsRead.value = false
        _snapshot.value = s
        reachable.value = true
        plan = s?.let(::ChannelPlan)
        placed.clear(); _restoring.value = false; _pendingOld.value = null
        if (s != null && s.groups.none { it.index == selectedGroup.value }) selectedGroup.value = s.groups.firstOrNull()?.index ?: 0
        if (s != null && s.groups.any { it.index == s.startGroup }) selectedGroup.value = s.startGroup
        refresh()
    }

    private fun refresh() {
        if (!_restoring.value) _changes.value = plan?.changes.orEmpty()
        val live = plan?.changes.orEmpty().filter { it.stagedIndex != null }.map { it.group to it.slot }.toSet()
        placed.keys.retainAll(live)
        _placedAt.value = placed.entries.associate { (k, c) -> c to k }
    }

    /** One radio operation at a time, guarded from the tap (not from after connecting). Connects to [address] if needed. */
    override fun onCleared() { js8Stop(); super.onCleared() }

    private fun op(address: String, block: suspend () -> Unit) {
        if (_working.value || busy.value != null || _js8Watching.value) { message.value = "The radio is busy — wait for the current read or write to finish."; return }
        _working.value = true
        message.value = null
        viewModelScope.launch {
            try {
                if (!clearToLetGo()) return@launch
                if (model.value == RadioModel.UvPro) {
                    if (link.connectionState.value == LinkState.Connected && link.connectedAddress != address) link.close()
                    if (link.connectionState.value != LinkState.Connected) { progress.value = "Connecting…"; link.connect(address) }
                } else progress.value = when (model.value) {
                    RadioModel.Uv5rMini -> "Connecting to the UV-5R Mini…"
                    RadioModel.Dm32 -> "Connecting to the DM-32UV…"
                    else -> "Connecting to the RT-950…"
                }
                block()
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                message.value = e.message ?: "Something went wrong talking to the radio."
            } finally {
                progress.value = null
                if (model.value == RadioModel.UvPro && !keepLinkOpen() && busy.value == null) link.close() // busy: someone else took it, and is using this link
                _working.value = false
            }
        }
    }
}
