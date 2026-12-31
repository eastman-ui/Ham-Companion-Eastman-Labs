package com.eastmanlabs.hamcompanion

import com.eastmanlabs.hamcompanion.winlink.currentRxMhz
import com.eastmanlabs.hamcompanion.map.asStation
import kotlinx.coroutines.flow.map
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.edit
import androidx.lifecycle.viewmodel.compose.viewModel
import com.eastmanlabs.hamcompanion.callsign.CallsignRepository
import com.eastmanlabs.hamcompanion.callsign.LookupScreen
import com.eastmanlabs.hamcompanion.map.MapScreen
import com.eastmanlabs.hamcompanion.map.OfflineMaps
import com.eastmanlabs.hamcompanion.settings.SettingsScreen
import androidx.compose.runtime.getValue
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import com.eastmanlabs.hamcompanion.station.StationRepository
import com.eastmanlabs.hamcompanion.map.MapViewModel
import com.eastmanlabs.hamcompanion.aprs.shownBy
import com.eastmanlabs.hamcompanion.staging.RadioScreen
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onStart
import com.eastmanlabs.hamcompanion.staging.StagingViewModel
import com.eastmanlabs.hamcompanion.station.StationDb
import com.eastmanlabs.hamcompanion.station.AVAILABLE_KINDS
import com.eastmanlabs.hamcompanion.ui.AppNav
import com.eastmanlabs.hamcompanion.ui.NavState
import com.eastmanlabs.hamcompanion.ui.Section
import com.eastmanlabs.hamcompanion.ui.SectionBar
import com.eastmanlabs.hamcompanion.ui.sectionsOf
import com.eastmanlabs.hamcompanion.ui.theme.HamTheme
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.launch
import org.maplibre.android.MapLibre

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val crashLog = CrashLog(java.io.File(filesDir, "last-crash.txt")).also { it.install() }
        val lastCrash = crashLog.take()
        MapLibre.getInstance(this)
        com.eastmanlabs.hamcompanion.aprs.AprsService.sync(this) // resume listening after a reboot or Stop-less kill
        com.eastmanlabs.hamcompanion.atak.AtakShare.sync(this)
        com.eastmanlabs.hamcompanion.nets.NetReminders.schedule(this)
        enableEdgeToEdge(SystemBarStyle.dark(0xFF0D1117.toInt()), SystemBarStyle.dark(0xFF0D1117.toInt()))
        val db = StationDb.get(this)
        val stationRepo = StationRepository(db.stations(), filesDir)
        val maps = OfflineMaps(this)
        val callsigns = CallsignRepository(filesDir)
        val callLog = com.eastmanlabs.hamcompanion.callsign.CallLog(java.io.File(filesDir, "calllog.json"))
        // First launch (or an app update with newer FCC data): copy the bundled callsign database into place.
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val asOf = runCatching {
                    java.util.Properties().apply { assets.open("callsigns/callsigns.properties").use { load(it) } }.getProperty("as_of")
                }.getOrNull()?.let(java.time.LocalDate::parse)
                callsigns.installBundled(asOf) { assets.open("callsigns/callsigns.sqlite") }
            }
            // The license class on the user's callsign, for what the band guide says elsewhere in the app.
            runCatching { com.eastmanlabs.hamcompanion.bands.LicensePrefs(this@MainActivity).found(com.eastmanlabs.hamcompanion.aprs.ListenPrefs(this@MainActivity).callsign.ifEmpty { null }?.let { callsigns.lookup(it)?.licenseClass }) }
        }
        val imported = com.eastmanlabs.hamcompanion.map.ImportedMaps(filesDir)
        val importedList = kotlinx.coroutines.flow.MutableStateFlow(imported.list())
        val seeded = kotlinx.coroutines.flow.MutableStateFlow(false)
        lifecycleScope.launch {
            runCatching { stationRepo.seedIfEmpty { assets.open(it) } }
            seeded.value = true
        }
        // The widget can't ask where the phone is by itself, so it's told each time the app is opened.
        lifecycleScope.launch {
            repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) { runCatching { com.eastmanlabs.hamcompanion.widget.HamWidget.moved(this@MainActivity) } }
        }
        // Battery and Bluetooth signal, only while the app is on screen.
        lifecycleScope.launch {
            repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                try {
                    com.eastmanlabs.hamcompanion.radio.pollRadioHealth(com.eastmanlabs.hamcompanion.radio.Radio.link(this@MainActivity),
                        com.eastmanlabs.hamcompanion.radio.Radio.busy, com.eastmanlabs.hamcompanion.radio.Radio.health)
                } finally { com.eastmanlabs.hamcompanion.radio.Radio.health.value = null }
            }
        }
        com.eastmanlabs.hamcompanion.ui.theme.ThemePrefs(this).load()
        setContent {
            HamTheme {
                val stagingVm = viewModel { StagingViewModel(db.staging()) }
                val ctx = androidx.compose.ui.platform.LocalContext.current
                val aprsDao = remember { com.eastmanlabs.hamcompanion.aprs.AprsDb.get(ctx).aprs() }
                val aprsPrefs = remember { com.eastmanlabs.hamcompanion.aprs.ListenPrefs(ctx) }
                val terrain = remember { com.eastmanlabs.hamcompanion.geo.Terrain(java.io.File(ctx.filesDir, "terrain")) }
                val mapVm = viewModel {
                    // The APRS page's All/Radio/Internet choice also filters heard stations on the map.
                    MapViewModel(db.stations(), AVAILABLE_KINDS,
                        { s, w, n, e -> aprsDao.inBox(s, w, n, e).filter { it.shownBy(aprsPrefs.heardFilter) } },
                        kotlinx.coroutines.flow.merge(aprsDao.stationsFlow().map { }, aprsPrefs.changes),
                        groundPath = terrain::path, groundArea = { lat, lon -> terrain.around(lat, lon) },
                        favorites = com.eastmanlabs.hamcompanion.station.Favorites(ctx.applicationContext))
                }
                val programVm = viewModel {
                    com.eastmanlabs.hamcompanion.staging.RadioProgramViewModel(
                        com.eastmanlabs.hamcompanion.radio.Radio.link(ctx), com.eastmanlabs.hamcompanion.radio.RadioFiles(java.io.File(ctx.filesDir, "radio")),
                        stagingVm, com.eastmanlabs.hamcompanion.radio.Radio.busy, keepLinkOpen = { aprsPrefs.radioOn || com.eastmanlabs.hamcompanion.radio.Radio.watching },
                        model = kotlinx.coroutines.flow.MutableStateFlow(aprsPrefs.radioModel),
                        rt950 = { a, askPin ->
                            val app = ctx.applicationContext
                            val busy = com.eastmanlabs.hamcompanion.radio.Radio.busy
                            com.eastmanlabs.hamcompanion.radio.ferrite.Rt950Auto(a, com.eastmanlabs.hamcompanion.radio.ferrite.Rt950Prefs(app),
                                probeFerrite = { com.eastmanlabs.hamcompanion.radio.ferrite.probeFerrite(com.eastmanlabs.hamcompanion.radio.rt950.Rt950Link(app, a, unlock = false)) },
                                ferrite = { com.eastmanlabs.hamcompanion.radio.ferrite.FerriteProgrammer(com.eastmanlabs.hamcompanion.radio.rt950.Rt950Link(app, a, unlock = false), a, busy, askPin, restore = com.eastmanlabs.hamcompanion.radio.ferrite.Rt950Prefs(app).aprsRestore) },
                                stock = { com.eastmanlabs.hamcompanion.radio.rt950.Rt950Programmer(com.eastmanlabs.hamcompanion.radio.rt950.Rt950Link(app, a), a, busy) })
                        },
                        mini = { a ->
                            val app = ctx.applicationContext
                            com.eastmanlabs.hamcompanion.radio.uv5rmini.MiniProgrammer(
                                com.eastmanlabs.hamcompanion.radio.uv5rmini.MiniLink(app, a), a, com.eastmanlabs.hamcompanion.radio.Radio.busy)
                        },
                        dm32 = {
                            val app = ctx.applicationContext
                            com.eastmanlabs.hamcompanion.radio.dm32.Dm32Programmer({ com.eastmanlabs.hamcompanion.radio.dm32.openCable(app) }, com.eastmanlabs.hamcompanion.radio.Radio.busy)
                        },
                        beforeJs8 = { com.eastmanlabs.hamcompanion.radio.Radio.releaseAprsForJs8() },
                        waitingMessages = com.eastmanlabs.hamcompanion.radio.Radio.waitingMessages,
                        rt950Ferrite = { aprsPrefs.rt950Address?.let { com.eastmanlabs.hamcompanion.radio.ferrite.Rt950Prefs(ctx.applicationContext).get(it) } == com.eastmanlabs.hamcompanion.radio.ferrite.FW_FERRITE },
                    )
                }
                val sdrVm: com.eastmanlabs.hamcompanion.sdr.SdrViewModel = viewModel()
                val aprsVm = viewModel {
                    com.eastmanlabs.hamcompanion.aprs.AprsViewModel(aprsDao.stationsFlow(), aprsDao.inboxFlow(),
                        com.eastmanlabs.hamcompanion.aprs.AprsService.status, com.eastmanlabs.hamcompanion.aprs.lastLocation,
                        filter = aprsPrefs.changes.map { aprsPrefs.heardFilter }.onStart { emit(aprsPrefs.heardFilter) }.distinctUntilChanged())
                }
                val tripVm = viewModel {
                    com.eastmanlabs.hamcompanion.trip.TripViewModel(db.stations(), com.eastmanlabs.hamcompanion.trip.TripStore(java.io.File(ctx.filesDir, "trips")),
                        here = { mapVm.state.value.let { s -> s.myLat?.let { a -> s.myLon?.let { com.eastmanlabs.hamcompanion.trip.LatLon(a, it) } } } })
                }
                var crashText by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(lastCrash) }
                crashText?.let { text ->
                    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = { crashText = null },
                        title = { androidx.compose.material3.Text("The app crashed last time") },
                        text = {
                            androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.heightIn(max = 420.dp).verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                                androidx.compose.material3.Text("Copy this and send it to get it fixed.\n\n$text", fontSize = 11.sp)
                            }
                        },
                        confirmButton = { com.eastmanlabs.hamcompanion.ui.TextButton(onClick = {
                            clip.setText(androidx.compose.ui.text.AnnotatedString(text)); crashText = null }) { androidx.compose.material3.Text("Copy") } },
                        dismissButton = { com.eastmanlabs.hamcompanion.ui.TextButton(onClick = { crashText = null }) { androidx.compose.material3.Text("Close") } },
                    )
                }
                val isSeeded by seeded.collectAsState()
                val importedNow by importedList.collectAsState()
                androidx.compose.runtime.LaunchedEffect(isSeeded) { if (isSeeded) mapVm.refreshAsOf() }
                var addedToast by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<android.widget.Toast?>(null) }
                val navPrefs = remember { ctx.getSharedPreferences("nav", MODE_PRIVATE) }
                val keep = { s: Section -> navPrefs.edit { putString("messages", s.name) } }
                val nav = androidx.compose.runtime.saveable.rememberSaveable(saver = NavState.saver(keep)) {
                    NavState(Section.entries.firstOrNull { it.name == navPrefs.getString("messages", null) } ?: Section.Aprs, keep)
                }
                val rt950 = programVm.radioModel.collectAsState().value == com.eastmanlabs.hamcompanion.radio.RadioModel.Rt950
                val section = nav.section(rt950)
                // "APRS message" / "Winlink email" buttons: hand the callsign to the section it belongs to and open that.
                val quickMessage: (String, String) -> Unit = { via, call ->
                    if (via == "aprs") { com.eastmanlabs.hamcompanion.ui.QuickMessage.aprs.value = call; nav.open(Section.Aprs) }
                    else { com.eastmanlabs.hamcompanion.ui.QuickMessage.winlink.value = call; nav.open(Section.Winlink) }
                }
                val gear: @androidx.compose.runtime.Composable () -> Unit = { com.eastmanlabs.hamcompanion.ui.SettingsGear { nav.settings = true } }
                val here = { mapVm.state.value.let { s -> s.myLat?.let { a -> s.myLon?.let { a to it } } } }
                AppNav(nav.tab, nav::open, full = section == Section.Map && !nav.settings) {
                    if (nav.settings) SettingsScreen(stationRepo, db.stations(), maps, callsigns, mapVm::currentArea, mapVm::refreshAsOf, imported, { importedList.value = imported.list() },
                            move = remember {
                                com.eastmanlabs.hamcompanion.settings.MoveFile(ctx, callLog,
                                    com.eastmanlabs.hamcompanion.staging.SavedPresets(com.eastmanlabs.hamcompanion.radio.RadioFiles(java.io.File(ctx.filesDir, "radio")).presets),
                                    stationRepo, com.eastmanlabs.hamcompanion.trip.TripStore(java.io.File(ctx.filesDir, "trips")))
                            },
                            // Starts every screen over, so they load the restored presets, trips, settings and colors.
                            onRestored = { viewModelStore.clear(); recreate() }, scope = lifecycleScope, onClose = { nav.settings = false })
                    else androidx.compose.foundation.layout.Column {
                    val sections = sectionsOf(nav.tab, rt950)
                    if (sections.size > 1) SectionBar(sections, section, nav::open, { nav.settings = true },
                        // No frame around the map, so nothing should show behind its bar.
                        if (section == Section.Map) androidx.compose.ui.Modifier.background(com.eastmanlabs.hamcompanion.ui.theme.HamColors.Background) else androidx.compose.ui.Modifier)
                    when (section) {
                        Section.Map -> MapScreen(mapVm, importedMaps = importedNow, trackFor = { c -> aprsDao.track(c).map { it.lat to it.lon } }, onMessage = quickMessage, onTrip = { nav.open(Section.Trip) }, onHike = { t, old -> tripVm.saveHike(t, old).also { mapVm.showTrip(it, emptyList(), look = false) } }, onLog = {
                            com.eastmanlabs.hamcompanion.callsign.LogRequest.contact.value = it
                            nav.open(if (com.eastmanlabs.hamcompanion.callsign.ActivationPrefs(ctx).current != null) Section.Activate else Section.Contacts)
                        }, onAddToStaging = {
                            stagingVm.add(it)
                            // One toast at a time: "Add all talkgroups" adds several in a row.
                            addedToast?.cancel()
                            addedToast = android.widget.Toast.makeText(ctx, "Added ${com.eastmanlabs.hamcompanion.station.defaultName(it)} to Radio list", android.widget.Toast.LENGTH_SHORT).also { t -> t.show() }
                        })
                        Section.Trip -> com.eastmanlabs.hamcompanion.trip.TripScreen(tripVm, most = programVm.room(programVm.selectedGroup.value).holds,
                            onShowOnMap = { t, picks -> mapVm.showTrip(t, picks.map { it.station }); nav.open(Section.Map) },
                            onHike = { t ->
                                mapVm.clearTrip(); mapVm.hikes(ctx).start(t)
                                if (t != null) mapVm.lookAt(t)
                                nav.open(Section.Map)
                            },
                            onSendToRadio = { picks ->
                                stagingVm.addAll(picks.map { com.eastmanlabs.hamcompanion.export.Channel(com.eastmanlabs.hamcompanion.station.defaultName(it), it) })
                                nav.open(Section.Radio)
                                android.widget.Toast.makeText(ctx, "Added ${picks.size} in driving order. Pick a group and tap Fill group. If it fills up, do the same with the next one.", android.widget.Toast.LENGTH_LONG).show()
                            })
                        Section.Radio -> RadioScreen(stagingVm, programVm, aprsPrefs, db.stations(), mapVm::mapCenter, gear, here)
                        Section.Receiver -> com.eastmanlabs.hamcompanion.sdr.ReceiverScreen(db.stations(), here, onAircraft = { plugged ->
                            com.eastmanlabs.hamcompanion.map.showOwnAircraft(ctx, plugged); mapVm.aircraft.reset(); nav.open(Section.Map)
                        }, onShips = { com.eastmanlabs.hamcompanion.map.showOwnShips(ctx); nav.open(Section.Map) }, onBalloons = { com.eastmanlabs.hamcompanion.map.showOwnBalloons(ctx); nav.open(Section.Map) }, onSatellites = { nav.open(Section.Satellites) })
                        Section.Satellites -> com.eastmanlabs.hamcompanion.sat.SatellitesPage(here, onListen = { sdrVm.radio.follow(it); nav.open(Section.Receiver) }) {
                            stagingVm.addAll(it)
                            android.widget.Toast.makeText(ctx, "Added ${it.size} to the Radio list", android.widget.Toast.LENGTH_SHORT).show()
                        }
                        Section.Js8 -> androidx.compose.foundation.layout.Column {
                            com.eastmanlabs.hamcompanion.js8.Js8Page(aprsPrefs, here, rt950, onSdr = { sdrVm.radio.tune(28_078_000, com.eastmanlabs.hamcompanion.sdr.SdrMode.Ssb); nav.open(Section.Receiver) }) {
                                com.eastmanlabs.hamcompanion.staging.Js8Screen(programVm, aprsPrefs)
                            }
                        }
                        Section.Aprs -> com.eastmanlabs.hamcompanion.aprs.AprsScreen(aprsVm, aprsDao, aprsPrefs, onWinlink = { quickMessage("winlink", it) }) { call, lat, lon ->
                            lifecycleScope.launch {
                                val heard = aprsDao.station(call)
                                val s = heard?.asStation()?.copy(lat = lat, lon = lon)
                                    ?: com.eastmanlabs.hamcompanion.aprs.HeardStation(call, null, lat, lon, null, null, false, false, false, 0).asStation()
                                mapVm.focus(s); nav.open(Section.Map)
                            }
                        }
                        Section.Winlink -> com.eastmanlabs.hamcompanion.winlink.WinlinkScreen(db.stations(), aprsDao, onShowOnMap = { mapVm.focus(it); nav.open(Section.Map) }, onAprs = { quickMessage("aprs", it) }) {
                            stagingVm.add(it)
                            android.widget.Toast.makeText(ctx, "Added ${it.callsign ?: "gateway"} to Radio list", android.widget.Toast.LENGTH_SHORT).show()
                        }
                        Section.Lookup, Section.Contacts, Section.Activate -> LookupScreen(section, { nav.open(Section.Contacts) }, callsigns, callLog, db.stations()::townSpot, knownMhz = {
                            if (aprsPrefs.radioModel == com.eastmanlabs.hamcompanion.radio.RadioModel.Rt950) programVm.lastKnownMhz.value
                            else com.eastmanlabs.hamcompanion.radio.Radio.link(ctx).takeIf { it.connectionState.value == com.eastmanlabs.hamcompanion.radio.LinkState.Connected }
                                ?.currentRxMhz()
                        }, spots = mapVm.parkSpots, here = here, onSpotMap = {
                            ctx.getSharedPreferences("map", MODE_PRIVATE).edit().putBoolean("showParkSpots", true).apply(); mapVm.showCountry(); nav.open(Section.Map)
                        })
                        Section.Nets -> com.eastmanlabs.hamcompanion.nets.NetsPage(remember { com.eastmanlabs.hamcompanion.nets.NetPrefs(ctx) }, who = { callsigns.lookup(it)?.name },
                            onContacts = { l -> callLog.addAll(l); nav.open(Section.Contacts) }, onChanged = { com.eastmanlabs.hamcompanion.nets.NetReminders.schedule(ctx) })
                        Section.Hf -> androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.fillMaxSize().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 16.dp)) {
                            com.eastmanlabs.hamcompanion.hf.HfConditionsPage()
                        }
                        Section.Bands -> com.eastmanlabs.hamcompanion.bands.BandGuidePage(remember { com.eastmanlabs.hamcompanion.bands.LicensePrefs(ctx) }) { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { aprsPrefs.callsign.ifEmpty { null }?.let { callsigns.lookup(it)?.licenseClass } }.getOrNull() } }
                        Section.Packet -> {} // opens on top, below
                    }
                    }
                }
                if (nav.packet) com.eastmanlabs.hamcompanion.packet.PacketDialog(aprsPrefs) { nav.packet = false }
            }
        }
    }
}
