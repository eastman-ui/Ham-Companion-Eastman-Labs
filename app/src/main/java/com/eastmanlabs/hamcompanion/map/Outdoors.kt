package com.eastmanlabs.hamcompanion.map

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Hiking
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.eastmanlabs.hamcompanion.station.USER_AGENT
import com.eastmanlabs.hamcompanion.ui.InfoButton
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.cos

private const val PAGE = 2_000
/** Enough for a city's worth on screen, and for a saved area. */
private const val LIVE_PAGES = 10
private const val SAVED_PAGES = 20

/**
 * What can be drawn for the outdoors. Both come from the USGS and are public domain: its National Digital Trails, and the Protected Areas Database (PAD-US 4.1).
 * [widest] is how many miles from the middle of the map to its corner are still useful, and not too much to load.
 */
enum class Outdoor(val label: String, val file: String, internal val widest: Double, private val url: String, private val where: String, private val fields: String) {
    Trails("trails", "trails", 25.0, "https://partnerships.nationalmap.gov/arcgis/rest/services/USGSTrails/MapServer/0/query",
        "trailtype IS NULL OR trailtype<>'Water Trail'", "name,trailnumber,hikerpedestrian,bicycle,packsaddle,motorcycle,ohvover50inches,primarytrailmaintainer"),
    // Land someone owns outright. Easements are left out: most are on private land. So are private and tribal places, unless they're open to everyone.
    Land("public land", "land", 50.0, "https://services.arcgis.com/v01gqwM5QqNysAAi/arcgis/rest/services/Fee_Managers_PADUS/FeatureServer/0/query",
        "Category='Fee' AND (Own_Type NOT IN ('PVT','NGO','TRIB') OR Pub_Access='OA')", "Unit_Nm,Mang_Name,Loc_Mang,Pub_Access");

    internal fun ask(b: MapArea, page: Int): String {
        // Finer than a pixel on a phone that shows a tenth of the area.
        val blur = ((b.east - b.west) / 8_000).coerceIn(0.00002, 0.0005)
        return "$url?where=${URLEncoder.encode(where, "UTF-8")}&geometryType=esriGeometryEnvelope&inSR=4326&outSR=4326&outFields=$fields&geometryPrecision=5&f=geojson&resultRecordCount=$PAGE&resultOffset=${page * PAGE}" +
            String.format(Locale.US, "&geometry=%.4f,%.4f,%.4f,%.4f&maxAllowableOffset=%.5f", b.west, b.south, b.east, b.north, blur)
    }
}

private fun getText(url: String): String {
    val c = URL(url).openConnection() as HttpURLConnection
    c.setRequestProperty("User-Agent", USER_AGENT); c.connectTimeout = 15_000; c.readTimeout = 40_000
    try {
        if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
        return c.inputStream.bufferedReader().use { it.readText() }
    } finally { c.disconnect() }
}

/** Everything of one kind in [area], as GeoJSON. Throws when there's an error or too much, so a map with gaps never looks complete. */
internal fun loadOutdoor(kind: Outdoor, area: MapArea, pages: Int = SAVED_PAGES, fetch: (String) -> String = ::getText): String {
    val all = StringBuilder("{\"type\":\"FeatureCollection\",\"features\":[")
    var page = 0
    while (true) {
        if (page == pages) throw TooMany()
        val (text, count) = features(fetch(kind.ask(area, page)))
        if (count > 0) { if (page > 0) all.append(','); all.append(text) }
        if (count < PAGE) return all.append("]}").toString()
        page++
    }
}

private class TooMany : IOException("Too much for one area")

