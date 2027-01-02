package com.eastmanlabs.hamcompanion.winlink

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.BlurOn
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.NightsStay
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.SatelliteAlt
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.TableRows
import androidx.compose.material.icons.filled.Thunderstorm
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.WbCloudy
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.eastmanlabs.hamcompanion.geo.compassOf
import com.eastmanlabs.hamcompanion.geo.distanceMiles
import com.eastmanlabs.hamcompanion.geo.gridCenter
import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.StationQueries
import com.eastmanlabs.hamcompanion.station.hasLocation
import com.eastmanlabs.hamcompanion.ui.AlertCard
import com.eastmanlabs.hamcompanion.ui.Group
import com.eastmanlabs.hamcompanion.ui.GroupLabel
import com.eastmanlabs.hamcompanion.ui.GroupRow
import com.eastmanlabs.hamcompanion.ui.HamCard
import com.eastmanlabs.hamcompanion.ui.InfoButton
import com.eastmanlabs.hamcompanion.ui.PrimaryButton
import com.eastmanlabs.hamcompanion.ui.TextButton
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private val TOWNS = setOf(StationKind.Airport, StationKind.Repeater)

private val WeatherKind.icon: ImageVector get() = when (this) {
    WeatherKind.Forecast -> Icons.Filled.DateRange; WeatherKind.Table -> Icons.Filled.TableRows; WeatherKind.Radar -> Icons.Filled.Radar
    WeatherKind.Satellite -> Icons.Filled.SatelliteAlt; WeatherKind.Chart -> Icons.Filled.Map
}

