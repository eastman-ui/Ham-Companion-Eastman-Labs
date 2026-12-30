package com.eastmanlabs.hamcompanion.map

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.core.content.edit
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SettingsInputAntenna
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.VectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.eastmanlabs.hamcompanion.geo.bearingCompass
import com.eastmanlabs.hamcompanion.geo.compassOf
import com.eastmanlabs.hamcompanion.geo.distanceMiles
import com.eastmanlabs.hamcompanion.sdr.AirBand
import com.eastmanlabs.hamcompanion.sdr.AirFrom
import com.eastmanlabs.hamcompanion.sdr.AirReceiver
import com.eastmanlabs.hamcompanion.sdr.SdrLink
import com.eastmanlabs.hamcompanion.sdr.TRIED
import com.eastmanlabs.hamcompanion.sdr.networkReceiver
import com.eastmanlabs.hamcompanion.sdr.startListening
import com.eastmanlabs.hamcompanion.station.USER_AGENT
import com.eastmanlabs.hamcompanion.ui.GroupLabel
import com.eastmanlabs.hamcompanion.ui.Tag
import com.eastmanlabs.hamcompanion.ui.InfoButton
import com.eastmanlabs.hamcompanion.ui.TextButton
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt

// Live aircraft positions from adsb.lol, a volunteer receiver network. Open data (ODbL 1.0), no key. The daily limit is per internet address.
private const val MILES_PER_NM = 1.15078
private const val MOST_NM = 250
/** Requests a day without a key, until the server says otherwise. */
internal const val USUAL_LIMIT = 500
/** Shortest wait between requests when the map is moved to somewhere not fetched yet. */
private const val MOVE_GAP_MS = 3_000L
private const val SETTLE_MS = 500L
private const val RETRY_MS = 15_000L
/** Positions older than this are left out: the plane has long moved on. */
private const val STALE_S = 60.0

/** Seconds between updates the user can pick. */
val AIRCRAFT_RATES = listOf(5, 10, 15, 30, 60, 120)
const val AIRCRAFT_RATE = 15

/** One aircraft in the air. [heardAt] is when it last sent its position. */
data class Aircraft(
    val hex: String, val flight: String?, val tail: String?, val type: String?, val lat: Double, val lon: Double,
    val altitudeFt: Int?, val knots: Double?, val track: Double?, val climbFpm: Int?, val squawk: String?, val heardAt: Long,
) {
    val name: String get() = flight ?: tail ?: hex.uppercase()
}

/** Aircraft in adsb.lol's answer, leaving out those on the ground or without a recent position. */
internal fun parseAircraft(json: String, now: Long): List<Aircraft> {
    val a = JSONObject(json).getJSONArray("ac")
    return (0 until a.length()).map(a::getJSONObject).mapNotNull { o ->
        fun num(k: String) = o.optDouble(k).takeUnless { it.isNaN() }
        fun text(k: String) = o.optString(k).trim().ifEmpty { null }
        val lat = num("lat"); val lon = num("lon"); val age = num("seen_pos") ?: 0.0
        if (lat == null || lon == null || age > STALE_S || o.optString("alt_baro") == "ground") return@mapNotNull null
        Aircraft(o.getString("hex"), text("flight"), text("r"), text("t"), lat, lon, (num("alt_baro") ?: num("alt_geom"))?.roundToInt(), num("gs"), num("track"),
            num("baro_rate")?.roundToInt(), text("squawk"), now - (age * 1000).toLong())
    }
}

/** How many requests are left and when the count starts over, as the server last said. */
data class Allowance(val limit: Int, val left: Int, val resetsAt: Long)

internal fun parseAllowance(limit: String?, left: String?, reset: String?, now: Long): Allowance? {
    val l = limit?.substringBefore(',')?.trim()?.toIntOrNull() ?: return null
    return Allowance(l, left?.trim()?.toIntOrNull() ?: return null, now + (reset?.trim()?.toLongOrNull() ?: return null) * 1000)
}

/** "45 s", "41 min", "2 h 5 min" */
internal fun spanText(seconds: Long): String = when {
    seconds < 60 -> "$seconds s"
    seconds < 3600 -> "${seconds / 60} min"
    else -> "${seconds / 3600} h" + (seconds % 3600 / 60).let { if (it == 0L) "" else " $it min" }
}

