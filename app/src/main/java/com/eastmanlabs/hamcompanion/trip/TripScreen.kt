package com.eastmanlabs.hamcompanion.trip

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.LinearProgressIndicator
import com.eastmanlabs.hamcompanion.ui.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import com.eastmanlabs.hamcompanion.ui.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.eastmanlabs.hamcompanion.map.freqLabel
import com.eastmanlabs.hamcompanion.map.offsetLabel
import com.eastmanlabs.hamcompanion.map.toneLabel
import com.eastmanlabs.hamcompanion.staging.BANDS
import com.eastmanlabs.hamcompanion.staging.Chips
import com.eastmanlabs.hamcompanion.staging.flip
import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.airportType
import com.eastmanlabs.hamcompanion.station.digitalCodes
import com.eastmanlabs.hamcompanion.station.modeLabel
import com.eastmanlabs.hamcompanion.ui.AlertCard
import com.eastmanlabs.hamcompanion.ui.Group
import com.eastmanlabs.hamcompanion.ui.GroupLabel
import com.eastmanlabs.hamcompanion.ui.GroupRow
import com.eastmanlabs.hamcompanion.ui.HamCard
import com.eastmanlabs.hamcompanion.ui.InfoButton
import com.eastmanlabs.hamcompanion.ui.LargeTitle
import com.eastmanlabs.hamcompanion.ui.MoreMenu
import com.eastmanlabs.hamcompanion.ui.PrimaryButton
import com.eastmanlabs.hamcompanion.ui.theme.HamColors

