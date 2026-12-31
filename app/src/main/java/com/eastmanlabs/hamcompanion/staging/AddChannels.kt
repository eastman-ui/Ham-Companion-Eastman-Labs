package com.eastmanlabs.hamcompanion.staging

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.eastmanlabs.hamcompanion.export.Channel
import com.eastmanlabs.hamcompanion.geo.bearingCompass
import com.eastmanlabs.hamcompanion.geo.distanceMiles
import com.eastmanlabs.hamcompanion.map.PinMap
import com.eastmanlabs.hamcompanion.map.PinPicker
import com.eastmanlabs.hamcompanion.map.distanceLabel
import com.eastmanlabs.hamcompanion.radio.RadioModel
import com.eastmanlabs.hamcompanion.radio.ferrite.FE_ZONE_MAX
import com.eastmanlabs.hamcompanion.station.Band
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.StationQueries
import com.eastmanlabs.hamcompanion.station.defaultName
import com.eastmanlabs.hamcompanion.station.isGmrs
import com.eastmanlabs.hamcompanion.station.withGmrsTransmit
import com.eastmanlabs.hamcompanion.ui.Group
import com.eastmanlabs.hamcompanion.ui.GroupLabel
import com.eastmanlabs.hamcompanion.ui.GroupRow
import com.eastmanlabs.hamcompanion.ui.HamCard
import com.eastmanlabs.hamcompanion.ui.LargeTitle
import com.eastmanlabs.hamcompanion.ui.MoreMenu
import com.eastmanlabs.hamcompanion.ui.PrimaryButton
import com.eastmanlabs.hamcompanion.ui.Segmented
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val KINDS = listOf(
    StationKind.Repeater to "Repeaters", StationKind.Gmrs to "GMRS repeaters", StationKind.WinlinkGateway to "Winlink",
    StationKind.Dmr to "DMR", StationKind.PacketBbs to "Packet BBS", StationKind.Airport to "Airports",
)
internal val BANDS = listOf(Band.TwoMeter to "2 m", Band.OneTwentyFive to "1.25 m", Band.SeventyCm to "70 cm")

internal fun <T> Set<T>.flip(x: T) = if (x in this) this - x else this + x

/** Full screen, one page each: stations nearby, the user's own presets, and ready-made channel sets (MURS, NOAA, marine...). */
@Composable
internal fun AddChannelsDialog(
    queries: StationQueries, location: () -> Pair<Double, Double>?,
    mapCenter: () -> Pair<Double, Double>? = { null }, myPresets: List<PresetSet> = emptyList(), onDeletePreset: (String) -> Unit = {},
    room: ZoneRoom = ZoneRoom("This radio", zoneMax(RadioModel.Rt950), null), onImport: () -> Unit = {},
    pinMap: PinMap? = null, onAdd: (List<Channel>) -> Unit, onDismiss: () -> Unit,
    /** Adds a preset saved from several groups, keeping them apart. */
    onAddGroups: (PresetSet) -> Unit = { onAdd(it.channels) },
) {
    var page by remember { mutableIntStateOf(0) }
    var gmrsTx by remember { mutableStateOf(false) }
    // Off leaves each channel as it is, so a saved preset keeps its own choice.
    val add = { list: List<Channel> -> onAdd(if (gmrsTx) list.map { it.copy(station = it.station.withGmrsTransmit(true)) } else list) }
    val search = remember { NearbySearch(location(), mapCenter()) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = HamColors.Background, contentColor = HamColors.Text) {
            Column(Modifier.padding(horizontal = 16.dp)) {
                LargeTitle("Add channels") { TextButton(onClick = onDismiss) { Text("Close") } }
                Segmented(listOf("Nearby", "My presets", "Channel sets"), page, { page = it }, Modifier.padding(bottom = 4.dp))
                when (page) {
                    0 -> Nearby(search, queries, room, pinMap, gmrsTx, { gmrsTx = it }, add)
                    1 -> Page { MyPresets(myPresets, onDeletePreset, onImport, onAddGroups, onAdd) }
                    else -> Page { ChannelSets(gmrsTx, { gmrsTx = it }, add, onAdd) }
                }
            }
        }
    }
}