/** How long updates every [every] seconds last: seconds until the allowance is used up, or null if it starts over before that. */
internal fun lastsFor(a: Allowance?, every: Int, now: Long): Long? {
    if (a == null || now >= a.resetsAt) return ((a?.limit ?: USUAL_LIMIT).toLong() * every).takeIf { it < 86_400 }
    return (a.left.toLong() * every).takeIf { it < (a.resetsAt - now) / 1000 }
}

internal fun forecast(a: Allowance?, every: Int, now: Long): String = lastsFor(a, every, now)?.let { "lasts about ${spanText(it)}" } ?: "enough until it resets"

/** What the map shows: its middle, and how far the corners are. */
data class AirView(val lat: Double, val lon: Double, val miles: Double)

/** A request that was turned down because the day's requests are used up. */
class NoRequestsLeft(val until: Long) : IOException("No requests left")

data class AirAnswer(val aircraft: List<Aircraft>, val allowance: Allowance?)

private fun fetchAircraft(lat: Double, lon: Double, nm: Int): AirAnswer {
    val c = URL(String.format(Locale.US, "https://api.adsb.lol/v2/point/%.2f/%.2f/%d", lat, lon, nm)).openConnection() as HttpURLConnection
    c.setRequestProperty("User-Agent", USER_AGENT); c.connectTimeout = 10_000; c.readTimeout = 10_000
    try {
        val code = c.responseCode; val now = System.currentTimeMillis()
        val a = parseAllowance(c.getHeaderField("x-ratelimit-limit"), c.getHeaderField("x-ratelimit-remaining"), c.getHeaderField("x-ratelimit-reset"), now)
        if (code == 429) throw NoRequestsLeft(c.getHeaderField("Retry-After")?.toLongOrNull()?.let { now + it * 1000 } ?: a?.resetsAt ?: (now + 3_600_000))
        if (code != 200) throw IOException("HTTP $code")
        return AirAnswer(parseAircraft(c.inputStream.bufferedReader().use { it.readText() }, now), a)
    } finally { c.disconnect() }
}

/** The aircraft layer. Lives with the map's view model, so changing tabs doesn't use up requests. */
@Stable
class AircraftState(private val clock: () -> Long = System::currentTimeMillis, private val fetch: (Double, Double, Int) -> AirAnswer = ::fetchAircraft) {
    var now by mutableLongStateOf(clock()); private set
    var aircraft by mutableStateOf<List<Aircraft>>(emptyList()); private set
    var updatedAt by mutableStateOf<Long?>(null); private set
    var failed by mutableStateOf(false); private set
    var allowance by mutableStateOf<Allowance?>(null); private set
    /** Requests are used up until then. */
    var blockedUntil by mutableStateOf<Long?>(null); private set
    var view by mutableStateOf<AirView?>(null)
    var selected by mutableStateOf<String?>(null)
    private var askedAt = 0L
    /** Middle and radius of the last answer. */
    private var have: AirView? = null

    fun touch() { now = clock() }

    /** Starts over, for when aircraft come from somewhere else. What is known about the allowance stays. */
    fun reset() { aircraft = emptyList(); updatedAt = null; failed = false; have = null; selected = null }

    /** What the user's own receiver hears now. */
    fun heard(l: List<Aircraft>) { aircraft = l; updatedAt = clock(); touch() }
    val shown: Aircraft? get() = selected?.let { s -> aircraft.firstOrNull { it.hex == s } }

    /** The last answer holds everything [v] shows (or as much of it as can be asked for). */
    private fun covers(v: AirView): Boolean {
        val h = have ?: return false
        return distanceMiles(h.lat, h.lon, v.lat, v.lon) + minOf(v.miles, MOST_NM * MILES_PER_NM * 0.7) <= h.miles
    }

    /** How long to wait before the next request, updating every [every] seconds. */
    fun waitMs(v: AirView, every: Int): Long {
        val t = clock()
        blockedUntil?.let { if (it > t) return it - t }
        val since = t - askedAt
        return when {
            failed -> maxOf(RETRY_MS, every * 1000L) - since
            covers(v) -> every * 1000L - since
            else -> maxOf(MOVE_GAP_MS - since, SETTLE_MS)
        }.coerceAtLeast(0)
    }

