package com.eastmanlabs.hamcompanion.trip

import btools.router.OsmTrack
import btools.router.RoutingContext
import btools.router.RoutingEngine
import btools.router.RoutingParamCollector
import com.eastmanlabs.hamcompanion.geo.distanceMiles
import com.eastmanlabs.hamcompanion.station.USER_AGENT
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt

private const val MILES_PER_METER = 1 / 1609.344
private const val FEET_PER_METER = 3.28084
private const val TILE_URL = "https://brouter.de/brouter/segments4/"

/** Farther than a long backpacking trip, and as much as a phone can work out in reasonable time. */
internal const val MAX_HIKE_MILES = 60.0
private const val MAX_MS = 60_000L

/** A square of trails, 5 degrees on a side, as brouter.de cuts them. [lat] and [lon] are its southwest corner. */
data class TrailTile(val lat: Int, val lon: Int) {
    val file: String get() = (if (lon < 0) "W${-lon}" else "E$lon") + "_" + (if (lat < 0) "S${-lat}" else "N$lat") + ".rd5"
    /** Such as "35–40° N, 105–110° W". */
    val label: String get() = "${span(lat, 'N', 'S')}, ${span(lon, 'E', 'W')}"
    private fun span(from: Int, plus: Char, minus: Char) = if (from < 0) "${-from - 5}–${-from}° $minus" else "$from–${from + 5}° $plus"
    companion object {
        fun of(file: String): TrailTile? = Regex("([WE])(\\d+)_([NS])(\\d+)\\.rd5").matchEntire(file)?.destructured?.let { (ew, x, ns, y) -> TrailTile(y.toInt() * if (ns == "S") -1 else 1, x.toInt() * if (ew == "W") -1 else 1) }
    }
}

/** The squares a hike through [points] can need: a trail may leave the box around them by a couple of miles. */
internal fun tilesFor(points: List<LatLon>): List<TrailTile> {
    if (points.isEmpty()) return emptyList()
    val dLat = 0.03; val dLon = dLat / cos(Math.toRadians(points.maxOf { abs(it.lat) }.coerceAtMost(80.0)))
    fun corner(x: Double) = floor(x / 5).toInt()
    return (corner(points.minOf { it.lat } - dLat)..corner(points.maxOf { it.lat } + dLat)).flatMap { la ->
        (corner(points.minOf { it.lon } - dLon)..corner(points.maxOf { it.lon } + dLon)).map { lo -> TrailTile(la * 5, lo * 5) }
    }
}

/** A way along trails and paths. [offMiles] is how far each point is from it. */
data class TrailWay(val points: List<LatLon>, val miles: Double, val hike: Hike, val offMiles: List<Double>)

/** Finds the way on foot between points with BRouter, on the phone. */
class TrailRouter(private val dir: File, private val asset: (String) -> InputStream) {
    private val tiles = File(dir, "tiles")
    @Volatile private var running: RoutingEngine? = null

    fun has(t: TrailTile) = File(tiles, t.file).exists()
    fun saved(): List<Pair<TrailTile, Long>> = tiles.listFiles().orEmpty().mapNotNull { f -> TrailTile.of(f.name)?.to(f.length()) }.sortedBy { it.first.label }
    fun delete(t: TrailTile) { File(tiles, t.file).delete() }

    private fun open(t: TrailTile, method: String) = (URL(TILE_URL + t.file).openConnection() as HttpURLConnection).apply {
        requestMethod = method; setRequestProperty("User-Agent", USER_AGENT); setRequestProperty("Accept-Encoding", "identity"); connectTimeout = 15_000; readTimeout = 30_000
    }

    /** How many bytes the download is. Throws without internet, or where there are no trails, such as at sea. */
    fun size(t: TrailTile): Long = open(t, "HEAD").run {
        try { if (responseCode != 200) throw IOException("HTTP $responseCode"); contentLengthLong } finally { disconnect() }
    }

