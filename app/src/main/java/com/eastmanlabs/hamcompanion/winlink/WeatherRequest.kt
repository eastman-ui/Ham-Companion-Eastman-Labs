package com.eastmanlabs.hamcompanion.winlink

import com.eastmanlabs.hamcompanion.geo.distanceMiles
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.roundToInt

enum class WeatherKind { Forecast, Table, Radar, Satellite, Chart }

/** Something to ask for. [line] goes in the request; [bytes] is about how much comes back, packed the way Winlink sends it. */
data class WeatherItem(val kind: WeatherKind, val title: String, val sub: String, val bytes: Int, val line: String) {
    /** Saildocs makes forecasts for a place. The pictures come from Winlink's own catalog. */
    val saildocs get() = kind == WeatherKind.Forecast || kind == WeatherKind.Table
}

const val SAILDOCS = "query@saildocs.com"
private const val CATALOG = "INQUIRY"
/** What a 1200 baud packet link really carries, with its pauses and acknowledgements. */
private const val RADIO_BYTES_PER_SECOND = 90

fun radioTime(bytes: Int): String = (bytes / RADIO_BYTES_PER_SECOND).let { s -> if (s < 55) "${(s / 5 + 1) * 5} s" else "${(s / 60.0).roundToInt()} min" }
fun sizeText(bytes: Int): String = if (bytes < 9_950) String.format(Locale.US, "%.1f KB", bytes / 1000.0) else "${(bytes / 1000.0).roundToInt()} KB"

/** The US forecast for the place, in words. */
private fun forecast(lat: Double, lon: Double) = WeatherItem(WeatherKind.Forecast, "7-day forecast", "In plain words, with warnings", 1_600,
    String.format(Locale.US, "send https://forecast.weather.gov/MapClick.php?lat=%.2f&lon=%.2f&TextType=1", lat, lon))

private fun table(lat: Double, lon: Double) = WeatherItem(WeatherKind.Table, "5-day outlook", "Temperature, wind and rain", 2_700,
    String.format(Locale.US, "send spot:%.1f%s,%.1f%s|5,6|PRMSL,WIND,RAIN,AIRTMP,CLOUDS", Math.abs(lat), if (lat < 0) "S" else "N", Math.abs(lon), if (lon < 0) "W" else "E"))

/** The catalog's radar pictures. Replies already received say which radar a name really stands for. */
fun radarPictures(inbox: List<WlMail> = emptyList()): List<RadarPicture> {
    val seen = inbox.filter { it.from == "SERVICE" && "US.RAD." in it.body }.mapNotNull { m ->
        val id = inquiryId(m.body) ?: return@mapNotNull null; val site = radarSite(m.subject) ?: return@mapNotNull null
        id to site
    }.toMap()
    return RADAR_PICTURES.map { p -> seen[p.id]?.let { RadarPicture(p.id, it, p.region) } ?: p }
}

private fun radarItem(p: RadarPicture) = WeatherItem(WeatherKind.Radar, "Radar", p.region, 20_000, p.id) // 13 KB on a dry day, 23 KB in widespread rain

/** A picture to choose, with a [note] about it. [near]: it shows the place. */
class PictureChoice(val item: WeatherItem, val note: String, val near: Boolean)

/** Every radar picture, nearest first. */
fun radarChoices(lat: Double, lon: Double, pictures: List<RadarPicture> = RADAR_PICTURES): List<PictureChoice> =
    pictures.map { it to distanceMiles(lat, lon, it.site.lat, it.site.lon) }.sortedBy { it.second }
        .map { (p, miles) -> PictureChoice(radarItem(p), "${p.site.name} radar, ${String.format(Locale.US, "%,d", miles.roundToInt())} mi", miles < 200) }

/** One of the satellite pictures in the catalog and the part of the earth it shows. */
private class SatellitePicture(val id: String, val sector: String, val west: Boolean, val region: String, val bytes: Int)
private val SATELLITE = listOf(
    SatellitePicture("NESTATE.JPG", "ne", false, "Northeast", 11_000), SatellitePicture("GLSTATE.JPG", "cgl", false, "Great Lakes", 7_500),
    SatellitePicture("SESTATE.JPG", "se", false, "Southeast", 37_000), SatellitePicture("NPLSTATE.JPG", "umv", false, "Upper Midwest", 11_000),
    SatellitePicture("SPLSTATE.JPG", "nr", false, "Northern Rockies and plains", 28_000), SatellitePicture("SWCSTATE.JPG", "sr", false, "Southern Rockies", 28_000),
    SatellitePicture("SWSTATE.JPG", "psw", false, "Southwest", 27_000), SatellitePicture("WCCOL.JPG", "pnw", true, "Northwest", 27_000),
    SatellitePicture("GUSTATE.JPG", "smv", false, "Gulf states", 15_000), SatellitePicture("SCSTATE.JPG", "sp", false, "Texas and southern plains", 6_000),
    SatellitePicture("HISTATE.JPG", "hi", true, "Hawaii", 12_000))

