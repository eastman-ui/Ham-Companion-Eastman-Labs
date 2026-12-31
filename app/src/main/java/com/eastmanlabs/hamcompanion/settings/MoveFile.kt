package com.eastmanlabs.hamcompanion.settings

import android.content.Context
import androidx.core.content.edit
import com.eastmanlabs.hamcompanion.callsign.CallLog
import com.eastmanlabs.hamcompanion.callsign.CallLogEntry
import com.eastmanlabs.hamcompanion.callsign.LOG_MODES
import com.eastmanlabs.hamcompanion.callsign.callLogFromJson
import com.eastmanlabs.hamcompanion.callsign.callLogJson
import com.eastmanlabs.hamcompanion.staging.PresetSet
import com.eastmanlabs.hamcompanion.staging.SavedPresets
import com.eastmanlabs.hamcompanion.staging.presetsFromJson
import com.eastmanlabs.hamcompanion.staging.presetsJson
import com.eastmanlabs.hamcompanion.station.Converters
import com.eastmanlabs.hamcompanion.station.MY_SOURCE
import com.eastmanlabs.hamcompanion.station.REPEATER_RANGE
import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.StationRepository
import com.eastmanlabs.hamcompanion.trip.Trip
import com.eastmanlabs.hamcompanion.trip.TripStore
import com.eastmanlabs.hamcompanion.trip.tripFromJson
import com.eastmanlabs.hamcompanion.trip.tripJson
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.LocalDate

/** What a file from another phone holds. */
data class MoveData(
    val madeAt: Long, val settings: Map<String, Map<String, Any>>, val log: List<CallLogEntry>, val presets: List<PresetSet>,
    val repeaters: List<Station>, val trips: List<Trip>,
) {
    /** "3 contacts, 1 preset and your settings" */
    val summary: String get() {
        fun n(count: Int, one: String) = if (count == 0) null else "$count $one${if (count == 1) "" else "s"}"
        val parts = listOfNotNull(n(log.size, "contact"), n(presets.size, "preset"), n(repeaters.size, "repeater"), n(trips.size, "trip"))
        return if (parts.isEmpty()) "Your settings" else parts.joinToString(", ") + " and your settings"
    }
}

private const val APP = "Ham Companion"
private const val VERSION = 1

private fun yesNo(v: Any) = v is Boolean
private fun words(v: Any) = v is String && v.length <= 200
private fun whole(range: IntRange): (Any) -> Boolean = { it is Int && it in range }

/**
 * The settings that move, and the values each may have. Only what is listed here is written or read back, so passwords, this phone's
 * paired radios, and anything that makes the app listen or transmit by itself can't travel. A key ending in ":" is one per station.
 */
private val MOVES: Map<String, Map<String, (Any) -> Boolean>> = mapOf(
    "aprs" to mapOf(
        "callsign" to { it is String && Regex("(?=.*[A-Z])(?=.*[0-9])[A-Z0-9]{3,6}").matches(it) && it != "N0CALL" },
        "aprsSsid" to whole(1..15), "dmr_id" to whole(0..99_999_999), "radiusKm" to whole(10..500), "retentionHours" to whole(1..168),
        "messageSound" to ::yesNo, "keepInternetScreenOff" to ::yesNo, "heardFilter" to ::words, "beaconComment" to ::words,
    ),
    "theme" to mapOf("palette" to ::words, "accent" to ::words, "contours" to ::yesNo, "icons" to ::words),
    "map" to mapOf(
        "showTopo" to ::yesNo, "showUsgsTopo" to ::yesNo, "showTrails" to ::yesNo, "showLand" to ::yesNo, "showHills" to ::yesNo, "showRadar" to ::yesNo, "showAircraft" to ::yesNo, "showParkSpots" to ::yesNo, "showAlerts" to ::yesNo, "showAres" to ::yesNo,
        "aircraftSeconds" to { it in com.eastmanlabs.hamcompanion.map.AIRCRAFT_RATES }, "coverListener" to ::words, "sightMyFeet" to whole(0..10_000),
        "sightFeet:" to whole(0..10_000), "coverWatts:" to whole(0..10_000), "coverGain:" to whole(-50..50),
        com.eastmanlabs.hamcompanion.station.Favorites.KEY to { it is String },
    ),
    "packet" to mapOf(
        "ssid" to whole(1..15), "paclen" to whole(64..255), "maxframe" to whole(1..7), "retries" to whole(1..20),
        "routes" to { it is String },
    ),
    "bands" to mapOf("picked" to { it is String && com.eastmanlabs.hamcompanion.bands.OpClass.of(it) != null }),
    "ares" to mapOf("list" to { it is String }),
    "nets" to mapOf("list" to { it is String }),
    "sdr" to mapOf("saved" to { it is String }),
    "winlink" to mapOf("connectVia" to { it == "internet" || it == "radio" }),
)

