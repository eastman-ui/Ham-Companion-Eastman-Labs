package com.eastmanlabs.hamcompanion.station

import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.time.LocalDate
import java.util.Locale

/*
 * TPRFN (The Packet Radio RF Forwarding Network) hubs: packet BBSes with location, frequencies, modes, services.
 * From K1AJD's network map API (tprfn.k1ajd.net/network-api.php). Sysop name and email are never kept.
 */
const val TPRFN_API = "https://tprfn.k1ajd.net/network-api.php"

private val HAM_MHZ = listOf(1.8..2.0, 3.5..4.0, 5.33..5.41, 7.0..7.3, 10.1..10.15, 14.0..14.35, 18.068..18.168, 21.0..21.45,
    24.89..24.99, 28.0..29.7, 50.0..54.0, 144.0..148.0, 222.0..225.0, 420.0..450.0)
private fun ham(m: Double) = HAM_MHZ.any { m in it }
internal fun hamHf(m: Double) = m < 30 && ham(m)
private val NUM = Regex("""\d+(?:\.\d+)?""")

/** Hubs type frequencies as MHz, kHz, or kHz without the decimal point ("71032" = 7103.2 kHz). Null if none fits a ham band. */
fun tprfnMhz(raw: String): Double? {
    val v = NUM.find(raw)?.value?.toDoubleOrNull() ?: return null
    return listOf(v, v / 1000, v / 10_000).firstOrNull(::ham)?.let { Math.round(it * 1e6) / 1e6 }
}

private fun JSONArray?.strings() = if (this == null) emptyList() else (0 until length()).map { optString(it).trim() }.filter { it.isNotEmpty() }
private fun mhzLabel(m: Double) = if (m >= 50) String.format(Locale.US, "%.3f", m) else m.toBigDecimal().stripTrailingZeros().toPlainString()

/** The bundled / refreshed file: {asOf, hubs:[{id, description, lat, lon, grid, info:{frequencies, modes, services, hours, power}}]}. */
fun parseTprfn(input: InputStream): List<Station> {
    val root = JSONObject(input.reader().readText())
    val asOf = LocalDate.parse(root.getString("asOf"))
    val hubs = root.getJSONArray("hubs")
    return (0 until hubs.length()).mapNotNull { i ->
        val h = hubs.getJSONObject(i); val info = h.optJSONObject("info") ?: JSONObject()
        val lat = h.optDouble("lat", Double.NaN); val lon = h.optDouble("lon", Double.NaN)
        if (lat.isNaN() || lon.isNaN()) return@mapNotNull null
        val freqs = info.optJSONArray("frequencies").strings().mapNotNull(::tprfnMhz).distinct().sortedWith(compareBy({ it < 50 }, { it }))
        val modes = info.optJSONArray("modes").strings()
        val first = freqs.firstOrNull() ?: return@mapNotNull null
        val vhfPacket = first >= 144 && modes.any { it.equals("Packet", true) }
        Station(
            id = "tprfn:${h.getString("id")}", kind = StationKind.PacketBbs, callsign = h.getString("id").uppercase(),
            outputMhz = first, inputMhz = first, txTone = Tone.None, rxTone = Tone.None,
            mode = if (vhfPacket) "PACKET" else modes.firstOrNull()?.uppercase() ?: "PACKET",
            lat = lat, lon = lon, city = h.optString("description").ifEmpty { null },
            notes = listOfNotNull(
                "TPRFN hub · Packet BBS" + (h.optString("grid").takeIf { it.isNotEmpty() }?.let { " · $it" } ?: ""),
                "Frequencies: ${freqs.joinToString(", ") { mhzLabel(it) }} MHz",
                modes.takeIf { it.isNotEmpty() }?.let { "Modes: ${it.joinToString(", ")}" },
                info.optJSONArray("services").strings().takeIf { it.isNotEmpty() }?.let { "Services: ${it.joinToString(", ")}" },
                info.optString("hours").trim().takeIf { it.isNotEmpty() }?.let { "Hours: $it" },
                info.optString("power").trim().takeIf { it.isNotEmpty() }?.let { "Power: $it W" },
            ).joinToString("\n").replace(Regex("""\S+@\S+"""), ""),
            source = "tprfn", asOf = asOf,
        )
    }
}

/** Builds the file [parseTprfn] reads from the API's hubs list and each hub's info, dropping sysop name and email. */
fun slimTprfn(hubsJson: String, info: (String) -> String?, today: LocalDate = LocalDate.now()): String {
    val hubs = JSONObject(hubsJson).getJSONArray("hubs"); val out = JSONArray()
    for (i in 0 until hubs.length()) {
        val h = hubs.getJSONObject(i); val id = h.getString("id")
        val src = info(id)?.let { runCatching { JSONObject(it).optJSONObject("info") }.getOrNull() } ?: JSONObject()
        val keep = JSONObject()
        for (k in listOf("frequencies", "modes", "services", "hours", "power")) src.opt(k)?.let { keep.put(k, it) }
        out.put(JSONObject().put("id", id).put("description", h.optString("description")).put("lat", h.opt("lat")).put("lon", h.opt("lon"))
            .put("grid", h.optString("grid")).put("info", keep))
    }
    return JSONObject().put("asOf", today.toString()).put("hubs", out).toString()
}
