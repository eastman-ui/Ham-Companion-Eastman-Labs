package com.eastmanlabs.hamcompanion.geo

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.tan

/** Public "Terrain Tiles" (Mapzen, hosted by AWS): PNG tiles whose colors encode the height in metres. */
const val TERRAIN_TILES_URL = "https://s3.amazonaws.com/elevation-tiles-prod/terrarium/{z}/{x}/{y}.png"
private const val SIZE = 256
private const val MAX_MILES = 300.0

/** Ground heights along a path, from tiles kept in [dir] so a path looked at once also works offline. */
class Terrain(
    private val dir: File, private val maxBytes: Long = 200_000_000,
    private val fetch: (z: Int, x: Int, y: Int) -> ByteArray = ::downloadTile,
) {
    private data class Tile(val x: Int, val y: Int)

    suspend fun path(from: Pair<Double, Double>, to: Pair<Double, Double>): GroundPath = withContext(Dispatchers.IO) {
        val miles = distanceMiles(from.first, from.second, to.first, to.second)
        if (miles > MAX_MILES) throw IOException("Too far apart: line of sight works up to 300 miles.")
        if (miles < 0.03) throw IOException("You're right next to this station.")
        val meters = miles * METERS_PER_MILE
        val z = if (meters <= 40_000) 12 else if (meters <= 200_000) 11 else 10
        val world = (1 shl z) * SIZE
        // One sample per tile pixel, so no ridge the tiles know about is stepped over.
        val step = 2 * PI * 6_378_137 * cos(Math.toRadians(from.first)) / world
        val n = (meters / step).toInt().coerceIn(100, 6_000)
        val spots = (0..n).map { i -> along(from, to, i.toDouble() / n) }
        // Pixel centres sit at .5; each spot blends the four pixels around it.
        val px = spots.map { (lat, lon) ->
            val r = Math.toRadians(lat)
            (lon + 180) / 360 * world - 0.5 to (1 - asinh(tan(r)) / PI) / 2 * world - 0.5
        }
        val need = px.flatMapTo(mutableSetOf()) { (x, y) ->
            val x0 = floor(x).toInt(); val y0 = floor(y).toInt()
            listOf(Tile(x0.floorDiv(SIZE), y0.floorDiv(SIZE)), Tile((x0 + 1).floorDiv(SIZE), y0.floorDiv(SIZE)),
                Tile(x0.floorDiv(SIZE), (y0 + 1).floorDiv(SIZE)), Tile((x0 + 1).floorDiv(SIZE), (y0 + 1).floorDiv(SIZE)))
        }
        val tiles = coroutineScope {
            val gate = Semaphore(6)
            need.map { t -> async { gate.withPermit { t to heights(z, t) } } }.awaitAll().toMap()
        }
        fun at(x: Int, y: Int): Double {
            return tiles.getValue(Tile(x.floorDiv(SIZE), y.floorDiv(SIZE)))[y.mod(SIZE) * SIZE + x.mod(SIZE)]
        }
        val points = px.mapIndexed { i, (x, y) ->
            val x0 = floor(x).toInt(); val y0 = floor(y).toInt(); val fx = x - x0; val fy = y - y0
            val h = (at(x0, y0) * (1 - fx) + at(x0 + 1, y0) * fx) * (1 - fy) + (at(x0, y0 + 1) * (1 - fx) + at(x0 + 1, y0 + 1) * fx) * fy
            GroundPoint(meters * i / n, spots[i].first, spots[i].second, h)
        }
        GroundPath(withoutNeedles(points))
    }

    /** Heights all around a station, from coarser tiles than [path]: about 130 m apart, up to 60 tiles. */
    suspend fun around(lat: Double, lon: Double, radiusM: Double = COVERAGE_RADIUS_M): GroundArea = withContext(Dispatchers.IO) {
        fun pixel(z: Int) = 2 * PI * 6_378_137 * cos(Math.toRadians(lat)) / ((1 shl z) * SIZE)
        val z = (10 downTo 5).first { it == 5 || pixel(it) >= 90 }
        val world = (1 shl z) * SIZE
        val cx = (lon + 180) / 360 * world - 0.5; val r = Math.toRadians(lat)
        val cy = (1 - asinh(tan(r)) / PI) / 2 * world - 0.5
        // Pixels shrink toward the poles, so leave a little more room than the radius needs at the centre.
        val reach = radiusM / pixel(z) * 1.08 + 2
        val x0 = floor((cx - reach) / SIZE).toInt(); val x1 = floor((cx + reach) / SIZE).toInt()
        val y0 = floor((cy - reach) / SIZE).toInt().coerceAtLeast(0); val y1 = floor((cy + reach) / SIZE).toInt().coerceAtMost((1 shl z) - 1)
        val w = (x1 - x0 + 1) * SIZE; val h = (y1 - y0 + 1) * SIZE
        val all = FloatArray(w * h)
        coroutineScope {
            val gate = Semaphore(6)
            (y0..y1).flatMap { y -> (x0..x1).map { x -> async { gate.withPermit {
                val t = heights(z, Tile(x.mod(1 shl z), y)) // past the date line the tiles start over
                for (row in 0 until SIZE) for (col in 0 until SIZE) all[((y - y0) * SIZE + row) * w + (x - x0) * SIZE + col] = t[row * SIZE + col].toFloat()
            } } } }.awaitAll()
        }
        GroundArea(lat, lon, radiusM) { la, lo ->
            val away = (lo - lon + 540).mod(360.0) - 180
            val px = (cx + away / 360 * world - x0 * SIZE).coerceIn(0.0, w - 1.001)
            val py = ((1 - asinh(tan(Math.toRadians(la))) / PI) / 2 * world - 0.5 - y0 * SIZE).coerceIn(0.0, h - 1.001)
            val i = py.toInt() * w + px.toInt(); val fx = px - px.toInt(); val fy = py - py.toInt()
            (all[i] * (1 - fx) + all[i + 1] * fx) * (1 - fy) + (all[i + w] * (1 - fx) + all[i + w + 1] * fx) * fy
        }
    }

    private fun heights(z: Int, t: Tile): DoubleArray {
        val px = load(z, t)
        val lat = atan(sinh(PI * (1 - 2 * (t.y + 0.5) / (1 shl z))))
        return withoutSpikes(DoubleArray(px.size) { heightOf(px[it]) }, SIZE, 2 * PI * 6_378_137 * cos(lat) / ((1 shl z) * SIZE))
    }

    /** One height tile as a PNG for the 3D view, with the sea at sea level and false spikes removed. Blocks; call off the main thread. */
    fun tile(z: Int, x: Int, y: Int): ByteArray {
        val clean = heights(z, Tile(x, y))
        val out = IntArray(clean.size) { val v = ((clean[it] + 32768) * 256).toInt(); v or (255 shl 24) }
        val bmp = Bitmap.createBitmap(out, SIZE, SIZE, Bitmap.Config.ARGB_8888)
        return ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it); bmp.recycle() }.toByteArray()
    }

    /** Drops the tiles used longest ago once the folder is over the limit. */
    @Synchronized private fun prune() {
        val files = dir.listFiles().orEmpty().filter { it.extension == "png" }
        var total = files.sumOf { it.length() }
        if (total <= maxBytes) return
        // Read each time once: tiles loading meanwhile change them, which breaks a sort that looks again.
        for (f in files.map { it to it.lastModified() }.sortedBy { it.second }.map { it.first }) { if (total <= maxBytes) break; total -= f.length(); f.delete() }
    }

    private fun load(z: Int, t: Tile): IntArray {
        val f = File(dir, "$z-${t.x}-${t.y}.png")
        if (f.isFile) decode(f.readBytes())?.let { f.setLastModified(System.currentTimeMillis()); return it }
        val bytes = try { fetch(z, t.x, t.y) } catch (e: IOException) {
            throw IOException("Couldn't get ground heights. Check your internet connection and try again.", e)
        }
        val px = decode(bytes) ?: throw IOException("The ground height data came back damaged. Try again.")
        dir.mkdirs()
        val part = File.createTempFile("tile", ".part", dir) // never leave a half-written tile under its real name
        part.writeBytes(bytes)
        if (!part.renameTo(f)) part.delete()
        prune()
        return px
    }

    private fun decode(bytes: ByteArray): IntArray? {
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        if (bmp.width != SIZE || bmp.height != SIZE) return null
        return IntArray(SIZE * SIZE).also { bmp.getPixels(it, 0, SIZE, 0, 0, SIZE, SIZE); bmp.recycle() }
    }
}

