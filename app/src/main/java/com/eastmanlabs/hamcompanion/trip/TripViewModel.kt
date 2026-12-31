package com.eastmanlabs.hamcompanion.trip

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.eastmanlabs.hamcompanion.export.UV_PRO_GROUP_MAX
import com.eastmanlabs.hamcompanion.station.Band
import com.eastmanlabs.hamcompanion.station.StationQueries
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class TripViewModel(
    private val queries: StationQueries,
    private val store: TripStore,
    private val search: suspend (String) -> List<Place> = TripNet::search,
    private val route: suspend (LatLon, LatLon) -> Route = TripNet::route,
    private val here: () -> LatLon?,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    val query = MutableStateFlow("")
    private val _places = MutableStateFlow<List<Place>>(emptyList())
    val places: StateFlow<List<Place>> = _places.asStateFlow()
    private val _trip = MutableStateFlow<Trip?>(null)
    val trip: StateFlow<Trip?> = _trip.asStateFlow()
    private val _picks = MutableStateFlow<List<AlongRoute>>(emptyList())
    val picks: StateFlow<List<AlongRoute>> = _picks.asStateFlow()
    private val _saved = MutableStateFlow<List<Trip>>(emptyList())
    val saved: StateFlow<List<Trip>> = _saved.asStateFlow()
    val busy = MutableStateFlow<String?>(null)
    val message = MutableStateFlow<String?>(null)
    val corridorMiles = MutableStateFlow(10f)
    val kinds = MutableStateFlow(setOf(TripKind.Fm))
    val bands = MutableStateFlow(setOf(Band.TwoMeter, Band.SeventyCm))
    val max = MutableStateFlow(UV_PRO_GROUP_MAX.toFloat())
    private var pickJob: Job? = null

    init { viewModelScope.launch { reloadSaved() } }

    private suspend fun reloadSaved() { _saved.value = withContext(io) { store.list() } }

    fun search() {
        val q = query.value.trim().takeIf { it.length >= 3 } ?: run { message.value = "Type at least 3 letters."; return }
        viewModelScope.launch {
            busy.value = "Searching…"; message.value = null
            runCatching { search(q) }
                .onSuccess { _places.value = it; if (it.isEmpty()) message.value = "Nothing found for \"$q\"." }
                .onFailure { message.value = "Search needs internet (${it.message}). Saved trips still work offline." }
            busy.value = null
        }
    }

    fun choose(p: Place) {
        val from = here() ?: run { message.value = "Open the Map tab once so the app knows where you are."; return }
        val to = LatLon(p.lat, p.lon)
        viewModelScope.launch {
            busy.value = "Finding a route…"; message.value = null
            val r = runCatching { route(from, to) }.getOrElse {
                message.value = "No route from the internet — using a straight line."
                straightRoute(from, to)
            }
            val short = p.name.substringBefore(",").trim()
            val t = Trip("To $short", from, p.name, to, r)
            withContext(io) { store.save(t) }
            _places.value = emptyList()
            busy.value = null
            show(t)
            reloadSaved()
        }
    }

    fun open(t: Trip) = show(t)

    fun delete(t: Trip) = viewModelScope.launch {
        withContext(io) { store.delete(t.name) }
        if (_trip.value?.name == t.name) { _trip.value = null; _picks.value = emptyList() }
        reloadSaved()
    }

    fun close() { _trip.value = null; _picks.value = emptyList() }

    /** Finds the stations again after the kinds, bands, distance or count change. */
    fun refreshPicks() { _trip.value?.let(::show) }

    private fun show(t: Trip) {
        _trip.value = t
        pickJob?.cancel()
        pickJob = viewModelScope.launch {
            // A long trip with every kind on means thousands of stations: too many to sort through on the screen's thread.
            _picks.value = withContext(io) { stationsAlong(queries, t.route.points, corridorMiles.value.toDouble(), kinds.value, bands.value, max.value.toInt()) }
        }
    }
}
