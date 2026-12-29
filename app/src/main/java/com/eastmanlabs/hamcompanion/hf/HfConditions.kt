package com.eastmanlabs.hamcompanion.hf

import android.util.Xml
import com.eastmanlabs.hamcompanion.station.USER_AGENT
import com.eastmanlabs.hamcompanion.geo.distanceMiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

const val SOLAR_URL = "https://www.hamqsl.com/solarxml.php"
const val KP_FORECAST_URL = "https://services.swpc.noaa.gov/products/noaa-planetary-k-index-forecast.json"
const val IONOSONDE_URL = "https://prop.kc2g.com/api/stations.json"

/** One N0NBH band group, e.g. "30m-20m", rated Good / Fair / Poor for day and night. */
data class BandCondition(val bands: String, val day: String, val night: String)

data class Solar(
    val updated: String?, val sfi: Int?, val kIndex: Int?, val aIndex: Int?,
    val xray: String?, val geomag: String?, val noise: String?, val bands: List<BandCondition>,
)

/** N0NBH (hamqsl.com) solar XML: indices plus calculated HF band ratings. */
fun parseSolar(xml: String): Solar {
    val p = Xml.newPullParser().apply { setInput(xml.trimStart().reader()) }
    val values = HashMap<String, String>()
    val day = LinkedHashMap<String, String>(); val night = HashMap<String, String>()
    var band: String? = null; var time: String? = null
    var tag: String? = null
    while (p.next() != XmlPullParser.END_DOCUMENT) {
        when (p.eventType) {
            XmlPullParser.START_TAG -> {
                tag = p.name
                if (tag == "band") { band = p.getAttributeValue(null, "name"); time = p.getAttributeValue(null, "time") }
            }
            XmlPullParser.END_TAG -> tag = null
            XmlPullParser.TEXT -> {
                val t = tag ?: continue
                val text = p.text.trim()
                if (t == "band" && band != null) (if (time == "night") night else day)[band] = text
                else values.putIfAbsent(t, text)
            }
        }
    }
    return Solar(values["updated"], values["solarflux"]?.toIntOrNull(), values["kindex"]?.toIntOrNull(),
        values["aindex"]?.toIntOrNull(), values["xray"], values["geomagfield"], values["signalnoise"],
        day.map { (b, d) -> BandCondition(b, d, night[b] ?: "") })
}

/** Highest forecast (not observed) Kp in the 24 hours after [now], from NOAA SWPC. */
fun kpPeak(json: String, now: Instant): Double? {
    val a = JSONArray(json)
    return (0 until a.length()).map { a.getJSONObject(it) }
        .filter { it.optString("observed") != "observed" }
        .filter { val t = LocalDateTime.parse(it.getString("time_tag")).toInstant(ZoneOffset.UTC); !t.isBefore(now.minusSeconds(3 * 3600)) && t.isBefore(now.plusSeconds(24 * 3600)) }
        .maxOfOrNull { it.getDouble("kp") }
}

/** One ionosonde reading: MUF over a 3000 km path, and foF2 (highest frequency that reflects straight down). */
data class Ionosonde(val name: String, val miles: Double, val mufMhz: Double, val fof2Mhz: Double?, val ageMinutes: Long)

/** Nearest KC2G/GIRO ionosonde that reported in the last 6 hours. */
fun nearestIonosonde(json: String, lat: Double, lon: Double, now: Instant): Ionosonde? {
    val a = JSONArray(json)
    return (0 until a.length()).mapNotNull { i ->
        val o = a.getJSONObject(i)
        val st = o.optJSONObject("station") ?: return@mapNotNull null
        val muf = o.optDouble("mufd").takeIf { !it.isNaN() } ?: return@mapNotNull null
        val at = runCatching { LocalDateTime.parse(o.getString("time")).toInstant(ZoneOffset.UTC) }.getOrNull() ?: return@mapNotNull null
        val age = Duration.between(at, now).toMinutes()
        if (age !in -30..360) return@mapNotNull null
        val sLat = st.getString("latitude").toDouble()
        val sLon = st.getString("longitude").toDouble().let { if (it > 180) it - 360 else it } // feed uses 0–360° east
        Ionosonde(st.getString("name"), distanceMiles(lat, lon, sLat, sLon), muf, o.optDouble("fof2").takeIf { !it.isNaN() }, age.coerceAtLeast(0))
    }.minByOrNull { it.miles }
}

/** Fetches the three feeds and keeps each reply on the phone, so the last reading shows offline. */
class HfConditionsStore(private val dir: File, private val fetch: (String) -> String = ::httpGet) {
    data class Cached(val text: String, val savedAt: Long)

    fun cached(name: String): Cached? = File(dir, name).takeIf { it.exists() }?.let { Cached(it.readText(), it.lastModified()) }

    /** Refreshes all three; returns what failed (old copies kept). */
    suspend fun refresh(): List<String> = withContext(Dispatchers.IO) {
        dir.mkdirs()
        coroutineScope {
            listOf("solar.xml" to SOLAR_URL, "kp.json" to KP_FORECAST_URL, "iono.json" to IONOSONDE_URL).map { (name, url) ->
                async {
                    runCatching {
                        val text = fetch(url)
                        val tmp = File(dir, "$name.tmp"); tmp.writeText(text); tmp.renameTo(File(dir, name))
                    }.exceptionOrNull()?.let { URL(url).host }
                }
            }.mapNotNull { it.await() }
        }
    }
}

private fun httpGet(url: String): String {
    val c = URL(url).openConnection() as HttpURLConnection
    c.setRequestProperty("User-Agent", USER_AGENT); c.connectTimeout = 15_000; c.readTimeout = 30_000
    try {
        if (c.responseCode != 200) throw java.io.IOException("HTTP ${c.responseCode}")
        return c.inputStream.bufferedReader().readText()
    } finally { c.disconnect() }
}
