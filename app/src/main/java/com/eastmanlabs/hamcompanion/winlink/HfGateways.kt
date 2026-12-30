package com.eastmanlabs.hamcompanion.winlink

import android.content.Context
import com.eastmanlabs.hamcompanion.geo.distanceMiles
import com.eastmanlabs.hamcompanion.station.HF_GATEWAY_FILE
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.GZIPInputStream

/** One VARA HF channel of a Winlink gateway. [dialHz] is what to set on the radio, in USB. */
data class HfGateway(val call: String, val dialHz: Long, val bandwidth: Int, val lat: Double, val lon: Double, val hours: String) {
    val dialMhz: String get() = String.format(Locale.US, "%.4f", dialHz / 1e6)
}

/** Bands offered for HF gateways: label in meters, and the US band edges. */
enum class HfBand(val label: String, val hz: LongRange) {
    M80("80", 3_500_000L..4_000_000L), M40("40", 7_000_000L..7_300_000L), M30("30", 10_100_000L..10_150_000L),
    M20("20", 14_000_000L..14_350_000L), M17("17", 18_068_000L..18_168_000L), M15("15", 21_000_000L..21_450_000L),
}

private val STATUS = DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US)

/** Winlink lists the middle of the signal; the dial (USB) goes this far below it. */
private const val CENTER_HZ = 1500

/** The callsign goes into a command to the modem, so nothing else may be in it. */
private val CALLSIGN = Regex("[A-Z0-9/-]+")

/** Public VARA HF channels in Winlink's gateway-status JSON, and the date of the newest status in it. */
fun parseHfGateways(input: InputStream): Pair<LocalDate, List<HfGateway>> {
    val gateways = JSONObject(input.reader().readText()).getJSONArray("Gateways")
    val out = LinkedHashSet<HfGateway>()
    var newest = LocalDate.MIN
    for (i in 0 until gateways.length()) {
        val g = gateways.getJSONObject(i)
        val call = g.optString("Callsign").trim().uppercase().takeIf(CALLSIGN::matches) ?: continue
        val lat = g.optDouble("Latitude"); val lon = g.optDouble("Longitude")
        if (lat.isNaN() || lon.isNaN()) continue
        val channels = g.optJSONArray("GatewayChannels") ?: continue
        for (j in 0 until channels.length()) {
            val c = channels.getJSONObject(j)
            val bandwidth = when (c.optString("SupportedModes")) { "VARA" -> 2300; "VARA 500" -> 500; "VARA 2750" -> 2750; else -> continue }
            val dial = c.optLong("Frequency") - CENTER_HZ
            if (c.optString("ServiceCode", "PUBLIC") != "PUBLIC" || HfBand.entries.none { dial in it.hz }) continue
            out += HfGateway(call, dial, bandwidth, lat, lon, c.optString("OperatingHours"))
            runCatching { ZonedDateTime.parse(g.optString("LastStatus"), STATUS).toLocalDate() }.getOrNull()?.let { if (it > newest) newest = it }
        }
    }
    return newest to out.toList()
}

fun nearestHf(all: List<HfGateway>, band: HfBand, lat: Double, lon: Double, max: Int = 10): List<Pair<HfGateway, Double>> =
    all.filter { it.dialHz in band.hz }.map { it to distanceMiles(lat, lon, it.lat, it.lon) }.sortedBy { it.second }.take(max)

/** The newer of the list that came with the app and the one saved by Refresh station data. */
fun loadHfGateways(ctx: Context): List<HfGateway> = listOfNotNull(
    runCatching { ctx.assets.open("seed/winlink-hf.json").use(::parseHfGateways) }.getOrNull(),
    runCatching { GZIPInputStream(File(ctx.filesDir, HF_GATEWAY_FILE).inputStream().buffered()).use(::parseHfGateways) }.getOrNull(),
).filter { it.second.isNotEmpty() }.maxByOrNull { it.first }?.second.orEmpty()
