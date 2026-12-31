package com.eastmanlabs.hamcompanion.settings

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import com.eastmanlabs.hamcompanion.ui.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import com.eastmanlabs.hamcompanion.ui.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.eastmanlabs.hamcompanion.aprs.AprsService
import com.eastmanlabs.hamcompanion.aprs.ListenPrefs
import com.eastmanlabs.hamcompanion.aprs.aprsSsidProblem
import com.eastmanlabs.hamcompanion.atak.AtakPrefs
import com.eastmanlabs.hamcompanion.atak.AtakService
import com.eastmanlabs.hamcompanion.atak.AtakShare
import com.eastmanlabs.hamcompanion.callsign.CallsignRepository
import com.eastmanlabs.hamcompanion.map.ImportedMaps
import com.eastmanlabs.hamcompanion.map.KindBadge
import com.eastmanlabs.hamcompanion.map.MAP_BLACK
import com.eastmanlabs.hamcompanion.map.MapArea
import com.eastmanlabs.hamcompanion.map.MovingIcon
import com.eastmanlabs.hamcompanion.map.MovingKind
import com.eastmanlabs.hamcompanion.map.OfflineMaps
import com.eastmanlabs.hamcompanion.map.SavedArea
import com.eastmanlabs.hamcompanion.map.TREX_MAP_SERVER_URL
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.StationQueries
import com.eastmanlabs.hamcompanion.station.StationRepository
import com.eastmanlabs.hamcompanion.ui.AlertCard
import com.eastmanlabs.hamcompanion.ui.Group
import com.eastmanlabs.hamcompanion.ui.GroupLabel
import com.eastmanlabs.hamcompanion.ui.GroupRow
import com.eastmanlabs.hamcompanion.ui.HamCard
import com.eastmanlabs.hamcompanion.ui.InfoButton
import com.eastmanlabs.hamcompanion.ui.PrimaryButton
import com.eastmanlabs.hamcompanion.ui.theme.ACCENTS
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import com.eastmanlabs.hamcompanion.ui.theme.ICON_CHOICES
import com.eastmanlabs.hamcompanion.ui.theme.PALETTES
import com.eastmanlabs.hamcompanion.ui.theme.ThemePrefs
import com.eastmanlabs.hamcompanion.ui.theme.kindColor
import com.eastmanlabs.hamcompanion.winlink.WinlinkPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

private enum class SettingsPage(val title: String) {
    Root("Settings"),
    Appearance("Appearance"),
    Aprs("APRS"),
    Winlink("Winlink"),
    Atak("ATAK"),
    Maps("Maps"),
    Stations("Station data"),
    MyRepeaters("My repeaters"),
    Callsigns("Callsigns"),
    Move("Move to a new phone"),
    About("About"),
}

internal const val ABOUT_CREDITS =
    "Repeater data: HearHam, and BrandMeister when you refresh. Winlink gateways: Winlink (via Pat snapshot). Callsigns: FCC ULS. Airports: FAA NASR (public domain). Parks: Parks on the Air (pota.app). Summits: Summits on the Air (sota.org.uk). Aircraft: adsb.lol contributors (ODbL). Weather balloons: SondeHub contributors (CC BY-SA 2.0). " +
    "Weather warnings: US National Weather Service. HF conditions: N0NBH (hamqsl.com), NOAA SWPC, KC2G / GIRO ionosondes. " +
    "DMR talkgroups: RadioID.net. Packet BBS hubs: TPRFN network map by K1AJD (tprfn.k1ajd.net). Packet nodes: WW2BSA Nationwide AX.25 Packet Directory. " +
        "Map: OpenFreeMap / OpenStreetMap contributors. Topo maps and trails: U.S. Geological Survey, National Geospatial Program. Public land: USGS Gap Analysis Project, PAD-US 4.1. Hiking routes: BRouter (MIT), with OpenStreetMap data. 3D view: MapLibre GL JS (BSD-3-Clause). " +
        "Ground heights: Terrain Tiles by Mapzen, with U.S. 3DEP, global GMTED2010 and SRTM data courtesy of the U.S. Geological Survey, ETOPO1 from " +
        "the U.S. National Oceanic and Atmospheric Administration, Canada data under the Open Government Licence – Canada, and Mexico data from INEGI, Continental relief, 2016. Imported topo maps: T.REX Arms Map Server. " +
        "Photo text reading: Google ML Kit, on this phone. Radio protocol: benlink (Apache-2.0), HTCommander (Apache-2.0), PocketRepeater (MIT, Bub's Garage). " +
        "Packet and Winlink engine: PocketPacket (MIT, Bub's Garage), from wl2k-go (MIT, LA5NTA). ATAK sharing: APRS2TAK (MIT, Bub's Garage). " +
        "RT-950 Pro programming (original firmware and Ferrite): Blue950 (MIT, Manny Gonzalez), protocol by VK3NWG and 2E0NBS (MIT). " +
        "Ferrite firmware: ferritefw.dev; slot tuning and Hybrid mode follow its published link protocol."