/** The inside of the list of features in [json], and how many there are. The text is kept as it is: reading a city's trails into objects takes too much memory. */
internal fun features(json: String): Pair<String, Int> {
    // The service reports its own errors with "200 OK".
    val from = json.indexOf("\"features\"").let { if (it < 0) -1 else json.indexOf('[', it) }
    if (from < 0) throw IOException("No answer")
    var depth = 0; var count = 0; var quoted = false; var i = from
    while (i < json.length) {
        val c = json[i]
        if (quoted) { if (c == '\\') i++ else if (c == '"') quoted = false }
        else when (c) {
            '"' -> quoted = true
            '[', '{' -> { if (depth == 1) count++; depth++ }
            ']', '}' -> if (--depth == 0) return json.substring(from + 1, i) to count
        }
        i++
    }
    throw IOException("The answer was cut off")
}

internal fun MapArea.holds(b: MapArea) = b.south >= south && b.north <= north && b.west >= west && b.east <= east
internal fun MapArea.grown(by: Double) = MapArea(name, south - (north - south) * by, west - (east - west) * by, north + (north - south) * by, east + (east - west) * by)
private val MapArea.size get() = east - west

/** What the map shows of one [kind], from the internet or from a saved area. */
@Stable
class OutdoorLayer(val kind: Outdoor, private val clock: () -> Long = System::currentTimeMillis, private val fetch: (String) -> String = ::getText) {
    /** What the map shows now. */
    var view by mutableStateOf<MapArea?>(null)
    /** Areas saved with a topo map: where, and the file. */
    var saved by mutableStateOf<List<Pair<MapArea, File>>>(emptyList())
    var json by mutableStateOf<String?>(null); private set
    private var area by mutableStateOf<MapArea?>(null)
    var failed by mutableStateOf(false); private set
    /** A view with more in it than can be drawn. */
    private var crowded by mutableStateOf<MapArea?>(null)
    private var askedAt = 0L

    val tooWide: Boolean get() = view?.let { v -> crowded?.let { v.size > it.size * 0.8 } == true && !ready } == true || view?.let { (it.north - it.south) * 69 / 2 > kind.widest || (it.east - it.west) * 69 * cos(Math.toRadians((it.north + it.south) / 2)) / 2 > kind.widest } ?: false
    /** False while the map shows a place that hasn't been loaded. */
    val ready: Boolean get() = view.let { v -> v != null && area?.holds(v) == true }

    /** Called every second or so while the map is open. */
    suspend fun tick() {
        val v = view ?: return
        if (tooWide || ready && area!!.size < v.size * 6) return
        if (clock() - askedAt < if (failed) 15_000 else 1_500) return
        askedAt = clock()
        try {
            val want = v.grown(0.4)
            // A saved area is as good, and there when the internet isn't. When it only reaches part of the map, it's what is left if the internet fails.
            val whole = saved.firstOrNull { it.first.holds(v) }
            val (text, of) = withContext(Dispatchers.IO) {
                if (whole != null) whole.second.readText() to whole.first
                else runCatching { try { loadOutdoor(kind, want, LIVE_PAGES, fetch) to want } catch (e: TooMany) { loadOutdoor(kind, v, LIVE_PAGES, fetch) to v } }.getOrElse { e ->
                    if (e is CancellationException) throw e
                    val part = saved.firstOrNull { it.first.north > v.south && it.first.south < v.north && it.first.east > v.west && it.first.west < v.east } ?: throw e
                    part.second.readText() to part.first
                }
            }
            json = text; area = of; failed = !of.holds(v); crowded = null
        } catch (e: CancellationException) { askedAt = 0; throw e } catch (e: TooMany) { crowded = v; failed = false } catch (e: Exception) { failed = true }
    }
}

@Composable
fun OutdoorUpdates(layer: OutdoorLayer) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(layer, lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { while (true) { layer.tick(); delay(700) } } }
}

/** What the bar says about the layers that are on, and whether something's wrong. It never says a place has none when it wasn't checked. */
internal fun outdoorStatus(on: List<OutdoorLayer>): Pair<String, Boolean> {
    val names = on.joinToString(" and ") { it.kind.label }.replaceFirstChar { it.uppercase() }
    val wide = on.filter { it.tooWide }; val bad = on.filter { !it.tooWide && it.failed && !it.ready }; val waiting = on.filter { !it.tooWide && !it.failed && !it.ready }
    return when {
        bad.isNotEmpty() -> "Couldn't load all ${bad.joinToString(" and ") { it.kind.label }} here" to true
        waiting.isNotEmpty() -> "Loading ${waiting.joinToString(" and ") { it.kind.label }}…" to false
        wide.isNotEmpty() -> "Zoom in to see ${wide.joinToString(" and ") { it.kind.label }}" to false
        else -> names to false
    }
}