@Composable
private fun Page(modifier: Modifier = Modifier, content: @Composable () -> Unit) =
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) { content() }

/** What to look for; kept while the user looks at the other pages. */
private class NearbySearch(val me: Pair<Double, Double>?, val center: Pair<Double, Double>?) {
    var aroundMap by mutableStateOf(me == null && center != null)
    var pin by mutableStateOf<Pair<Double, Double>?>(null) // set = search around the pin instead
    var kinds by mutableStateOf(setOf(StationKind.Repeater))
    var bands by mutableStateOf(setOf(Band.TwoMeter, Band.SeventyCm))
    var miles by mutableFloatStateOf(25f)
    var max by mutableFloatStateOf(15f)
    val here get() = pin ?: if (aroundMap) center else me
    /** GMRS and airports have only one band each. */
    val bandsMatter get() = (kinds - StationKind.Gmrs - StationKind.Airport).isNotEmpty()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Nearby(s: NearbySearch, queries: StationQueries, room: ZoneRoom, pinMap: PinMap?, gmrsTx: Boolean, onGmrsTx: (Boolean) -> Unit, add: (List<Channel>) -> Unit) = Column {
    val scope = rememberCoroutineScope()
    var pinning by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var searching by remember { mutableStateOf(false) }
    val here = s.here
    if (pinning) PinPicker("Find stations near", s.pin, here ?: s.center, pinMap, onDismiss = { pinning = false }) { s.pin = it; pinning = false }
    Page(Modifier.weight(1f, fill = false)) {
        GroupLabel("Near")
        val places = listOfNotNull("My location", "Center of map".takeIf { s.center != null }, if (s.pin == null) "Pin on map" else "Move the pin")
        Segmented(places, if (s.pin != null) places.lastIndex else if (s.aroundMap) 1 else 0, { i ->
            if (i == places.lastIndex) pinning = true else { s.pin = null; s.aroundMap = i == 1 }
        })
        val (text, warn) = whereLine(s)
        text?.let { Text(it, color = if (warn) HamColors.Amber else HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.padding(start = 6.dp, top = 6.dp)) }
        GroupLabel("What to add")
        Chips(KINDS, s.kinds) { s.kinds = s.kinds.flip(it) }
        if (s.bandsMatter) {
            GroupLabel("Bands")
            Chips(BANDS, s.bands) { s.bands = s.bands.flip(it) }
        }
        if (StationKind.Gmrs in s.kinds) HamCard { GmrsTransmitSwitch(gmrsTx, onGmrsTx) }
        GroupLabel("How far and how many")
        HamCard {
            Text("Within ${s.miles.toInt()} miles", fontSize = 15.sp)
            Slider(s.miles, { s.miles = it }, valueRange = 5f..100f)
            Text("Up to ${s.max.toInt()}, nearest first", fontSize = 15.sp)
            Slider(s.max, { s.max = it }, valueRange = 1f..room.holds.toFloat())
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (room.free == null) "${room.label}: up to ${room.holds} channels in one ${if (room.holds == FE_ZONE_MAX) "zone" else "group"}"
                    else "${room.label} holds ${room.holds} · room for ${room.free} more", color = HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.weight(1f))
                val most = room.free ?: room.holds
                if (most > 0) TextButton(onClick = { s.max = most.toFloat() }) { Text("Use $most") }
            }
        }
    }
    error?.let { Text(it, color = HamColors.Amber, fontSize = 13.sp) }
    PrimaryButton(if (searching) "Looking…" else "Add nearby", modifier = Modifier.padding(vertical = 8.dp),
        enabled = !searching && here != null && s.kinds.isNotEmpty() && (s.bands.isNotEmpty() || !s.bandsMatter), onClick = {
            val (lat, lon) = here ?: return@PrimaryButton
            searching = true
            error = null
            scope.launch {
                try { add(stationsNear(queries, lat, lon, s.miles.toDouble(), s.kinds, s.bands, s.max.toInt()).map { Channel(defaultName(it), it) }) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { error = "Couldn't load nearby stations. Please try again." }
                finally { searching = false }
            }
        })
}