/** Picks weather to ask for. Starts with the forecast for where the user is. */
@Composable
fun WeatherPage(here: Pair<Double, Double>?, queries: StationQueries, inbox: List<WlMail>, onPicked: (List<WeatherItem>) -> Unit) {
    var other by remember { mutableStateOf<Pair<String, Pair<Double, Double>>?>(null) }
    var asking by remember { mutableStateOf(false) }
    val spot = other?.second ?: here
    // The bundled airports are all in the US, so one nearby says the US weather service covers the place. Their towns name it too.
    val airport by produceState<Pair<Boolean, Station?>?>(null, spot) {
        value = null
        val (lat, lon) = spot ?: return@produceState
        val near = queries.inBox(lat - 1, lon - 1.3, lat + 1, lon + 1.3, setOf(StationKind.Airport), lat, lon, 40)
            .map { it to distanceMiles(lat, lon, it.lat, it.lon) }.sortedBy { it.second }
        value = near.any { it.second < 60 } to near.firstOrNull()?.takeIf { it.second < 30 }?.first
    }
    val radars = remember(spot, inbox) { spot?.let { (lat, lon) -> radarChoices(lat, lon, radarPictures(inbox)) }.orEmpty() }
    val satellites = remember(spot) { spot?.let { (lat, lon) -> satelliteChoices(lat, lon) }.orEmpty() }
    var radar by remember(spot) { mutableStateOf(radars.nearest()) }
    var satellite by remember(spot) { mutableStateOf(satellites.nearest()) }
    var choosing by remember { mutableStateOf<WeatherKind?>(null) }
    val found = airport
    val local = if (spot == null || found == null) emptyList() else weatherItems(spot.first, spot.second, found.first,
        // A picked place gives nothing away, so its forecast is for right there.
        if (other != null) spot else forecastPoint(spot.first, spot.second, found.second?.let { it.lat to it.lon }), radar, satellite)
    val national = if (spot == null || found == null) emptyList() else nationalItems(spot.first, spot.second)
    val more = remember(spot) { morePictures(spot) }
    var extra by remember { mutableStateOf<List<WeatherItem>>(emptyList()) }
    var browsing by remember { mutableStateOf(false) }
    // By title, so picking another radar or place keeps the choice.
    var chosen by remember { mutableStateOf<Set<String>?>(null) }
    val on = chosen ?: setOfNotNull(local.firstOrNull()?.title)
    val picked = (local + national).filter { it.title in on } + extra
    LaunchedEffect(picked) { onPicked(picked) }

    @Composable
    fun row(item: WeatherItem, first: Boolean) {
        val selected = item.title in on
        GroupRow(item.title, sub = item.sub, first = first, onClick = { chosen = if (selected) on - item.title else on + item.title },
            leading = { Icon(item.kind.icon, null, tint = if (selected) HamColors.Accent else HamColors.Secondary, modifier = Modifier.size(22.dp)) },
            trailing = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (item == radar || item == satellite) IconButton(onClick = { choosing = item.kind }) {
                        Icon(Icons.Filled.MoreHoriz, if (item == radar) "Other radars" else "Other satellite pictures", tint = HamColors.Secondary)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(radioTime(item.bytes), color = HamColors.Text, fontSize = 13.sp)
                        Text(sizeText(item.bytes), color = HamColors.Secondary, fontSize = 11.sp)
                    }
                    Icon(if (selected) Icons.Filled.CheckCircle else Icons.Outlined.Circle, if (selected) "Selected" else "Not selected",
                        tint = if (selected) HamColors.Accent else HamColors.Secondary, modifier = Modifier.size(22.dp))
                }
            })
    }

    Column {
        Group {
            GroupRow(when { spot == null -> "No location yet"; other != null -> other!!.first; else -> found?.second?.city?.ifBlank { null }?.let { "Near $it" } ?: "Your location" },
                sub = when { spot == null -> "Open the Map tab once, or pick a place"; other != null -> "Picked by you"; !found?.second?.city.isNullOrBlank() -> "Your location"; else -> null }, first = true,
                leading = { Icon(Icons.Filled.LocationOn, null, tint = HamColors.Accent, modifier = Modifier.size(22.dp)) },
                trailing = { TextButton(onClick = { asking = true }) { Text("Change") } })
        }
        if (local.isNotEmpty()) {
            GroupLabel("For this place") { InfoButton("Weather by Winlink", "The times are for a 1200 baud radio link, not counting the time to connect. By internet it takes seconds.\n\n" +
                "1. Pick what you want and add it to the outbox.\n\n2. Connect to send it.\n\n3. Wait a minute or two and connect again: the weather is then in your inbox.\n\n" +
                "Forecasts come from the US National Weather Service and its computer model, through Saildocs, a free service. Using it means accepting the terms at saildocs.com. It gets your " +
                "callsign and the nearest airport, or your place to about 7 miles. Pictures come from Winlink's own catalog, and are bigger when it rains a lot.\n\n" +
                "If nothing ever arrives, sign in at winlink.org, open My Account and make sure no forwarding email address is set.") }
            Group { local.forEachIndexed { i, item -> row(item, i == 0) } }
        }
        if (national.isNotEmpty()) {
            GroupLabel("The whole US")
            Group { national.forEachIndexed { i, item -> row(item, i == 0) } }
        }
        GroupLabel("Other pictures")
        Group {
            extra.forEachIndexed { i, item -> MoreRow(item, more.firstOrNull { a -> a.items.any { it.line == item.line } }?.area ?: Area.Satellite, true, i == 0) { extra = extra - item } }
            GroupRow("Add from the full list", sub = "Satellite, radar, sea and hurricane charts", first = extra.isEmpty(), onClick = { browsing = true },
                leading = { Icon(Icons.Filled.Public, null, tint = HamColors.Secondary, modifier = Modifier.size(22.dp)) },
                trailing = { Icon(Icons.Filled.ChevronRight, null, tint = HamColors.Secondary) })
        }
        Spacer(Modifier.height(12.dp))
    }
    if (browsing) MoreDialog(more, extra, onDismiss = { browsing = false }) { extra = it }
    choosing?.let { kind ->
        val radarList = kind == WeatherKind.Radar
        PictureDialog(if (radarList) "Radar" else "Satellite picture", if (radarList) radars else satellites, if (radarList) radar else satellite, search = radarList, onDismiss = { choosing = null }) {
            if (radarList) radar = it else satellite = it
            chosen = on + it.title; choosing = null
        }
    }
    if (asking) PlaceDialog(queries, here, onDismiss = { asking = false }, onHere = { other = null; asking = false }) { name, at -> other = name to at; asking = false }
}

