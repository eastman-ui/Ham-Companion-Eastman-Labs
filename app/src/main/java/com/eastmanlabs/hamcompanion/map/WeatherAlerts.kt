package com.eastmanlabs.hamcompanion.map

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.eastmanlabs.hamcompanion.station.USER_AGENT
import com.eastmanlabs.hamcompanion.ui.InfoButton
import com.eastmanlabs.hamcompanion.ui.TextButton
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// Watches and warnings of the US National Weather Service, as areas: public domain, no key. Updated there every 5 minutes.
private const val NWS_AREAS = "https://mapservices.weather.noaa.gov/eventdriven/rest/services/WWA/watch_warn_adv/MapServer/1/query"
private const val NWS_TEXT = "https://api.weather.gov/alerts/"
private const val EVERY_MS = 3 * 60_000L
private const val RETRY_MS = 30_000L
/** Past this, what is on the map can't be trusted to be all there is. */
private const val OLD_MS = 10 * 60_000L

/** A corner is latitude, longitude. The first ring of a polygon is its outline, and the rest are holes. */
internal typealias Ring = List<Pair<Double, Double>>

/** One watch or warning and the area it covers. [url] has its text. */
data class WeatherAlert(val event: String, val warning: Boolean, val ends: Long?, val url: String, internal val areas: List<List<Ring>>) {
    /** The drawn edges are simplified, so this is only right to about a mile. */
    fun covers(lat: Double, lon: Double) = areas.any { rings -> rings.count { inside(it, lat, lon) } % 2 == 1 }
}

private fun inside(r: Ring, lat: Double, lon: Double): Boolean {
    var hit = false; var j = r.lastIndex
    for (i in r.indices) {
        val (la, lo) = r[i]; val (lb, lp) = r[j]
        if ((la > lat) != (lb > lat) && lon < (lp - lo) * (lat - la) / (lb - la) + lo) hit = !hit
        j = i
    }
    return hit
}

/** The first and most dangerous kinds, so they're listed first. */
private val WORST = listOf("Tornado Warning", "Extreme Wind Warning", "Flash Flood Warning", "Severe Thunderstorm Warning", "Tsunami Warning", "Hurricane Warning", "Tornado Watch", "Severe Thunderstorm Watch")
internal val ALERT_ORDER = compareBy<WeatherAlert>({ WORST.indexOf(it.event).let { i -> if (i < 0) WORST.size else i } }, { !it.warning }, { it.event }, { it.ends ?: Long.MAX_VALUE })

private fun JSONArray.arrays() = (0 until length()).map(::getJSONArray)
private fun time(s: String) = runCatching { OffsetDateTime.parse(s).toInstant().toEpochMilli() }.getOrNull()

/** Throws when the answer isn't a list of areas: the service reports its own errors with "200 OK". */
internal fun parseAlerts(json: String, now: Long): List<WeatherAlert> {
    val all = JSONObject(json).optJSONArray("features") ?: throw IOException("No alerts in the answer")
    return (0 until all.length()).mapNotNull { i ->
        runCatching {
            val f = all.getJSONObject(i); val p = f.getJSONObject("properties"); val g = f.getJSONObject("geometry"); val c = g.getJSONArray("coordinates")
            val polygons = if (g.getString("type") == "Polygon") listOf(c) else c.arrays()
            val event = p.getString("prod_type").trim().ifEmpty { return@mapNotNull null }
            WeatherAlert(event, p.optString("sig") == "W", time(p.optString("ends")) ?: time(p.optString("expiration")), p.optString("url"),
                polygons.map { poly -> poly.arrays().map { ring -> ring.arrays().map { it.getDouble(1) to it.getDouble(0) } } })
        }.getOrNull()
    }.filter { it.ends == null || it.ends > now }.sortedWith(ALERT_ORDER)
}

