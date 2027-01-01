package com.eastmanlabs.hamcompanion.map

import android.graphics.Bitmap
import com.eastmanlabs.hamcompanion.geo.Coverage
import com.eastmanlabs.hamcompanion.geo.Strength
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.maplibre.android.geometry.LatLngQuad
import org.maplibre.android.style.sources.ImageSource
import org.maplibre.android.style.layers.PropertyFactory.rasterOpacity
import org.maplibre.android.style.layers.PropertyFactory.rasterFadeDuration
import com.eastmanlabs.hamcompanion.sdr.AirBand
import com.eastmanlabs.hamcompanion.sdr.AirFrom
import com.eastmanlabs.hamcompanion.sdr.pluggedName
import com.eastmanlabs.hamcompanion.ui.theme.kindColor
import com.eastmanlabs.hamcompanion.ui.theme.kindTextColor
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material3.IconButton
import androidx.compose.material3.rememberBottomSheetScaffoldState
import androidx.compose.runtime.saveable.rememberSaveable
import com.eastmanlabs.hamcompanion.ui.Tag
import com.eastmanlabs.hamcompanion.geo.nearest
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.size
import com.eastmanlabs.hamcompanion.station.radioId
import com.eastmanlabs.hamcompanion.station.plainNotes
import com.eastmanlabs.hamcompanion.station.modeLabel
import com.eastmanlabs.hamcompanion.station.digitalCodes
import com.eastmanlabs.hamcompanion.station.Tone
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.foundation.clickable
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.camera.CameraUpdateFactory
import androidx.compose.runtime.rememberCoroutineScope
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.launch
import com.eastmanlabs.hamcompanion.radio.LinkState
import com.eastmanlabs.hamcompanion.radio.Radio
import android.widget.Toast
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Emergency
import androidx.compose.material.icons.filled.Park
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.text.style.TextOverflow
import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import com.eastmanlabs.hamcompanion.ui.TextButton
import com.eastmanlabs.hamcompanion.station.APRS_KINDS
import com.eastmanlabs.hamcompanion.station.airportType
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory.fillColor
import org.maplibre.android.style.layers.PropertyFactory.fillOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineDasharray
import org.maplibre.android.style.layers.PropertyFactory.textHaloColor
import org.maplibre.android.style.layers.PropertyFactory.textHaloWidth
import org.maplibre.android.style.layers.PropertyFactory.symbolPlacement
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.geojson.LineString
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.layers.TransitionOptions
import org.maplibre.android.style.sources.RasterSource
import android.content.Intent
import android.net.Uri
import android.content.pm.PackageManager
import android.location.LocationListener
import android.location.LocationManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.BottomSheetScaffold
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import com.eastmanlabs.hamcompanion.ui.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.eastmanlabs.hamcompanion.geo.Nearby
import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.hasLocation
import com.eastmanlabs.hamcompanion.station.favoriteKey
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalDensity
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.iconOffset
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconIgnorePlacement
import com.eastmanlabs.hamcompanion.station.StationKind
import androidx.compose.foundation.border
import com.eastmanlabs.hamcompanion.ui.AlertCard
import com.eastmanlabs.hamcompanion.ui.SectionLabel
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.layers.PropertyFactory.iconSize
import org.maplibre.android.style.expressions.Expression.step
import org.maplibre.android.style.expressions.Expression.zoom
import org.maplibre.android.style.expressions.Expression.linear
import org.maplibre.android.style.expressions.Expression.interpolate
import org.maplibre.android.style.expressions.Expression.toNumber
import org.maplibre.android.style.layers.PropertyFactory.textOptional
import org.maplibre.android.style.layers.PropertyFactory.iconRotationAlignment
import org.maplibre.android.style.layers.PropertyFactory.iconRotate
import org.maplibre.android.style.expressions.Expression.literal
import org.maplibre.android.style.expressions.Expression.match
import org.maplibre.android.style.expressions.Expression.stop
import org.maplibre.android.style.expressions.Expression.switchCase
import org.maplibre.android.style.expressions.Expression.toBool
import org.maplibre.android.style.expressions.Expression.toColor
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.HillshadeLayer
import org.maplibre.android.style.layers.PropertyFactory.hillshadeExaggeration
import org.maplibre.android.style.layers.PropertyFactory.hillshadeHighlightColor
import org.maplibre.android.style.layers.PropertyFactory.hillshadeShadowColor
import org.maplibre.android.style.sources.RasterDemSource
import org.maplibre.android.style.sources.TileSet
import com.eastmanlabs.hamcompanion.geo.METERS_PER_FOOT
import com.eastmanlabs.hamcompanion.geo.SightPath
import com.eastmanlabs.hamcompanion.geo.TERRAIN_TILES_URL
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.textColor
import org.maplibre.android.style.layers.PropertyFactory.textField
import org.maplibre.android.style.layers.PropertyFactory.textAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.textFont
import org.maplibre.android.style.layers.PropertyFactory.textOffset
import org.maplibre.android.style.layers.PropertyFactory.textSize
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point

/** Where a map opens when nothing better is known: the whole continental US. */
internal val DEFAULT_SPOT = 39.5 to -98.35
internal const val DEFAULT_ZOOM = 3.0

const val MYGMRS_MAP_URL = "https://mygmrs.com/map"

private fun hex(c: androidx.compose.ui.graphics.Color) = String.format("#%06X", c.toArgb() and 0xFFFFFF)