/** Stays at the bottom of the page. [onAdd] puts the requests in the outbox: nothing is sent here. */
@Composable
fun WeatherFooter(picked: List<WeatherItem>, canAdd: Boolean, onAdd: () -> Unit) = Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
    Text(if (picked.isEmpty()) "Pick at least one" else "About ${radioTime(picked.sumOf { it.bytes })} by radio. Nothing is sent until you connect.",
        color = HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.padding(start = 6.dp, bottom = 4.dp))
    PrimaryButton(if (picked.size > 1) "Add ${picked.size} requests to outbox" else "Add to outbox", onAdd, enabled = canAdd && picked.isNotEmpty())
}

/** Lists every picture of one kind. [search] adds a box to narrow a long list by region or city. */
@Composable
private fun PictureDialog(title: String, all: List<PictureChoice>, current: WeatherItem?, search: Boolean, onDismiss: () -> Unit, onUse: (WeatherItem) -> Unit) {
    var typed by remember { mutableStateOf("") }
    val shown = all.filter { c -> typed.isBlank() || "${c.item.sub} ${c.note}".contains(typed.trim(), ignoreCase = true) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) },
        text = { Column {
            if (search) OutlinedTextField(typed, { typed = it }, Modifier.fillMaxWidth().padding(bottom = 8.dp), label = { Text("State or city") }, singleLine = true)
            if (shown.isEmpty()) Text("No radar with that name.", color = HamColors.Secondary, fontSize = 12.sp)
            LazyColumn(Modifier.heightIn(max = 420.dp)) { itemsIndexed(shown, key = { _, c -> c.item.line }) { i, c ->
                GroupRow(c.item.sub, sub = c.note, first = i == 0, onClick = { onUse(c.item) },
                    trailing = { if (c.item.line == current?.line) Icon(Icons.Filled.CheckCircle, "Selected", tint = HamColors.Accent, modifier = Modifier.size(22.dp)) })
            } }
        } },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

@Composable
private fun MoreRow(item: WeatherItem, area: Area?, selected: Boolean, first: Boolean, onClick: () -> Unit) =
    GroupRow(item.title, sub = listOfNotNull(area?.title?.takeIf { area != Area.Satellite && area != Area.Hurricanes }, item.sub.ifEmpty { null }).joinToString(" · ").ifEmpty { null }, first = first, onClick = onClick,
        leading = if (area == null) null else ({ Icon(item.kind.icon, null, tint = HamColors.Accent, modifier = Modifier.size(22.dp)) }),
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(radioTime(item.bytes), color = HamColors.Secondary, fontSize = 13.sp)
                Icon(if (selected) Icons.Filled.CheckCircle else Icons.Outlined.Circle, if (selected) "Selected" else "Not selected",
                    tint = if (selected) HamColors.Accent else HamColors.Secondary, modifier = Modifier.size(22.dp))
            }
        })

