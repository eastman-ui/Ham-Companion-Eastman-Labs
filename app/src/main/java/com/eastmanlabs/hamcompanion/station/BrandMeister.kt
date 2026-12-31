package com.eastmanlabs.hamcompanion.station

import android.util.JsonReader
import android.util.JsonToken
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.abs

/** BrandMeister's open API: the repeaters connected to it now. Fetched by each phone; nothing from it ships with the app. */
const val BRANDMEISTER_API = "https://api.brandmeister.network/v2"
const val BRANDMEISTER = "brandmeister"

/** The repeaters in BrandMeister's device list. Hotspots have 7 digits or more, and send and receive on one frequency. */
fun parseBrandMeister(input: InputStream, today: LocalDate): List<Station> {
    val out = ArrayList<Station>()
    JsonReader(input.reader()).use { r ->
        r.beginArray()
        while (r.hasNext()) {
            val f = HashMap<String, String>()
            r.beginObject()
            while (r.hasNext()) { val k = r.nextName(); if (r.peek() == JsonToken.STRING || r.peek() == JsonToken.NUMBER) f[k] = r.nextString() else r.skipValue() }
            r.endObject()
            val id = f["id"]?.takeIf { it.length == 6 } ?: continue
            val lat = f["lat"]?.toDoubleOrNull()?.takeIf { abs(it) <= 90 } ?: continue
            val lon = f["lng"]?.toDoubleOrNull()?.takeIf { abs(it) <= 180 } ?: continue
            val tx = f["tx"]?.toDoubleOrNull() ?: continue; val rx = f["rx"]?.toDoubleOrNull() ?: continue
            if (abs(lat) < 0.01 && abs(lon) < 0.01 || tx !in 28.0..1300.0 || rx !in 28.0..1300.0 || tx == rx) continue
            val cc = f["colorcode"]?.toIntOrNull()?.takeIf { it in 0..15 }
            out += Station("bm:$id", StationKind.Dmr, f["callsign"]?.trim()?.uppercase()?.ifEmpty { null }, tx, rx, Tone.None, Tone.None, "DMR", lat, lon,
                f["city"]?.trim()?.ifEmpty { null }, listOfNotNull("RadioID $id", cc?.let { "CC$it" }).joinToString(" · "), BRANDMEISTER, today)
        }
        r.endArray()
    }
    return out
}

/** The ones of [found] that [known] lacks: another number, and nothing on the same frequency within about 30 miles. */
fun missingFrom(known: List<Station>, found: List<Station>): List<Station> {
    val ids = known.mapNotNullTo(HashSet()) { it.radioId }
    val byKhz = known.filter { it.hasLocation }.groupBy { Math.round(it.outputMhz * 1000) }
    return found.filter { s ->
        s.radioId !in ids && (-2L..2L).none { d -> byKhz[Math.round(s.outputMhz * 1000) + d].orEmpty().any { abs(it.lat - s.lat) < 0.45 && abs(it.lon - s.lon) < 0.6 } }
    }
}

/** What BrandMeister says about one repeater at this moment. */
data class BmLive(val status: String, val seen: Instant?, val note: String?, val repeater: DmrRepeater) {
    /** BrandMeister keeps the last status of a repeater that left, so one not seen for a day isn't connected. */
    fun summary(now: Instant): String = when {
        seen == null -> status
        Duration.between(seen, now).toDays() >= 1 -> "not connected, last seen ${ago(seen, now)}"
        else -> "$status · last seen ${ago(seen, now)}"
    }
}

private val SEEN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

/** [device] and [talkgroups] are the API's answers for one repeater; [names] its list of talkgroup names. */
fun parseBmLive(device: String, talkgroups: String, names: Map<Int, String>): BmLive {
    val d = JSONObject(device); val t = JSONArray(talkgroups)
    val tgs = (0 until t.length()).map { t.getJSONObject(it) }.mapNotNull { o ->
        val tg = o.optInt("talkgroup"); val slot = o.optInt("slot")
        if (tg > 0 && slot in 1..2) Talkgroup(tg, slot, names[tg].orEmpty().take(16)) else null
    }.distinct().sortedWith(compareBy({ it.slot }, { it.tg }))
    return BmLive(d.optString("statusText").ifEmpty { "Status not given" },
        runCatching { LocalDateTime.parse(d.optString("last_seen"), SEEN).toInstant(ZoneOffset.UTC) }.getOrNull(),
        if (d.isNull("priorityDescription")) null else d.optString("priorityDescription").trim().ifEmpty { null },
        DmrRepeater(d.optInt("colorcode", -1).takeIf { it in 0..15 }, "BrandMeister", tgs))
}

/** "just now", "12 min ago", "3 days ago" */
fun ago(then: Instant, now: Instant): String = Duration.between(then, now).let { d ->
    fun n(v: Long, unit: String) = "$v $unit${if (v == 1L) "" else "s"} ago"
    when { d.toMinutes() < 2 -> "just now"; d.toHours() < 1 -> "${d.toMinutes()} min ago"; d.toDays() < 1 -> n(d.toHours(), "hour"); d.toDays() < 730 -> n(d.toDays(), "day"); else -> n(d.toDays() / 365, "year") }
}

object BrandMeister {
    @Volatile private var names: Map<Int, String>? = null

    private fun get(path: String): String {
        val c = (URL("$BRANDMEISTER_API$path").openConnection() as HttpURLConnection).apply { setRequestProperty("User-Agent", USER_AGENT); connectTimeout = 15_000; readTimeout = 30_000 }
        try {
            if (c.responseCode == 404) throw IOException("BrandMeister doesn't list this repeater. It may be on another network.")
            if (c.responseCode != 200) throw IOException("BrandMeister returned HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().readText()
        } finally { c.disconnect() }
    }

    /** Asks about one repeater. Blocking; throws IOException. */
    fun live(id: String): BmLive = try {
        val device = get("/device/$id")
        val all = names ?: runCatching { JSONObject(get("/talkgroup")).let { o -> o.keys().asSequence().mapNotNull { k -> k.toIntOrNull()?.let { it to o.optString(k) } }.toMap() } }.getOrNull()?.also { names = it }
        parseBmLive(device, get("/device/$id/talkgroup"), all.orEmpty())
    } catch (e: org.json.JSONException) { throw IOException("BrandMeister's answer made no sense", e) }
}
