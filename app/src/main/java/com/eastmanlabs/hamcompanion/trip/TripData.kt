package com.eastmanlabs.hamcompanion.trip

import com.eastmanlabs.hamcompanion.geo.distanceMiles
import com.eastmanlabs.hamcompanion.station.USER_AGENT
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class Place(val name: String, val lat: Double, val lon: Double)
data class Route(val points: List<LatLon>, val miles: Double, val routed: Boolean)
data class Trip(val name: String, val from: LatLon, val toName: String, val to: LatLon, val route: Route)

private const val METERS_PER_MILE = 1609.344

fun parsePlaces(json: String): List<Place> {
    val a = JSONArray(json)
    return (0 until a.length()).map { a.getJSONObject(it) }
        .map { Place(it.getString("display_name"), it.getString("lat").toDouble(), it.getString("lon").toDouble()) }
}

fun parseOsrm(json: String): Route {
    val o = JSONObject(json)
    val r = o.optJSONArray("routes")?.optJSONObject(0)
    if (o.optString("code") != "Ok" || r == null) throw IOException("No driving route found (${o.optString("code")})")
    val c = r.getJSONObject("geometry").getJSONArray("coordinates")
    val pts = (0 until c.length()).map { c.getJSONArray(it).let { p -> LatLon(p.getDouble(1), p.getDouble(0)) } }
    return Route(pts, r.getDouble("distance") / METERS_PER_MILE, routed = true)
}

fun straightRoute(a: LatLon, b: LatLon) = Route(listOf(a, b), distanceMiles(a.lat, a.lon, b.lat, b.lon), routed = false)

/** Drops points closer than [minMiles] to the last kept one; always keeps both ends. */
fun simplify(pts: List<LatLon>, minMiles: Double = 0.5): List<LatLon> {
    if (pts.size < 3) return pts
    val out = mutableListOf(pts.first())
    for (p in pts.subList(1, pts.lastIndex)) if (distanceMiles(out.last().lat, out.last().lon, p.lat, p.lon) >= minMiles) out += p
    return out + pts.last()
}

/**
 * Online lookups: OpenStreetMap Nominatim (at most one search a second, per its usage policy) and the public OSRM router.
 * Both see the places searched; nothing else about the user is sent.
 */
object TripNet {
    private val gate = Mutex()
    private var lastSearch = 0L

    private fun get(url: String): String = (URL(url).openConnection() as HttpURLConnection).run {
        setRequestProperty("User-Agent", USER_AGENT); connectTimeout = 15_000; readTimeout = 20_000
        try {
            if (responseCode != 200) throw IOException("Server said $responseCode")
            inputStream.bufferedReader().readText()
        } finally { disconnect() }
    }

    suspend fun search(q: String): List<Place> = gate.withLock {
        val wait = 1_100 - (System.currentTimeMillis() - lastSearch)
        if (wait > 0) delay(wait)
        lastSearch = System.currentTimeMillis()
        withContext(Dispatchers.IO) {
            parsePlaces(get("https://nominatim.openstreetmap.org/search?format=jsonv2&limit=5&countrycodes=us&q=" + URLEncoder.encode(q, "UTF-8")))
        }
    }

    suspend fun route(a: LatLon, b: LatLon): Route = withContext(Dispatchers.IO) {
        val r = parseOsrm(get("https://router.project-osrm.org/route/v1/driving/${a.lon},${a.lat};${b.lon},${b.lat}?overview=full&geometries=geojson"))
        r.copy(points = simplify(r.points))
    }
}

/** Saved trips as small JSON files, so a planned route works offline later. */
class TripStore(private val dir: File) {
    private fun file(name: String) = File(dir, name.replace(Regex("[^A-Za-z0-9 _-]"), "_") + ".json")

    fun save(t: Trip) {
        dir.mkdirs()
        file(t.name).writeText(tripJson(t).toString())
    }

    fun list(): List<Trip> = dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty().sortedByDescending { it.lastModified() }.mapNotNull { f ->
        runCatching { tripFromJson(JSONObject(f.readText())) }.getOrNull()
    }

    fun delete(name: String) { file(name).delete() }
}

private fun LatLon.json() = JSONArray().put(lat).put(lon)
private fun JSONArray.latLon() = LatLon(getDouble(0), getDouble(1))

internal fun tripJson(t: Trip): JSONObject = JSONObject().put("name", t.name).put("from", t.from.json()).put("toName", t.toName).put("to", t.to.json())
    .put("miles", t.route.miles).put("routed", t.route.routed)
    .put("points", JSONArray().also { a -> t.route.points.forEach { a.put(it.json()) } })

/** Throws JSONException when the trip can't be read. */
internal fun tripFromJson(o: JSONObject): Trip {
    val p = o.getJSONArray("points")
    return Trip(o.getString("name"), o.getJSONArray("from").latLon(), o.getString("toName"), o.getJSONArray("to").latLon(),
        Route((0 until p.length()).map { p.getJSONArray(it).latLon() }, o.getDouble("miles"), o.getBoolean("routed")))
}