internal const val ATAK_SETUP =
    "In ATAK: Settings → Network → add server 127.0.0.1, TCP, port 18087. " +
        "Works with Wi-Fi off. Other ATAK devices on the same Wi-Fi or mesh also get the markers. " +
        "Import the APRS icon pack in ATAK for the symbols. If APRS2TAK is running, stop its bridge. " +
        "Nothing is transmitted on the radio."

internal fun mapsSummary(saved: Int, imported: Int): String {
    val bits = buildList {
        if (saved > 0) add(if (saved == 1) "1 saved area" else "$saved saved areas")
        if (imported > 0) add(if (imported == 1) "1 imported map" else "$imported imported maps")
    }
    return bits.joinToString(" · ").ifEmpty { "None saved" }
}

internal fun stationsSummary(asOf: Map<String, LocalDate>): String {
    if (asOf.isEmpty()) return "None yet"
    val newest = asOf.values.maxOrNull()
    val label = if (asOf.size == 1) "1 source" else "${asOf.size} sources"
    return if (newest == null) label else "$label · as of $newest"
}

internal fun atakSummary(on: Boolean, linked: Boolean, error: String?): String = when {
    error != null -> "Server didn't start"
    !on -> "Off"
    linked -> "Linked"
    else -> "Waiting for ATAK"
}