/** Every regional satellite picture. Those that show the place come first, starting with the one that has it nearest the middle. */
fun satelliteChoices(lat: Double, lon: Double): List<PictureChoice> = SATELLITE.map { p ->
    val off = satelliteSpot(if (p.west) "GOES18" else "GOES16", p.sector, lat, lon)?.let { (x, y) -> hypot(x - 0.5, y - 0.5) }
    off to PictureChoice(WeatherItem(WeatherKind.Satellite, "Satellite picture", p.region, p.bytes, p.id), if (off == null) sizeText(p.bytes) else "${sizeText(p.bytes)}, shows this place", off != null && off < 0.5)
}.sortedBy { it.first ?: 9.0 }.map { it.second }

/** The map pictures of the whole country show this place. */
private fun inMainland(lat: Double, lon: Double) = lat in 24.0..50.0 && lon in -126.0..-66.0

/** Where to ask a forecast for, without giving the user's exact place away: the nearest [airport] within 10 miles, or else the place to a tenth of
 *  a degree, about 7 miles. Rounding alone can put someone near the coast in the sea, which gets them the marine forecast. */
fun forecastPoint(lat: Double, lon: Double, airport: Pair<Double, Double>?): Pair<Double, Double> =
    airport?.takeIf { distanceMiles(lat, lon, it.first, it.second) < 10 } ?: ((lat * 10).roundToInt() / 10.0 to (lon * 10).roundToInt() / 10.0)

/** What can be asked for at a place, the most useful first. [usa]: the US weather service covers it. [at]: where the forecasts are for. */
fun weatherItems(lat: Double, lon: Double, usa: Boolean, at: Pair<Double, Double> = forecastPoint(lat, lon, null), 
                 radar: WeatherItem? = radarChoices(lat, lon).nearest(), satellite: WeatherItem? = satelliteChoices(lat, lon).nearest()): List<WeatherItem> = listOfNotNull(
    if (usa) forecast(at.first, at.second) else null, table(at.first, at.second), radar, satellite)

/** The best picture for the place, or null when none shows it well. */
fun List<PictureChoice>.nearest(): WeatherItem? = firstOrNull { it.near }?.item

/** Pictures of the whole mainland US, for a place in or near it. */
fun nationalItems(lat: Double, lon: Double): List<WeatherItem> = if (!inMainland(lat, lon)) emptyList() else listOf(
    WeatherItem(WeatherKind.Radar, "US radar", "The whole country", 20_000, "US.RAD.CONUS"),
    WeatherItem(WeatherKind.Satellite, "US satellite picture", "The whole country", 11_000, "COSTATE.JPG"),
    WeatherItem(WeatherKind.Chart, "Surface chart", "Fronts, highs and lows", 31_000, "PYAA20.TIF"))

/** The messages that ask for [items]: one for each service. */
fun weatherRequests(items: List<WeatherItem>, from: String, at: Long = System.currentTimeMillis()): List<WlMail> {
    val (saildocs, catalog) = items.partition { it.saildocs }
    return listOfNotNull(
        // The dashes stop Saildocs from reading anything after them as a request.
        if (saildocs.isEmpty()) null else composeOutbox(from, SAILDOCS, "Weather request", saildocs.joinToString("\n") { it.line } + "\n-----", at),
        if (catalog.isEmpty()) null else composeOutbox(from, CATALOG, "REQUEST", catalog.joinToString("\n") { it.line }, at))
}

private fun WlMail.asksForWeather() = to.substringAfter(':').equals(SAILDOCS, true) || to.substringBefore('@').equals(CATALOG, true)

/** A weather request went out more than half an hour ago and nothing has come back since. */
fun repliesMissing(sent: List<WlMail>, inbox: List<WlMail>, now: Long): Boolean {
    val asked = sent.filter { it.asksForWeather() }.maxOfOrNull { it.date } ?: return false
    return now - asked in 30 * 60_000L..24 * 3_600_000L && inbox.none { it.date >= asked - 120_000 && (it.from == "SERVICE" || "saildocs.com" in it.from) }
}

const val REPLIES_MISSING = "No weather has come back yet. Check the inbox again. If nothing ever arrives, sign in at winlink.org, open My Account and " +
    "make sure no forwarding email address is set: Winlink then sends your mail there instead of to the app."
