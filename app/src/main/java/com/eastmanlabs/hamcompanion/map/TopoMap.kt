package com.eastmanlabs.hamcompanion.map

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Terrain
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eastmanlabs.hamcompanion.station.USER_AGENT
import com.eastmanlabs.hamcompanion.ui.GroupLabel
import com.eastmanlabs.hamcompanion.ui.GroupRow
import com.eastmanlabs.hamcompanion.ui.InfoButton
import com.eastmanlabs.hamcompanion.ui.PrimaryButton
import com.eastmanlabs.hamcompanion.ui.TextButton
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.floor
import kotlin.math.tan

// USGS Topo: public domain, "no restrictions" (usgs.gov, The National Map terms), and its server allows exports of up to 100,000 tiles.
private const val TOPO = "https://basemap.nationalmap.gov/arcgis/rest/services/USGSTopo/MapServer/tile"
const val TOPO_TILES = "$TOPO/{z}/{y}/{x}"
const val TOPO_CREDIT = "U.S. Geological Survey, National Geospatial Program"
/** The closest zoom the server has. */
const val TOPO_MAX_ZOOM = 16
private const val TOPO_MIN_ZOOM = 8
/** The least detail worth walking with. */
private const val USEFUL_ZOOM = 14
/** Kept modest, out of respect for a free public server. */
internal const val MAX_TILES = 5_000
private const val TILE_BYTES = 22_000L
private const val AT_ONCE = 4

internal data class Tile(val z: Int, val x: Int, val y: Int)

private fun tileX(lon: Double, z: Int) = floor((lon + 180) / 360 * (1 shl z)).toInt().coerceIn(0, (1 shl z) - 1)
private fun tileY(lat: Double, z: Int) = floor((1 - asinh(tan(Math.toRadians(lat.coerceIn(-85.0, 85.0)))) / PI) / 2 * (1 shl z)).toInt().coerceIn(0, (1 shl z) - 1)

/** What saving [area] takes. [zoom] is the closest one saved, less than the best when the area is large. */
class TopoPlan internal constructor(val area: MapArea, val zoom: Int) {
    private fun xs(z: Int) = tileX(area.west, z)..tileX(area.east, z)
    private fun ys(z: Int) = tileY(area.north, z)..tileY(area.south, z)
    val count: Long = (TOPO_MIN_ZOOM..zoom).sumOf { z -> xs(z).count().toLong() * ys(z).count() }
    val megabytes: Int get() = (count * TILE_BYTES / 1_000_000).toInt().coerceAtLeast(1)
    internal fun tiles(): Sequence<Tile> = (TOPO_MIN_ZOOM..zoom).asSequence().flatMap { z -> xs(z).asSequence().flatMap { x -> ys(z).asSequence().map { Tile(z, x, it) } } }
}

/** The most detail that fits, or null when the area is too big to save. */
fun topoPlan(area: MapArea): TopoPlan? = (TOPO_MAX_ZOOM downTo USEFUL_ZOOM).asSequence().map { TopoPlan(area, it) }.firstOrNull { it.count <= MAX_TILES }

private fun fetchTile(t: Tile): ByteArray? {
    val c = URL("$TOPO/${t.z}/${t.y}/${t.x}").openConnection() as HttpURLConnection
    c.setRequestProperty("User-Agent", USER_AGENT); c.connectTimeout = 10_000; c.readTimeout = 20_000
    return when (c.responseCode) {
        200 -> c.inputStream.use { it.readBytes() }
        404 -> { c.errorStream?.close(); null } // no map there: at sea, or outside the US
        else -> { c.errorStream?.close(); throw IOException("The USGS server said ${c.responseCode}") }
    }
}

/** The USGS topo layer and the areas saved for use without a signal. Lives with the map's view model, so a download goes on when you change tabs. */
@Stable
class TopoState internal constructor(private val dir: File, private val scope: CoroutineScope, private val extra: (Outdoor, MapArea) -> String = { k, a -> loadOutdoor(k, a) }, private val fetch: (Tile) -> ByteArray? = ::fetchTile) {
    var saved by mutableStateOf<List<ImportedMap>>(emptyList()); private set
    /** 0 to 1 while an area is being saved. */
    var progress by mutableStateOf<Float?>(null); private set
    /** How the last download went: the text, and whether it failed. */
    var result by mutableStateOf<Pair<String, Boolean>?>(null)
    private var job: Job? = null

