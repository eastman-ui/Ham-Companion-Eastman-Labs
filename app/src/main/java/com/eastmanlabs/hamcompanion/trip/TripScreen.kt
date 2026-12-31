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
import androidx.compose.runtime.LaunchedEffect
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
fun TripScreen(vm: TripViewModel, most: Int = com.eastmanlabs.hamcompanion.export.UV_PRO_GROUP_MAX, onShowOnMap: (Trip, List<AlongRoute>) -> Unit, onSendToRadio: (List<Station>) -> Unit) {
    val trip by vm.trip.collectAsStateWithLifecycle()
    val picks by vm.picks.collectAsStateWithLifecycle()
    val places by vm.places.collectAsStateWithLifecycle()
    val saved by vm.saved.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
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
            item {
                OutlinedTextField(
                    query, { vm.query.value = it }, Modifier.fillMaxWidth(), singleLine = true,
                    placeholder = { Text("Town or address") },
                )
                Spacer(Modifier.height(8.dp))
                PrimaryButton("Search", onClick = vm::search, enabled = busy == null)
            }
            if (places.isNotEmpty()) {
                item {
                    GroupLabel("Places")
                    Group {
                        places.forEachIndexed { i, p ->
                            val short = p.name.substringBefore(",").trim().ifEmpty { p.name }
                            GroupRow(short, sub = p.name.takeIf { it != short }, first = i == 0, onClick = { vm.choose(p) })
                        }
                    }
                }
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
                    GroupRow(t.name, sub = listOf(t.toName, tripMiles(t)).joinToString(" · "), first = true)
                }
                TripSettings(vm, most)
                Spacer(Modifier.height(8.dp))
                PrimaryButton(
                    if (channels.isEmpty()) "Send to Radio" else "Send ${channels.size} to Radio",
                    onClick = { onSendToRadio(channels) },
                    enabled = channels.isNotEmpty(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { onShowOnMap(t, picks) }, Modifier.fillMaxWidth()) { Text("Show on map") }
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

/** Why the number of channels isn't the number of stations. */
internal fun channelNote(picks: List<AlongRoute>): String {
    val mapOnly = picks.count { tripChannels(listOf(it)).isEmpty() }
    return listOfNotNull(
        "DMR adds a channel for each talkgroup.".takeIf { picks.any { it.station.kind == StationKind.Dmr } },
        "$mapOnly ${if (mapOnly == 1) "is" else "are"} for the map only: APRS shares one frequency, and these radios can't hold other digital modes.".takeIf { mapOnly > 0 },
    ).joinToString(" ")
}

internal fun tripMiles(t: Trip): String =
    "%.0f mi%s".format(t.route.miles, if (t.route.routed) " by road" else " · straight line")

@Composable
private fun TripSettings(vm: TripViewModel, most: Int) {
    val corridor by vm.corridorMiles.collectAsStateWithLifecycle()
    val max by vm.max.collectAsStateWithLifecycle()
    // Another radio may hold fewer than was picked for the last one.
    LaunchedEffect(most) { if (max > most) { vm.max.value = most.toFloat(); vm.refreshPicks() } }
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
        Slider(max, { vm.max.value = it }, valueRange = 5f..most.toFloat(), onValueChangeFinished = vm::refreshPicks)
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