/** Every other picture, with one area open at a time. */
@Composable
private fun MoreDialog(all: List<AreaPictures>, picked: List<WeatherItem>, onDismiss: () -> Unit, onPick: (List<WeatherItem>) -> Unit) {
    var open by remember { mutableStateOf<Area?>(all.first().area) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Other pictures") },
        text = { LazyColumn(Modifier.heightIn(max = 520.dp)) {
            all.forEach { a ->
                item(key = a.area) {
                    val chosen = a.items.count { i -> picked.any { it.line == i.line } }
                    Row(Modifier.fillMaxWidth().clickable(onClickLabel = if (open == a.area) "Close" else "Open") { open = if (open == a.area) null else a.area }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(a.area.title, color = HamColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.weight(1f))
                        Text(if (chosen > 0) "$chosen of ${a.items.size}" else "${a.items.size}", color = if (chosen > 0) HamColors.Accent else HamColors.Secondary, fontSize = 13.sp)
                        Icon(if (open == a.area) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, tint = HamColors.Secondary)
                    }
                }
                if (open == a.area) itemsIndexed(a.items, key = { _, i -> i.line }) { n, i ->
                    val on = picked.any { it.line == i.line }
                    MoreRow(i, null, on, n == 0) { onPick(if (on) picked.filter { it.line != i.line } else picked + i) }
                }
            }
            item { Text("Times are by 1200 baud radio. Sea and weather charts come from the US National Weather Service.", color = HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp)) }
        } },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } })
}