    init { scope.launch { reload() } }
    private suspend fun reload() { saved = withContext(Dispatchers.IO) { dir.listFiles { f -> f.name.endsWith(EXT) }.orEmpty().sortedBy { it.name.lowercase() }.map { ImportedMap(it.name.removeSuffix(EXT), it) } } }

    private fun side(m: File, k: Outdoor) = File(dir, "${m.name.removeSuffix(EXT)}.${k.file}.json")

    /** The saved areas that have [kind] with them. */
    suspend fun withKind(kind: Outdoor): List<Pair<MapArea, File>> = withContext(Dispatchers.IO) {
        saved.mapNotNull { m -> side(m.file, kind).takeIf { it.exists() }?.let { f -> boundsOf(m)?.to(f) } }
    }

    private fun boundsOf(m: ImportedMap): MapArea? = runCatching {
        SQLiteDatabase.openDatabase(m.file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("SELECT value FROM metadata WHERE name='bounds'", null).use { c -> c.moveToFirst(); c.getString(0) }
        }.split(",").map { it.toDouble() }.let { (w, s, e, n) -> MapArea(m.name, s, w, n, e) }
    }.getOrNull()

    fun freeName(): String = generateSequence(1) { it + 1 }.map { "Area $it" }.first { n -> saved.none { it.name.equals(n, ignoreCase = true) } }

    fun save(name: String, plan: TopoPlan) {
        if (progress != null) return
        progress = 0f; result = null
        job = scope.launch {
            result = try {
                val n = write(cleanName(name), plan)
                // The map is worth keeping without these, but it has to be said.
                val missing = Outdoor.entries.filterNot { k -> keep(k, plan.area, side(File(dir, "$n$EXT"), k)) }
                if (missing.isEmpty()) "Saved $n, with trails and public land" to false else "Saved $n, but without its ${missing.joinToString(" and ") { it.label }}" to true
            } catch (e: CancellationException) { throw e } catch (e: Exception) { "Not saved. ${e.message ?: "The download stopped."}" to true } finally { progress = null }
            reload()
        }
    }

    fun cancel() { job?.cancel(); progress = null }

    fun delete(m: ImportedMap) { scope.launch { withContext(Dispatchers.IO) { m.file.delete(); Outdoor.entries.forEach { side(m.file, it).delete() } }; reload() } }

    private suspend fun keep(k: Outdoor, a: MapArea, to: File): Boolean = withContext(Dispatchers.IO) {
        to.delete()
        val part = File(dir, ".extra")
        try { part.writeText(extra(k, a)); part.renameTo(to) } catch (e: CancellationException) { throw e } catch (e: Exception) { false } finally { part.delete() }
    }

    /** Into a file of its own first, so a download that stops halfway leaves nothing behind. */
    private suspend fun write(name: String, plan: TopoPlan): String = withContext(Dispatchers.IO) {
        dir.mkdirs()
        if (dir.usableSpace in 1 until plan.count * TILE_BYTES * 3 / 2) throw IOException("The phone is almost full.")
        val part = File(dir, ".saving"); SQLiteDatabase.deleteDatabase(part)
        try {
            SQLiteDatabase.openOrCreateDatabase(part, null).use { db ->
                db.execSQL("CREATE TABLE metadata (name TEXT, value TEXT)")
                db.execSQL("CREATE TABLE tiles (zoom_level INTEGER, tile_column INTEGER, tile_row INTEGER, tile_data BLOB)")
                val a = plan.area
                mapOf("name" to name, "format" to "jpg", "type" to "baselayer", "minzoom" to "$TOPO_MIN_ZOOM", "maxzoom" to "${plan.zoom}", "attribution" to TOPO_CREDIT,
                    "bounds" to String.format(Locale.US, "%.5f,%.5f,%.5f,%.5f", a.west, a.south, a.east, a.north)).forEach { (k, v) -> db.insertOrThrow("metadata", null, ContentValues().apply { put("name", k); put("value", v) }) }
                var done = 0; var kept = 0
                for (some in plan.tiles().chunked(AT_ONCE * 8)) {
                    val got = coroutineScope {
                        some.chunked((some.size + AT_ONCE - 1) / AT_ONCE).map { l -> async { l.map { t -> ensureActive(); t to get(t) } } }.awaitAll().flatten()
                    }
                    db.beginTransaction()
                    try {
                        got.forEach { (t, b) ->
                            // MBTiles count rows from the south.
                            if (b != null) { db.insertOrThrow("tiles", null, ContentValues().apply { put("zoom_level", t.z); put("tile_column", t.x); put("tile_row", (1 shl t.z) - 1 - t.y); put("tile_data", b) }); kept++ }
                        }
                        db.setTransactionSuccessful()
                    } finally { db.endTransaction() }
                    done += some.size; progress = done.toFloat() / plan.count
                }
                if (kept == 0) throw IOException("USGS has no map here. It covers the US only.")
                db.execSQL("CREATE UNIQUE INDEX tile_index ON tiles (zoom_level, tile_column, tile_row)")
            }
            val to = File(dir, "$name$EXT"); to.delete()
            if (!part.renameTo(to)) throw IOException("Couldn't write the file.")
            name
        } finally { SQLiteDatabase.deleteDatabase(part) }
    }