@Composable
fun SettingsScreen(
    stations: StationRepository, queries: StationQueries, maps: OfflineMaps, callsigns: CallsignRepository,
    currentArea: () -> MapArea?, onStationDataChanged: () -> Unit,
    imported: ImportedMaps, onMapsChanged: () -> Unit,
    move: MoveFile, onRestored: () -> Unit,
    scope: CoroutineScope, // activity-lifetime scope: leaving this screen must not cancel a refresh or import
    onClose: () -> Unit,
) {
    val ctx = LocalContext.current
    var pageName by rememberSaveable { mutableStateOf(SettingsPage.Root.name) }
    val page = SettingsPage.entries.firstOrNull { it.name == pageName } ?: SettingsPage.Root
    fun open(next: SettingsPage) { pageName = next.name }

    var status by remember { mutableStateOf("") }
    fun back() { status = ""; if (page == SettingsPage.Root) onClose() else open(SettingsPage.Root) }
    BackHandler(onBack = ::back)
    var asOf by remember { mutableStateOf<Map<String, LocalDate>>(emptyMap()) }
    var regions by remember { mutableStateOf<List<SavedArea>>(emptyList()) }
    var mineCount by remember { mutableStateOf(0) }
    var callAsOf by remember { mutableStateOf<LocalDate?>(null) }
    var importedList by remember { mutableStateOf(imported.list()) }
    var aprsSub by remember { mutableStateOf("") }
    var winlinkSub by remember { mutableStateOf("") }
    var appearanceSub by remember { mutableStateOf("") }
    var atakOn by remember { mutableStateOf(AtakPrefs(ctx).on) }
    val atakLinked by AtakService.linked.collectAsStateWithLifecycle()
    val atakError by AtakService.serverError.collectAsStateWithLifecycle()

    suspend fun reload() {
        importedList = withContext(Dispatchers.IO) { imported.list() }
        asOf = queries.asOfBySource() - com.eastmanlabs.hamcompanion.station.MY_SOURCE
        mineCount = stations.mine().size
        regions = runCatching { maps.regions() }.getOrDefault(emptyList())
        callAsOf = withContext(Dispatchers.IO) { callsigns.asOf() }
        val aprs = ListenPrefs(ctx)
        aprsSub = "${aprs.aprsCall.ifEmpty { "Callsign not set" }} · ${aprs.radiusKm} km"
        winlinkSub = if (WinlinkPrefs(ctx).hasPassword) "Password saved" else "Password needed"
        appearanceSub = "${HamColors.palette.name} · ${ThemePrefs(ctx).accentName}"
        atakOn = AtakPrefs(ctx).on
    }
    LaunchedEffect(page) { reload() }

    fun download(area: MapArea) = scope.launch {
        status = "Downloading ${area.name}…"
        runCatching {
            maps.download(area, onProgress = { status = "Downloading ${area.name}… ${(it * 100).toInt()}%" },
                onDone = { err -> status = err?.let { "Map download failed: $it" } ?: "${area.name} saved for offline use"; scope.launch { reload() } })
        }.onFailure { status = "Map download failed: ${it.message}" }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            status = "Importing callsign database…"
            status = withContext(Dispatchers.IO) {
                runCatching { callsigns.importFrom { ctx.contentResolver.openInputStream(uri)!! } }
                    .fold({ "Callsign database imported" }, { "Import failed: ${it.message}" })
            }
            reload()
        }
    }
    val pickMap = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            status = "Importing map…"
            status = withContext(Dispatchers.IO) {
                val name = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: "map"
                imported.import(ctx.contentResolver.openInputStream(uri)!!, name)
                    .fold({ "Map \"${it.name}\" imported. It shows on the Map tab." }, { "Map import failed: ${it.message}" })
            }
            reload(); onMapsChanged()
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        PageHeader(page.title, ::back)
        if (status.isNotEmpty()) AlertCard(status)

        when (page) {
            SettingsPage.Root -> {
                GroupLabel("App")
                Group {
                    GroupRow("Appearance", sub = appearanceSub.ifBlank { null }, first = true, onClick = { open(SettingsPage.Appearance) })
                    GroupRow("APRS", sub = aprsSub.ifBlank { null }, onClick = { open(SettingsPage.Aprs) })
                    GroupRow("Winlink", sub = winlinkSub.ifBlank { null }, onClick = { open(SettingsPage.Winlink) })
                    GroupRow("ATAK", sub = atakSummary(atakOn, atakLinked, atakError), onClick = { open(SettingsPage.Atak) })
                    GroupRow("Home screen widget", sub = "The nearest repeaters and the HF bands", onClick = {
                        if (!com.eastmanlabs.hamcompanion.widget.HamWidget.offer(ctx)) status = "Hold an empty place on your home screen, choose Widgets, then Ham Companion."
                    })
                }
                GroupLabel("Data")
                Group {
                    GroupRow("Maps", sub = mapsSummary(regions.size, importedList.size), first = true, onClick = { open(SettingsPage.Maps) })
                    GroupRow("Station data", sub = stationsSummary(asOf), onClick = { open(SettingsPage.Stations) })
                    GroupRow("My repeaters", sub = if (mineCount == 0) "Add or import ones the station data is missing" else "$mineCount saved", onClick = { open(SettingsPage.MyRepeaters) })
                    GroupRow("Callsigns", sub = callAsOf?.let { "FCC data as of $it" } ?: "Not installed", onClick = { open(SettingsPage.Callsigns) })
                    GroupRow("Move to a new phone", sub = "Save your data to one file, or restore it", onClick = { open(SettingsPage.Move) })
                }
                Spacer(Modifier.height(14.dp))
                Group {
                    GroupRow("About", first = true, onClick = { open(SettingsPage.About) })
                }
            }
            SettingsPage.Appearance -> Appearance()
            SettingsPage.Aprs -> AprsSettings()
            SettingsPage.Winlink -> WinlinkSettings()
            SettingsPage.Atak -> AtakSettings()
            SettingsPage.Maps -> MapsPage(
                regions = regions,
                importedList = importedList,
                area = currentArea(),
                onDownload = { download(it) },
                onImport = { pickMap.launch(arrayOf("*/*")) },
                onOpenTrex = { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(TREX_MAP_SERVER_URL))) },
                onRemove = { m -> imported.delete(m); importedList = imported.list(); onMapsChanged() },
            )
            SettingsPage.Stations -> StationsPage(asOf, onAirports = {
                scope.launch {
                    status = "Downloading FAA airport data (about 10 MB)…"
                    status = runCatching { stations.refreshAirports() }.fold(
                        { it?.let { n -> "$n airport frequencies updated" } ?: "Airports already up to date" },
                        { "Airports failed: ${it.message}. Old list kept." })
                    reload(); onStationDataChanged()
                }
            }, onRefresh = {
                scope.launch {
                    status = "Refreshing repeaters, Winlink gateways and DMR talkgroups…"
                    val r = runCatching { stations.refreshHearHam() }
                    val w = runCatching { stations.refreshWinlink() }
                    val bm = runCatching { stations.refreshBrandMeister() }
                    val d = runCatching { stations.refreshDmrTalkgroups() }
                    val b = runCatching { stations.refreshTprfn() }
                    val pd = runCatching { stations.refreshPacketDirectory() }
                    status = listOf(
                        r.fold({ "$it repeaters" }, { "Repeaters failed: ${it.message}" }),
                        w.fold({ it?.let { n -> "$n Winlink gateways" } ?: "Winlink list kept (yours is newer)" }, { "Winlink failed: ${it.message}" }),
                        bm.fold({ "$it more DMR repeaters" }, { "BrandMeister failed: ${it.message}" }),
                        d.fold({ "$it DMR talkgroup lists" }, { "DMR talkgroups failed: ${it.message}" }),
                        b.fold({ "$it packet BBS hubs" }, { "Packet BBS list failed: ${it.message}" }),
                        pd.fold({ "$it packet nodes" }, { "Packet directory failed: ${it.message}" }),
                    ).joinToString(" · ")
                    reload(); onStationDataChanged()
                }
            })
            SettingsPage.MyRepeaters -> com.eastmanlabs.hamcompanion.station.MyRepeatersPage(stations,
                mapCenter = { currentArea()?.let { (it.south + it.north) / 2 to (it.west + it.east) / 2 } }, onChanged = onStationDataChanged)
            SettingsPage.Callsigns -> CallsignsPage(callAsOf, onImport = { pick.launch(arrayOf("*/*")) }, onUpdate = {
                scope.launch {
                    status = "Getting the FCC's daily changes…"
                    status = runCatching { callsigns.updateFromFcc() }.fold(
                        { n -> if (n == 0) "Callsigns already up to date" else "Callsigns updated: $n day${if (n == 1) "" else "s"} of FCC changes" },
                        { "Callsign update failed: ${it.message}" })
                    callAsOf = withContext(Dispatchers.IO) { callsigns.asOf() }
                }
            })
            SettingsPage.Move -> MovePage(move, scope, onRestored)
            SettingsPage.About -> AboutPage()
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun PageHeader(title: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = HamColors.Text)
        }
        Text(title, fontSize = 28.sp, fontWeight = FontWeight.Bold, color = HamColors.Text)
    }
}

