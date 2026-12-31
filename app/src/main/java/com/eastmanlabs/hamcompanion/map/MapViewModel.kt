package com.eastmanlabs.hamcompanion.map

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.Flow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.eastmanlabs.hamcompanion.geo.COVERAGE_RADIUS_M
import com.eastmanlabs.hamcompanion.geo.GroundArea
import com.eastmanlabs.hamcompanion.geo.GroundPath
import com.eastmanlabs.hamcompanion.geo.Nearby
import com.eastmanlabs.hamcompanion.geo.nearest
import com.eastmanlabs.hamcompanion.station.voiceModes
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.APRS_KINDS
import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.hasLocation
import com.eastmanlabs.hamcompanion.station.Favorites
import com.eastmanlabs.hamcompanion.station.favoriteKey
import com.eastmanlabs.hamcompanion.station.Tone
import com.eastmanlabs.hamcompanion.aprs.HeardStation
import com.eastmanlabs.hamcompanion.station.StationQueries
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate

/** The modes the filter offers. DMR repeaters have their own station type. */
internal val REPEATER_MODES = com.eastmanlabs.hamcompanion.station.VoiceMode.entries.toSet() - com.eastmanlabs.hamcompanion.station.VoiceMode.Dmr

/** Whether the mode filter lets [s] through. It is for repeaters; ones in no known mode need every mode on. */
internal fun Set<com.eastmanlabs.hamcompanion.station.VoiceMode>.allows(s: Station): Boolean =
    s.kind != StationKind.Repeater || containsAll(REPEATER_MODES) || s.voiceModes.any { it in this }

data class MapState(
    val myLat: Double? = null,
    val myLon: Double? = null,
    val filters: Set<StationKind> = emptySet(),
    val bands: Set<com.eastmanlabs.hamcompanion.station.Band> = com.eastmanlabs.hamcompanion.station.Band.entries.toSet(),
    val modes: Set<com.eastmanlabs.hamcompanion.station.VoiceMode> = REPEATER_MODES,
    val nearby: List<Nearby> = emptyList(),
    /** [favoriteKey]s of the starred stations. */
    val favorites: Set<String> = emptySet(),
    /** Only the starred stations show, wherever they are and whatever the other filters say. */
    val favoritesOnly: Boolean = false,
    val query: String = "",
    val asOf: Map<String, LocalDate> = emptyMap(),
    val emptyReason: String? = null,
    /** Every search match, nearest first ([nearby] stops at 200); empty when not searching. */
    val matches: List<Station> = emptyList(),
    /** There are more matches than [matches] holds. */
    val moreMatches: Boolean = false,
    /** The match last stepped to. */
    val matchId: String? = null,
    /** Stations drawn on top of each other, by their exact spot: a tap can only open one of them. */
    val stacked: Map<Pair<Double, Double>, List<Station>> = emptyMap(),
) {
    /** The others at exactly the same spot as [s], lowest frequency first. */
    fun sharingSpot(s: Station): List<Station> = stacked[s.lat to s.lon].orEmpty().filter { it.id != s.id }

    /** Place in [matches] of the open station, else of the last one stepped to; -1 if neither is a match. */
    fun matchIndex(selected: String?): Int =
        matches.indexOfFirst { it.id == selected }.takeIf { it >= 0 } ?: matches.indexOfFirst { it.id == matchId }
}

/** Line of sight to [station]: loading until [ground] or [error] is set. */
data class SightView(val station: Station, val ground: GroundPath? = null, val error: String? = null)

/** Signal coverage of [station]: loading until [area] or [error] is set. */
data class CoverageView(val station: Station, val area: GroundArea? = null, val error: String? = null)

private data class Box(val south: Double, val west: Double, val north: Double, val east: Double)

/** Spots holding more than one station. Airports already show all their frequencies, and APRS stations send their own position. */
internal fun stackedBySpot(stations: List<Station>): Map<Pair<Double, Double>, List<Station>> =
    stations.filter { it.hasLocation && it.kind != StationKind.Airport && it.kind !in APRS_KINDS }
        .groupBy { it.lat to it.lon }.filterValues { it.size > 1 }.mapValues { (_, s) -> s.sortedBy { it.outputMhz } }

