package com.eastmanlabs.hamcompanion.callsign

import com.eastmanlabs.hamcompanion.geo.gridCenter
import com.eastmanlabs.hamcompanion.geo.maidenhead
import com.eastmanlabs.hamcompanion.station.USER_AGENT
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** A Parks on the Air park or Summits on the Air summit. */
data class Park(val name: String, val grid: String)

private val POTA = Regex("[A-Z0-9]{1,4}-[0-9]{4,5}")
private val SOTA = Regex("[A-Z0-9]{1,4}/[A-Z]{2}-[0-9]{3}")

/** [raw] as a park ("US-0052") or summit ("W6/CT-001") number, or null when it's neither. US parks were "K-0052" until 2024. */
fun parkNumber(raw: String): String? = raw.trim().uppercase().let { if (it.matches(Regex("K-[0-9]{4,5}"))) "US" + it.drop(1) else it }
    .takeIf { POTA.matches(it) || SOTA.matches(it) }

internal fun isSummit(number: String) = SOTA.matches(number)

/** What pota.app or sota.org.uk answered: null when there is no such number. */
internal fun parsePark(json: String): Park? {
    if (json.trim() == "null") return null
    try {
        val o = JSONObject(json)
        val grid = o.optString("grid6").ifEmpty { o.optString("locator") }.takeIf { gridCenter(it) != null } ?: maidenhead(o.getDouble("latitude"), o.getDouble("longitude"))
        return Park(o.getString("name"), grid)
    } catch (e: JSONException) { throw IOException("The answer couldn't be read.", e) }
}

/** Looks [number] (from [parkNumber]) up online; null when there is no such park or summit. Only the number is sent. Call off the main thread. */
fun findPark(number: String): Park? {
    val url = if (isSummit(number)) "https://api2.sota.org.uk/api/summits/$number" else "https://api.pota.app/park/$number"
    val c = URL(url).openConnection() as HttpURLConnection
    c.setRequestProperty("User-Agent", USER_AGENT); c.connectTimeout = 10_000; c.readTimeout = 10_000
    return try {
        when (c.responseCode) {
            200 -> parsePark(c.inputStream.bufferedReader().readText())
            400, 404 -> null
            else -> throw IOException("HTTP ${c.responseCode}")
        }
    } finally { c.disconnect() }
}