internal fun hasLocation(ctx: Context) =
    ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapScreen(
    vm: MapViewModel, onAddToStaging: (Station) -> Unit, importedMaps: List<ImportedMap> = emptyList(),
    trackFor: suspend (String) -> List<Pair<Double, Double>> = { emptyList() },
    onMessage: (via: String, call: String) -> Unit = { _, _ -> }, onTrip: () -> Unit = {}, onHike: (com.eastmanlabs.hamcompanion.trip.Trip, com.eastmanlabs.hamcompanion.trip.Trip?) -> Unit = { _, _ -> }, onLog: (com.eastmanlabs.hamcompanion.callsign.CallLogEntry) -> Unit = {},
) {
    val st by vm.state.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val mapPrefs = remember { ctx.getSharedPreferences("map", Context.MODE_PRIVATE) }
    var showTopo by remember { mutableStateOf(mapPrefs.getBoolean("showTopo", true)) }
    val selectedId by vm.selectedId.collectAsStateWithLifecycle()
    val trip by vm.trip.collectAsStateWithLifecycle()
    val focused by vm.focused.collectAsStateWithLifecycle()
    val focusLine by vm.focusLine.collectAsStateWithLifecycle()
    var showHills by remember { mutableStateOf(mapPrefs.getBoolean("showHills", false)) }
    var showRadar by remember { mutableStateOf(mapPrefs.getBoolean("showRadar", false)) }
    val radar = remember(showRadar) { if (showRadar) RadarState(mapPrefs) else null }
    radar?.let { RadarUpdates(it) }
    var showAircraft by remember { mutableStateOf(mapPrefs.getBoolean("showAircraft", false)) }
    var aircraftEvery by remember { mutableStateOf(mapPrefs.getInt("aircraftSeconds", AIRCRAFT_RATE)) }
    val air = vm.aircraft.takeIf { showAircraft }
    var aircraftFrom by remember { mutableStateOf(AirFrom.entries.firstOrNull { it.name == mapPrefs.getString("aircraftFrom", null) } ?: AirFrom.Internet) }
    var airBand by remember { mutableStateOf(AirBand.entries.firstOrNull { it.name == mapPrefs.getString("aircraftBand", null) } ?: AirBand.Mhz1090) }
    var listenAgain by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val plugged = if (aircraftFrom == AirFrom.Usb) pluggedName() else null
    val here = st.myLat?.let { a -> st.myLon?.let { a to it } }
    var showShips by remember { mutableStateOf(mapPrefs.getBoolean("showShips", false)) }
    val setShips = { on: Boolean -> showShips = on; vm.ships.selected = null; mapPrefs.edit { putBoolean("showShips", on) } }
    var showBalloons by remember { mutableStateOf(mapPrefs.getBoolean("showBalloons", false)) }
    val setBalloons = { on: Boolean -> showBalloons = on; vm.balloons.selected = null; mapPrefs.edit { putBoolean("showBalloons", on) } }
    var ownBalloons by remember { mutableStateOf(mapPrefs.getBoolean("ownBalloons", false)) }
    val setAircraft = { on: Boolean -> showAircraft = on; vm.aircraft.selected = null; mapPrefs.edit { putBoolean("showAircraft", on) } }
    val pickFrom = { f: AirFrom -> if (f != AirFrom.Internet) { setShips(false); if (ownBalloons) setBalloons(false) }; if (f != aircraftFrom) { vm.aircraft.reset(); aircraftFrom = f; mapPrefs.edit { putString("aircraftFrom", f.name) } } }
    air?.let { if (aircraftFrom == AirFrom.Internet) AircraftUpdates(it, aircraftEvery) else AircraftListening(it, vm.airReceiver, aircraftFrom, airBand, plugged, listenAgain) { here } }
    // One receiver hears planes, ships or balloons, one at a time.
    val ownPlanes = showAircraft && aircraftFrom != AirFrom.Internet
    val ships = vm.ships.takeIf { showShips && !ownPlanes }
    val balloons = vm.balloons.takeIf { showBalloons && !(ownBalloons && (showShips || ownPlanes)) }
    balloons?.let { if (ownBalloons) BalloonsListening(it, vm.balloonReceiver, listenAgain) else BalloonUpdates(it, vm.sondeHub, vm.aircraft.view) }
    val pickOwn = { own: Boolean -> if (own != ownBalloons) { ownBalloons = own; vm.balloons.reset(); mapPrefs.edit { putBoolean("ownBalloons", own) }; if (own) { setShips(false); if (aircraftFrom != AirFrom.Internet) setAircraft(false) } } }
    val seeBalloon = { b: Balloon -> vm.clearFocus(); vm.balloons.selected = b.id; vm.show(b) }
    // The phone hears drones itself, so they can show together with anything else.
    var showDrones by remember { mutableStateOf(mapPrefs.getBoolean("showDrones", false)) }
    val drones = vm.drones.takeIf { showDrones }
    drones?.let { DronesListening(it) }
    ships?.let { ShipsListening(it, vm.shipReceiver, listenAgain) { here } }
    var showParkSpots by remember { mutableStateOf(mapPrefs.getBoolean("showParkSpots", false)) }
    val parkSpots = vm.parkSpots.takeIf { showParkSpots }
    parkSpots?.let { ParkSpotUpdates(it) }
    var showAlerts by remember { mutableStateOf(mapPrefs.getBoolean("showAlerts", false)) }
    val alerts = vm.weatherAlerts.takeIf { showAlerts }
    alerts?.let { WeatherAlertUpdates(it) }
    var showUsgs by remember { mutableStateOf(mapPrefs.getBoolean("showUsgsTopo", false)) }
    val topo = remember { vm.topo(ctx) }.takeIf { showUsgs }
    var showTrails by remember { mutableStateOf(mapPrefs.getBoolean("showTrails", false)) }
    var showLand by remember { mutableStateOf(mapPrefs.getBoolean("showLand", false)) }
    val trails = vm.trails.takeIf { showTrails }; val land = vm.land.takeIf { showLand }
    val outdoors = listOfNotNull(trails, land)
    val areas = remember { vm.topo(ctx) }
    val hikes = remember { vm.hikes(ctx) }
    androidx.activity.compose.BackHandler(hikes.on) { hikes.close() }
    LaunchedEffect(areas.saved) { vm.trails.saved = areas.withKind(Outdoor.Trails); vm.land.saved = areas.withKind(Outdoor.Land) }
    outdoors.forEach { OutdoorUpdates(it) }
    val outdoorPick by vm.outdoorPick.collectAsStateWithLifecycle()
    var showAres by remember { mutableStateOf(mapPrefs.getBoolean("showAres", false)) }
    val aresAll = remember { AresStations(ctx) }
    val ares = aresAll.takeIf { showAres }
    var aresEdit by remember { mutableStateOf<AresStation?>(null) }
    aresEdit?.let { e -> AresSheet(e, vm::mapCenter, null, onDismiss = { aresEdit = null }, onDelete = { aresAll.remove(e.key); aresEdit = null }) { aresAll.save(it, e.key); aresAll.selected = it.key; aresEdit = null } }
    val airBar = @Composable { m: Modifier ->
        topo?.let { TopoBar(it, vm::currentArea, m) }
        if (outdoors.isNotEmpty()) OutdoorBar(outdoors, m)
        ares?.let { a -> AresBar(a, here, vm::mapCenter, m) { s -> vm.clearFocus(); a.selected = s.key; vm.show(s) } }
        alerts?.let { WeatherAlertsBar(it, here, m) }
        parkSpots?.let { p -> ParkSpotsBar(p, here, m) { s -> vm.clearFocus(); p.selected = s.key; vm.show(s) } }
        drones?.let { DronesBar(it, m) }
        ships?.let { ShipsBar(it, vm.shipReceiver, here, m) { listenAgain++ } }
        balloons?.let { if (ownBalloons) BalloonsBar(it, vm.balloonReceiver, here, m, seeBalloon, pickOwn) { listenAgain++ } else HubBar(it, vm.sondeHub, here, m, seeBalloon, pickOwn) }
        if (air != null && aircraftFrom != AirFrom.Internet) ListeningBar(air, vm.airReceiver, aircraftFrom, airBand, plugged, here, m, pickFrom, { b -> airBand = b; mapPrefs.edit { putString("aircraftBand", b.name) } }) { listenAgain++ }
        else air?.let { AircraftBar(it, aircraftEvery, m, pickFrom) { r -> aircraftEvery = r; mapPrefs.edit().putInt("aircraftSeconds", r).apply() } }
    }
    val sight = vm.sight.collectAsStateWithLifecycle().value?.takeIf { it.station.id == selectedId }
    val heights = remember { SightHeights(mapPrefs) }
    var myFeet by remember { mutableStateOf(heights.mine) }
    var stationFeet by remember(sight?.station?.id) { mutableStateOf(sight?.let { heights.of(it.station) } ?: 30) }
    var show3d by remember(sight?.station?.id) { mutableStateOf(false) }
    val cover = vm.coverage.collectAsStateWithLifecycle().value?.takeIf { it.station.id == selectedId }
    val tapped by vm.tapped.collectAsStateWithLifecycle()
    val coverPrefs = remember { CoveragePrefs(mapPrefs, heights) }
    var coverChoice by remember(cover?.station?.id) { mutableStateOf(cover?.let { coverPrefs.of(it.station) }) }
    var coverage by remember(cover?.station?.id) { mutableStateOf<Coverage?>(null) }
    LaunchedEffect(cover, coverChoice) {
        val area = cover?.area ?: return@LaunchedEffect; val choice = coverChoice ?: return@LaunchedEffect
        if (coverage != null) delay(400) // wait for the typing to stop
        coverage = area.coverage(choice.setup(), cover.station.outputMhz)
    }
    val sightPath = remember(sight, myFeet, stationFeet) {
        sight?.ground?.sight(myFeet * METERS_PER_FOOT, stationFeet * METERS_PER_FOOT, sight.station.outputMhz)
    }
    var permitted by remember { mutableStateOf(hasLocation(ctx)) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permitted = hasLocation(ctx) }
    LaunchedEffect(Unit) { vm.refreshAsOf(); if (!permitted) ask.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) }
    LocationUpdates(permitted) { lat, lon -> vm.onLocation(lat, lon) }

    if (show3d && sight?.ground != null && sightPath != null)
        Terrain3dDialog(sight.station.callsign ?: freqLabel(sight.station.outputMhz), sight.ground, sightPath,
            onePerAirport(st.nearby.map { it.station }) { it }.filter { it.id != sight.station.id && it.hasLocation }) { show3d = false }

    // Map gets the screen by default: search/filters folded behind a button, Nearby slid down to its title.
    var showSearch by rememberSaveable { mutableStateOf(false) }
    val sheet = rememberBottomSheetScaffoldState()
    val scope = rememberCoroutineScope()
    BottomSheetScaffold(
        scaffoldState = sheet,
        sheetPeekHeight = 44.dp,
        sheetContainerColor = HamColors.Panel,
        sheetDragHandle = { Box(Modifier.padding(vertical = 6.dp).size(width = 36.dp, height = 4.dp).background(HamColors.Border, RoundedCornerShape(2.dp))) },
        sheetContent = { NearbySheet(st, onAddToStaging) { vm.open(it); scope.launch { sheet.bottomSheetState.partialExpand() } } },
    ) { pad ->
        val filterMenu = @Composable {
            FilterMenuButton(vm.kindsAvailable, st.filters, st.bands, onKinds = vm::setFilters, onBand = vm::toggleBand, modes = st.modes, onMode = vm::toggleMode,
                favorites = st.favoritesOnly, onFavorites = vm::toggleFavoritesOnly,
                topo = showTopo.takeIf { importedMaps.isNotEmpty() },
                onTopo = { showTopo = !showTopo; mapPrefs.edit().putBoolean("showTopo", showTopo).apply() },
                hills = showHills,
                onHills = { showHills = !showHills; mapPrefs.edit().putBoolean("showHills", showHills).apply() },
                radar = showRadar,
                onRadar = { showRadar = !showRadar; mapPrefs.edit().putBoolean("showRadar", showRadar).apply() },
                aircraft = showAircraft,
                onAircraft = { setAircraft(!showAircraft); if (showAircraft && aircraftFrom != AirFrom.Internet) { setShips(false); if (ownBalloons) setBalloons(false) } },
                ships = showShips,
                onShips = { setShips(!showShips); if (showShips) { if (ownBalloons) setBalloons(false); if (aircraftFrom != AirFrom.Internet) setAircraft(false) } },
                balloons = showBalloons,
                onBalloons = { setBalloons(!showBalloons); if (showBalloons && ownBalloons) { setShips(false); if (aircraftFrom != AirFrom.Internet) setAircraft(false) } },
                drones = showDrones,
                onDrones = { showDrones = !showDrones; vm.drones.selected = null; mapPrefs.edit { putBoolean("showDrones", showDrones) } },
                parkSpots = showParkSpots,
                onParkSpots = { showParkSpots = !showParkSpots; vm.parkSpots.selected = null; mapPrefs.edit { putBoolean("showParkSpots", showParkSpots) } },
                alerts = showAlerts,
                onAlerts = { showAlerts = !showAlerts; vm.weatherAlerts.tapped = null; mapPrefs.edit { putBoolean("showAlerts", showAlerts) } },
                usgs = showUsgs,
                onUsgs = { showUsgs = !showUsgs; mapPrefs.edit { putBoolean("showUsgsTopo", showUsgs) } },
                trails = showTrails,
                onTrails = { showTrails = !showTrails; vm.outdoorPick.value = null; mapPrefs.edit { putBoolean("showTrails", showTrails) } },
                land = showLand,
                onLand = { showLand = !showLand; vm.outdoorPick.value = null; mapPrefs.edit { putBoolean("showLand", showLand) } },
                ares = showAres,
                onAres = { showAres = !showAres; aresAll.selected = null; mapPrefs.edit { putBoolean("showAres", showAres) } })
        }
        Box(Modifier.padding(pad).fillMaxSize()) {
            // A match stepped to can be farther away than the 200 stations drawn.
            val drawn = st.nearby.map { it.station } + listOfNotNull(st.matches.firstOrNull { m -> m.id == selectedId && st.nearby.none { it.station.id == m.id } })
            StationMap(onePerAirport(drawn.filter { it.hasLocation }) { it }, permitted, vm, if (showTopo) importedMaps else emptyList(), trackFor, trip, focusLine.takeIf { sightPath == null }, sightPath, showHills || sight != null, coverage, tapped.takeIf { coverage != null }, st.myLat?.let { a -> st.myLon?.let { a to it } }, radar, air, ships, balloons, drones, parkSpots, alerts, ares, topo, trails, land, hikes)
            // Status cards go between the two buttons, so they cover as little of the map as they can.
            if (!showSearch || hikes.on) Row(Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallFloatingActionButton(onClick = { showSearch = true }, containerColor = HamColors.Panel) {
                    Icon(Icons.Filled.Search, contentDescription = "Search", tint = HamColors.Text)
                }
                if (hikes.on) TrailPlanCard(hikes, onSave = { t -> val old = hikes.editing; hikes.close(); onHike(t, old) }, Modifier.weight(1f))
                else Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    trip?.let { TripBar(it, onOpen = onTrip, onClear = vm::clearTrip) }
                    radar?.let { RadarBar(it) }
                    airBar(Modifier)
                    // Last, so a search doesn't push the other cards down.
                    if (st.query.isNotBlank()) SearchBar(st.query, st.matchIndex(selectedId), st.matches.size, st.moreMatches, onOpen = { showSearch = true }, onClear = { vm.onQuery("") }) { vm.stepMatch(it) }
                }
                filterMenu()
            }
            // Solid floating card so the search box and chips stay readable over the map.
            if (showSearch && !hikes.on) Column(Modifier.fillMaxWidth().padding(10.dp)
                .background(HamColors.Panel, RoundedCornerShape(16.dp))
                .border(1.dp, HamColors.Border, RoundedCornerShape(16.dp)).padding(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = st.query, onValueChange = vm::onQuery, singleLine = true,
                        placeholder = { Text("Callsign, frequency or town", fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }, modifier = Modifier.weight(1f),
                        trailingIcon = if (st.query.isBlank()) null else ({ MatchStepperInside(st.matchIndex(selectedId), st.matches.size, st.moreMatches, onClear = { vm.onQuery("") }) { vm.stepMatch(it) } }),
                    )
                    filterMenu()
                    // An arrow, not a ✕: the ✕ in the box clears the search, this only folds it away.
                    IconButton(onClick = { showSearch = false }) { Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "Hide search") }
                }
                trip?.let { TripBar(it, Modifier.padding(top = 8.dp), onOpen = onTrip, onClear = vm::clearTrip) }
                radar?.let { RadarBar(it, Modifier.padding(top = 8.dp)) }
                airBar(Modifier.padding(top = 8.dp))
            }
            val plane = air?.shown; val ship = ships?.shown; val balloon = balloons?.shown; val drone = drones?.shown; val parkSpot = parkSpots?.shown; val alertsHere = alerts?.shown.orEmpty(); val aresHere = ares?.shown
            val outdoor = outdoorPick.takeIf { selectedId == null }
            if (outdoor != null || aresHere != null || alertsHere.isNotEmpty() || parkSpot != null || drone != null || plane != null || ship != null || balloon != null) Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth(), horizontalAlignment = Alignment.End) {
                LocateButton(permitted, Modifier.padding(16.dp)) { lat, lon -> vm.locate(lat, lon) }
                Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(bottom = 8.dp)
                    .background(HamColors.Panel, RoundedCornerShape(16.dp)).border(1.dp, HamColors.Border, RoundedCornerShape(16.dp)).padding(top = 10.dp)) {
                    if (aresHere != null) AresCard(aresHere, here, onWinlink = { onMessage("winlink", it) }) { aresEdit = aresHere }
                    else if (alertsHere.isNotEmpty()) WeatherAlertCard(alertsHere)
                    else if (parkSpot != null) ParkSpotCard(parkSpot, here, parkSpots.now) { onLog(parkSpot.contact(System.currentTimeMillis())) }
                    else if (drone != null) DroneCard(drone, here, drones.now) else if (plane != null) AircraftCard(plane, here, air.now) else if (ship != null) ShipCard(ship, here, ships.now) else if (balloon != null) BalloonCard(balloon, here, balloons.now, if (ownBalloons) null else ({ runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, "https://sondehub.org/${Uri.encode(balloon.title)}".toUri())) } }))
                    else if (outdoor != null) OutdoorCard(outdoor)
                    IconButton(onClick = { vm.outdoorPick.value = null; aresAll.selected = null; vm.weatherAlerts.tapped = null; vm.parkSpots.selected = null; vm.drones.selected = null; vm.aircraft.selected = null; vm.ships.selected = null; vm.balloons.selected = null }, modifier = Modifier.align(Alignment.TopEnd)) { Icon(Icons.Filled.Close, contentDescription = "Close") }
                }
            } else (st.nearby.firstOrNull { it.station.id == selectedId }
                ?: (trip?.stations.orEmpty() + listOfNotNull(focused) + st.stacked.values.flatten()).firstOrNull { it.id == selectedId }
                    ?.let { nearest(listOf(it), st.myLat, st.myLon, 1).first() })?.let { n ->
                // Not modal: the map stays pannable and the card only closes with its close button.
                Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth(), horizontalAlignment = Alignment.End) {
                    LocateButton(permitted, Modifier.padding(16.dp)) { lat, lon -> vm.locate(lat, lon) }
                    Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(bottom = 8.dp)
                        .background(HamColors.Panel, RoundedCornerShape(16.dp)).border(1.dp, HamColors.Border, RoundedCornerShape(16.dp))
                        .heightIn(max = 300.dp).padding(top = 10.dp)) {
                        if (sight != null) Box(Modifier.verticalScroll(rememberScrollState())) { SightPanel(sight, sightPath, myFeet, stationFeet,
                            onMyFeet = { myFeet = it; heights.mine = it }, onStationFeet = { stationFeet = it; heights.set(sight.station, it) },
                            onBack = vm::closeLineOfSight, on3d = { show3d = true }) }
                        else if (cover != null) Box(Modifier.verticalScroll(rememberScrollState())) { CoveragePanel(cover, coverChoice ?: coverPrefs.of(cover.station), coverage, st.myLat?.let { a -> st.myLon?.let { a to it } }, tapped,
                            onChoice = { coverChoice = it; coverPrefs.save(cover.station, it); heights.set(cover.station, it.feet) }, onBack = vm::closeCoverage) }
                        else StationCard(n, airportFrequencies(st.nearby.map { it.station }, n.station.callsign),
                            onMessage = { via, call -> vm.clearFocus(); onMessage(via, call) }, onAdd = { onAddToStaging(it); vm.clearFocus() },
                            onSight = { vm.lineOfSight(n.station) }, onCoverage = { vm.showCoverage(n.station) },
                            sameSpot = st.sharingSpot(n.station), onOpen = { vm.selectedId.value = it.id })
                        Row(Modifier.align(Alignment.TopEnd)) {
                            if (sight == null && cover == null) FavoriteButton(n.station.favoriteKey in st.favorites) { vm.toggleFavorite(n.station) }
                            IconButton(onClick = vm::clearFocus) { Icon(Icons.Filled.Close, contentDescription = "Close") }
                        }
                    }
                }
            } ?: LocateButton(permitted, Modifier.align(Alignment.BottomEnd).padding(16.dp)) { lat, lon -> vm.locate(lat, lon) }
        }
    }
}