    /** Into a file of its own first, so a download that stops halfway is never used. [onBytes] may throw to stop it. */
    fun download(t: TrailTile, onBytes: (Long) -> Unit) {
        tiles.mkdirs(); val part = File(tiles, t.file + ".part")
        val c = open(t, "GET")
        try {
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            val want = c.contentLengthLong; var got = 0L
            c.inputStream.use { from -> part.outputStream().use { to ->
                val buf = ByteArray(1 shl 16)
                while (true) { val n = from.read(buf); if (n < 0) break; to.write(buf, 0, n); got += n; onBytes(got) }
            } }
            if (got == 0L || want >= 0 && got != want) throw IOException("The download was cut off")
            if (!part.renameTo(File(tiles, t.file))) throw IOException("Couldn't save it")
        } finally { c.disconnect(); part.delete() }
    }

    /** Copies BRouter's profile out of the app: it reads files. Only when it changed, because BRouter goes by their dates. */
    private fun profile(): File {
        val to = File(dir, "profile").apply { mkdirs() }
        for (n in listOf("lookups.dat", "hiking-mountain.brf")) {
            val b = asset(n).use { it.readBytes() }; val f = File(to, n)
            if (!f.exists() || !f.readBytes().contentEquals(b)) f.writeBytes(b)
        }
        return File(to, "hiking-mountain.brf")
    }

    /** Stops the one being worked out. */
    fun stop() { running?.terminate() }

    /** Takes seconds. Throws [IOException] with a reason to show. */
    fun route(points: List<LatLon>): TrailWay = try { find(points) } catch (e: RuntimeException) { throw IOException(trailError(e.message.orEmpty(), points.size), e) }
        catch (e: OutOfMemoryError) { throw IOException("This phone ran out of memory. Put points closer together.", e) }

    private fun find(points: List<LatLon>): TrailWay {
        val rc = RoutingContext().apply { localFunction = profile().path }
        val at = RoutingParamCollector().readPositions(points.map { it.lon }.toDoubleArray(), points.map { it.lat }.toDoubleArray())
        val e = RoutingEngine(null, null, tiles, at, rc).apply { quite = true }
        running = e
        try { e.doRun(MAX_MS) } finally { running = null }
        val track = e.foundTrack
        if (e.errorMessage != null || track == null) throw IOException(trailError(e.errorMessage.orEmpty(), points.size))
        return way(track, points)
    }
}

private fun way(t: OsmTrack, points: List<LatLon>): TrailWay {
    // BRouter counts in millionths of a degree from the south pole and the date line.
    val line = t.nodes.map { LatLon(it.iLat / 1e6 - 90, it.iLon / 1e6 - 180) }
    val up = t.ascend * FEET_PER_METER
    return TrailWay(line, t.distance * MILES_PER_METER, Hike(up.roundToInt(), (up - t.plainAscend * FEET_PER_METER).roundToInt().coerceAtLeast(0)),
        points.map { p -> line.minOf { distanceMiles(p.lat, p.lon, it.lat, it.lon) } })
}

/** BRouter's own words are for programmers. It calls the points "from", "via1" and "to". */
internal fun trailError(said: String, points: Int): String {
    val at = Regex("(from|to|via(\\d+))-position not mapped").find(said)
    return when {
        at != null -> "No trail or road near point ${when (at.groupValues[1]) { "from" -> 1; "to" -> points; else -> at.groupValues[2].toInt() + 1 }}. Undo and tap closer to one."
        "island" in said || "no track found" in said -> "Those points aren't joined by trails. Undo and try another spot."
        "timeout" in said || "killed" in said || "terminated" in said -> "That took too long. Put points closer together."
        "lookup" in said || "version" in said -> "These trails are newer than this app can read. Update the app."
        "not found" in said -> "The trails for this area aren't on the phone."
        else -> "Couldn't find a way" + (if (said.isEmpty()) "." else " ($said).")
    }
}
