package com.eastmanlabs.hamcompanion.map

import android.content.Context
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import com.eastmanlabs.hamcompanion.station.splitCsv
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Locale

/** What kind of place an ARES station is at. */
val ARES_PLACES = listOf("Emergency operations center", "Hospital", "Shelter", "Fire or police", "Red Cross", "Other")

/**
 * A place where an ARES (Amateur Radio Emergency Service) group has or sets up a station. No public list of them exists,
 * so users add their own group's and share them as a file.
 */
data class AresStation(val name: String, val place: String, val lat: Double, val lon: Double, val group: String = "", val call: String = "", val mhz: Double? = null, val tone: String = "", val note: String = "") {
    /** The same place in two people's files is one station. */
    val key: String get() = String.format(Locale.US, "%s|%.3f|%.3f", name.lowercase(), lat, lon)
}

/** The user's list, kept on the phone. */
@Stable
class AresStations(ctx: Context) {
    private val p = ctx.applicationContext.getSharedPreferences("ares", Context.MODE_PRIVATE)
    var list by mutableStateOf(aresFrom(p.getString("list", null))); private set
    var selected by mutableStateOf<String?>(null)
    val shown: AresStation? get() = list.firstOrNull { it.key == selected }

    private fun keep(l: List<AresStation>) { list = l.sortedBy { it.name.lowercase() }; p.edit { putString("list", aresJson(list)) } }
    /** Adds [s], in place of [old] when it is a change to one. */
    fun save(s: AresStation, old: String? = null) = keep(list.filter { it.key != s.key && it.key != old } + s)
    fun remove(key: String) = keep(list.filter { it.key != key })
    /** Adds stations from a file; ones already here are replaced by the file's. */
    fun add(l: List<AresStation>) = keep((list + l).associateBy { it.key }.values.toList())
}

internal fun aresJson(l: List<AresStation>): String = JSONArray(l.map {
    JSONObject().put("name", it.name).put("place", it.place).put("lat", it.lat).put("lon", it.lon).put("group", it.group).put("call", it.call).put("mhz", it.mhz).put("tone", it.tone).put("note", it.note)
}).toString()

internal fun aresFrom(json: String?): List<AresStation> = runCatching {
    val a = JSONArray(json ?: return emptyList())
    (0 until a.length()).mapNotNull { i ->
        val o = a.optJSONObject(i) ?: return@mapNotNull null
        checked(o.optString("name"), o.optString("place"), o.optDouble("lat"), o.optDouble("lon"), o.optString("group"), o.optString("call"), if (o.isNull("mhz")) null else o.optDouble("mhz"), o.optString("tone"), o.optString("note"))
    }.distinctBy { it.key }
}.getOrDefault(emptyList())

/** Null when it can't be put on the map. Files come from other people, so everything is cut to a sensible size. */
private fun checked(name: String, place: String, lat: Double, lon: Double, group: String, call: String, mhz: Double?, tone: String, note: String): AresStation? {
    fun clean(s: String, max: Int) = s.map { if (it.isISOControl()) ' ' else it }.joinToString("").trim().take(max)
    if (lat !in -90.0..90.0 || lon !in -180.0..180.0 || lat == 0.0 && lon == 0.0) return null
    return AresStation(clean(name, 60).ifEmpty { return null }, ARES_PLACES.firstOrNull { it.equals(place.trim(), true) } ?: placeOf(place), lat, lon, clean(group, 60), clean(call, 14).uppercase(),
        mhz?.takeIf { it in 0.1..3000.0 }, clean(tone, 20), clean(note, 300))
}

/** Other people's words for the same places: "EOC", "Police Dept". */
private fun placeOf(s: String): String = s.lowercase().let { t ->
    when {
        Regex("\\beoc\\b|operations").containsMatchIn(t) -> ARES_PLACES[0]
        "hospital" in t || "medical" in t -> ARES_PLACES[1]
        "shelter" in t -> ARES_PLACES[2]
        "fire" in t || "police" in t || "sheriff" in t -> ARES_PLACES[3]
        "red cross" in t -> ARES_PLACES[4]
        else -> ARES_PLACES[5]
    }
}

private const val HEADER = "name,place,group,callsign,mhz,tone,lat,lon,note"

/** The list as a file others can open here or in a spreadsheet. */
internal fun aresCsv(l: List<AresStation>): String {
    fun q(v: String) = if (v.any { it == ',' || it == '"' || it == '\n' }) "\"" + v.replace("\"", "\"\"") + "\"" else v
    return (listOf(HEADER) + l.map { s ->
        listOf(s.name, s.place, s.group, s.call, s.mhz?.let { String.format(Locale.US, "%.4f", it) }.orEmpty(), s.tone, String.format(Locale.US, "%.5f", s.lat), String.format(Locale.US, "%.5f", s.lon), s.note).joinToString(",", transform = ::q)
    }).joinToString("\r\n", postfix = "\r\n")
}

/** The stations in a file and how many rows had none. Throws with a message for the user when it isn't such a list. */
internal fun readAresCsv(text: String): Pair<List<AresStation>, Int> {
    val lines = text.removePrefix("\uFEFF").lines().filter { it.isNotBlank() }
    val by = splitCsv(lines.firstOrNull() ?: throw IOException("That file is empty.")).map { h -> h.lowercase().filter { it.isLetter() } }
    fun col(vararg names: String) = names.firstNotNullOfOrNull { n -> by.indexOf(n).takeIf { it >= 0 } } ?: -1
    val name = col("name", "station", "location"); val lat = col("lat", "latitude"); val lon = col("lon", "lng", "long", "longitude")
    if (name < 0 || lat < 0 || lon < 0) throw IOException("The file needs columns called name, lat and lon.")
    val place = col("place", "type", "kind"); val group = col("group"); val call = col("callsign", "call"); val mhz = col("mhz", "frequency", "freq"); val tone = col("tone", "pl", "ctcss"); val note = col("note", "notes")
    val all = lines.drop(1).map { l ->
        val v = splitCsv(l); fun at(i: Int) = v.getOrNull(i).orEmpty().trim()
        val a = at(lat).toDoubleOrNull(); val o = at(lon).toDoubleOrNull()
        if (a == null || o == null) null else checked(at(name), at(place), a, o, at(group), at(call), at(mhz).toDoubleOrNull(), at(tone), at(note))
    }
    return all.filterNotNull().distinctBy { it.key } to all.count { it == null }
}