private fun moves(file: String, key: String, value: Any?): Boolean {
    val rules = MOVES[file] ?: return false
    val rule = rules[if (':' in key) key.substringBefore(':') + ":" else key] ?: return false
    return value != null && rule(value)
}

/** One file that carries the user's own data to another phone. */
class MoveFile(private val ctx: Context, private val log: CallLog, private val presets: SavedPresets, private val stations: StationRepository, private val trips: TripStore) {
    private fun prefs(name: String) = ctx.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE)

    /** Throws [IOException] if the saved presets can't be read, so nobody wipes a phone thinking they were in the file. */
    suspend fun export(now: Long = System.currentTimeMillis()): String {
        val settings = JSONObject()
        MOVES.keys.forEach { file -> settings.put(file, JSONObject(prefs(file).all.filter { (k, v) -> moves(file, k, v) })) }
        return JSONObject().put("app", APP).put("version", VERSION).put("madeAt", now).put("settings", settings)
            .put("callLog", callLogJson(log.entries.value)).put("presets", presetsJson(presets.load()))
            .put("repeaters", JSONArray(stations.mine().map(::stationJson))).put("trips", JSONArray(trips.list().map(::tripJson))).toString(1)
    }

    /** Adds what is in the file. Contacts already here stay; presets, repeaters and trips replace their namesakes. */
    suspend fun restore(d: MoveData) {
        log.addAll(d.log)
        d.presets.forEach { presets.save(it.name, it.channels, it.groups) }
        stations.saveMine(d.repeaters)
        d.trips.forEach(trips::save)
        d.settings.forEach { (file, values) ->
            prefs(file).edit(commit = true) {
                values.forEach { (k, v) -> when (v) { is Boolean -> putBoolean(k, v); is Int -> putInt(k, v); is String -> putString(k, v) } }
            }
        }
    }

    companion object {
        /** Reads the whole file before anything is changed; throws [IOException] with a message for the user. */
        fun read(text: String): MoveData {
            val o = runCatching { JSONObject(text) }.getOrNull()?.takeIf { it.optString("app") == APP }
                ?: throw IOException("That isn't a file made by Export in Ham Companion.")
            if (o.optInt("version") > VERSION) throw IOException("That file is from a newer Ham Companion. Update the app on this phone first.")
            return try {
                val s = o.getJSONObject("settings")
                val settings = MOVES.keys.associateWith { file ->
                    val f = s.optJSONObject(file) ?: JSONObject()
                    f.keys().asSequence().filter { moves(file, it, f.get(it)) }.associateWith { f.get(it) }
                }.filterValues { it.isNotEmpty() }
                MoveData(o.getLong("madeAt"), settings,
                    callLogFromJson(o.getJSONArray("callLog")).map { if (it.mode in LOG_MODES) it else it.copy(mode = null) },
                    presetsFromJson(o.getJSONObject("presets")),
                    o.getJSONArray("repeaters").objects().map(::stationFrom), o.getJSONArray("trips").objects().map(::tripFromJson))
            } catch (e: Exception) { throw IOException("That file is damaged, so nothing was changed.", e) }
        }
    }
}

private fun JSONArray.objects() = (0 until length()).map(::getJSONObject)

private val tones = Converters()

private fun stationJson(s: Station) = JSONObject().put("id", s.id).put("kind", s.kind.name).put("callsign", s.callsign).put("rx", s.outputMhz)
    .put("tx", s.inputMhz).put("txTone", tones.toneToString(s.txTone)).put("rxTone", tones.toneToString(s.rxTone)).put("mode", s.mode)
    .put("lat", s.lat).put("lon", s.lon).put("city", s.city).put("notes", s.notes).put("asOf", s.asOf.toString())

private fun stationFrom(o: JSONObject): Station {
    fun text(k: String) = if (o.isNull(k)) null else o.getString(k)
    val s = Station(o.getString("id"), StationKind.valueOf(o.getString("kind")), text("callsign"), o.getDouble("rx"), o.getDouble("tx"),
        tones.stringToTone(o.getString("txTone")), tones.stringToTone(o.getString("rxTone")), o.getString("mode"), o.getDouble("lat"), o.getDouble("lon"),
        text("city"), text("notes"), MY_SOURCE, LocalDate.parse(o.getString("asOf")))
    require(s.id.startsWith("$MY_SOURCE:") && s.outputMhz in REPEATER_RANGE && s.lat in -90.0..90.0 && s.lon in -180.0..180.0)
    return s
}
