package com.eastmanlabs.hamcompanion.map

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Park
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.VectorPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.eastmanlabs.hamcompanion.callsign.CallLogEntry
import com.eastmanlabs.hamcompanion.callsign.LOG_MODES
import com.eastmanlabs.hamcompanion.callsign.bandOf
import com.eastmanlabs.hamcompanion.geo.bearingCompass
import com.eastmanlabs.hamcompanion.geo.distanceMiles
import com.eastmanlabs.hamcompanion.geo.maidenhead
import com.eastmanlabs.hamcompanion.station.USER_AGENT
import com.eastmanlabs.hamcompanion.ui.InfoButton
import com.eastmanlabs.hamcompanion.ui.LargeTitle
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
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Locale

// Who is on the air from a park now, from Parks on the Air. No key. Nothing about the user is sent.
private const val SPOTS_URL = "https://api.pota.app/spot/activator"
private const val EVERY_MS = 60_000L

/** Someone on the air from a park, as spotted by another ham. */
data class ParkSpot(
    val call: String, val mhz: Double, val mode: String, val park: String, val name: String, val state: String,
    val lat: Double, val lon: Double, val at: Long, val comment: String,
) {
    val key get() = "$call $park"
    val band: String? get() = bandOf(mhz)
}

private fun JSONObject.text(k: String) = if (isNull(k)) "" else optString(k).trim()

/** POTA's list, newest first: one spot for each station and park, without the ones that said they're done (QRT). */
internal fun parseSpots(json: String): List<ParkSpot> {
    val a = JSONArray(json)
    return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.mapNotNull { o ->
        val at = runCatching { LocalDateTime.parse(o.text("spotTime")).toInstant(ZoneOffset.UTC).toEpochMilli() }.getOrNull() ?: return@mapNotNull null
        val mhz = o.text("frequency").toDoubleOrNull()?.div(1000)?.takeIf { it > 0 } ?: return@mapNotNull null
        val lat = o.optDouble("latitude"); val lon = o.optDouble("longitude")
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0 || o.text("activator").isEmpty() || o.text("reference").isEmpty()) return@mapNotNull null
        ParkSpot(o.text("activator").uppercase(), mhz, o.text("mode").uppercase(), o.text("reference"), o.text("name"), o.text("locationDesc"), lat, lon, at, o.text("comments"))
    }.sortedByDescending { it.at }.distinctBy { it.key }.filterNot { Regex("\\bQRT\\b", RegexOption.IGNORE_CASE).containsMatchIn(it.comment) }
}

private fun fetchSpots(): String {
    val c = URL(SPOTS_URL).openConnection() as HttpURLConnection
    c.setRequestProperty("User-Agent", USER_AGENT); c.connectTimeout = 10_000; c.readTimeout = 15_000
    try {
        if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
        return c.inputStream.bufferedReader().use { it.readText() }
    } finally { c.disconnect() }
}

/** The park spots layer. Lives with the map's view model, so changing tabs keeps the spots. */
@Stable
class ParkSpotsState(private val clock: () -> Long = System::currentTimeMillis, private val fetch: () -> String = ::fetchSpots) {
    var now by mutableLongStateOf(clock()); private set
    var spots by mutableStateOf<List<ParkSpot>>(emptyList()); private set
    var loadedAt by mutableStateOf<Long?>(null); private set
    var failed by mutableStateOf(false); private set
    var selected by mutableStateOf<String?>(null)
    val shown: ParkSpot? get() = selected?.let { s -> spots.firstOrNull { it.key == s } }
    private var askedAt = 0L

    /** Called every few seconds while the map is open; asks at most once a minute. */
    suspend fun tick() {
        now = clock()
        if (now - askedAt < EVERY_MS) return
        askedAt = now
        try {
            spots = withContext(Dispatchers.IO) { parseSpots(fetch()) }; loadedAt = now; failed = false
        } catch (e: CancellationException) { askedAt = 0; throw e } catch (e: Exception) { failed = true }
    }
}

/** Keeps [state] current while the map is on screen. */
@Composable
fun ParkSpotUpdates(state: ParkSpotsState) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(state, lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { while (true) { state.tick(); delay(5_000) } } }
}

private const val STALE_MS = 5 * 60_000L

/** What the bar says, and whether it's a warning. */
internal fun spotStatus(count: Int, loadedAt: Long?, failed: Boolean, now: Long): Pair<String, Boolean> = when {
    loadedAt == null -> if (failed) "No spots. They need internet." to true else "Loading park spots…" to false
    failed && now - loadedAt > STALE_MS -> "Spots are ${(now - loadedAt) / 60_000} min old" to true
    count == 0 -> "Nobody spotted now" to false
    else -> "$count park${if (count == 1) "" else "s"} on the air" to false
}

internal fun agoText(at: Long, now: Long): String = ((now - at) / 60_000).coerceAtLeast(0).let { if (it == 0L) "just now" else if (it < 60) "$it min ago" else "${it / 60} h ${it % 60} min ago" }

private fun mhzText(mhz: Double) = String.format(Locale.US, "%.4f", mhz).trimEnd('0').let { if (it.substringAfter('.').length < 3) it.padEnd(it.indexOf('.') + 4, '0') else it } + " MHz"

/** The two lines that say what a spot is. */
internal fun ParkSpot.how() = listOf(mhzText(mhz), mode).filter { it.isNotEmpty() }.joinToString(" · ")
internal fun ParkSpot.where(me: Pair<Double, Double>?) = listOfNotNull("$park $name".trim(), state.ifEmpty { null },
    me?.let { String.format(Locale.US, "%,.0f mi %s", distanceMiles(it.first, it.second, lat, lon), bearingCompass(it.first, it.second, lat, lon)) }).joinToString(" · ")