@Composable
fun TripScreen(vm: TripViewModel, most: Int = com.eastmanlabs.hamcompanion.export.UV_PRO_GROUP_MAX, onShowOnMap: (Trip, List<AlongRoute>) -> Unit, onHike: (Trip?) -> Unit = {}, onSendToRadio: (List<Station>) -> Unit) {
    val trip by vm.trip.collectAsStateWithLifecycle()
    val picks by vm.picks.collectAsStateWithLifecycle()
    val places by vm.places.collectAsStateWithLifecycle()
    val saved by vm.saved.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val adding by vm.adding.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()
    val channels = remember(picks) { tripChannels(picks) }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            LargeTitle("Trip") {
                InfoButton("Trip", "Search starts from your location. Saved trips open with no internet.")
                if (trip != null) TextButton(onClick = vm::close) { Text("New trip", color = HamColors.AccentText, fontWeight = FontWeight.SemiBold) }
            }
            busy?.let {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(it, fontSize = 12.sp, color = HamColors.Secondary, modifier = Modifier.padding(top = 4.dp))
            }
            message?.let { AlertCard(it) }
        }
        val t = trip
        if (t == null) {
            placeSearch(vm, query, places, busy == null, vm::choose)
            item {
                GroupLabel("On foot")
                Group { GroupRow("Plan a hike on the map", sub = "Tap points and it follows the trails, without a signal too", first = true, onClick = { onHike(null) }) }
            }
            if (saved.isNotEmpty()) {
                item { GroupLabel("Saved trips") }
                item {
                    Group {
                        saved.forEachIndexed { i, s ->
                            GroupRow(
                                s.name,
                                sub = tripMiles(s),
                                first = i == 0,
                                onClick = { vm.open(s) },
                                trailing = { MoreMenu(listOf("Delete" to { vm.delete(s) })) },
                            )
                        }
                    }
                }
            }
        } else {
            item {
                Spacer(Modifier.height(4.dp))
                Group {
                    GroupRow(t.name, sub = tripMiles(t), first = true)
                    if (t.hike != null) GroupRow("Change it on the map", onClick = { onHike(t) })
                    else t.stops.forEachIndexed { i, stop ->
                        GroupRow(stop.shortName, sub = stop.name.takeIf { it != stop.shortName },
                            leading = { Text("${i + 1}", color = HamColors.Secondary, fontSize = 13.sp, modifier = Modifier.width(24.dp)) },
                            trailing = if (t.stops.size < 2) null else ({
                                MoreMenu(listOfNotNull(
                                    ("Move up" to { vm.moveStopUp(i) }).takeIf { i > 0 }, ("Move down" to { vm.moveStopUp(i + 1) }).takeIf { i < t.stops.lastIndex },
                                    "Remove" to { vm.removeStop(i) }))
                            }))
                    }
                    if (t.hike != null) Unit else if (adding) GroupRow("Cancel", onClick = vm::stopAdding) else GroupRow("+ Add a stop", onClick = vm::startAdding.takeIf { busy == null })
                }
                if (adding) Spacer(Modifier.height(8.dp))
            }
            if (adding) placeSearch(vm, query, places, busy == null, vm::addStop)
            item {
                TripSettings(vm)
                Spacer(Modifier.height(8.dp))
                PrimaryButton(
                    if (channels.isEmpty()) "Send to Radio" else "Send ${channels.size} to Radio",
                    onClick = { onSendToRadio(channels) },
                    enabled = channels.isNotEmpty(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { onShowOnMap(t, picks) }, Modifier.fillMaxWidth()) { Text("Show on map") }
                if (channels.size > most) Text("One zone or group on this radio holds $most. Fill one on the Radio tab, then pick the next and fill that.",
                    color = HamColors.Amber, fontSize = 12.sp, modifier = Modifier.padding(start = 6.dp, top = 8.dp))
                if (channels.size != picks.size && picks.isNotEmpty()) Text(channelNote(picks), color = HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.padding(start = 6.dp, top = 8.dp))
                GroupLabel("Stations · ${picks.size}")
                if (picks.isEmpty() && busy == null) {
                    Text("None found. Widen the distance or pick more to look for.", color = HamColors.Secondary, fontSize = 13.sp,
                        modifier = Modifier.padding(start = 6.dp, bottom = 8.dp))
                }
            }
            if (picks.isNotEmpty()) {
                item {
                    Group {
                        picks.forEachIndexed { i, a ->
                            val s = a.station
                            GroupRow(
                                s.callsign ?: "?",
                                sub = listOfNotNull(
                                    kindName(s),
                                    tripLine(s),
                                    s.city,
                                    "%.1f mi off route".format(a.offMiles),
                                ).joinToString(" · "),
                                first = i == 0,
                                leading = {
                                    Text("mi ${a.mile.toInt()}", color = HamColors.Secondary, fontSize = 12.sp,
                                        modifier = Modifier.width(48.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                },
                            )
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

/** Search box and the places found; [onPick] gets the one tapped. */
private fun androidx.compose.foundation.lazy.LazyListScope.placeSearch(vm: TripViewModel, query: String, places: List<Place>, idle: Boolean, onPick: (Place) -> Unit) {
    item {
        OutlinedTextField(
            query, { vm.query.value = it }, Modifier.fillMaxWidth(), singleLine = true,
            placeholder = { Text("Town or address") },
        )
        Spacer(Modifier.height(8.dp))
        PrimaryButton("Search", onClick = vm::search, enabled = idle)
    }
    if (places.isNotEmpty()) item {
        GroupLabel("Places")
        Group {
            places.forEachIndexed { i, p -> GroupRow(p.shortName, sub = p.name.takeIf { it != p.shortName }, first = i == 0, onClick = { onPick(p) }) }
        }
    }
}

/** Why the number of channels isn't the number of stations. */
internal fun channelNote(picks: List<AlongRoute>): String {
    val mapOnly = picks.count { tripChannels(listOf(it)).isEmpty() }
    return listOfNotNull(
        "DMR adds a channel for each talkgroup.".takeIf { picks.any { it.station.kind == StationKind.Dmr } },
        "$mapOnly ${if (mapOnly == 1) "is" else "are"} for the map only: APRS shares one frequency, and these radios can't hold other digital modes.".takeIf { mapOnly > 0 },
    ).joinToString(" ")
}

internal fun tripMiles(t: Trip): String =
    t.hike?.let { hikeText(t.route.miles, it) } ?: "%.0f mi%s".format(t.route.miles, if (t.route.routed) " by road" else " · straight line")

@Composable
private fun TripSettings(vm: TripViewModel) {
    val corridor by vm.corridorMiles.collectAsStateWithLifecycle()
    val max by vm.max.collectAsStateWithLifecycle()
    val kinds by vm.kinds.collectAsStateWithLifecycle()
    val bands by vm.bands.collectAsStateWithLifecycle()
    GroupLabel("What to look for")
    Chips(TripKind.entries.map { it to it.label }, kinds) { vm.kinds.value = kinds.flip(it); vm.refreshPicks() }
    if (kinds.any { it.hasBands }) {
        GroupLabel("Bands")
        Chips(BANDS, bands) { vm.bands.value = bands.flip(it); vm.refreshPicks() }
    }
    GroupLabel("How far and how many")
    HamCard {
        Text("Within ${corridor.toInt()} mi of the route", fontSize = 14.sp)
        Slider(corridor, { vm.corridorMiles.value = it }, valueRange = 2f..25f, onValueChangeFinished = vm::refreshPicks)
        Text("Up to ${max.toInt()} stations", fontSize = 14.sp)
        Slider(max, { vm.max.value = it }, valueRange = 5f..TRIP_MAX.toFloat(), onValueChangeFinished = vm::refreshPicks)
    }
}

/** What to say about [s] after its name: how to tune it, or how to reach its digital side. */
internal fun tripLine(s: Station): String = listOfNotNull(
    when {
        s.kind == StationKind.Airport -> freqLabel(s.outputMhz) + " " + s.airportType
        s.kind == StationKind.Repeater || s.kind == StationKind.Gmrs || s.kind == StationKind.Dmr -> listOf(freqLabel(s.outputMhz), offsetLabel(s), toneLabel(s.txTone).takeIf { s.mode.uppercase() == "FM" }).filterNotNull().joinToString(" ")
        else -> freqLabel(s.outputMhz)
    },
    modeLabel(s).takeIf { s.kind == StationKind.Repeater && it != "FM" },
    s.digitalCodes,
).joinToString(" · ")

private fun kindName(s: Station): String? = when (s.kind) {
    StationKind.Repeater -> null
    StationKind.Dmr -> "DMR"
    StationKind.Gmrs -> "GMRS"
    StationKind.WinlinkGateway -> "Winlink"
    StationKind.PacketBbs -> "Packet BBS"
    StationKind.Airport -> "Airport"
    else -> "APRS"
}
