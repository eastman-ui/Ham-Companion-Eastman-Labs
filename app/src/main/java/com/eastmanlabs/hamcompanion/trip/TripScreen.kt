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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import com.eastmanlabs.hamcompanion.ui.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.eastmanlabs.hamcompanion.map.freqLabel
import com.eastmanlabs.hamcompanion.map.offsetLabel
import com.eastmanlabs.hamcompanion.map.toneLabel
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
fun TripScreen(vm: TripViewModel, most: Int = com.eastmanlabs.hamcompanion.export.UV_PRO_GROUP_MAX, onShowOnMap: (Trip, List<AlongRoute>) -> Unit, onSendToRadio: (List<AlongRoute>) -> Unit) {
    val trip by vm.trip.collectAsStateWithLifecycle()
    val picks by vm.picks.collectAsStateWithLifecycle()
    val places by vm.places.collectAsStateWithLifecycle()
    val saved by vm.saved.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()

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
                    if (picks.isEmpty()) "Send to Radio" else "Send ${picks.size} to Radio",
                    onClick = { onSendToRadio(picks) },
                    enabled = picks.isNotEmpty(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { onShowOnMap(t, picks) }, Modifier.fillMaxWidth()) { Text("Show on map") }
                GroupLabel("Repeaters · ${picks.size}")
                if (picks.isEmpty() && busy == null) {
                    Text("None found. Widen the distance or turn a band on.", color = HamColors.Secondary, fontSize = 13.sp,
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
                                    "${freqLabel(s.outputMhz)} ${offsetLabel(s)} ${toneLabel(s.txTone)}".trim(),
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

internal fun tripMiles(t: Trip): String =
    "%.0f mi%s".format(t.route.miles, if (t.route.routed) " by road" else " · straight line")

@Composable
private fun TripSettings(vm: TripViewModel, most: Int) {
    val corridor by vm.corridorMiles.collectAsStateWithLifecycle()
    val max by vm.max.collectAsStateWithLifecycle()
    val two by vm.twoMeter.collectAsStateWithLifecycle()
    val seventy by vm.seventy.collectAsStateWithLifecycle()
    // Another radio may hold fewer than was picked for the last one.
    LaunchedEffect(most) { if (max > most) { vm.max.value = most.toFloat(); vm.refreshPicks() } }
    GroupLabel("Along the route")
    Group {
        BandRow("2 m", two, first = true) { vm.twoMeter.value = it; vm.refreshPicks() }
        BandRow("70 cm", seventy, first = false) { vm.seventy.value = it; vm.refreshPicks() }
    }
    HamCard {
        Text("Within ${corridor.toInt()} mi of the route", fontSize = 14.sp)
        Slider(corridor, { vm.corridorMiles.value = it }, valueRange = 2f..25f, onValueChangeFinished = vm::refreshPicks)
        Text("Up to ${max.toInt()} repeaters", fontSize = 14.sp)
        Slider(max, { vm.max.value = it }, valueRange = 5f..most.toFloat(), onValueChangeFinished = vm::refreshPicks)
    }
}

@Composable
private fun BandRow(label: String, checked: Boolean, first: Boolean, onChange: (Boolean) -> Unit) {
    GroupRow(label, first = first, trailing = { Switch(checked = checked, onCheckedChange = onChange) })
}