/** Where the search is around, and whether it can't be done yet. */
private fun whereLine(s: NearbySearch): Pair<String?, Boolean> {
    val here = s.here ?: return "Open the Map tab once to get your location, or drop a pin" to true
    val me = s.me ?: return null to false
    if (s.pin == null && !s.aroundMap) return null to false
    val away = distanceLabel(distanceMiles(me.first, me.second, here.first, here.second), bearingCompass(me.first, me.second, here.first, here.second))
    return (if (s.pin != null) "The pin is $away of you." else "Map center is $away of you. Move the map to change it.") to false
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <T> Chips(all: List<Pair<T, String>>, on: Set<T>, onFlip: (T) -> Unit) = FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    all.forEach { (x, label) -> FilterChip(selected = x in on, onClick = { onFlip(x) }, label = { Text(label) }) }
}

@Composable
private fun MyPresets(presets: List<PresetSet>, onDelete: (String) -> Unit, onImport: () -> Unit, onAddGroups: (PresetSet) -> Unit, onAdd: (List<Channel>) -> Unit) {
    var deleting by remember { mutableStateOf<String?>(null) }
    deleting?.let { name ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete preset $name?") },
            text = { Text("Radios you already put it on keep their channels.") },
            confirmButton = { TextButton(onClick = { onDelete(name); deleting = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
    GroupLabel("Your presets") { TextButton(onClick = onImport) { Text("Import a CSV") } }
    if (presets.isEmpty()) Text("None yet. Save groups from your radio as a preset, or import a channel list from CHIRP or another program.",
        color = HamColors.Secondary, fontSize = 14.sp, modifier = Modifier.padding(6.dp))
    else Group {
        presets.forEachIndexed { i, p ->
            key(p.name) {
                GroupRow(p.name, sub = p.about, first = i == 0, trailing = { Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { if (p.groups.isEmpty()) onAdd(p.channels) else onAddGroups(p) }) { Text("Add ${p.channels.size}") }
                    MoreMenu(p.split.map { (group, channels) -> "Add only $group (${channels.size})" to { onAdd(channels) } } +
                        ("Delete" to { deleting = p.name }), "More for ${p.name}")
                } })
            }
        }
    }
}

@Composable
private fun ChannelSets(gmrsTx: Boolean, onGmrsTx: (Boolean) -> Unit, add: (List<Channel>) -> Unit, addAsIs: (List<Channel>) -> Unit) {
    GroupLabel("FM, for most radios") { TextButton(onClick = { add(PRESETS.flatMap { it.channels }) }) { Text("Add all ${PRESETS.sumOf { it.channels.size }}") } }
    Group {
        PRESETS.forEachIndexed { i, p ->
            SetRow(p, i == 0, add)
            if (p.channels.any { it.station.isGmrs }) Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 9.dp)) { GmrsTransmitSwitch(gmrsTx, onGmrsTx) }
        }
    }
    GroupLabel("AM, only on some radios")
    Group { AM_PRESETS.forEachIndexed { i, p -> SetRow(p, i == 0, addAsIs) } }
}

@Composable
private fun SetRow(p: PresetSet, first: Boolean, onAdd: (List<Channel>) -> Unit) =
    GroupRow(p.name, sub = p.about, first = first, trailing = { TextButton(onClick = { onAdd(p.channels) }) { Text("Add ${p.channels.size}") } })