    suspend fun update(v: AirView) {
        askedAt = clock()
        // A bit more than the screen, so small moves of the map don't need another request.
        val nm = ceil(v.miles * 1.3 / MILES_PER_NM).toInt().coerceIn(5, MOST_NM)
        try {
            val r = withContext(Dispatchers.IO) { fetch(v.lat, v.lon, nm) }
            aircraft = r.aircraft; allowance = r.allowance ?: allowance; have = v.copy(miles = nm * MILES_PER_NM)
            failed = false; blockedUntil = null; updatedAt = clock()
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: NoRequestsLeft) { blockedUntil = e.until; aircraft = emptyList() } catch (e: Exception) { failed = true }
        // Never leave planes standing where they were minutes ago.
        if (failed && clock() - (updatedAt ?: 0) > 120_000L) aircraft = emptyList()
        touch()
    }
}

/** Keeps [air] current every [every] seconds, only while the map is on screen. */
@Composable
fun AircraftUpdates(air: AircraftState, every: Int) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val view = air.view
    LaunchedEffect(air, lifecycle, view, every) {
        view ?: return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { while (true) { delay(air.waitMs(view, every)); air.update(view) } }
    }
    LaunchedEffect(air, lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { while (true) { air.touch(); delay(1_000) } } }
}

/** Keeps [air] showing what [receiver] hears, only while the map is on screen. [again] restarts it. */
@Composable
fun AircraftListening(air: AircraftState, receiver: AirReceiver, from: AirFrom, band: AirBand, plugged: String?, again: Int, me: () -> Pair<Double, Double>?) {
    val ctx = LocalContext.current; val lifecycle = LocalLifecycleOwner.current.lifecycle; val view = LocalView.current
    val where by rememberUpdatedState(me)
    LaunchedEffect(air, receiver, from, band, plugged, again, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            receiver.band = band
            val stop = startListening(ctx, receiver, from)
            view.keepScreenOn = true
            try { while (true) { air.heard(receiver.list(where())); delay(2_000) } } finally { stop(); view.keepScreenOn = false }
        }
    }
}

private const val NOTHING = "Nothing heard yet. Move the antenna to a window or outside."

/** The bar's first line while listening with the user's own receiver, and whether it's a warning. */
internal fun listeningStatus(count: Int, messages: Long, link: SdrLink, error: String?, ready: Boolean, heardFor: Long, one: String = "aircraft", many: String = one, all: String = "Planes", patienceMs: Long = 15_000, nothing: String = NOTHING): Pair<String, Boolean> = when {
    error != null -> error to true
    link == SdrLink.Connecting -> "Starting your receiver…" to false
    link == SdrLink.Off -> (if (ready) "Waiting for your receiver…" else "Plug in your receiver.") to !ready
    messages == 0L && heardFor > patienceMs -> nothing to true
    messages == 0L -> "Listening…" to false
    count == 0 -> "$all heard, waiting for positions" to false
    else -> "$count ${if (count == 1) one else many} heard" to false
}

/** "120 messages · farthest 82 mi" */
internal fun listeningDetail(messages: Long, at: List<Pair<Double, Double>>, me: Pair<Double, Double>?): String =
    listOfNotNull(String.format(Locale.US, "%,d messages", messages), me?.let { (la, lo) -> at.maxOfOrNull { distanceMiles(la, lo, it.first, it.second) }?.let { "farthest ${it.roundToInt()} mi" } }).joinToString(" · ")