/** Centres the map on the radio's GPS if a UV-Pro is connected and has a fix, else on the phone's location. */
@SuppressLint("MissingPermission")
@Composable
private fun LocateButton(permitted: Boolean, modifier: Modifier, onFix: (Double, Double) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    SmallFloatingActionButton(
        onClick = {
            if (busy) return@SmallFloatingActionButton
            busy = true
            scope.launch {
                val link = Radio.link(ctx)
                val radio = if (link.connectionState.value == LinkState.Connected)
                    runCatching { withTimeout(4_000) { link.position() } }.getOrNull() else null
                val fix = radio ?: if (permitted) phoneLocation(ctx) else null
                busy = false
                when {
                    fix != null -> {
                        onFix(fix.first, fix.second)
                        Toast.makeText(ctx, if (radio != null) "Radio GPS" else "Phone location", Toast.LENGTH_SHORT).show()
                    }
                    !permitted -> Toast.makeText(ctx, "Allow location in Android settings, or connect a UV-Pro with GPS", Toast.LENGTH_LONG).show()
                    else -> Toast.makeText(ctx, "No location yet — try again outside", Toast.LENGTH_SHORT).show()
                }
            }
        },
        modifier = modifier, containerColor = HamColors.Panel,
    ) { Icon(Icons.Filled.MyLocation, contentDescription = "Go to my location", tint = HamColors.Blue) }
}

/** A fresh phone fix (GPS or network) within 10 s, else the last known one. */
@SuppressLint("MissingPermission")
internal suspend fun phoneLocation(ctx: Context): Pair<Double, Double>? {
    if (!hasLocation(ctx)) return null
    val lm = ctx.getSystemService(LocationManager::class.java) ?: return null
    val provider = listOf(LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        .firstOrNull { lm.allProviders.contains(it) && lm.isProviderEnabled(it) } ?: return null
    val fresh = withTimeoutOrNull(10_000) {
        suspendCancellableCoroutine<android.location.Location?> { c ->
            val cancel = android.os.CancellationSignal()
            c.invokeOnCancellation { cancel.cancel() }
            lm.getCurrentLocation(provider, cancel, ctx.mainExecutor) { c.resume(it) }
        }
    }
    val l = fresh ?: lm.getLastKnownLocation(provider) ?: return null
    return l.latitude to l.longitude
}

@Composable
private fun NearbySheet(st: MapState, onAdd: (Station) -> Unit, onOpen: (Station) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        SectionLabel(if (st.favoritesOnly && st.query.isBlank()) "Favorites" else "Nearby", top = 0.dp)
        if (StationKind.Gmrs in st.filters && !st.favoritesOnly) {
            val ctx = LocalContext.current
            // myGMRS terms forbid bulk copying, so we link out; frequencies/tones need your myGMRS login there.
            OutlinedButton(onClick = { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(MYGMRS_MAP_URL))) }) {
                Text("Find GMRS repeaters on myGMRS")
            }
        }
        st.emptyReason?.let { Text(it, Modifier.padding(vertical = 16.dp)) }
        LazyColumn { items(onePerAirport(st.nearby) { it.station }, key = { it.station.id }) { Box(Modifier.clickable { onOpen(it.station) }) { NearbyRow(it, it.station.favoriteKey in st.favorites, onAdd) }; HorizontalDivider(color = HamColors.Border) } }
    }
}