@Composable
private fun MapsPage(
    regions: List<SavedArea>,
    importedList: List<com.eastmanlabs.hamcompanion.map.ImportedMap>,
    area: MapArea?,
    onDownload: (MapArea) -> Unit,
    onImport: () -> Unit,
    onOpenTrex: () -> Unit,
    onRemove: (com.eastmanlabs.hamcompanion.map.ImportedMap) -> Unit,
) {
    GroupLabel("Saved areas")
    Group {
        if (regions.isEmpty()) GroupRow("None saved", first = true)
        regions.forEachIndexed { i, r ->
            GroupRow(r.name, sub = "%.0f MB".format(r.bytes / 1e6) + if (r.complete) "" else " · incomplete", first = i == 0)
        }
    }
    Spacer(Modifier.height(8.dp))
    if (area != null) PrimaryButton("Download the area shown on the map", onClick = { onDownload(area) })
    else Text("Open the Map tab first to choose an area.", color = HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.padding(start = 6.dp, top = 4.dp))

    GroupLabel("Imported maps")
    Group {
        GroupRow("Import .mbtiles map", sub = "Shows on the Map tab. For USGS topo maps, turn on USGS topo in the map's filters", first = true, onClick = onImport)
        GroupRow("Open T.REX map server", sub = "Export a topo map, then import it here", onClick = onOpenTrex)
        importedList.forEach { m ->
            GroupRow(m.name, sub = "%.0f MB".format(m.file.length() / 1e6), trailing = {
                TextButton(onClick = { onRemove(m) }) { Text("Remove") }
            })
        }
    }
}