@Composable
fun ParkSpotsBar(state: ParkSpotsState, me: Pair<Double, Double>?, modifier: Modifier = Modifier, onOpen: (ParkSpot) -> Unit) {
    var list by remember { mutableStateOf(false) }
    val (text, warn) = spotStatus(state.spots.size, state.loadedAt, state.failed, state.now)
    StatusCard("Parks on the air", Icons.Filled.Park, "", null, text, warn, if (state.spots.isEmpty()) emptyList() else listOf("Tap for the list" to HamColors.Blue), modifier,
        onTap = if (state.spots.isEmpty()) null else ({ list = true }), tapLabel = "List them") {
        InfoButton("Parks on the air", "Hams on the air from a park now, as others report hearing them (spots) on pota.app. It needs internet, and updates every minute while the map is open.\n\n" +
            "Most are on HF, so they can be heard across the country. Listen first: a spot can be old, or the station may have moved.\n\nSpots are marked at the park's own place, not where the person is standing.")
    }
    if (list) SpotList(state, me, onDismiss = { list = false }) { list = false; onOpen(it) }
}

private const val ANY = "All"

/** Everyone on the air from a park. [onMap], if given, adds a button that shows them on the map. */
@Composable
internal fun SpotList(state: ParkSpotsState, me: Pair<Double, Double>?, onDismiss: () -> Unit, hint: String? = null, onMap: (() -> Unit)? = null, onOpen: (ParkSpot) -> Unit) {
    var mode by remember { mutableStateOf(ANY) }; var band by remember { mutableStateOf(ANY) }
    val shown = state.spots.filter { (mode == ANY || it.mode == mode) && (band == ANY || it.band == band) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(HamColors.Background).safeDrawingPadding().padding(horizontal = 16.dp)) {
            LargeTitle("Parks on the air") { onMap?.let { TextButton(onClick = it) { Text("Map") } }; IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, "Close", tint = HamColors.Secondary) } }
            Chips(listOf(ANY) + state.spots.map { it.mode }.filter { it.isNotEmpty() }.distinct().sorted(), mode) { mode = it }
            Chips(listOf(ANY) + state.spots.sortedBy { it.mhz }.mapNotNull { it.band }.distinct(), band) { band = it }
            val (status, warn) = spotStatus(state.spots.size, state.loadedAt, state.failed, state.now)
            if (state.spots.isEmpty() || warn) Text(status, color = if (warn) HamColors.Amber else HamColors.Secondary, modifier = Modifier.padding(vertical = 8.dp))
            else hint?.let { Text(it, color = HamColors.Secondary, fontSize = 13.sp, modifier = Modifier.padding(vertical = 6.dp)) }
            if (shown.isEmpty() && state.spots.isNotEmpty()) Text("Nobody on that band and mode now.", color = HamColors.Secondary, modifier = Modifier.padding(vertical = 12.dp))
            LazyColumn(Modifier.weight(1f)) {
                items(shown, key = { it.key }) { s ->
                    Column(Modifier.fillMaxWidth().clickable { onOpen(s) }.padding(vertical = 9.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(s.call, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = HamColors.Text)
                            Text(s.how(), fontSize = 14.sp, color = HamColors.Text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(agoText(s.at, state.now), fontSize = 12.sp, color = HamColors.Secondary)
                        }
                        Text(s.where(me), fontSize = 13.sp, color = HamColors.Secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    HorizontalDivider(color = HamColors.Border)
                }
            }
        }
    }
}

@Composable
private fun Chips(options: List<String>, picked: String, onPick: (String) -> Unit) =
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { o -> FilterChip(o == picked, { onPick(o) }, label = { Text(o) }) }
    }

@Composable
internal fun ParkSpotCard(s: ParkSpot, me: Pair<Double, Double>?, now: Long, onLog: () -> Unit) = Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
    Row(Modifier.padding(end = 40.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(s.call, Modifier.alignByBaseline(), color = HamColors.Text, fontWeight = FontWeight.Bold, fontSize = 20.sp, maxLines = 1)
        Text(s.how(), Modifier.alignByBaseline(), color = HamColors.Text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    Text(s.where(me), color = HamColors.Secondary, fontSize = 13.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 2.dp))
    Text(listOf("Spotted ${agoText(s.at, now)}", s.comment).filter { it.isNotEmpty() }.joinToString(" · "), color = HamColors.Secondary, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
    Row(Modifier.padding(top = 8.dp)) { ActionButton("Log contact", Icons.AutoMirrored.Filled.MenuBook, onClick = onLog) }
}

/** A contact with the station in [s], ready to check and save. */
internal fun ParkSpot.contact(at: Long) = CallLogEntry(0, call, null, at, null, null, mhz, "", mode.takeIf { it in LOG_MODES },
    theirGrid = maidenhead(lat, lon), park = com.eastmanlabs.hamcompanion.callsign.parkNumber(park), parkName = name.ifEmpty { null })

/** A tree on a green badge with a white ring, so it stands apart from the station badges. */
internal fun parkSpotBitmap(tree: VectorPainter, fill: Color, edge: Color, density: Density): Bitmap = mapPicture(26f, density) {
    drawCircle(edge, 12.5f, Offset(13f, 13f)); drawCircle(Color.White, 11f, Offset(13f, 13f)); drawCircle(fill, 9.5f, Offset(13f, 13f))
    val s = size.width / 26; val g = s * 15f
    scale(1 / s, Offset.Zero) { translate(13 * s - g / 2, 13 * s - g / 2) { with(tree) { draw(Size(g, g), colorFilter = ColorFilter.tint(onBadge(fill))) } } }
}