@Composable
fun OutdoorBar(on: List<OutdoorLayer>, modifier: Modifier = Modifier) {
    val (text, warn) = outdoorStatus(on)
    val land = on.any { it.kind == Outdoor.Land }
    StatusCard("Trails and public land", Icons.Filled.Hiking, "", null, text, warn, listOf((if (land) "Tap a color to see if it's open" else "Tap a trail for its name") to HamColors.Secondary), modifier) {
        InfoButton("Trails and public land", "Trails are from the US Geological Survey, which gathers them from parks, forests and states. Many are missing, above all in cities and on private land.\n\n" +
            "Public land is from the Protected Areas Database (PAD-US 4.1). Green is open to the public, amber is limited, such as by permit or season, red is closed, and gray isn't known. Tap either for more.\n\n" +
            "Don't use this to decide where you may go. Lines can be off, and closures change. Follow signs, and ask the land's manager. No color doesn't always mean private.\n\n" +
            "Both need internet, except in areas saved with USGS topo.")
    }
}

/** What was tapped: a trail or a piece of land. */
data class OutdoorPick(val title: String, val lines: List<String>, val access: String? = null)

private val MANAGERS = mapOf("USFS" to "US Forest Service", "BLM" to "Bureau of Land Management", "NPS" to "National Park Service", "FWS" to "US Fish and Wildlife Service", "USBR" to "Bureau of Reclamation",
    "USACE" to "US Army Corps of Engineers", "DOD" to "Department of Defense", "DOE" to "Department of Energy", "TVA" to "Tennessee Valley Authority")

internal fun trailPick(p: (String) -> String?): OutdoorPick {
    fun yes(k: String) = p(k).equals("Yes", true)
    val uses = listOfNotNull("hiking".takeIf { yes("hikerpedestrian") }, "bikes".takeIf { yes("bicycle") }, "horses".takeIf { yes("packsaddle") }, "motorcycles".takeIf { yes("motorcycle") }, "4x4s".takeIf { yes("ohvover50inches") })
    return OutdoorPick(p("name") ?: "Trail without a name", listOfNotNull(p("trailnumber")?.let { "Trail $it" }, uses.takeIf { it.isNotEmpty() }?.let { "Listed for ${it.joinToString(", ")}" }, p("primarytrailmaintainer")?.let { "Kept by: ${MANAGERS[it] ?: it}" }))
}

internal fun accessText(code: String?) = when (code) { "OA" -> "Open to the public"; "RA" -> "Limited access, such as by permit or season"; "XA" -> "Closed to the public"; else -> "Access isn't known" }

internal fun landPick(p: (String) -> String?): OutdoorPick {
    val by = MANAGERS[p("Mang_Name")] ?: p("Loc_Mang")
    return OutdoorPick(p("Unit_Nm")?.trim() ?: by ?: "Public land", listOfNotNull(by?.let { "Managed by: $it" }), p("Pub_Access") ?: "UK")
}

internal fun accessColor(code: String?): Color = when (code) { "OA" -> HamColors.Green; "RA" -> HamColors.Amber; "XA" -> HamColors.Red; else -> HamColors.Secondary }

@Composable
internal fun OutdoorCard(p: OutdoorPick) = Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp)) {
    Text(p.title, Modifier.padding(end = 40.dp), color = HamColors.Text, fontWeight = FontWeight.Bold, fontSize = 18.sp)
    p.access?.let { Text(accessText(it), color = accessColor(it), fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.padding(top = 2.dp)) }
    p.lines.forEach { Text(it, color = HamColors.Secondary, fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp)) }
}