@Composable
private fun StationsPage(asOf: Map<String, LocalDate>, onRefresh: () -> Unit, onAirports: () -> Unit) {
    Group {
        if (asOf.isEmpty()) GroupRow("None yet", first = true)
        asOf.entries.forEachIndexed { i, (source, date) ->
            GroupRow(source, sub = "As of $date", first = i == 0)
        }
    }
    Spacer(Modifier.height(8.dp))
    PrimaryButton("Refresh station data", onClick = onRefresh)
    Text("Needs internet.", color = HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.padding(start = 6.dp, top = 6.dp))
    Spacer(Modifier.height(16.dp))
    val today = LocalDate.now(); val cycle = com.eastmanlabs.hamcompanion.station.faaCycle(today)
    val have = asOf[com.eastmanlabs.hamcompanion.station.FAA_SOURCE]
    PrimaryButton("Update airports from FAA", onClick = onAirports)
    Text((if (have != null && !have.isBefore(cycle)) "Up to date (FAA cycle $cycle). " else "FAA cycle $cycle is available. ") +
        "Next FAA update ${cycle.plusDays(28)}. About 10 MB.",
        color = HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.padding(start = 6.dp, top = 6.dp))
}

@Composable
private fun CallsignsPage(asOf: LocalDate?, onImport: () -> Unit, onUpdate: () -> Unit) {
    Group {
        GroupRow(asOf?.let { "FCC data as of $it" } ?: "Not installed", sub = "Included with each release", first = true)
        if (asOf != null) GroupRow("Update from FCC", sub = "Daily changes, about 0.5 MB. Works if your copy is under a week old", onClick = onUpdate)
        GroupRow("Import newer file", sub = "Use a file copied onto this phone", onClick = onImport)
    }
}

@Composable
private fun AboutPage() {
    val ctx = LocalContext.current
    val version = remember {
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: ""
    }
    Group {
        GroupRow("Ham Companion", sub = version.ifBlank { null }, first = true)
    }
    Spacer(Modifier.height(8.dp))
    Text(ABOUT_CREDITS, color = HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 6.dp))
}