/** Asks for a town or grid square. Looks towns up in the saved stations, so it works offline. */
@Composable
private fun PlaceDialog(queries: StationQueries, here: Pair<Double, Double>?, onDismiss: () -> Unit, onHere: () -> Unit, onUse: (String, Pair<Double, Double>) -> Unit) {
    var typed by remember { mutableStateOf("") }
    var towns by remember { mutableStateOf<List<Station>>(emptyList()) }
    LaunchedEffect(typed) {
        val q = typed.trim()
        towns = if (q.length < 3) emptyList() else queries.search(q, TOWNS, here?.first ?: 39.0, here?.second ?: -98.0, 200).stations
            .filter { it.hasLocation && it.city.orEmpty().startsWith(q, ignoreCase = true) }.distinctBy { it.city!!.lowercase() }
            // "Moab" is the same town as "Moab, UT": the one with its state stays.
            .let { all -> all.filter { s -> ',' in s.city!! || all.none { it.city!!.startsWith(s.city + ",", ignoreCase = true) && distanceMiles(s.lat, s.lon, it.lat, it.lon) < 40 } } }.take(4)
    }
    val grid = gridCenter(typed)
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Weather for another place") },
        text = { Column {
            OutlinedTextField(typed, { typed = it }, Modifier.fillMaxWidth(), label = { Text("Town or grid square") }, singleLine = true)
            val rows = listOfNotNull(grid?.let { "Grid ${typed.trim().uppercase()}" to it }) + towns.map { it.city!! to (it.lat to it.lon) }
            if (rows.isNotEmpty()) Group(Modifier.padding(top = 8.dp)) { rows.forEachIndexed { i, (name, at) -> GroupRow(name, first = i == 0, onClick = { onUse(name, at) }) } }
            else if (typed.trim().length >= 3) Text("Not found. Try the nearest bigger town.", color = HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
        } },
        confirmButton = { if (here != null) TextButton(onClick = onHere) { Text("My location") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

/** A weather reply as a card instead of raw text. */
@Composable
fun WeatherReplyView(reply: WeatherReply) = when (reply) {
    is UsForecast -> UsForecastView(reply)
    is SpotForecast -> SpotForecastView(reply)
    is WeatherPicture -> Unit // drawn with its attachment
}

private fun skyIcon(words: String, night: Boolean): Pair<ImageVector, Color> {
    val w = words.lowercase()
    return when {
        "thunder" in w -> Icons.Filled.Thunderstorm to HamColors.Purple
        "snow" in w || "flurries" in w || "sleet" in w || "freezing rain" in w || "blizzard" in w -> Icons.Filled.AcUnit to HamColors.Blue
        "rain" in w || "shower" in w || "drizzle" in w -> Icons.Filled.WaterDrop to HamColors.Blue
        "fog" in w || "haze" in w || "smoke" in w -> Icons.Filled.BlurOn to HamColors.Secondary
        "mostly cloudy" in w || w.startsWith("cloudy") || "overcast" in w -> Icons.Filled.Cloud to HamColors.Secondary
        "partly" in w -> Icons.Filled.WbCloudy to HamColors.Secondary
        "sunny" in w || "clear" in w -> if (night) Icons.Filled.NightsStay to HamColors.Secondary else Icons.Filled.WbSunny to HamColors.Amber
        "wind" in w || "breezy" in w || "blustery" in w -> Icons.Filled.Air to HamColors.Secondary
        else -> Icons.Filled.Cloud to HamColors.Secondary
    }
}

private fun degrees(n: Int?) = n?.let { "$it°".replace('-', '−') } ?: ""

/** One day: what the sky does, and its high and low. Opens for the rest. */
@Composable
private fun DayRow(name: String, sky: String, icon: Pair<ImageVector, Color>, rain: String?, high: Int?, low: Int?, first: Boolean, more: @Composable () -> Unit) {
    var open by rememberSaveable(name) { mutableStateOf(false) }
    if (!first) HorizontalDivider(color = HamColors.Border, thickness = 0.5.dp)
    Column(Modifier.fillMaxWidth().clickable(onClickLabel = if (open) "Show less" else "Show more") { open = !open }.padding(vertical = 9.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(icon.first, null, tint = icon.second, modifier = Modifier.size(22.dp))
            Column(Modifier.weight(1f)) {
                Text(name, color = HamColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                Text(sky, color = HamColors.Secondary, fontSize = 12.sp, lineHeight = 15.sp)
            }
            rain?.let { Text(it, color = HamColors.Blue, fontSize = 13.sp) }
            Text(degrees(high), color = HamColors.Text, fontWeight = FontWeight.Bold, fontSize = 17.sp, textAlign = TextAlign.End, modifier = Modifier.width(38.dp))
            Text(degrees(low), color = HamColors.Secondary, fontSize = 17.sp, textAlign = TextAlign.End, modifier = Modifier.width(38.dp))
        }
        if (open) Column(Modifier.padding(start = 32.dp, top = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { more() }
    }
}

@Composable
private fun UsForecastView(f: UsForecast) {
    f.warnings.forEach { AlertCard(it, color = if ("Warning" in it) HamColors.Red else HamColors.Amber) }
    HamCard {
        f.days.forEachIndexed { i, d ->
            val main = d.day ?: d.night!!
            // The number goes with the words beside it. A much wetter night is said in words.
            val wetNight = d.night?.rain?.takeIf { d.day != null && it >= (d.day.rain ?: 0) + 20 }
            DayRow(d.name, main.short + wetNight?.let { ". At night $it% chance" }.orEmpty(), skyIcon(main.short, d.day == null), main.rain?.let { "$it%" }, d.day?.degrees, d.night?.degrees, i == 0) {
                listOfNotNull(d.day, d.night).forEach { p -> Column {
                    if (d.day != null && d.night != null) Text(if (p.night) "Night" else "Day", color = HamColors.Secondary, fontSize = 11.sp)
                    Text(p.words, color = HamColors.Text, fontSize = 13.sp, lineHeight = 18.sp)
                } }
            }
        }
    }
    Text("US National Weather Service" + f.updated?.let { ", $it" }.orEmpty() + ". Tap a day for more.", color = HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.padding(start = 6.dp, top = 2.dp))
}

private val DAY = DateTimeFormatter.ofPattern("EEEE, MMM d", Locale.US)
private val HOUR = DateTimeFormatter.ofPattern("h a", Locale.US)
private fun fahrenheit(c: Double) = (c * 9 / 5 + 32).roundToInt()
private fun mph(knots: Double) = (knots * 1.15078).roundToInt()
private fun inches(mm: Double) = if (mm < 0.25) null else String.format(Locale.US, "%.2f in", mm / 25.4)

@Composable
private fun SpotForecastView(f: SpotForecast) {
    HamCard {
        f.days.forEachIndexed { i, (day, rows) ->
            val temps = rows.mapNotNull { it.celsius }; val rain = inches(rows.sumOf { it.rainMm ?: 0.0 }); val cloud = rows.mapNotNull { it.cloud }.average()
            val sky = if (rain != null) if ((temps.maxOrNull() ?: 9.0) < 1) "Snow" else "Rain" else when { cloud.isNaN() -> "Wind"; cloud < 30 -> "Mostly clear"; cloud < 70 -> "Partly cloudy"; else -> "Cloudy" }
            val wind = rows.mapNotNull { it.knots }.maxOrNull()?.let { "wind to ${mph(it)} mph" }
            DayRow(day.format(DAY), listOfNotNull(sky.takeIf { it != "Wind" }, wind).joinToString(", ").replaceFirstChar { it.uppercase() }, skyIcon(sky, false), rain, temps.maxOrNull()?.let(::fahrenheit), temps.minOrNull()?.let(::fahrenheit), i == 0) {
                rows.forEach { r -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(r.at.format(HOUR), color = HamColors.Secondary, fontSize = 13.sp, modifier = Modifier.width(56.dp))
                    Text(degrees(r.celsius?.let(::fahrenheit)), color = HamColors.Text, fontSize = 13.sp, modifier = Modifier.width(40.dp))
                    // The arrow points where the wind blows to.
                    r.from?.let { Icon(Icons.Filled.Navigation, null, tint = HamColors.Blue, modifier = Modifier.size(12.dp).rotate(it + 180f)) }
                    Text(r.knots?.let { k -> " ${mph(k)} mph" + r.from?.let { " ${compassOf(it.toDouble())}" }.orEmpty() }.orEmpty(), color = HamColors.Text, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Text(listOfNotNull(r.rainMm?.let(::inches), r.hpa?.let { "${it.roundToInt()} hPa" }).joinToString(" · "), color = HamColors.Secondary, fontSize = 13.sp)
                } }
            }
        }
    }
    Text("${f.place}, in your local time. Made by a computer model (GFS) and not checked by a forecaster. Gusts can be 1.5 to 2 times the wind shown. Tap a day for more.",
        color = HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.padding(start = 6.dp, top = 2.dp))
}

/** Opens a received picture, upright after [turn] quarter turns to the right. Null when it isn't one. */
fun openPicture(data: ByteArray, turn: Int): android.graphics.Bitmap? {
    android.graphics.BitmapFactory.decodeByteArray(data, 0, data.size)?.let { return it }
    val fax = faxPicture(data)?.let { when (turn) { 1 -> it.turned(true); 3 -> it.turned(false); else -> it } } ?: return null
    val colors = IntArray(fax.dark.size) { if (fax.dark[it]) android.graphics.Color.BLACK else android.graphics.Color.WHITE }
    return android.graphics.Bitmap.createBitmap(colors, fax.width, fax.height, android.graphics.Bitmap.Config.RGB_565)
}

/** A received picture with the user's place marked on it, when the app knows how to. */
@Composable
fun MarkedPicture(bitmap: android.graphics.Bitmap, name: String, picture: WeatherPicture?, here: Pair<Double, Double>?) {
    val known = picture?.known(bitmap.width, bitmap.height) == true
    val spot = if (known && here != null) picture?.spot(here.first, here.second) else null
    var large by rememberSaveable { mutableStateOf(false) }
    Box(Modifier.clickable(onClickLabel = "Enlarge") { large = true }) { PictureWithSpot(bitmap, picture?.title ?: name, spot) }
    if (large) Dialog(onDismissRequest = { large = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) { ZoomPicture(bitmap, picture?.title ?: name, spot) { large = false } }
    val words = when { !known -> null; spot != null -> "The red dot is you."; here == null -> "Open the Map tab once to see yourself on it."; else -> "You aren't on this picture." }
    Text(listOfNotNull(words, "Tap to enlarge.").joinToString(" "), color = HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
}

/** Fills the screen, sideways when that makes it larger, whether or not the phone turns its screen. Pinch to zoom, drag to move, double tap to zoom in or back out. */
@Composable
private fun ZoomPicture(bitmap: android.graphics.Bitmap, name: String, spot: Pair<Double, Double>?, onClose: () -> Unit) {
    var zoom by remember { mutableStateOf(1f) }
    var shift by remember { mutableStateOf(Offset.Zero) }
    var room by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    var turned by remember { mutableStateOf<Boolean?>(null) }
    fun fits(across: Int, down: Int) = minOf(across.toFloat() / bitmap.width, down.toFloat() / bitmap.height)
    // Nearly square ones gain too little to make the user turn the phone.
    val sideways = turned ?: (fits(room.height, room.width) > 1.2f * fits(room.width, room.height))
    // The picture's own width and height on the screen, before zooming.
    val fit = if (sideways) fits(room.height, room.width) else fits(room.width, room.height)
    val wide = bitmap.width * fit; val high = bitmap.height * fit
    fun move(to: Offset, z: Float) {
        // The middle of the screen always stays on the picture.
        val w = (if (sideways) high else wide) * z / 2; val h = (if (sideways) wide else high) * z / 2
        zoom = z; shift = if (z == 1f) Offset.Zero else Offset(to.x.coerceIn(-w, w), to.y.coerceIn(-h, h))
    }
    Box(Modifier.fillMaxSize().background(Color.Black).onSizeChanged { room = it }
        .pointerInput(sideways, room) { detectTransformGestures { _, pan, by, _ -> val z = (zoom * by).coerceIn(1f, 8f); move(shift * (z / zoom) + pan, z) } }
        .pointerInput(sideways, room) { detectTapGestures(onDoubleTap = { at ->
            if (zoom > 1f) move(Offset.Zero, 1f) else move((Offset(room.width / 2f, room.height / 2f) - at) * 3f, 3f)
        }) }, contentAlignment = Alignment.Center) {
        if (room.width > 0) with(LocalDensity.current) {
            Box(Modifier.graphicsLayer { scaleX = zoom; scaleY = zoom; translationX = shift.x; translationY = shift.y; rotationZ = if (sideways) 90f else 0f }
                .requiredSize(wide.toDp(), high.toDp())) { PictureWithSpot(bitmap, name, spot) }
        }
        // In the corner that is at the top right of the picture.
        val corner = Modifier.align(if (sideways) Alignment.BottomEnd else Alignment.TopEnd).safeDrawingPadding().padding(8.dp)
        @Composable fun buttons() {
            val button = Modifier.padding(4.dp).background(Color(0xAA000000), CircleShape)
            IconButton(onClick = { zoom = 1f; shift = Offset.Zero; turned = !sideways }, modifier = button) { Icon(Icons.Filled.ScreenRotation, "Turn", tint = Color.White) }
            IconButton(onClick = onClose, modifier = button) { Icon(Icons.Filled.Close, "Close", tint = Color.White) }
        }
        if (sideways) Column(corner) { buttons() } else Row(corner) { buttons() }
    }
}

@Composable
private fun PictureWithSpot(bitmap: android.graphics.Bitmap, name: String, spot: Pair<Double, Double>?) {
    Box {
        Image(bitmap.asImageBitmap(), name, Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth)
        spot?.let { (x, y) -> Canvas(Modifier.matchParentSize()) {
            val c = Offset((x * size.width).toFloat(), (y * size.height).toFloat())
            // Dark and light rings, so it shows on any picture.
            drawCircle(Color.Black, 9.dp.toPx(), c, style = Stroke(5.dp.toPx())); drawCircle(Color.White, 9.dp.toPx(), c, style = Stroke(2.5.dp.toPx()))
            drawCircle(Color.Black, 4.dp.toPx(), c); drawCircle(Color(0xFFFF2D2D), 3.dp.toPx(), c)
        } }
    }
}