    /** One bad moment on a trailhead signal shouldn't end the download. */
    private suspend fun get(t: Tile): ByteArray? {
        var last: IOException? = null
        repeat(3) { n ->
            if (n > 0) kotlinx.coroutines.delay(1_000L * n)
            try { return fetch(t)?.takeIf(::isPicture) } catch (e: IOException) { last = e }
        }
        throw IOException("No answer from the USGS server. Check your internet.", last)
    }

    private companion object { const val EXT = ".mbtiles" }
}

internal fun cleanName(s: String) = s.replace(Regex("[^\\p{L}\\p{N} _-]"), " ").replace(Regex(" +"), " ").trim().take(40).ifEmpty { "Area" }

/** What the bar says. */
internal fun topoStatus(progress: Float?, result: Pair<String, Boolean>?, saved: Int): Pair<String, Boolean> = when {
    progress != null -> "Saving topo map… ${(progress * 100).toInt()}%" to false
    result?.second == true -> result
    else -> (if (saved == 0) "USGS topo" else "USGS topo · $saved saved") to false
}

@Composable
fun TopoBar(state: TopoState, area: () -> MapArea?, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf<MapArea?>(null) }
    var asked by remember { mutableStateOf(false) }
    val (text, warn) = topoStatus(state.progress, state.result, state.saved.size)
    StatusCard("USGS topo", Icons.Filled.Terrain, "", null, text, warn, listOf("Tap to save this area" to HamColors.Blue), modifier, onTap = { open = area(); asked = true }, tapLabel = "Save this area") {
        InfoButton("USGS topo", "The US Geological Survey's topographic map, with contour lines, water, roads and many trails. It covers the US only.\n\n" +
            "It needs internet, except for the areas you save. Save an area before you leave, then switch to airplane mode to check that it shows.")
    }
    if (asked) TopoDialog(state, open) { asked = false }
}

@Composable
private fun TopoDialog(state: TopoState, area: MapArea?, onDismiss: () -> Unit) {
    val plan = remember(area) { area?.let(::topoPlan) }
    var name by remember { mutableStateOf(state.freeName()) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Topo maps for offline use") }, confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            val p = state.progress
            if (p != null) {
                Text("Saving… ${(p * 100).toInt()}%. You can use the rest of the app, but keep it open.", fontSize = 14.sp)
                LinearProgressIndicator({ p }, Modifier.padding(vertical = 10.dp), color = HamColors.Accent, trackColor = HamColors.Raised)
                TextButton(onClick = state::cancel) { Text("Stop") }
            } else {
                state.result?.let { (t, bad) -> Text(t, color = if (bad) HamColors.Amber else HamColors.Green, fontSize = 14.sp, modifier = Modifier.padding(bottom = 8.dp)) }
                if (plan == null) Text("The map shows too large an area to save. Close this and zoom in, to about 60 miles across.", color = HamColors.Secondary, fontSize = 14.sp)
                else {
                    OutlinedTextField(name, { name = it.take(40) }, singleLine = true, label = { Text("Name") })
                    Text("Saves what the map shows now, about ${plan.megabytes} MB, with its trails and public land." + if (plan.zoom < TOPO_MAX_ZOOM) " Zoom in for the most detail." else "", color = HamColors.Secondary, fontSize = 13.sp, modifier = Modifier.padding(vertical = 6.dp))
                    PrimaryButton(if (state.saved.any { it.name.equals(cleanName(name), ignoreCase = true) }) "Replace ${cleanName(name)}" else "Save this area", onClick = { state.save(name, plan) })
                }
            }
            if (state.saved.isNotEmpty()) {
                GroupLabel("Saved")
                state.saved.forEachIndexed { i, m -> GroupRow(m.name, sub = "%.0f MB".format(m.file.length() / 1e6), first = i == 0, trailing = { TextButton(onClick = { state.delete(m) }) { Text("Remove") } }) }
            }
        }
    })
}