/** Live APRS stations heard (from AprsDb) as map stations, so they share the map and nearby list. */
fun HeardStation.asStation(): Station = Station(
    id = "aprs:$call",
    kind = when { isDigi -> StationKind.AprsDigi; isIgate -> StationKind.AprsIgate; else -> StationKind.AprsHeard },
    callsign = call, outputMhz = 144.39, inputMhz = 144.39, txTone = Tone.None, rxTone = Tone.None, mode = "APRS",
    lat = lat ?: 0.0, lon = lon ?: 0.0, city = null, notes = weather ?: comment, source = "aprs-heard", asOf = LocalDate.now(),
)

class MapViewModel(
    private val stations: StationQueries,
    val kindsAvailable: Set<StationKind>,
    private val heard: suspend (Double, Double, Double, Double) -> List<HeardStation> = { _, _, _, _ -> emptyList() },
    heardChanges: Flow<Unit> = emptyFlow(),
    heardDebounceMs: Long = 2_000,
    private val groundPath: suspend (from: Pair<Double, Double>, to: Pair<Double, Double>) -> GroundPath = { _, _ -> throw java.io.IOException("No ground heights") },
    private val groundArea: suspend (lat: Double, lon: Double) -> GroundArea = { _, _ -> throw java.io.IOException("No ground heights") },
    private val favorites: Favorites? = null,
) : ViewModel() {
    private val _state = MutableStateFlow(MapState(filters = kindsAvailable - StationKind.Airport)) // ~3,800 airports: opt in with the chip
    val state: StateFlow<MapState> = _state.asStateFlow()
    private var box: Box? = null
    private var job: Job? = null

    init {
        favorites?.let { f -> viewModelScope.launch { f.changes.collectLatest { keys -> _state.update { it.copy(favorites = keys) }; if (_state.value.favoritesOnly) reload() } } }
        // New APRS packets refresh the map while it sits still; at most every couple of seconds.
        viewModelScope.launch {
            heardChanges.collectLatest {
                if (heardDebounceMs > 0) delay(heardDebounceMs)
                if (_state.value.filters.any { it in APRS_KINDS }) reload()
            }
        }
    }

    fun onCameraMoved(south: Double, west: Double, north: Double, east: Double) { box = Box(south, west, north, east); reload() }

    private var lastView: Triple<Double, Double, Double>? = null
    /** Remembers the view so the map reopens there after visiting another tab (the map view is rebuilt each time). */
    fun onCameraIdle(lat: Double, lon: Double, zoom: Double) { lastView = Triple(lat, lon, zoom) }
    /** Middle of the map as last seen; null until the map has been shown. */
    fun mapCenter(): Pair<Double, Double>? = lastView?.let { it.first to it.second }
    /** Where a freshly built map should start: last view, else your location, else null (map default). */
    fun startCamera(): Triple<Double, Double, Double>? =
        lastView ?: _state.value.let { st -> st.myLat?.let { la -> st.myLon?.let { lo -> Triple(la, lo, 11.0) } } }
    /** Where the map should move to; MapScreen eases the camera to each emitted area. */
    private val cameraMoves = Channel<MapArea>(Channel.CONFLATED) // kept until the map is ready to take it
    val camera: Flow<MapArea> = cameraMoves.receiveAsFlow()
    private var fittedOnce = false
    /** True once anything has asked the map to move (a fix, Locate, See on map, a trip); the map then skips its own start-up jump. */
    var hasCameraTarget = false; private set
    /** The lower 48, where most park spots are. */
    fun showCountry() = move(MapArea("Parks on the air", 24.0, -125.0, 50.0, -66.0))
    /** The park goes in the upper half, because the card covers the lower one. */
    fun show(s: ParkSpot) = move(MapArea("Park", (s.lat - 0.9).coerceIn(-85.0, 85.0), s.lon - 0.5, (s.lat + 0.4).coerceIn(-85.0, 85.0), s.lon + 0.5))

    fun show(s: AresStation) = move(MapArea(s.name, (s.lat - 0.09).coerceIn(-85.0, 85.0), s.lon - 0.05, (s.lat + 0.04).coerceIn(-85.0, 85.0), s.lon + 0.05))

    /** Moves the map to [b] and where it should land. */
    fun show(b: Balloon) {
        // Across the date line the landing is counted on past 180, so the two stay next to each other.
        val lats = listOfNotNull(b.fix.lat, b.landing?.lat); val lons = listOfNotNull(b.fix.lon, b.landing?.let { b.fix.lon + Math.IEEEremainder(it.lon - b.fix.lon, 360.0) })
        // The card covers the lower half of the map, so the balloon goes in the upper half.
        val tall = maxOf(lats.max() - lats.min() + 0.24, (lons.max() - lons.min()) * 0.8)
        // The map ends at 85 degrees, and it stops the app for a latitude past 90.
        move(MapArea("Balloon", (lats.min() - 0.12 - tall * 1.6).coerceIn(-85.0, 85.0), lons.min() - 0.15, (lats.max() + 0.12 + tall * 0.7).coerceIn(-85.0, 85.0), lons.max() + 0.15))
    }
    private fun move(a: MapArea) { hasCameraTarget = true; viewModelScope.launch { cameraMoves.send(a) } }

    fun onLocation(lat: Double, lon: Double) {
        _state.update { it.copy(myLat = lat, myLon = lon) }; reload()
        com.eastmanlabs.hamcompanion.aprs.lastLocation.value = lat to lon // APRS position / Winlink gateways use it too
        if (!fittedOnce) { fittedOnce = true; locate(lat, lon) } // first fix: zoom to show nearby repeaters
    }

    /** Centres on [lat]/[lon], zoomed out just far enough to show nearby stations. */
    fun locate(lat: Double, lon: Double) {
        _state.update { it.copy(myLat = lat, myLon = lon) }
        hasCameraTarget = true
        viewModelScope.launch { cameraMoves.send(areaWith(lat, lon)) }
    }

    /** Smallest box (from about 10 km to 900 km across) around the point holding at least [want] stations of the shown kinds. */
    suspend fun areaWith(lat: Double, lon: Double, want: Int = 10): MapArea {
        val kinds = _state.value.filters
        val lonScale = 1 / maxOf(0.2, kotlin.math.cos(Math.toRadians(lat)))
        // First start: the fix can beat the station list, and "nothing near" would zoom all the way out. The same goes for a map with every station hidden.
        val steps = if (kinds.isEmpty()) listOf(0.1) else if (stations.asOfBySource().isEmpty()) listOf(0.25) else listOf(0.05, 0.1, 0.25, 0.5, 1.0, 2.0, 4.0)
        for (h in steps) {
            val w = h * lonScale
            if (stations.inBox(lat - h, lon - w, lat + h, lon + w, kinds, lat, lon, want).size >= want || h == steps.last())
                return MapArea("Nearby", lat - h, lon - w, lat + h, lon + w)
        }
        error("unreachable")
    }
    private val _trip = MutableStateFlow<ShownTrip?>(null)
    /** Planned route and its repeaters, drawn on top of everything; null when no trip is shown. */
    val trip: StateFlow<ShownTrip?> = _trip.asStateFlow()

    /** [look]: moves the map to it. */
    fun showTrip(t: com.eastmanlabs.hamcompanion.trip.Trip, stations: List<Station>, look: Boolean = true) {
        _trip.value = ShownTrip(t, stations); if (look) lookAt(t, stations)
    }

    fun lookAt(t: com.eastmanlabs.hamcompanion.trip.Trip, stations: List<Station> = emptyList()) {
        val points = t.route.points
        val all = points.map { it.lat to it.lon } + stations.map { it.lat to it.lon }
        fittedOnce = true
        move(MapArea("Trip", all.minOf { it.first }, all.minOf { it.second }, all.maxOf { it.first }, all.maxOf { it.second }))
    }

    fun clearTrip() { _trip.value = null }

    /** Station whose details are open (tapped on the map or list, or sent from another tab). */
    /** Lives here so changing tabs keeps the planes and the request count. */
    val aircraft = AircraftState()
    /** The user's own receiver, when aircraft come from it. */
    val airReceiver = com.eastmanlabs.hamcompanion.sdr.AirReceiver()
    val ships = ShipState()
    val shipReceiver = com.eastmanlabs.hamcompanion.sdr.ShipReceiver()
    val drones = DroneState()
    val parkSpots = ParkSpotsState()
    val trails = OutdoorLayer(Outdoor.Trails)
    val land = OutdoorLayer(Outdoor.Land)
    /** The trail or land that was tapped. */
    val outdoorPick = MutableStateFlow<OutdoorPick?>(null)
    private var hikePlan: TrailPlan? = null
    fun hikes(ctx: android.content.Context) = hikePlan ?: ctx.applicationContext.let { app ->
        TrailPlan(com.eastmanlabs.hamcompanion.trip.TrailRouter(java.io.File(app.filesDir, "brouter")) { app.assets.open("brouter/$it") }.asSource(), viewModelScope)
    }.also { hikePlan = it }
    private var topoState: TopoState? = null
    fun topo(ctx: android.content.Context) = topoState ?: TopoState(java.io.File(ctx.applicationContext.filesDir, "topo"), viewModelScope).also { topoState = it }
    val weatherAlerts = WeatherAlertState()
    val balloons = BalloonState()
    val sondeHub = SondeHub()
    val balloonReceiver = com.eastmanlabs.hamcompanion.sdr.BalloonReceiver()
    val selectedId = MutableStateFlow<String?>(null)

    data class FocusLine(val from: Pair<Double, Double>, val to: Pair<Double, Double>, val label: String)
    private val _focused = MutableStateFlow<Station?>(null)
    /** Station opened from another tab; its details show even if it isn't in the Nearby list. */
    val focused: StateFlow<Station?> = _focused.asStateFlow()
    private val _focusLine = MutableStateFlow<FocusLine?>(null)
    /** Line from you to the focused station, labelled with distance and direction. */
    val focusLine: StateFlow<FocusLine?> = _focusLine.asStateFlow()

    /** Opens [s]'s details and frames both you and it, with a labelled line between; APRS layers switch on if needed. */
    fun focus(s: Station) {
        closeLineOfSight(); closeCoverage()
        if (s.kind in APRS_KINDS) _state.update { it.copy(filters = it.filters + APRS_KINDS.intersect(kindsAvailable), query = "") }
        _focused.value = s
        selectedId.value = s.id
        if (!s.hasLocation) { _focusLine.value = null; return } // nowhere to go: just show its details
        val me = _state.value.let { st -> st.myLat?.let { a -> st.myLon?.let { a to it } } }
        _focusLine.value = me?.let { (lat, lon) ->
            FocusLine(lat to lon, s.lat to s.lon,
                distanceLabel(com.eastmanlabs.hamcompanion.geo.distanceMiles(lat, lon, s.lat, s.lon), com.eastmanlabs.hamcompanion.geo.bearingCompass(lat, lon, s.lat, s.lon)))
        }
        val lats = listOfNotNull(s.lat, me?.first); val lons = listOfNotNull(s.lon, me?.second)
        val padLat = maxOf(0.02, (lats.max() - lats.min()) * 0.25); val padLon = maxOf(0.03, (lons.max() - lons.min()) * 0.25)
        fittedOnce = true // the first GPS fix must not re-zoom away from this station
        move(MapArea("Station", lats.min() - padLat, lons.min() - padLon, lats.max() + padLat, lons.max() + padLon))
    }

    private val _sight = MutableStateFlow<SightView?>(null)
    val sight: StateFlow<SightView?> = _sight.asStateFlow()
    private var sightJob: Job? = null

    /** Frames you and [s], then fetches the ground heights between you. */
    fun lineOfSight(s: Station) {
        focus(s)
        val me = _state.value.let { st -> st.myLat?.let { a -> st.myLon?.let { a to it } } }
        if (me == null) { _sight.value = SightView(s, error = "Your location isn't known yet. Tap the location button, then try again."); return }
        // The panel covers the lower half of the map, so leave room under the path.
        val south = minOf(me.first, s.lat); val north = maxOf(me.first, s.lat); val west = minOf(me.second, s.lon); val east = maxOf(me.second, s.lon)
        val h = maxOf(0.02, north - south, (east - west) * 0.6)
        move(MapArea("Line of sight", south - h * 1.3, west - maxOf(0.01, (east - west) * 0.1), north + h * 0.2, east + maxOf(0.01, (east - west) * 0.1)))
        _sight.value = SightView(s)
        sightJob = viewModelScope.launch {
            _sight.value = try { SightView(s, groundPath(me, s.lat to s.lon)) }
            catch (e: java.io.IOException) { SightView(s, error = e.message ?: "Couldn't get ground heights.") }
        }
    }

    fun closeLineOfSight() { sightJob?.cancel(); _sight.value = null }

    private val _coverage = MutableStateFlow<CoverageView?>(null)
    val coverage: StateFlow<CoverageView?> = _coverage.asStateFlow()
    private var coverageJob: Job? = null
    /** Spot on the map last tapped away from any station; the coverage panel reads the signal there. */
    val tapped = MutableStateFlow<Pair<Double, Double>?>(null)

    /** Frames the area around [s], then fetches the ground heights in it. */
    fun showCoverage(s: Station) {
        focus(s)
        tapped.value = null
        _focusLine.value = null
        val h = Math.toDegrees(COVERAGE_RADIUS_M / 6_371_000); val w = h / kotlin.math.cos(Math.toRadians(s.lat)).coerceAtLeast(0.05)
        // The panel covers the lower half of the map, so leave room under the circle.
        move(MapArea("Coverage", s.lat - h * 2.4, s.lon - w * 0.8, s.lat + h * 0.9, s.lon + w * 0.8))
        _coverage.value = CoverageView(s)
        coverageJob = viewModelScope.launch {
            _coverage.value = try { CoverageView(s, groundArea(s.lat, s.lon)) }
            catch (e: java.io.IOException) { CoverageView(s, error = e.message ?: "Couldn't get ground heights.") }
        }
    }

    fun closeCoverage() { coverageJob?.cancel(); _coverage.value = null }

    fun clearFocus() { closeLineOfSight(); closeCoverage(); _focused.value = null; _focusLine.value = null; selectedId.value = null }

    fun toggleBand(b: com.eastmanlabs.hamcompanion.station.Band) { _state.update { it.copy(bands = if (b in it.bands) it.bands - b else it.bands + b) }; reload() }
    fun toggleMode(m: com.eastmanlabs.hamcompanion.station.VoiceMode) { _state.update { it.copy(modes = if (m in it.modes) it.modes - m else it.modes + m) }; reload() }
    /** Clears the search, which would otherwise go on showing its own matches. */
    fun toggleFavoritesOnly() { _state.update { it.copy(favoritesOnly = !it.favoritesOnly, query = "", matchId = null) }; reload() }
    /** Stars or unstars [s]. Its card stays open, even when only favorites show. */
    fun toggleFavorite(s: Station) { if (selectedId.value == s.id && _focused.value == null) _focused.value = s; favorites?.toggle(s) }

    /** Opens [s] from the list, moving the map to it when it's out of view. */
    fun open(s: Station) {
        selectedId.value = s.id
        val b = box ?: return
        if (s.hasLocation && !(s.lat in b.south..b.north && s.lon in b.west..b.east)) { _focused.value = s; goTo(s) }
    }

    private fun goTo(s: Station) {
        fittedOnce = true // the first GPS fix must not pull the map away
        // More room to the south: the station's card covers the bottom of the map.
        move(MapArea("Match", s.lat - 0.16, s.lon - 0.12, s.lat + 0.08, s.lon + 0.12))
    }

    fun setFilters(kinds: Set<StationKind>) { _state.update { it.copy(filters = kinds) }; reload() }
    fun toggle(kind: StationKind) { _state.update { it.copy(filters = if (kind in it.filters) it.filters - kind else it.filters + kind) }; reload() }
    fun onQuery(text: String) { _state.update { it.copy(query = text, matchId = null) }; reload() }

    /** Opens the next ([by] = 1) or previous (-1) search match and moves the map to it; wraps at both ends. */
    fun stepMatch(by: Int) {
        val st = _state.value
        if (st.matches.isEmpty()) return
        val at = st.matchIndex(selectedId.value)
        val s = st.matches[if (at < 0) (if (by > 0) 0 else st.matches.lastIndex) else (at + by).mod(st.matches.size)]
        clearFocus()
        _state.update { it.copy(matchId = s.id) }
        _focused.value = s
        selectedId.value = s.id
        if (s.hasLocation) goTo(s) // otherwise details only, the map stays put
    }

    fun refreshAsOf() = reload()
    fun currentArea(): MapArea? = box?.let { MapArea("Current view", it.south, it.west, it.north, it.east) }

    private fun reload() {
        job?.cancel()
        job = viewModelScope.launch {
            val s = _state.value
            val asOf = stations.asOfBySource()
            val area = box ?: s.myLat?.let { lat -> s.myLon?.let { lon -> Box(lat - 1, lon - 1, lat + 1, lon + 1) } }
            val searching = s.query.isNotBlank()
            // A search looks through everything, so a new station can be found and starred.
            val starred = s.favoritesOnly && !searching
            // Few repeaters have the rarer modes, so look through more of them before picking.
            val limit = if (s.modes.containsAll(REPEATER_MODES)) 2_000 else 20_000
            val hits = if (searching) stations.search(s.query.trim(), s.filters,
                s.myLat ?: lastView?.first ?: 0.0, s.myLon ?: lastView?.second ?: 0.0, limit) else null
            val found = when {
                hits != null -> hits.stations
                starred -> stations.favorites(s.favorites)
                area != null -> stations.inBox(area.south, area.west, area.north, area.east, s.filters,
                    s.myLat ?: (area.south + area.north) / 2, s.myLon ?: (area.west + area.east) / 2, limit)
                else -> emptyList()
            }
            val live = if (starred) heard(-90.0, -180.0, 90.0, 180.0).filter { it.lat != null && it.lon != null }.map { it.asStation() }.filter { it.favoriteKey in s.favorites }
            else if (s.query.isBlank() && area != null && s.filters.any { it in APRS_KINDS })
                heard(area.south, area.west, area.north, area.east).filter { it.lat != null && it.lon != null }
                    .map { it.asStation() }.filter { it.kind in s.filters }
            else emptyList()
            val liveCalls = live.mapNotNull { it.callsign }.toSet()
            // A built-in digipeater/iGate that has been heard live shows once, as the live station.
            val all = (found.filterNot { it.source == "aprs-is" && it.callsign in liveCalls } + live)
                .filter { starred || com.eastmanlabs.hamcompanion.station.bandOf(it.outputMhz) in s.bands && s.modes.allows(it) }
            val reason = when {
                asOf.isEmpty() -> "No station data yet — refresh station data in Settings"
                all.isEmpty() && s.query.isNotBlank() -> "Nothing matches \"${s.query.trim()}\""
                all.isEmpty() && starred -> "No favorites yet. Open a station on the map and tap its star."
                all.isEmpty() -> "No stations here — zoom out or change filters"
                else -> null
            }
            _state.update {
                val sorted = nearest(all, it.myLat, it.myLon, limit = Int.MAX_VALUE)
                it.copy(nearby = sorted.take(200), asOf = asOf, emptyReason = reason,
                    matches = if (searching) onePerAirport(sorted.map { n -> n.station }) { s -> s } else emptyList(), moreMatches = hits?.more == true,
                    stacked = stackedBySpot(all))
            }
        }
    }
}