@Composable
private fun NearbyRow(n: Nearby, starred: Boolean, onAdd: (Station) -> Unit) {
    val s = n.station
    if (s.kind in APRS_KINDS) {
        Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
            Text("${if (starred) "★ " else ""}${s.callsign} · APRS${if (s.kind == StationKind.AprsDigi) " digi" else if (s.kind == StationKind.AprsIgate) " iGate" else ""} · ${distanceLabel(n.miles, n.compass)}",
                color = HamColors.Green, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            s.notes?.let { Text(it, color = HamColors.Text, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
        return
    }
    // Compact single-line rows so more fit on screen; long text is cut with "…" instead of wrapping letter by letter.
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(freqLabel(s.outputMhz), color = kindTextColor(s.kind), fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, softWrap = false)
                Text(listOfNotNull(offsetLabel(s), modeLabel(s).takeIf { it != "FM" }).joinToString(" · "), color = HamColors.Secondary,
                    fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text((if (starred) "★ " else "") + if (s.kind == StationKind.Airport) "${s.callsign} · ${s.notes?.split(" · ")?.getOrNull(1).orEmpty()} · ${distanceLabel(n.miles, n.compass)}"
                else "${s.callsign ?: "?"} · ${toneLabel(s.txTone)} · ${distanceLabel(n.miles, n.compass)}", color = HamColors.Text,
                fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            s.city?.let { Text(it, color = HamColors.Secondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        if (com.eastmanlabs.hamcompanion.station.bandOf(s.outputMhz) != com.eastmanlabs.hamcompanion.station.Band.Hf) // no HF radios to program
            OutlinedButton(onClick = { onAdd(s) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                modifier = Modifier.height(32.dp)) { Text("+ Radio", fontSize = 12.sp) }
    }
}

@SuppressLint("MissingPermission")
@Composable
private fun LocationUpdates(permitted: Boolean, onFix: (Double, Double) -> Unit) {
    val ctx = LocalContext.current
    DisposableEffect(permitted) {
        val lm = ctx.getSystemService(LocationManager::class.java)
        val listener = LocationListener { onFix(it.latitude, it.longitude) }
        if (permitted && lm != null) {
            val provider = listOf(LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
                .firstOrNull { lm.allProviders.contains(it) }
            provider?.let {
                lm.getLastKnownLocation(it)?.let { l -> onFix(l.latitude, l.longitude) }
                lm.requestLocationUpdates(it, 10_000L, 25f, listener, ctx.mainLooper)
            }
        }
        onDispose { lm?.removeUpdates(listener) }
    }
}

private fun jsonPair(x: Float, y: Float) = com.google.gson.JsonArray().apply { add(x); add(y) }
/** A feature's own two numbers, such as how far its icon is moved. */
private fun pairOf(name: String) = org.maplibre.android.style.expressions.Expression.raw("""["array","number",2,["get","$name"]]""")

@SuppressLint("MissingPermission")
@Composable
private fun StationMap(
    stations: List<Station>, permitted: Boolean, vm: MapViewModel, imported: List<ImportedMap>,
    trackFor: suspend (String) -> List<Pair<Double, Double>>,
    trip: ShownTrip?,
    focusLine: MapViewModel.FocusLine?, sight: SightPath?, hills: Boolean, coverage: Coverage?, spot: Pair<Double, Double>?, me: Pair<Double, Double>?, radar: RadarState?, air: AircraftState?, ships: ShipState?, balloons: BalloonState?, drones: DroneState?, parkSpots: ParkSpotsState?, alerts: WeatherAlertState?, ares: AresStations?, topo: TopoState?, trails: OutdoorLayer?, land: OutdoorLayer?, hikes: TrailPlan,
) {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mapView = remember { darkMapView(ctx) }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var shownZoom by remember { mutableStateOf(vm.startCamera()?.third ?: DEFAULT_ZOOM) }

    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> {}
            }
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs); mapView.onPause(); mapView.onStop(); mapView.onDestroy() }
    }
    val aresNow by androidx.compose.runtime.rememberUpdatedState(ares) // the tap listener below is made only once
    LaunchedEffect(mapView) {
        mapView.getMapAsync { m ->
            map = m
            // Filter button sits top-right; keep the compass (shown when rotated) below it.
            m.uiSettings.setCompassMargins(0, (72 * mapView.resources.displayMetrics.density).toInt(), (16 * mapView.resources.displayMetrics.density).toInt(), 0)
            val (lat, lon, zoom) = vm.startCamera() ?: Triple(DEFAULT_SPOT.first, DEFAULT_SPOT.second, DEFAULT_ZOOM)
            m.cameraPosition = CameraPosition.Builder().target(LatLng(lat, lon)).zoom(zoom).build()
            m.addOnMapClickListener { p ->
                if (hikes.on) { hikes.add(com.eastmanlabs.hamcompanion.trip.LatLon(p.latitude, p.longitude)); return@addOnMapClickListener true }
                val pt = m.projection.toScreenLocation(p)
                val station = m.dotNear(pt, 24f, "ares")?.getStringProperty("key")
                vm.outdoorPick.value = null
                aresNow?.selected = station
                val parkSpot = if (station == null) m.dotNear(pt, 24f, "park-spots")?.getStringProperty("key") else null
                vm.parkSpots.selected = parkSpot; vm.weatherAlerts.tapped = null
                val drone = if (station == null && parkSpot == null) m.dotNear(pt, 24f, "drones")?.getStringProperty("key") else null
                vm.drones.selected = drone
                val plane = if (station == null && parkSpot == null && drone == null) m.dotNear(pt, 24f, "aircraft")?.getStringProperty("hex") else null
                vm.aircraft.selected = plane
                val ship = if (station == null && parkSpot == null && drone == null && plane == null) m.dotNear(pt, 24f, "ships")?.getStringProperty("mmsi")?.toIntOrNull() else null
                vm.ships.selected = ship
                val balloon = if (station == null && parkSpot == null && drone == null && plane == null && ship == null) m.dotNear(pt, 24f, "balloons")?.getStringProperty("id")?.toIntOrNull() else null
                vm.balloons.selected = balloon
                if (station != null || parkSpot != null || drone != null || plane != null || ship != null || balloon != null) { vm.clearFocus(); return@addOnMapClickListener true }
                val hit = m.dotNear(pt, 24f, "trip-dots", "station-dots") { dot ->
                    val by = if (dot.hasNonNullValueForProperty("shift")) dot.getProperty("shift").asJsonArray else return@dotNear android.graphics.PointF(0f, 0f)
                    val dp = mapView.resources.displayMetrics.density
                    android.graphics.PointF(by[0].asFloat * dp, by[1].asFloat * dp)
                }
                hit?.getStringProperty("id")?.let { vm.selectedId.value = it; true } ?: run {
                    vm.tapped.value = p.latitude to p.longitude
                    // Not while a card is open: a tap measures coverage then.
                    if (vm.selectedId.value == null) {
                        vm.weatherAlerts.tapped = p.latitude to p.longitude
                        val near = 14 * mapView.resources.displayMetrics.density
                        fun Feature.read(): (String) -> String? = { k -> if (hasNonNullValueForProperty(k)) getStringProperty(k).trim().ifEmpty { null } else null }
                        vm.outdoorPick.value = m.queryRenderedFeatures(android.graphics.RectF(pt.x - near, pt.y - near, pt.x + near, pt.y + near), "trails-line").let { l -> l.firstOrNull { it.hasNonNullValueForProperty("name") } ?: l.firstOrNull() }?.let { trailPick(it.read()) }
                            ?: m.queryRenderedFeatures(pt, "land-fill").firstOrNull()?.let { landPick(it.read()) }
                    }
                    false
                }
            }
            m.addOnCameraIdleListener {
                shownZoom = m.cameraPosition.zoom
                val b = m.projection.visibleRegion.latLngBounds
                vm.onCameraMoved(b.latitudeSouth, b.longitudeWest, b.latitudeNorth, b.longitudeEast)
                m.cameraPosition.target?.let { t ->
                    vm.aircraft.view = AirView(t.latitude, t.longitude, com.eastmanlabs.hamcompanion.geo.distanceMiles(t.latitude, t.longitude, b.latitudeNorth, b.longitudeEast))
                }
                vm.weatherAlerts.view = vm.aircraft.view
                MapArea("", b.latitudeSouth, b.longitudeWest, b.latitudeNorth, b.longitudeEast).let { vm.trails.view = it; vm.land.view = it }
                m.cameraPosition.target?.let { t -> vm.onCameraIdle(t.latitude, t.longitude, m.cameraPosition.zoom) }
            }
            m.setStyle(Style.Builder().fromUri(MAP_STYLE_URL)) { s ->
                val ink = HamColors.onMap; val icons = HamColors.movingIcons
                s.addSource(GeoJsonSource("tracks"))
                s.addLayer(LineLayer("track-lines", "tracks").withProperties(lineColor(hex(ink.green)), lineWidth(2f), lineOpacity(0.7f)))
                s.addSource(GeoJsonSource("alerts")); s.addSource(GeoJsonSource("land")); s.addSource(GeoJsonSource("trails"))
                // Under the place names, so towns can still be read.
                val names = s.layers.firstOrNull { it is SymbolLayer }?.id ?: "track-lines"
                val alertColor = switchCase(toBool(get("warning")), literal(hex(ink.red)), literal(hex(ink.amber)))
                val access = org.maplibre.android.style.expressions.Expression.match(get("Pub_Access"), literal(hex(ink.secondary)), org.maplibre.android.style.expressions.Expression.stop("OA", literal(hex(ink.green))),
                    org.maplibre.android.style.expressions.Expression.stop("RA", literal(hex(ink.amber))), org.maplibre.android.style.expressions.Expression.stop("XA", literal(hex(ink.red))))
                s.addLayerBelow(FillLayer("land-fill", "land").withProperties(fillColor(toColor(access)), fillOpacity(0.2f)), names)
                s.addLayerBelow(LineLayer("land-line", "land").withProperties(lineColor(toColor(access)), lineWidth(1f), lineOpacity(0.8f)), names)
                fun byZoom(far: Float, near: Float) = org.maplibre.android.style.expressions.Expression.interpolate(org.maplibre.android.style.expressions.Expression.linear(), org.maplibre.android.style.expressions.Expression.zoom(), org.maplibre.android.style.expressions.Expression.stop(10f, far), org.maplibre.android.style.expressions.Expression.stop(13f, near))
                // A dark edge, so trails show on the light topo map and on the dark one.
                s.addLayerBelow(LineLayer("trails-edge", "trails").withProperties(lineColor("#1a1a1a"), lineWidth(byZoom(1.6f, 4f)), lineOpacity(0.7f)), names)
                s.addLayerBelow(LineLayer("trails-line", "trails").withProperties(lineColor("#ff9d5c"), lineWidth(byZoom(0.9f, 2.2f))), names)
                s.addLayerBelow(FillLayer("alerts-fill", "alerts").withProperties(fillColor(toColor(alertColor)), fillOpacity(0.22f)), names)
                s.addLayerBelow(LineLayer("alerts-line", "alerts").withProperties(lineColor(toColor(alertColor)), lineWidth(1.5f), lineOpacity(0.9f)), names)
                s.addSource(GeoJsonSource("stations"))
                s.addLayer(SymbolLayer("station-dots", "stations").withProperties(
                    iconImage(get("kind")), iconAllowOverlap(true), iconIgnorePlacement(true),
                    iconOffset(pairOf("shift")),
                ))
                s.addLayer(SymbolLayer("station-labels", "stations").withProperties(
                    textField(get("label")), textSize(11f), textColor(hex(ink.text)), textHaloColor(hex(ink.background)), textHaloWidth(1.5f),
                    textFont(arrayOf("Noto Sans Regular")),
                    // In text sizes, so the name moves along with its icon.
                    textOffset(pairOf("nameShift")),
                ))
                s.addSource(GeoJsonSource("trip-route"))
                s.addLayerBelow(LineLayer("trip-line", "trip-route").withProperties(lineColor(hex(ink.blue)), lineWidth(4f), lineOpacity(0.85f)), "station-dots")
                s.addSource(GeoJsonSource("trip-stations"))
                s.addLayer(CircleLayer("trip-dots", "trip-stations").withProperties(
                    circleRadius(8f), circleColor(hex(ink.amber)), circleStrokeWidth(2.5f), circleStrokeColor(hex(ink.text)),
                ))
                s.addLayer(SymbolLayer("trip-labels", "trip-stations").withProperties(
                    textField(get("label")), textSize(12f), textColor(hex(ink.amber)), textHaloColor(hex(ink.background)), textHaloWidth(1.5f),
                    textFont(arrayOf("Noto Sans Regular")), textOffset(arrayOf(0f, 1.4f)),
                ))
                // Stops along the way: numbered, in the route's colour so they don't look like stations.
                s.addSource(GeoJsonSource("trip-stops"))
                s.addLayer(CircleLayer("trip-stops", "trip-stops").withProperties(
                    circleRadius(11f), circleColor(hex(ink.background)), circleStrokeWidth(2.5f), circleStrokeColor(hex(ink.blue))))
                s.addLayer(SymbolLayer("trip-stop-numbers", "trip-stops").withProperties(
                    textField(get("label")), textSize(13f), textColor(hex(ink.text)), textFont(arrayOf("Noto Sans Regular")), textAllowOverlap(true)))
                s.addSource(GeoJsonSource("focus-line"))
                s.addLayer(LineLayer("focus-line", "focus-line").withProperties(
                    lineColor(hex(ink.green)), lineWidth(3f), lineDasharray(arrayOf(2f, 1.5f))))
                s.addLayer(SymbolLayer("focus-label", "focus-line").withProperties(
                    textField(get("label")), textSize(14f), textColor(hex(ink.green)), textHaloColor(hex(ink.background)),
                    textHaloWidth(2f), textFont(arrayOf("Noto Sans Regular")), symbolPlacement("line-center")))
                s.addSource(GeoJsonSource("sight"))
                s.addLayerBelow(LineLayer("sight-line", "sight").withProperties(lineColor(toColor(get("color"))), lineWidth(5f)), "station-dots")
                s.addSource(GeoJsonSource("sight-worst"))
                s.addLayer(CircleLayer("sight-worst", "sight-worst").withProperties(
                    circleRadius(7f), circleColor(toColor(get("color"))), circleStrokeWidth(2f), circleStrokeColor(hex(ink.text))))
                s.addSource(GeoJsonSource("cover-spot"))
                s.addLayer(CircleLayer("cover-spot", "cover-spot").withProperties(
                    circleRadius(6f), circleColor(hex(ink.background)), circleStrokeWidth(3f), circleStrokeColor(hex(ink.text))))
                s.addSource(GeoJsonSource("aircraft"))
                s.addLayer(SymbolLayer("aircraft", "aircraft").withProperties(
                    iconImage("plane"), iconAllowOverlap(true), iconIgnorePlacement(true), iconRotate(toNumber(get("track"))), iconRotationAlignment("map"),
                    // Hundreds of planes fit on a zoomed-out map: draw them small, and name them only up close.
                    iconSize(interpolate(linear(), zoom(), stop(5, 0.35f), stop(9, 1f))),
                    textField(step(zoom(), literal(""), stop(8, get("label")))), textSize(11f), textColor(hex(ink.text)), textHaloColor(hex(ink.background)), textHaloWidth(1.5f),
                    textFont(arrayOf("Noto Sans Regular")), textOffset(arrayOf(0f, 1.6f)), textOptional(true)))
                s.addSource(GeoJsonSource("ships"))
                s.addLayerBelow(SymbolLayer("ships", "ships").withProperties(
                    iconImage(get("icon")), iconAllowOverlap(true), iconIgnorePlacement(true), iconRotate(toNumber(get("way"))), iconRotationAlignment("map"),
                    iconSize(interpolate(linear(), zoom(), stop(7, 0.5f), stop(11, 1f))),
                    textField(step(zoom(), literal(""), stop(9, get("label")))), textSize(11f), textColor(hex(ink.text)), textHaloColor(hex(ink.background)), textHaloWidth(1.5f),
                    textFont(arrayOf("Noto Sans Regular")), textOffset(arrayOf(0f, 1.6f)), textOptional(true)), "aircraft")
                s.addSource(GeoJsonSource("balloon-paths"))
                s.addLayerBelow(LineLayer("balloon-paths", "balloon-paths").withProperties(lineColor(hex(icons.balloon)), lineWidth(3f), lineOpacity(0.8f)), "aircraft")
                s.addSource(GeoJsonSource("balloon-ahead"))
                s.addLayerBelow(LineLayer("balloon-ahead", "balloon-ahead").withProperties(lineColor(hex(icons.balloon)), lineWidth(2f), lineDasharray(arrayOf(2f, 2f))), "aircraft")
                s.addSource(GeoJsonSource("balloon-landing"))
                s.addLayer(CircleLayer("balloon-landing", "balloon-landing").withProperties(circleRadius(7f), circleColor(hex(ink.background)), circleStrokeWidth(3f), circleStrokeColor(hex(icons.balloon))))
                s.addSource(GeoJsonSource("balloons"))
                s.addLayer(SymbolLayer("balloons", "balloons").withProperties(
                    iconImage(get("icon")), iconAllowOverlap(true), iconIgnorePlacement(true),
                    textField(get("label")), textSize(11f), textColor(hex(ink.text)), textHaloColor(hex(ink.background)), textHaloWidth(1.5f),
                    textFont(arrayOf("Noto Sans Regular")), textOffset(arrayOf(0f, 1.9f)), textOptional(true)))
                s.addSource(GeoJsonSource("drone-paths"))
                s.addLayer(LineLayer("drone-paths", "drone-paths").withProperties(lineColor(hex(icons.drone)), lineWidth(3f), lineOpacity(0.8f)))
                s.addSource(GeoJsonSource("drone-pilot"))
                s.addLayer(CircleLayer("drone-pilot", "drone-pilot").withProperties(circleRadius(6f), circleColor(hex(ink.background)), circleStrokeWidth(3f), circleStrokeColor(hex(icons.drone))))
                s.addSource(GeoJsonSource("drones"))
                s.addLayer(SymbolLayer("drones", "drones").withProperties(
                    iconImage(get("icon")), iconAllowOverlap(true), iconIgnorePlacement(true),
                    textField(step(zoom(), literal(""), stop(11, get("label")))), textSize(11f), textColor(hex(ink.text)), textHaloColor(hex(ink.background)), textHaloWidth(1.5f),
                    textFont(arrayOf("Noto Sans Regular")), textOffset(arrayOf(0f, 1.8f)), textOptional(true)))
                s.addSource(GeoJsonSource("ares"))
                s.addLayer(SymbolLayer("ares", "ares").withProperties(
                    iconImage("ares"), iconAllowOverlap(true), iconIgnorePlacement(true),
                    textField(step(zoom(), literal(""), stop(9, get("label")))), textSize(11f), textColor(hex(ink.text)), textHaloColor(hex(ink.background)), textHaloWidth(1.5f),
                    textFont(arrayOf("Noto Sans Regular")), textOffset(arrayOf(0f, 1.6f)), textOptional(true)))
                s.addSource(GeoJsonSource("park-spots"))
                s.addLayer(SymbolLayer("park-spots", "park-spots").withProperties(
                    iconImage("park-spot"), iconAllowOverlap(true), iconIgnorePlacement(true), iconSize(interpolate(linear(), zoom(), stop(3, 0.7f), stop(7, 1f))),
                    textField(step(zoom(), literal(""), stop(5, get("label")))), textSize(11f), textColor(hex(ink.text)), textHaloColor(hex(ink.background)), textHaloWidth(1.5f),
                    textFont(arrayOf("Noto Sans Regular")), textOffset(arrayOf(0f, 1.6f)), textOptional(true)))
                style = s
            }
        }
    }
    LaunchedEffect(style, air, air?.aircraft) {
        style?.getSourceAs<GeoJsonSource>("aircraft")?.setGeoJson(FeatureCollection.fromFeatures(air?.aircraft.orEmpty().map {
            Feature.fromGeometry(Point.fromLngLat(it.lon, it.lat)).apply {
                addStringProperty("hex", it.hex); addStringProperty("label", it.name); addNumberProperty("track", it.track ?: 0.0)
            }
        }))
    }
    LaunchedEffect(style, ships, ships?.ships) {
        style?.getSourceAs<GeoJsonSource>("ships")?.setGeoJson(FeatureCollection.fromFeatures(ships?.ships.orEmpty().map {
            Feature.fromGeometry(Point.fromLngLat(it.lon, it.lat)).apply {
                addStringProperty("mmsi", "${it.mmsi}"); addStringProperty("label", it.title); addStringProperty("icon", it.icon.name); addNumberProperty("way", it.way ?: 0.0)
            }
        }))
    }
    LaunchedEffect(style, alerts, alerts?.alerts) {
        // Warnings last, so they're drawn over watches.
        val l = alerts?.alerts.orEmpty().sortedBy { it.warning }
        val shapes = withContext(Dispatchers.Default) {
            FeatureCollection.fromFeatures(l.flatMap { a -> a.areas.map { rings ->
                Feature.fromGeometry(org.maplibre.geojson.Polygon.fromLngLats(rings.map { r -> r.map { Point.fromLngLat(it.second, it.first) } })).apply { addBooleanProperty("warning", a.warning) }
            } })
        }
        style?.getSourceAs<GeoJsonSource>("alerts")?.setGeoJson(shapes)
    }
    listOf("trails" to trails, "land" to land).forEach { (id, layer) ->
        LaunchedEffect(style, layer, layer?.json) { style?.getSourceAs<GeoJsonSource>(id)?.setGeoJson(layer?.json ?: """{"type":"FeatureCollection","features":[]}""") }
    }
    LaunchedEffect(style, ares, ares?.list) {
        style?.getSourceAs<GeoJsonSource>("ares")?.setGeoJson(FeatureCollection.fromFeatures(ares?.list.orEmpty().map {
            Feature.fromGeometry(Point.fromLngLat(it.lon, it.lat)).apply { addStringProperty("key", it.key); addStringProperty("label", it.name) }
        }))
    }
    LaunchedEffect(style, parkSpots, parkSpots?.spots) {
        style?.getSourceAs<GeoJsonSource>("park-spots")?.setGeoJson(FeatureCollection.fromFeatures(parkSpots?.spots.orEmpty().map {
            Feature.fromGeometry(Point.fromLngLat(it.lon, it.lat)).apply { addStringProperty("key", it.key); addStringProperty("label", it.call) }
        }))
    }
    LaunchedEffect(style, drones?.shown?.pilot) {
        style?.getSourceAs<GeoJsonSource>("drone-pilot")?.setGeoJson(FeatureCollection.fromFeatures(listOfNotNull(drones?.shown?.pilot?.let { Feature.fromGeometry(Point.fromLngLat(it.lon, it.lat)) })))
    }
    LaunchedEffect(style, drones, drones?.drones) {
        val l = drones?.drones.orEmpty()
        style?.getSourceAs<GeoJsonSource>("drone-paths")?.setGeoJson(FeatureCollection.fromFeatures(l.filter { it.path.size > 1 }.map { d -> Feature.fromGeometry(LineString.fromLngLats(d.path.map { Point.fromLngLat(it.second, it.first) })) }))
        style?.getSourceAs<GeoJsonSource>("drones")?.setGeoJson(FeatureCollection.fromFeatures(l.map {
            Feature.fromGeometry(Point.fromLngLat(it.spot.lon, it.spot.lat)).apply { addStringProperty("key", it.key); addStringProperty("label", it.title); addStringProperty("icon", if (it.emergency) "drone-emergency" else "drone") }
        }))
    }
    LaunchedEffect(style, balloons?.shown?.landing) {
        val l = balloons?.shown?.landing
        style?.getSourceAs<GeoJsonSource>("balloon-ahead")?.setGeoJson(FeatureCollection.fromFeatures(listOfNotNull(l?.let { Feature.fromGeometry(LineString.fromLngLats(it.path.map { p -> Point.fromLngLat(p.second, p.first) })) })))
        style?.getSourceAs<GeoJsonSource>("balloon-landing")?.setGeoJson(FeatureCollection.fromFeatures(listOfNotNull(l?.let { Feature.fromGeometry(Point.fromLngLat(it.lon, it.lat)) })))
    }
    LaunchedEffect(style, balloons, balloons?.balloons) {
        val l = balloons?.balloons.orEmpty()
        style?.getSourceAs<GeoJsonSource>("balloon-paths")?.setGeoJson(FeatureCollection.fromFeatures(l.filter { it.path.size > 1 }.map { b -> Feature.fromGeometry(LineString.fromLngLats(b.path.map { Point.fromLngLat(it.second, it.first) })) }))
        style?.getSourceAs<GeoJsonSource>("balloons")?.setGeoJson(FeatureCollection.fromFeatures(l.map {
            Feature.fromGeometry(Point.fromLngLat(it.fix.lon, it.fix.lat)).apply {
                addStringProperty("id", "${it.id}"); addStringProperty("label", it.title); addStringProperty("icon", if (it.falling) "balloon-down" else "balloon-up")
            }
        }))
    }
    LaunchedEffect(map) {
        val m = map ?: return@LaunchedEffect
        vm.camera.collect { a ->
            m.easeCamera(CameraUpdateFactory.newLatLngBounds(LatLngBounds.from(a.north, a.east, a.south, a.west), 60), 800)
        }
    }
    LaunchedEffect(style, permitted) {
        val s = style ?: return@LaunchedEffect
        val m = map ?: return@LaunchedEffect
        if (permitted && !m.locationComponent.isLocationComponentActivated) {
            m.locationComponent.activateLocationComponent(LocationComponentActivationOptions.builder(ctx, s).build())
            m.locationComponent.isLocationComponentEnabled = true
            if (!vm.hasCameraTarget && vm.startCamera() == null) m.locationComponent.lastKnownLocation?.let { m.cameraPosition = CameraPosition.Builder().target(LatLng(it.latitude, it.longitude)).zoom(11.0).build() }
        }
    }
    val rasters = topo?.saved.orEmpty() + imported
    LaunchedEffect(style, topo != null, rasters) {
        val s = style ?: return@LaunchedEffect
        s.layers.filter { it.id.startsWith("imp-") }.forEach { s.removeLayer(it) }
        s.sources.filter { it.id.startsWith("imp-") }.forEach { s.removeSource(it) }
        // The live map first, with the saved areas and imported maps over it.
        if (topo != null) {
            s.addSource(RasterSource("imp-usgs", TileSet("2.1.0", TOPO_TILES).apply { setMaxZoom(TOPO_MAX_ZOOM.toFloat()); attribution = TOPO_CREDIT }, 256))
            s.addLayerBelow(RasterLayer("imp-usgs", "imp-usgs"), "track-lines")
        }
        // Raster MBTiles (e.g. T.REX Arms ATAK export) drawn above the base map, below station dots.
        rasters.forEachIndexed { i, m ->
            s.addSource(RasterSource("imp-$i", "mbtiles://${m.file.absolutePath}", 256))
            s.addLayerBelow(RasterLayer("imp-$i", "imp-$i"), "track-lines") // under every app layer (trip, tracks, dots)
        }
        // These cover the place names, so what is normally drawn under the names has to move over them, or it couldn't be seen.
        val above = if (s.layers.any { it.id.startsWith("imp-") }) "track-lines" else s.layers.firstOrNull { it is SymbolLayer }?.id ?: "track-lines"
        listOf("land-fill", "land-line", "trails-edge", "trails-line", "alerts-fill", "alerts-line").forEach { id -> s.getLayer(id)?.let { s.removeLayer(it); s.addLayerBelow(it, above) } }
    }
    LaunchedEffect(style, stations) {
        // Short tracks for the 20 most recent moving APRS stations in view.
        val src = style?.getSourceAs<GeoJsonSource>("tracks") ?: return@LaunchedEffect
        val lines = stations.filter { it.kind in APRS_KINDS }.take(20).mapNotNull { st ->
            trackFor(st.callsign ?: return@mapNotNull null).takeIf { it.size >= 2 }
                ?.let { pts -> Feature.fromGeometry(LineString.fromLngLats(pts.map { (lat, lon) -> Point.fromLngLat(lon, lat) })) }
        }
        src.setGeoJson(FeatureCollection.fromFeatures(lines))
    }
    LaunchedEffect(style, stations, me, shownZoom) {
        val src = style?.getSourceAs<GeoJsonSource>("stations") ?: return@LaunchedEffect
        val shifts = withContext(Dispatchers.Default) { spreadIcons(stations, me, shownZoom) }
        src.setGeoJson(FeatureCollection.fromFeatures(stations.map {
            Feature.fromGeometry(Point.fromLngLat(it.lon, it.lat)).apply {
                addStringProperty("id", it.id); addStringProperty("kind", it.kind.name); addStringProperty("label", it.callsign ?: freqLabel(it.outputMhz))
                val by = shifts[it.id] ?: Shift(0f, 0f)
                addProperty("shift", jsonPair(by.x, by.y)); addProperty("nameShift", jsonPair(by.x / 11f, 1.6f + by.y / 11f))
            }
        }))
    }
    LaunchedEffect(style, trip, hikes.on, hikes.points, hikes.way) {
        val s = style ?: return@LaunchedEffect
        // A hike being planned takes the place of the trip that's shown.
        val pts = if (hikes.on) hikes.way?.points.orEmpty() else trip?.trip?.route?.points.orEmpty(); val picks = trip?.stations.orEmpty()
        s.getSourceAs<GeoJsonSource>("trip-route")?.setGeoJson(FeatureCollection.fromFeatures(
            if (pts.size < 2) emptyList() else listOf(Feature.fromGeometry(LineString.fromLngLats(pts.map { Point.fromLngLat(it.lon, it.lat) })))))
        s.getSourceAs<GeoJsonSource>("trip-stops")?.setGeoJson(FeatureCollection.fromFeatures((if (hikes.on) hikes.points else trip?.trip?.let { t -> (if (t.hike != null) listOf(t.from) else emptyList()) + t.stops.map { com.eastmanlabs.hamcompanion.trip.LatLon(it.lat, it.lon) } }.orEmpty()).mapIndexed { i, p ->
            Feature.fromGeometry(Point.fromLngLat(p.lon, p.lat)).apply { addStringProperty("label", "${i + 1}") }
        }))
        s.getSourceAs<GeoJsonSource>("trip-stations")?.setGeoJson(FeatureCollection.fromFeatures(picks.map {
            Feature.fromGeometry(Point.fromLngLat(it.lon, it.lat)).apply {
                addStringProperty("id", it.id); addStringProperty("label", it.callsign ?: freqLabel(it.outputMhz))
            }
        }))
    }
    // Recolour dots when the icon pack or theme changes in Settings → Appearance.
    val glyphs = StationKind.entries.associateWith { rememberVectorPainter(kindIcon(it)) }
    val density = LocalDensity.current; val tree = rememberVectorPainter(Icons.Filled.Park); val star = rememberVectorPainter(Icons.Filled.Emergency)
    LaunchedEffect(style, HamColors.iconPack, HamColors.palette) {
        val s = style ?: return@LaunchedEffect
        s.addImage("ares", aresBitmap(star, HamColors.onMap.red, HamColors.onMap.background, density))
        s.addImage("park-spot", parkSpotBitmap(tree, HamColors.onMap.green, HamColors.onMap.background, density))
        s.addImage("plane", planeBitmap(HamColors.movingIcons.aircraft, HamColors.onMap.background, density))
        for (down in listOf(false, true)) s.addImage(if (down) "balloon-down" else "balloon-up", balloonBitmap(down, HamColors.onMap, density))
        for (bad in listOf(false, true)) s.addImage(if (bad) "drone-emergency" else "drone", droneBitmap(bad, HamColors.onMap, density))
        ShipIcon.entries.forEach { s.addImage(it.name, shipBitmap(it, HamColors.onMap, density)) }
        StationKind.entries.forEach { s.addImage(it.name, markerBitmap(it, glyphs.getValue(it), kindColor(it), HamColors.onMap.background, density)) }
    }
    LaunchedEffect(style, focusLine) {
        val src = style?.getSourceAs<GeoJsonSource>("focus-line") ?: return@LaunchedEffect
        src.setGeoJson(FeatureCollection.fromFeatures(listOfNotNull(focusLine?.let { f ->
            Feature.fromGeometry(LineString.fromLngLats(listOf(Point.fromLngLat(f.from.second, f.from.first), Point.fromLngLat(f.to.second, f.to.first))))
                .apply { addStringProperty("label", f.label) }
        })))
    }
    LaunchedEffect(style, sight) {
        val s = style ?: return@LaunchedEffect
        s.getSourceAs<GeoJsonSource>("sight")?.setGeoJson(FeatureCollection.fromFeatures(sight?.runs().orEmpty().map { (c, pts) ->
            Feature.fromGeometry(LineString.fromLngLats(pts.map { Point.fromLngLat(it.lon, it.lat) })).apply { addStringProperty("color", hex(clearanceColor(c, HamColors.onMap))) }
        }))
        s.getSourceAs<GeoJsonSource>("sight-worst")?.setGeoJson(FeatureCollection.fromFeatures(listOfNotNull(sight?.worst?.let {
            Feature.fromGeometry(Point.fromLngLat(it.lon, it.lat)).apply { addStringProperty("color", hex(clearanceColor(sight.verdict, HamColors.onMap))) }
        })))
    }
    LaunchedEffect(style, hills) {
        val s = style ?: return@LaunchedEffect
        if (!hills) { s.removeLayer("hills"); s.removeSource("hills"); return@LaunchedEffect }
        if (s.getSource("hills") != null) return@LaunchedEffect
        s.addSource(RasterDemSource("hills", TileSet("2.1.0", TERRAIN_TILES_URL).apply { encoding = "terrarium"; setMaxZoom(13f) }, 256))
        // The base map is nearly black, so slopes facing the light have to do most of the work.
        val layer = HillshadeLayer("hills", "hills").withProperties(hillshadeExaggeration(0.6f),
            hillshadeHighlightColor(arrayOf("rgba(255,255,255,0.35)")), hillshadeShadowColor(arrayOf("rgba(0,0,0,0.8)")))
        // Under the place names of the base map.
        s.addLayerBelow(layer, s.layers.firstOrNull { it is SymbolLayer }?.id ?: "track-lines")
    }
    LaunchedEffect(style, coverage, HamColors.palette) {
        val s = style ?: return@LaunchedEffect
        val c = coverage
        if (c == null) { s.removeLayer("coverage"); s.removeSource("coverage"); return@LaunchedEffect }
        val colors = Strength.entries.map { coverageColor(it).toArgb() }
        val picture = withContext(Dispatchers.Default) {
            Bitmap.createBitmap(c.pixels(COVERAGE_PIXELS) { it?.let { l -> colors[l.ordinal] } ?: 0 }, COVERAGE_PIXELS, COVERAGE_PIXELS, Bitmap.Config.ARGB_8888)
        }
        val corners = LatLngQuad(LatLng(c.north, c.west), LatLng(c.north, c.east), LatLng(c.south, c.east), LatLng(c.south, c.west))
        val old = s.getSourceAs<ImageSource>("coverage")
        if (old != null) { old.setCoordinates(corners); old.setImage(picture); return@LaunchedEffect }
        s.addSource(ImageSource("coverage", corners, picture))
        // Under the place names, so towns can still be read.
        s.addLayerBelow(RasterLayer("coverage", "coverage").withProperties(rasterOpacity(COVERAGE_OPACITY), rasterFadeDuration(0f)),
            if (s.layers.any { it.id.startsWith("imp-") }) "track-lines" else s.layers.firstOrNull { it is SymbolLayer }?.id ?: "track-lines")
    }
    LaunchedEffect(style, radar, radar?.latest, radar?.playing, topo != null, rasters) {
        val s = style ?: return@LaunchedEffect
        val latest = radar?.latest
        val wanted = if (latest == null) emptyList() else if (radar.playing) radarFrames(latest) else listOf(latest)
        radar?.frame = null
        s.layers.map { it.id }.filter { it.startsWith("radar-") }.forEach { s.removeLayer(it) }
        val ids = wanted.map { "radar-$it" }
        s.sources.map { it.id }.filter { it.startsWith("radar-") && it !in ids }.forEach { s.removeSource(it) }
        // Under the place names, but over an imported map, which covers those.
        val above = if (topo != null || imported.isNotEmpty()) "track-lines" else s.layers.firstOrNull { it is SymbolLayer }?.id ?: "track-lines"
        val layers = wanted.map { t ->
            val id = "radar-$t"
            if (s.getSource(id) == null) s.addSource(RasterSource(id, TileSet("2.1.0", radarTiles(t)).apply { setMaxZoom(RADAR_MAX_ZOOM) }, 256))
            // A fully clear layer wouldn't fetch its tiles, so waiting pictures are only nearly clear.
            RasterLayer(id, id).withProperties(rasterOpacity(if (t == latest) RADAR_OPACITY else RADAR_WAITING), rasterFadeDuration(0f))
                .apply { rasterOpacityTransition = TransitionOptions(0, 0) }.also { s.addLayerBelow(it, above) }
        }
        if (radar?.playing != true || latest == null) return@LaunchedEffect
        // Have every picture first: a missing one would look like the rain had stopped.
        radar.loading = true
        try { withTimeoutOrNull(RADAR_LOAD_MS) { mapView.awaitIdle() } } finally { radar.loading = false }
        var shown = layers.lastIndex
        while (true) {
            val next = (shown + 1) % layers.size
            layers[next].setProperties(rasterOpacity(RADAR_OPACITY)); layers[shown].setProperties(rasterOpacity(RADAR_WAITING))
            shown = next; radar.frame = wanted[next]
            delay(if (next == layers.lastIndex) 1_500 else 450)
        }
    }
    LaunchedEffect(style, spot) {
        style?.getSourceAs<GeoJsonSource>("cover-spot")?.setGeoJson(FeatureCollection.fromFeatures(listOfNotNull(spot?.let { Feature.fromGeometry(Point.fromLngLat(it.second, it.first)) })))
    }
    AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())
}

private const val RADAR_OPACITY = 0.6f
private const val RADAR_WAITING = 0.001f
private const val RADAR_LOAD_MS = 10_000L

/** The base map is dark, so the view is too until it loads; MapLibre's own is light beige. */
internal fun darkMapView(ctx: Context) = MapView(ctx, org.maplibre.android.maps.MapLibreMapOptions.createFromAttributes(ctx).foregroundLoadColor(MAP_LOADING_COLOR))
    .apply { onCreate(null) }
private const val MAP_LOADING_COLOR = 0xFF0C0C0C.toInt()

/** Returns when the map has fetched and drawn everything it wants. */
private suspend fun MapView.awaitIdle() = suspendCancellableCoroutine<Unit> { c ->
    lateinit var l: MapView.OnDidBecomeIdleListener
    l = MapView.OnDidBecomeIdleListener { removeOnDidBecomeIdleListener(l); if (c.isActive) c.resume(Unit) }
    addOnDidBecomeIdleListener(l)
    c.invokeOnCancellation { post { removeOnDidBecomeIdleListener(l) } }
}

/** One station: details that scroll if they're long, and the buttons always in view below them. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun StationCard(
    n: Nearby, airport: List<Station>, onMessage: (via: String, call: String) -> Unit, onAdd: (Station) -> Unit, onSight: () -> Unit, onCoverage: () -> Unit,
    sameSpot: List<Station> = emptyList(), onOpen: (Station) -> Unit = {},
) {
    val s = n.station
    // Airports and DMR repeaters have an add button on each of their channels instead.
    val single = s.kind != StationKind.Airport && s.kind != StationKind.Dmr
    val addable = single && s.kind !in APRS_KINDS && com.eastmanlabs.hamcompanion.station.bandOf(s.outputMhz) != com.eastmanlabs.hamcompanion.station.Band.Hf
    val airportCode = s.callsign?.takeIf { s.kind == StationKind.Airport }?.let { com.eastmanlabs.hamcompanion.weather.airportCode(it) }
    var weather by remember(s.id) { mutableStateOf(false) }
    // The usual line height is meant for bigger text; this one follows each line's own size.
    androidx.compose.material3.ProvideTextStyle(androidx.compose.material3.LocalTextStyle.current.copy(lineHeight = 1.35.em)) { Column(Modifier.verticalScroll(remember(s.id) { androidx.compose.foundation.ScrollState(0) })) {
        StationDetail(n, airport, onAdd, sameSpot = { SameSpot(sameSpot, onOpen) }) {
            // Right under the name, so they show without scrolling however long the rest is.
            androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                if (addable) Button(onClick = { onAdd(s) }, shape = RoundedCornerShape(8.dp), contentPadding = PaddingValues(horizontal = 12.dp), modifier = Modifier.height(36.dp)) { Text("+ Radio", fontSize = 13.sp, maxLines = 1) }
                else if (single) s.callsign?.let { call ->
                    ActionButton("APRS message", Icons.AutoMirrored.Filled.Chat) { onMessage("aprs", call) }
                    ActionButton("Winlink email", Icons.Filled.Email) { onMessage("winlink", call) }
                }
                if (airportCode != null) ActionButton("Weather", Icons.Filled.Cloud, on = weather) { weather = !weather }
                if (canCheckSight(s)) {
                    ActionButton("Line of sight", Icons.Filled.Visibility, onClick = onSight)
                    ActionButton("Coverage", Icons.Filled.CellTower, onClick = onCoverage)
                }
            }
            if (weather && airportCode != null) com.eastmanlabs.hamcompanion.weather.AirportReportView(airportCode, title = false)
        }
    } }
}

/** A star, filled once the station is a favorite. */
@Composable
internal fun FavoriteButton(on: Boolean, onToggle: () -> Unit) = androidx.compose.material3.IconToggleButton(checked = on, onCheckedChange = { onToggle() }) {
    Icon(if (on) Icons.Filled.Star else Icons.Filled.StarBorder, contentDescription = "Favorite", tint = if (on) HamColors.Amber else HamColors.Secondary)
}

/** The other stations drawn under the same dot; tapping one opens it. */
@Composable
private fun SameSpot(others: List<Station>, onOpen: (Station) -> Unit) {
    if (others.isEmpty()) return
    var all by remember(others) { mutableStateOf(false) }
    Text("Also at this spot", color = HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
    (if (all) others else others.take(SAME_SPOT_SHOWN)).forEach { o ->
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { onOpen(o) }, verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(freqLabel(o.outputMhz), color = kindTextColor(o.kind), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text(listOfNotNull(o.callsign, offsetLabel(o), modeLabel(o)).joinToString(" · "), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
    }
    if (!all && others.size > SAME_SPOT_SHOWN) androidx.compose.material3.TextButton(onClick = { all = true }) { Text("Show all ${others.size}") }
}
private const val SAME_SPOT_SHOWN = 3

/** Everything we know about one station. */
@Composable
private fun StationDetail(n: Nearby, airport: List<Station>, onAdd: (Station) -> Unit, sameSpot: @Composable () -> Unit, actions: @Composable () -> Unit) {
    val s = n.station
    val aprs = s.kind in APRS_KINDS
    val kind = kindLabel(s.kind)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp)) {
        Text(kind.uppercase(), color = HamColors.Secondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp)
        if (s.kind == StationKind.Airport) { AirportDetail(n, airport.ifEmpty { listOf(s) }, onAdd, actions); return@Column }
        if (s.kind == StationKind.Dmr) { DmrDetail(n, onAdd) { actions(); sameSpot() }; return@Column }
        Row(Modifier.padding(end = 84.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (aprs) s.callsign ?: "?" else freqLabel(s.outputMhz), fontSize = 24.sp, fontWeight = FontWeight.Bold,
                color = kindTextColor(s.kind), maxLines = 1, modifier = Modifier.alignByBaseline())
            if (!aprs) s.callsign?.let { Text(it, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.alignByBaseline()) }
        }
        if (!aprs) Text(listOfNotNull(offsetLabel(s).ifEmpty { "simplex" }, toneLabel(s.txTone),
            receiveToneLabel(s), modeLabel(s)).joinToString(" · "), fontSize = 14.sp, modifier = Modifier.padding(top = 2.dp))
        s.digitalCodes?.let { Text(it, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
        listOfNotNull(distanceLabel(n.miles, n.compass).takeIf { n.miles != null }, s.city).joinToString(" · ").takeIf { it.isNotEmpty() }?.let { Text(it, fontSize = 14.sp) }
        if (!s.hasLocation) Text("Not on the map: the directory has no real position for it", color = HamColors.Secondary, fontSize = 12.sp)
        actions()
        sameSpot()
        Text("Data: ${if (s.source == com.eastmanlabs.hamcompanion.station.MY_SOURCE) "added by you" else s.source} · ${s.asOf}", color = HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.padding(bottom = 4.dp))
        s.plainNotes?.takeIf { it.isNotBlank() }?.let { Text(it, fontSize = 13.sp, color = HamColors.Text) }
    }
}

/** An airport and all its frequencies (AM, receive only), each addable to the Radio list. */
@Composable
private fun AirportDetail(n: Nearby, freqs: List<Station>, onAdd: (Station) -> Unit, actions: @Composable () -> Unit) {
    val s = n.station
    Text(s.callsign ?: "?", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = kindTextColor(s.kind))
    Text(s.notes?.split(" · ")?.getOrNull(1).orEmpty(), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
    Text(listOfNotNull(s.city, distanceLabel(n.miles, n.compass).takeIf { n.miles != null }, "AM · receive only").joinToString(" · "),
        color = HamColors.Secondary, fontSize = 13.sp, modifier = Modifier.padding(vertical = 6.dp))
    actions()
    freqs.forEach { f ->
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(f.airportType, color = HamColors.Secondary, fontSize = 14.sp, modifier = Modifier.width(72.dp))
            Column(Modifier.weight(1f)) {
                Text(freqLabel(f.outputMhz), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                f.notes?.split(" · ")?.getOrNull(2)?.let { Text(it, color = HamColors.Secondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            OutlinedButton(onClick = { onAdd(f) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                modifier = Modifier.height(32.dp)) { Text("+ Radio", fontSize = 12.sp) }
        }
    }
    Text("Data: ${s.source} · ${s.asOf}", color = HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
}

/** A DMR repeater: color code, network, and one addable channel per talkgroup and slot. */
@Composable
private fun DmrDetail(n: Nearby, onAdd: (Station) -> Unit, actions: @Composable () -> Unit) {
    val s = n.station
    var live by remember(s.id) { mutableStateOf<com.eastmanlabs.hamcompanion.station.BmLive?>(null) }
    var asking by remember(s.id) { mutableStateOf(false) }
    var problem by remember(s.id) { mutableStateOf<String?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val channels = remember(s.id, live) { live?.repeater?.takeIf { it.talkgroups.isNotEmpty() }?.let { com.eastmanlabs.hamcompanion.station.dmrChannels(s, it) } ?: com.eastmanlabs.hamcompanion.station.dmrChannels(s) }
    val first = channels.firstNotNullOfOrNull { com.eastmanlabs.hamcompanion.station.dmrTarget(it) }
    Text(freqLabel(s.outputMhz), fontSize = 28.sp, fontWeight = FontWeight.Bold, color = kindTextColor(s.kind))
    s.callsign?.let { Text(it, fontSize = 18.sp, fontWeight = FontWeight.SemiBold) }
    val network = channels.firstOrNull()?.notes?.lineSequence()?.firstOrNull { it.startsWith("Network: ") }?.removePrefix("Network: ")
    Text(listOfNotNull(modeLabel(s), first?.let { "CC${it.colorCode}" }, offsetLabel(s).ifEmpty { null }, network,
        distanceLabel(n.miles, n.compass).takeIf { n.miles != null }, s.city, "not on the map: no real position in the directory".takeIf { !s.hasLocation }).joinToString(" · "),
        color = HamColors.Secondary, fontSize = 13.sp, modifier = Modifier.padding(vertical = 6.dp))
    actions()
    s.digitalCodes?.let { Text(it, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
    s.radioId?.let { id ->
        val l = live
        if (l != null) {
            Text("BrandMeister: ${l.summary(java.time.Instant.now())}", fontSize = 14.sp)
            l.note?.let { Text(it, color = HamColors.Secondary, fontSize = 13.sp) }
        } else OutlinedButton(enabled = !asking, modifier = Modifier.padding(vertical = 4.dp), onClick = {
            asking = true; problem = null
            scope.launch {
                try { live = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.eastmanlabs.hamcompanion.station.BrandMeister.live(id) } }
                catch (e: java.io.IOException) { problem = if (e is java.net.UnknownHostException) "No internet connection." else e.message ?: "Couldn't reach BrandMeister." }
                asking = false
            }
        }) { Text(if (asking) "Asking BrandMeister…" else "Check status and talkgroups") }
        problem?.let { Text(it, color = HamColors.Amber, fontSize = 13.sp) }
    }
    if (first?.guess == true) Text("No talkgroup list published for this repeater. TG 9 on slot 2 (local) is a guess: check with the repeater's owner.",
        color = HamColors.Amber, fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp))
    channels.forEach { c ->
        val t = com.eastmanlabs.hamcompanion.station.dmrTarget(c) ?: return@forEach
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("TS${t.slot}", color = HamColors.Secondary, fontSize = 14.sp, modifier = Modifier.width(44.dp))
            Column(Modifier.weight(1f)) {
                Text("TG ${t.tg}", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                if (t.name != "TG ${t.tg}") Text(t.name, color = HamColors.Secondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(onClick = { onAdd(c) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                modifier = Modifier.height(32.dp)) { Text("+ Radio", fontSize = 12.sp) }
        }
    }
    if (channels.size > 1) Button(onClick = { channels.forEach(onAdd) }, Modifier.fillMaxWidth().padding(top = 8.dp)) { Text("+ Add all ${channels.size} talkgroups") }
    Text((if (live?.repeater?.talkgroups?.isNotEmpty() == true) "Talkgroups: BrandMeister, now" else "Talkgroups: RadioID.net · ${com.eastmanlabs.hamcompanion.station.DmrIndex.asOf ?: "bundled"}") + " · Repeater: ${s.source}", color = HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
}
