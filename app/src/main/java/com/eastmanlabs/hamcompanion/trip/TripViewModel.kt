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

/** The most stations to look for. More than one zone or group holds: the rest go in the next one. */
const val TRIP_MAX = 300

class TripViewModel(
    private val queries: StationQueries,
    private val store: TripStore,
    private val search: suspend (String) -> List<Place> = TripNet::search,
    private val route: suspend (List<LatLon>) -> Route = TripNet::route,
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
        viewModelScope.launch {
            busy.value = "Finding a route…"; message.value = null
            val points = listOf(from, LatLon(p.lat, p.lon))
            val r = runCatching { route(points) }.getOrElse {
                message.value = "No route from the internet — using a straight line."
                straightRoute(points)
            }
            keep(tripThrough(from, listOf(p), r), null)
            busy.value = null
        }
    }

    /** Searching for a place to add to the open trip. */
    val adding = MutableStateFlow(false)
    fun startAdding() { query.value = ""; _places.value = emptyList(); message.value = null; adding.value = true }
    fun stopAdding() { adding.value = false; _places.value = emptyList() }

    fun addStop(p: Place) { stopAdding(); query.value = ""; _trip.value?.let { setStops(it, it.stops + p) } }
    fun removeStop(i: Int) { _trip.value?.let { t -> if (t.stops.size > 1) setStops(t, t.stops.filterIndexed { k, _ -> k != i }) } }
    /** Swaps stop [i] with the one before it. */
    fun moveStopUp(i: Int) { _trip.value?.let { t -> if (i in 1..t.stops.lastIndex) setStops(t, t.stops.toMutableList().apply { add(i - 1, removeAt(i)) }) } }

    /** Plans [t] again through [stops]. Without internet it stays as it is, because a straight line would throw away a good road route. */
    private fun setStops(t: Trip, stops: List<Place>) {
        if (busy.value != null) return
        viewModelScope.launch {
            busy.value = "Finding a route…"; message.value = null
            try { keep(tripThrough(t.from, stops, route(listOf(t.from) + stops.map { LatLon(it.lat, it.lon) })), t) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { message.value = "Couldn't change the stops (${e.message}). This needs internet." }
            busy.value = null
        }
    }

    /** Saves and shows [t], in place of [old] if it's a changed trip. */
    private suspend fun keep(t: Trip, old: Trip?) {
        withContext(io) { store.save(t); if (old != null && old.name != t.name) store.delete(old.name) }
        _places.value = emptyList()
        show(t)
        reloadSaved()
    }

    /** Saves a hike planned on the map, in place of [old] if it's a changed one. Gives back the trip as saved: a name already in use gets a number. */
    fun saveHike(t: Trip, old: Trip?): Trip {
        val used = _saved.value.map { it.name.lowercase() }.toSet() - setOfNotNull(old?.name?.lowercase())
        val name = generateSequence(1) { it + 1 }.map { if (it == 1) t.name else "${t.name} $it" }.first { it.lowercase() !in used }
        return t.copy(name = name).also { viewModelScope.launch { stopAdding(); keep(it, old) } }
    }

    fun open(t: Trip) { stopAdding(); show(t) }

    fun delete(t: Trip) = viewModelScope.launch {
        withContext(io) { store.delete(t.name) }
        if (_trip.value?.name == t.name) { _trip.value = null; _picks.value = emptyList() }
        reloadSaved()
    }

    fun close() { stopAdding(); query.value = ""; _trip.value = null; _picks.value = emptyList() }

    /** Finds the stations again after the kinds, bands, distance or count change. */
    fun refreshPicks() { _trip.value?.let(::show) }

    private fun show(t: Trip) {
        _trip.value = t
        pickJob?.cancel()
        pickJob = viewModelScope.launch {
            // A long trip with every kind on means thousands of stations: too many to sort through on the screen's thread.
            _picks.value = withContext(io) { stationsAlong(queries, if (t.hike != null) simplify(t.route.points, 0.1) else t.route.points, corridorMiles.value.toDouble(), kinds.value, bands.value, max.value.toInt()) }
        }
    }
}