/** The area asked for: what the map shows and half as much again, rounded out to half degrees, so small moves don't ask again and it doesn't tell exactly where the user looks. */
internal data class AlertArea(val south: Double, val west: Double, val north: Double, val east: Double) {
    fun holds(lat: Double, lon: Double) = lat in south..north && lon in west..east
    /** How far off the edges may be drawn, in degrees: less for a small area. */
    val blur: Double get() = ((east - west) / 1000).coerceIn(0.002, 0.02)
    /** True when it still covers what the map shows. */
    fun holds(v: AirView): Boolean {
        val lat = v.miles / 69; val lon = lat / Math.cos(Math.toRadians(v.lat.coerceIn(-75.0, 75.0)))
        return listOf(-1, 1).all { i -> holds((v.lat + i * lat).coerceIn(-90.0, 90.0), (v.lon + i * lon).coerceIn(-180.0, 180.0)) }
    }
    val url: String get() = "$NWS_AREAS?where=sig+IN+(%27W%27,%27A%27)&geometryType=esriGeometryEnvelope&inSR=4326&outSR=4326&outFields=prod_type,sig,url,expiration,ends&geometryPrecision=3&f=geojson" +
        String.format(Locale.US, "&geometry=%.1f,%.1f,%.1f,%.1f&maxAllowableOffset=%.4f", west, south, east, north, blur)
}

internal fun alertArea(v: AirView): AlertArea {
    val lat = v.miles * 1.5 / 69; val lon = lat / Math.cos(Math.toRadians(v.lat.coerceIn(-75.0, 75.0)))
    fun down(x: Double) = Math.floor(x * 2) / 2
    fun up(x: Double) = Math.ceil(x * 2) / 2
    return AlertArea(down(v.lat - lat).coerceAtLeast(-90.0), down(v.lon - lon).coerceAtLeast(-180.0), up(v.lat + lat).coerceAtMost(90.0), up(v.lon + lon).coerceAtMost(180.0))
}

private fun get(url: String): String {
    val c = URL(url).openConnection() as HttpURLConnection
    c.setRequestProperty("User-Agent", USER_AGENT); c.connectTimeout = 15_000; c.readTimeout = 30_000
    try {
        if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
        return c.inputStream.bufferedReader().use { it.readText() }
    } finally { c.disconnect() }
}

/** The weather alerts layer. Lives with the map's view model, so changing tabs keeps the alerts. */
@Stable
class WeatherAlertState(private val clock: () -> Long = System::currentTimeMillis, private val fetch: (String) -> String = ::get) {
    var now by mutableLongStateOf(clock()); private set
    var alerts by mutableStateOf<List<WeatherAlert>>(emptyList()); private set
    var loadedAt by mutableStateOf<Long?>(null); private set
    var failed by mutableStateOf(false); private set
    /** Where the user tapped, to list the alerts there. */
    var tapped by mutableStateOf<Pair<Double, Double>?>(null)
    val shown: List<WeatherAlert> get() = tapped?.let { (la, lo) -> at(la, lo) }.orEmpty()
    internal var area by mutableStateOf<AlertArea?>(null); private set
    /** What the map shows now. */
    var view by mutableStateOf<AirView?>(null)
    /** False when the map has moved to a place that hasn't been checked, whatever was found elsewhere. */
    val checked: Boolean get() = view.let { v -> v != null && area?.holds(v) == true }
    private var askedAt = 0L

    /** One of each kind that covers a place: a big storm comes as many areas. */
    fun at(lat: Double, lon: Double): List<WeatherAlert> = alerts.filter { it.covers(lat, lon) }.distinctBy { it.event to it.url }

    /** Called every few seconds while the map is open. */
    suspend fun tick() {
        now = clock()
        if (alerts.any { it.ends != null && it.ends <= now }) alerts = alerts.filter { it.ends == null || it.ends > now }
        val view = view ?: return
        val left = !checked || alertArea(view).blur < area!!.blur / 2
        val since = now - askedAt
        if (since < 5_000 || !(left && !failed || since >= if (failed) RETRY_MS else EVERY_MS)) return
        askedAt = now; val want = alertArea(view)
        try {
            val l = withContext(Dispatchers.IO) { parseAlerts(fetch(want.url), clock()) }
            alerts = l; area = want; loadedAt = now; failed = false
        } catch (e: CancellationException) { askedAt = 0; throw e } catch (e: Exception) { failed = true }
    }
}

/** Keeps [state] current while the map is on screen. */
@Composable
fun WeatherAlertUpdates(state: WeatherAlertState) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(state, lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { while (true) { state.tick(); delay(2_000) } } }
}