@Composable
private fun AprsSettings() {
    val ctx = LocalContext.current
    val prefs = remember { ListenPrefs(ctx) }
    var call by remember { mutableStateOf(prefs.callsign) }
    var callError by remember { mutableStateOf(false) }
    var ssid by remember { mutableStateOf("${prefs.aprsSsid}") }
    val packetSsid = remember { com.eastmanlabs.hamcompanion.packet.PacketPrefs(ctx).settings.ssid }
    val ssidProblem = aprsSsidProblem(ssid, packetSsid)
    var radius by remember { mutableStateOf(prefs.radiusKm.toFloat()) }
    var retention by remember { mutableStateOf(prefs.retentionHours.toFloat()) }
    var screenOff by remember { mutableStateOf(prefs.keepInternetScreenOff) }
    var sound by remember { mutableStateOf(prefs.messageSound) }
    fun changed() = AprsService.sync(ctx)

    HamCard {
        OutlinedTextField(
            value = call, singleLine = true, label = { Text("Your callsign (no SSID)") },
            onValueChange = { call = it; callError = !prefs.typeCallsign(it); changed() },
            isError = callError, supportingText = { if (callError) Text("Not a valid callsign") },
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = ssid, singleLine = true, label = { Text("APRS SSID") },
            onValueChange = { v ->
                ssid = v.filter(Char::isDigit).take(2)
                if (aprsSsidProblem(ssid, packetSsid) == null) prefs.aprsSsid = ssid.toInt()
            },
            isError = ssidProblem != null,
            supportingText = { Text(ssidProblem ?: if (call.isBlank()) "Nothing is sent until you enter your callsign." else "This app sends as ${call.trim().uppercase()}-${ssid.toInt()}. Give each radio or phone its own number.") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )
        Text("Internet area: ${radius.toInt()} km around you", fontSize = 14.sp)
        Slider(value = radius, onValueChange = { radius = it }, valueRange = 10f..500f,
            onValueChangeFinished = { prefs.radiusKm = radius.toInt(); changed() })
        Text("Keep heard stations for ${retention.toInt()} h", fontSize = 14.sp)
        Slider(value = retention, onValueChange = { retention = it }, valueRange = 1f..168f,
            onValueChangeFinished = { prefs.retentionHours = retention.toInt() })
        SwitchRow("Keep internet listening with screen off",
            if (screenOff) "Uses more battery." else "Messages sent while the screen is off may be missed.", screenOff) {
            screenOff = it; prefs.keepInternetScreenOff = it; changed()
        }
        SwitchRow("Sound for messages to you", null, sound) { sound = it; prefs.messageSound = it }
    }
}

/** Shares heard APRS stations and nearby repeaters with ATAK. Does not transmit on the radio. */
@Composable
private fun AtakSettings() {
    val ctx = LocalContext.current
    val prefs = remember { AtakPrefs(ctx) }
    var on by remember { mutableStateOf(prefs.on) }
    GroupLabel("Share") { InfoButton("ATAK", ATAK_SETUP) }
    HamCard {
        SwitchRow("Share stations with ATAK", "Heard stations and nearby repeaters.", on) {
            on = it
            prefs.on = it
            AtakShare.sync(ctx)
        }
        if (on) {
            val linked by AtakService.linked.collectAsStateWithLifecycle()
            val err by AtakService.serverError.collectAsStateWithLifecycle()
            Text(
                err?.let { "Not sharing yet: $it." }
                    ?: if (linked) "ATAK linked" else "Waiting for ATAK on 127.0.0.1:18087",
                color = HamColors.Secondary, fontSize = 12.sp,
            )
        }
    }
}

/** Winlink account password: typed here, stored sealed by the Android Keystore, never shown again. */
@Composable
private fun WinlinkSettings() {
    val ctx = LocalContext.current
    val prefs = remember { WinlinkPrefs(ctx) }
    var saved by remember { mutableStateOf(prefs.hasPassword) }
    var typed by remember { mutableStateOf("") }
    HamCard {
        if (saved) Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Password saved", Modifier.weight(1f), color = HamColors.Green, fontSize = 14.sp)
            OutlinedButton(onClick = { prefs.password = null; saved = false }) { Text("Clear") }
        } else {
            var show by remember { mutableStateOf(false) }
            OutlinedTextField(typed, { typed = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Winlink password") },
                visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = { TextButton(onClick = { show = !show }) { Text(if (show) "Hide" else "Show") } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
            Spacer(Modifier.height(8.dp))
            PrimaryButton("Save password", enabled = typed.isNotEmpty(), onClick = { prefs.password = typed; typed = ""; saved = prefs.hasPassword })
        }
    }
}

@Composable
private fun SwitchRow(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp)
            subtitle?.let { Text(it, color = HamColors.Secondary, fontSize = 12.sp) }
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun Appearance() {
    val ctx = LocalContext.current
    val prefs = remember { ThemePrefs(ctx) }
    var accent by remember { mutableStateOf(prefs.accentName) }
    fun save(palette: String = HamColors.palette.name, a: String = accent, contours: Boolean = HamColors.contours) {
        accent = a; prefs.save(palette, a, contours)
    }
    HamCard {
        Text("Theme", fontSize = 14.sp)
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PALETTES.forEach { p ->
                val on = p.name == HamColors.palette.name
                Column(Modifier.background(p.background, RoundedCornerShape(12.dp))
                    .border(if (on) 2.dp else 1.dp, if (on) HamColors.Accent else p.border, RoundedCornerShape(12.dp))
                    .clickable { save(palette = p.name) }.padding(10.dp).width(84.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        listOf(p.panel, p.amber, p.green, p.blue).forEach { Box(Modifier.size(12.dp).background(it, CircleShape)) }
                    }
                    Text(p.name, color = p.text, fontSize = 12.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier.padding(top = 6.dp), maxLines = 1)
                }
            }
        }
        Text(if (HamColors.palette.accent != null) "Accent (${HamColors.palette.name} sets its own)" else "Accent", fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp))
        Row(Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ACCENTS.forEach { (name, color) ->
                Box(Modifier.size(34.dp).background(color, CircleShape)
                    .border(if (name == accent) 3.dp else 0.dp, HamColors.Text, CircleShape)
                    .clickable { save(a = name) })
            }
        }
        Text("Map icons", fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (listOf(null) + ICON_CHOICES).forEach { p ->
                val on = p?.name == HamColors.iconPack?.name
                Column(Modifier.background(HamColors.Background, RoundedCornerShape(12.dp))
                    .border(if (on) 2.dp else 1.dp, if (on) HamColors.Accent else HamColors.Border, RoundedCornerShape(12.dp))
                    .clickable { prefs.saveIcons(p?.name) }.padding(10.dp).width(100.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(StationKind.Repeater, StationKind.WinlinkGateway, StationKind.AprsDigi, StationKind.Gmrs).forEach { KindBadge(it, fill = kindColor(it, p)) }
                    }
                    Text(p?.name ?: "Match theme", fontSize = 12.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier.padding(top = 6.dp), maxLines = 1)
                }
            }
        }
        if (HamColors.fixedIcons) Text("${HamColors.palette.name} always uses its own, to protect your night vision.", color = HamColors.Secondary, fontSize = 12.sp)
        IconPreview()
        SwitchRow("Contour lines", "Faint topo lines behind the screens.", HamColors.contours) { save(contours = it) }
    }
}

/** Every map icon as it looks now, on the map's own near-black. */
@Composable
private fun IconPreview() {
    val ink = HamColors.onMap
    @Composable fun item(name: String, icon: @Composable () -> Unit) = Row(Modifier.width(90.dp), verticalAlignment = Alignment.CenterVertically) {
        icon(); Text(name, color = ink.text, fontSize = 12.sp, maxLines = 1, modifier = Modifier.padding(start = 6.dp))
    }
    FlowRow(Modifier.fillMaxWidth().padding(vertical = 6.dp).background(MAP_BLACK, RoundedCornerShape(12.dp)).padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(StationKind.Repeater to "Repeater", StationKind.Gmrs to "GMRS", StationKind.Dmr to "DMR", StationKind.WinlinkGateway to "Winlink", StationKind.PacketBbs to "Packet",
            StationKind.AprsHeard to "APRS", StationKind.Airport to "Airport").forEach { (k, name) -> item(name) { KindBadge(k, 24.dp) } }
        MovingKind.entries.forEach { item(it.name) { MovingIcon(it) } }
    }
}
