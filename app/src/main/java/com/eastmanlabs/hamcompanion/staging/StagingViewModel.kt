package com.eastmanlabs.hamcompanion.staging

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.eastmanlabs.hamcompanion.export.Channel
import com.eastmanlabs.hamcompanion.export.ExportResult
import com.eastmanlabs.hamcompanion.export.dm32Csv
import com.eastmanlabs.hamcompanion.export.uvProCsv
import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.defaultName
import com.eastmanlabs.hamcompanion.station.nameClashes
import com.eastmanlabs.hamcompanion.station.uvProProblems
import com.eastmanlabs.hamcompanion.station.withGmrsTransmit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class StagedRow(val channel: Channel, val clash: Boolean, val problems: List<String>)

class StagingViewModel(private val dao: StagingDao) : ViewModel() {
    private val channels = MutableStateFlow<List<Channel>>(emptyList())
    private val _items = MutableStateFlow<List<StagedRow>>(emptyList())
    val items: StateFlow<List<StagedRow>> = _items.asStateFlow()
    private val saving = Mutex()

    private var loaded = false
    private val _storageError = MutableStateFlow<String?>(null)
    val storageError: StateFlow<String?> = _storageError.asStateFlow()

    init { load() }

    private fun load() = viewModelScope.launch {
        try {
            saving.withLock {
                if (loaded) return@withLock
                val stored = dao.all().map { Channel(it.name, it.station) }
                set(stored + channels.value, persist = false)
                loaded = true
                _storageError.value = null
            }
            if (channels.value.isNotEmpty()) save()
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            _storageError.value = "Couldn't load the channel list. Retry before closing the app."
        }
    }

    fun retryStorage() { if (loaded) save() else load() }

    fun add(s: Station) = set(channels.value + Channel(defaultName(s), s))
    fun addAll(list: List<Channel>) = set(channels.value + list)
    fun rename(index: Int, name: String) = edit { if (index in it.indices) it[index] = it[index].copy(name = name.trim()) }
    fun setGmrsTransmit(index: Int, on: Boolean) = edit { if (index in it.indices) it[index] = it[index].copy(station = it[index].station.withGmrsTransmit(on)) }
    fun move(from: Int, to: Int) = edit { if (from in it.indices && to in it.indices) it.add(to, it.removeAt(from)) }
    fun remove(index: Int) = edit { if (index in it.indices) it.removeAt(index) }
    fun clear() = set(emptyList())
    /** Drops channels that are now on the radio (one list entry per written channel). */
    fun removeWritten(written: List<Channel>) = edit { list -> written.forEach { list.remove(it) } }
    fun exportUvPro(): ExportResult = uvProCsv(channels.value)
    fun exportDm32(): ExportResult = dm32Csv(channels.value)
    fun exportRadioFoundry(dmrId: Int?, callsign: String?): ExportResult = com.eastmanlabs.hamcompanion.export.radioFoundryYaml(channels.value, dmrId, callsign)

    private fun edit(change: (MutableList<Channel>) -> Unit) = set(channels.value.toMutableList().also(change))

    private fun set(list: List<Channel>, persist: Boolean = true) {
        channels.value = list
        val clashes = nameClashes(list.map { it.name })
        _items.value = list.map { StagedRow(it, it.name in clashes, uvProProblems(it.station)) }
        if (persist) save()
    }

    // Always writes the newest list; the lock keeps two saves (and the startup load) from interleaving.
    private fun save() = viewModelScope.launch {
        try {
            saving.withLock {
                if (!loaded) return@withLock
                dao.replaceAll(channels.value.mapIndexed { i, c -> StagedEntity(i, c.name, c.station) })
                _storageError.value = null
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            _storageError.value = "Couldn't save the channel list. Retry before closing the app."
        }
    }
}