/** Metres above sea level. The tiles include the sea floor; radio travels over the water, so that counts as 0. */
private fun heightOf(c: Int) = maxOf(0.0, (c shr 16 and 255) * 256.0 + (c shr 8 and 255) + (c and 255) / 256.0 - 32768)

/** How far out the ground has to be flat for a spike; the errors in the data are up to about 500 m wide. */
private val SPIKE_REACH_M = listOf(110.0, 250.0, 400.0)

/**
 * [withoutNeedles] for a square tile: drops spots standing above flat ground all around them with sides steeper than natural slopes.
 * The data has many such errors, for example 883 m in Long Beach harbor.
 */
internal fun withoutSpikes(h: DoubleArray, size: Int, metersPerPixel: Double): DoubleArray {
    val now = h.copyOf(); val before = h.copyOf()
    val ring = DoubleArray(16)
    for (r in SPIKE_REACH_M.map { (it / metersPerPixel).roundToInt() }.filter { it in 1..16 }.distinct()) {
        val dx = IntArray(16) { (r * cos(it * PI / 8)).roundToInt() }; val dy = IntArray(16) { (r * sin(it * PI / 8)).roundToInt() }
        for (pass in 1..4) { // the outside of a wide spike goes first
            now.copyInto(before)
            var changed = false
            for (y in 0 until size) for (x in 0 until size) {
                val v = before[y * size + x]
                if (v <= 15) continue
                // Quick way out for most natural ground: no side here is steep.
                var steep = false
                for (d in 1..r) {
                    val drop = v - 0.8 * d * metersPerPixel
                    if (x + d < size && before[y * size + x + d] < drop || x - d >= 0 && before[y * size + x - d] < drop ||
                        y + d < size && before[(y + d) * size + x] < drop || y - d >= 0 && before[(y - d) * size + x] < drop) { steep = true; break }
                }
                if (!steep) continue
                var n = 0
                for (k in 0 until 16) { val a = x + dx[k]; val b = y + dy[k]; if (a in 0 until size && b in 0 until size) ring[n++] = before[b * size + a] }
                java.util.Arrays.sort(ring, 0, n)
                val height = v - ring[n / 2]
                if (height > 15 && ring[n * 3 / 4] - ring[n / 4] < height / 8) { now[y * size + x] = ring[n / 2]; changed = true }
            }
            if (!changed) break
        }
    }
    return now
}

private fun downloadTile(z: Int, x: Int, y: Int): ByteArray {
    val url = TERRAIN_TILES_URL.replace("{z}", "$z").replace("{x}", "$x").replace("{y}", "$y")
    val c = URL(url).openConnection() as HttpURLConnection
    c.connectTimeout = 15_000; c.readTimeout = 20_000
    try {
        if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
        return c.inputStream.use { it.readBytes() }
    } finally { c.disconnect() }
}