/** What the bar says, and whether it's a warning. It never says all is clear when it can't know. */
internal fun alertStatus(s: WeatherAlertState, me: Pair<Double, Double>?): Pair<String, Boolean> {
    val loaded = s.loadedAt
    if (loaded == null) return if (s.failed) "No weather alerts. They need internet." to true else "Loading weather alerts…" to false
    if (s.now - loaded > OLD_MS) return "Alerts are ${(s.now - loaded) / 60_000} min old" to true
    if (me != null && s.area?.holds(me.first, me.second) == true) {
        val here = s.at(me.first, me.second)
        if (here.isNotEmpty()) return (here.first().event + if (here.size > 1) " and ${here.size - 1} more here" else " here") to true
        if (s.checked) return "No warnings where you are" to false
    }
    if (!s.checked) return if (s.failed) "Couldn't check this part of the map" to true else "Loading weather alerts…" to false
    return (if (s.alerts.isEmpty()) "No warnings on this map" else "Tap a colored area to read it") to false
}

@Composable
fun WeatherAlertsBar(state: WeatherAlertState, me: Pair<Double, Double>?, modifier: Modifier = Modifier) {
    val (text, warn) = alertStatus(state, me)
    val here = me != null && state.at(me.first, me.second).isNotEmpty()
    StatusCard("Weather alerts", Icons.Filled.Warning, "", null, text, warn, listOf("Red: warning · amber: watch" to HamColors.Secondary), modifier,
        onTap = if (here) ({ state.tapped = me }) else null, tapLabel = "Read them") {
        InfoButton("Weather alerts", "Warnings (red) and watches (amber) from the US National Weather Service. Tap an area to read it. Advisories, which are less serious, aren't shown.\n\n" +
            "It needs internet, checks every 3 minutes while the map is open, and doesn't notify you when it's closed. Edges are drawn to about a mile.\n\n" +
            "Don't rely on it for your safety. Keep a weather radio or your phone's emergency alerts on: a new warning can take several minutes to show here.")
    }
}

private val UNTIL = DateTimeFormatter.ofPattern("EEE, MMM d, h:mm a", Locale.US)
internal fun untilText(ends: Long?): String = ends?.let { "Until " + java.time.Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(UNTIL) } ?: "Until further notice"

/** An alert's own words. The service breaks lines at 60 characters, which is undone; empty lines stay. */
internal fun parseAlertText(json: String): String {
    val p = JSONObject(json).getJSONObject("properties")
    fun part(k: String) = if (p.isNull(k)) null else p.optString(k).trim().split(Regex("\\n\\s*\\n")).joinToString("\n\n") { it.replace(Regex("\\s*\\n\\s*"), " ") }.ifEmpty { null }
    return listOfNotNull(part("headline"), part("description"), part("instruction")).joinToString("\n\n").ifEmpty { throw IOException("No text") }
}

/** The alerts at the tapped place; each opens its full text. */
@Composable
internal fun WeatherAlertCard(alerts: List<WeatherAlert>, load: suspend (String) -> String = { url -> withContext(Dispatchers.IO) { parseAlertText(get(url)) } }) {
    var reading by remember(alerts) { mutableStateOf<WeatherAlert?>(null) }
    Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp).heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
        Text("WEATHER ALERTS HERE", color = HamColors.Secondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp, modifier = Modifier.padding(end = 40.dp, bottom = 4.dp))
        alerts.forEach { a ->
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClickLabel = "Read it") { reading = a }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Filled.Warning, contentDescription = if (a.warning) "Warning" else "Watch", tint = if (a.warning) HamColors.Red else HamColors.Amber, modifier = Modifier.size(20.dp))
                Column(Modifier.weight(1f)) {
                    Text(a.event, color = HamColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    Text(untilText(a.ends), color = HamColors.Secondary, fontSize = 13.sp)
                }
                Text("Read", color = HamColors.Blue, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
    reading?.let { a ->
        var text by remember(a) { mutableStateOf<String?>(null) }
        LaunchedEffect(a) {
            text = if (!a.url.startsWith(NWS_TEXT)) "The text isn't available. See weather.gov."
            else try { load(a.url) } catch (e: CancellationException) { throw e } catch (e: Exception) { "Couldn't load the text. Check internet, or see weather.gov." }
        }
        AlertDialog(onDismissRequest = { reading = null }, title = { Text(a.event) }, confirmButton = { TextButton(onClick = { reading = null }) { Text("Close") } },
            text = { Text(text ?: "Loading…", Modifier.verticalScroll(rememberScrollState())) })
    }
}