@Composable
fun ListeningBar(
    air: AircraftState, receiver: AirReceiver, from: AirFrom, band: AirBand, plugged: String?, me: Pair<Double, Double>?, modifier: Modifier = Modifier,
    onFrom: (AirFrom) -> Unit, onBand: (AirBand) -> Unit, onAgain: () -> Unit,
) {
    var picking by remember { mutableStateOf(false) }
    val (text, warn) = listeningStatus(air.aircraft.size, receiver.messages, receiver.link, receiver.error, from == AirFrom.Network || plugged != null, receiver.since?.let { air.now - it } ?: 0,
        nothing = if (band == AirBand.Mhz978) "Nothing heard yet. Few planes use 978 MHz; Both hears more." else NOTHING, patienceMs = if (band == AirBand.Mhz978) 60_000 else 15_000)
    Row(modifier.widthIn(max = 290.dp).background(HamColors.Panel, RoundedCornerShape(16.dp)).border(1.dp, HamColors.Border, RoundedCornerShape(16.dp))
        .padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { picking = true }) { Icon(Icons.Filled.SettingsInputAntenna, contentDescription = "Where aircraft come from", tint = HamColors.Text) }
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(text, color = if (warn) HamColors.Amber else HamColors.Text, fontSize = 13.sp)
            if (receiver.link == SdrLink.On) Text(listeningDetail(receiver.messages, air.aircraft.map { it.lat to it.lon }, me), color = HamColors.Secondary, fontSize = 11.sp)
            Text("Your receiver · ${band.short} · experimental", color = HamColors.Secondary, fontSize = 10.sp)
        }
        if (receiver.error != null) TextButton(onClick = onAgain) { Text("Retry") }
        else InfoButton("Aircraft from your receiver", "$TRIED\n\nPlanes heard straight from the air by your RTL-SDR receiver, with no internet or daily limit. It listens only while the map is open, and can't be used in Listen → Receiver at the same time.\n\n" +
            "Airliners and most planes use 1090 MHz. In the US, many small planes use 978 MHz instead. The antenna button lets you pick one, or both in turns: about 8 seconds on 1090 and 4 on 978. 978 MHz hasn't been tried with a real receiver yet.\n\n" +
            "The signals travel in straight lines, so hills and buildings block them. An antenna made for these frequencies, up high or by a window, hears much farther. Older planes don't send their position.\n\n" +
            "Don't use this for flying or to keep clear of aircraft.")
    }
    if (picking) AlertDialog(onDismissRequest = { picking = false }, title = { Text("Aircraft") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            AircraftFrom(from) { onFrom(it); picking = false }
            GroupLabel("Listen on")
            AirBand.entries.forEach { b ->
                Row(Modifier.fillMaxWidth().clickable { onBand(b); picking = false }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = b == band, onClick = { onBand(b); picking = false })
                    Text(b.label, color = HamColors.Text)
                }
            }
        }
    },
        confirmButton = { TextButton(onClick = { picking = false }) { Text("Close") } })
}

/** The choice of where aircraft come from. */
@Composable
private fun AircraftFrom(from: AirFrom, onFrom: (AirFrom) -> Unit) = Column {
    val ctx = LocalContext.current; val network = remember { networkReceiver(ctx) }
    GroupLabel("Where from")
    AirFrom.entries.filter { it != AirFrom.Network || network != null || from == it }.forEach { f ->
        Row(Modifier.fillMaxWidth().clickable { onFrom(f) }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = f == from, onClick = { onFrom(f) })
            Text(if (f == AirFrom.Network && network != null) "${f.label} (${network.host})" else f.label, color = HamColors.Text, modifier = Modifier.weight(1f))
            if (f != AirFrom.Internet) Tag("Experimental", HamColors.Amber)
        }
    }
}

/** The first line of the bar, and whether it's a warning. */
internal fun aircraftStatus(count: Int, updatedAt: Long?, failed: Boolean, blockedUntil: Long?, now: Long): Pair<String, Boolean> = when {
    blockedUntil != null && blockedUntil > now -> "Today's updates are used up. More in ${spanText((blockedUntil - now) / 1000)}." to true
    failed -> "Can't get aircraft. Check internet." to true
    updatedAt == null -> "Loading aircraft…" to false
    else -> "$count aircraft nearby · ${spanText(((now - updatedAt) / 1000).coerceAtLeast(0))} ago" to false
}

/** Count, age, how long the updates last, and the button to change how often they come. */
@Composable
fun AircraftBar(air: AircraftState, every: Int, modifier: Modifier = Modifier, onFrom: (AirFrom) -> Unit, onRate: (Int) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    val (text, warn) = aircraftStatus(air.aircraft.size, air.updatedAt, air.failed, air.blockedUntil, air.now)
    Row(modifier.widthIn(max = 290.dp).background(HamColors.Panel, RoundedCornerShape(16.dp)).border(1.dp, HamColors.Border, RoundedCornerShape(16.dp))
        .padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { picking = true }) { Icon(Icons.Filled.Timer, contentDescription = "Where aircraft come from and how often they update", tint = HamColors.Text) }
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(text, color = if (warn) HamColors.Amber else HamColors.Text, fontSize = 13.sp)
            Text("Every ${spanText(every.toLong())} · ${forecast(air.allowance, every, air.now)}", color = HamColors.Secondary, fontSize = 11.sp)
            Text("adsb.lol contributors · ODbL", color = HamColors.Secondary, fontSize = 10.sp)
        }
        InfoButton("Aircraft", "Planes in the air, from volunteers' ADS-B receivers. It needs internet, and shows at most 290 miles around the middle of the map.\n\n" +
            "Not every aircraft sends its position, not every place has a receiver, and positions can be late or wrong. Don't use this for flying or to keep clear of aircraft.")
    }
    if (picking) AircraftRateDialog(air, every, onDismiss = { picking = false }, onFrom = { onFrom(it); picking = false }) { onRate(it); picking = false }
}

@Composable
private fun AircraftRateDialog(air: AircraftState, every: Int, onDismiss: () -> Unit, onFrom: (AirFrom) -> Unit, onRate: (Int) -> Unit) = AlertDialog(
    onDismissRequest = onDismiss, title = { Text("Aircraft") },
    text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            AircraftFrom(AirFrom.Internet, onFrom)
            GroupLabel("Update every")
            AIRCRAFT_RATES.forEach { r ->
                Row(Modifier.fillMaxWidth().clickable { onRate(r) }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = r == every, onClick = { onRate(r) })
                    Text(spanText(r.toLong()), Modifier.weight(1f), color = HamColors.Text)
                    Text(forecast(air.allowance, r, air.now), color = HamColors.Secondary, fontSize = 13.sp)
                }
            }
            Text(allowanceText(air.allowance, air.now) + " Only time with the map open counts. Moving the map a long way uses extra updates.",
                color = HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
        }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
)

/** Where the forecast comes from. */
internal fun allowanceText(a: Allowance?, now: Long): String =
    if (a == null || now >= a.resetsAt) "adsb.lol gives each internet connection about ${a?.limit ?: USUAL_LIMIT} updates a day, shared by every phone on it."
    else "adsb.lol says this internet connection has ${a.left} of ${a.limit} updates left. The count starts over in ${spanText((a.resetsAt - now) / 1000)}. Every phone on the connection shares it."

/** What the card says under the name. */
internal fun aircraftLines(a: Aircraft, me: Pair<Double, Double>?, now: Long): List<String> = listOfNotNull(
    listOfNotNull(a.tail?.takeIf { it != a.name }, a.type).joinToString(" · ").ifEmpty { null },
    listOfNotNull(a.altitudeFt?.let { String.format(Locale.US, "%,d ft", it) }, a.climbFpm?.let { if (it > 200) "climbing" else if (it < -200) "descending" else null },
        a.knots?.let { String.format(Locale.US, "%d kt (%d mph)", it.roundToInt(), (it * MILES_PER_NM).roundToInt()) }, a.track?.let { "heading ${compassOf(it)}" }).joinToString(" · ").ifEmpty { null },
    me?.let { (la, lo) -> "${distanceLabel(distanceMiles(la, lo, a.lat, a.lon), bearingCompass(la, lo, a.lat, a.lon))} of you" },
    when (a.squawk) { "7700" -> "Squawking 7700, emergency"; "7600" -> "Squawking 7600, radio failure"; "7500" -> "Squawking 7500, hijack"; else -> null },
    "Position ${spanText(((now - a.heardAt) / 1000).coerceAtLeast(0))} old",
)

@Composable
internal fun AircraftCard(a: Aircraft, me: Pair<Double, Double>?, now: Long) = Column(Modifier.padding(start = 16.dp, end = 48.dp, bottom = 14.dp)) {
    Text(a.name, color = HamColors.Text, fontWeight = FontWeight.Bold, fontSize = 18.sp)
    aircraftLines(a, me, now).forEach { Text(it, color = if (it.startsWith("Squawking")) HamColors.Red else HamColors.Secondary, fontSize = 13.sp) }
}

/** The plane drawn on the map, pointing up, with a dark edge so it shows on any background. */
internal fun planeBitmap(glyph: VectorPainter, fill: Color, edge: Color, density: Density): Bitmap {
    val px = (26 * density.density).toInt(); val rim = 1.5f * density.density
    val img = ImageBitmap(px, px)
    CanvasDrawScope().draw(density, LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(img), Size(px.toFloat(), px.toFloat())) {
        inset(rim) {
            with(glyph) {
                for (x in -1..1) for (y in -1..1) translate(x * rim, y * rim) { draw(size, colorFilter = ColorFilter.tint(edge)) }
                draw(size, colorFilter = ColorFilter.tint(fill))
            }
        }
    }
    return img.asAndroidBitmap()
}

/** Turns on aircraft from the user's own receiver, so the map opens showing them. What else uses the receiver gives way. */
fun showOwnAircraft(ctx: android.content.Context, plugged: Boolean) { val p = ctx.getSharedPreferences("map", android.content.Context.MODE_PRIVATE); p.edit {
    putBoolean("showAircraft", true); putBoolean("showShips", false); if (p.getBoolean("ownBalloons", false)) putBoolean("showBalloons", false); putString("aircraftFrom", (if (plugged) AirFrom.Usb else AirFrom.Network).name)
} }
