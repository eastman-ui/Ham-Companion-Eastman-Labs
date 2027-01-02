package com.eastmanlabs.hamcompanion.winlink

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** A weather reply, understood. [title] and [place] replace the web address Winlink uses as the subject. */
sealed interface WeatherReply { val title: String; val place: String }

/** One part of the US forecast, like "Saturday Night". */
class Period(val name: String, val words: String) {
    private val temp = TEMPERATURE.find(words)
    val night = name.endsWith("ight") // "Tonight", "Overnight" and "Monday Night"
    val degrees: Int? = temp?.groupValues?.get(1)?.toInt()
    /** The first sentence, without the temperature. */
    val short: String = words.split(". ").map { it.trim().trimEnd('.') }.let { s ->
        // Forecasts at sea start with the wind and then say what the sky does.
        val sky = if (KNOTS.containsMatchIn(s[0])) s.drop(1).firstOrNull { !KNOTS.containsMatchIn(it) && "swell" !in it && "Wind waves" !in it } else null
        if (sky != null) "$sky, ${s[0]}" else s[0].substringBefore(", with a ").trim()
    }
    val rain: Int? = CHANCE.find(words)?.let { m -> (m.groupValues[1] + m.groupValues[2]).toIntOrNull() }
}

/** A day with its night. Starts with only a night when asked in the evening. */
class ForecastDay(val name: String, val day: Period?, val night: Period?)

class UsForecast(override val place: String, val updated: String?, val warnings: List<String>, val days: List<ForecastDay>) : WeatherReply { override val title = "7-day forecast" }

/** What the computer model expects at one time. */
class SpotRow(val at: ZonedDateTime, val hpa: Double?, val knots: Double?, val from: Int?, val rainMm: Double?, val celsius: Double?, val cloud: Int?)
class SpotForecast(override val place: String, val rows: List<SpotRow>) : WeatherReply {
    override val title = "5-day outlook"
    val days: List<Pair<LocalDate, List<SpotRow>>> = rows.groupBy { it.at.toLocalDate() }.toList()
}

/** A picture. [spot] gives where a place is on it, as parts of its width and height, or null when it isn't on it. [located]: the app knows what part of the earth it shows. */
class WeatherPicture(override val title: String, override val place: String, private val width: Int, private val height: Int, private val located: Boolean = true, private val where: (Double, Double) -> Pair<Double, Double>?) : WeatherReply {
    /** False for a picture of another shape than expected: places would be marked wrong. */
    fun known(imageWidth: Int, imageHeight: Int) = located && imageHeight > 0 && Math.abs(imageWidth.toDouble() / imageHeight - width.toDouble() / height) < 0.02
    fun spot(lat: Double, lon: Double): Pair<Double, Double>? = where(lat, lon)
}

/** Null when [m] isn't a weather reply the app knows: it's then shown as it came. */
fun weatherReply(m: WlMail, zone: ZoneId = ZoneId.systemDefault()): WeatherReply? = when {
    m.folder != "inbox" -> null
    "saildocs.com" in m.from -> usForecast(m.body) ?: spotForecast(m.body, zone)
    m.from == "SERVICE" && m.subject.startsWith("INQUIRY") -> weatherPicture(m.subject)
    else -> null
}

private val TEMPERATURE = Regex("""\b(?:high|low|temperature)\b[^.]*?\b(?:near|around|above|below|to|of)\s+(-?\d+)""", RegexOption.IGNORE_CASE)
private val KNOTS = Regex("""\d kt\b""")
private val CHANCE = Regex("""\b(\d+) percent chance|Chance of precipitation is (?:near )?(\d+)%""")
private val PERIOD = Regex("""^([A-Z][A-Za-z.' ]{2,40}):\s+(\S.*)$""")

private fun usForecast(body: String): UsForecast? {
    val lines = body.lines().map { it.trim() }
    val start = lines.indexOfFirst { it.startsWith("NWS Forecast for:") }.takeIf { it >= 0 } ?: return null
    val place = lines[start].substringAfter(':').trim()
    val updated = lines.drop(start).firstOrNull { it.startsWith("Last Update:") }?.substringAfter(':')?.trim()
    val warnings = mutableListOf<String>(); val periods = mutableListOf<Period>()
    var name = ""; var words = StringBuilder()
    fun close() { if (name.isNotEmpty()) periods += Period(name, words.toString().replace(Regex(" {2,}"), " ").trim()); name = "" }
    // The rest of the page follows the forecast: it starts by naming the place again.
    for (l in lines.drop(lines.indexOfFirst { it.startsWith("Last Update:") }.coerceAtLeast(start) + 1)) {
        if (l == place || l.startsWith("Marine Point Forecast") || l.startsWith("Visit your local") || l.startsWith("=====")) break
        val p = PERIOD.find(l)
        if (p != null) { close(); name = p.groupValues[1]; words = StringBuilder(p.groupValues[2]) }
        else if (l.isEmpty()) close()
        else if (name.isNotEmpty()) words.append(' ').append(l)
        else if (periods.isEmpty() && l.length < 60) warnings += l
    }
    close()
    if (periods.isEmpty()) return null
    val days = mutableListOf<ForecastDay>(); var i = 0
    while (i < periods.size) {
        val p = periods[i]; val next = periods.getOrNull(i + 1)
        if (p.night) days += ForecastDay(p.name, null, p).also { i++ }
        else if (next?.night == true) days += ForecastDay(p.name, p, next).also { i += 2 }
        else days += ForecastDay(p.name, p, null).also { i++ }
    }
    return UsForecast(place, updated, warnings, days)
}

private val SPOT_DATED = Regex("""dated (\d{4})/(\d\d)/(\d\d)""")
private val SPOT_ROW = Regex("""^(\d\d)-(\d\d) (\d\d):(\d\d)\s+(.+)$""")

private fun spotForecast(body: String, zone: ZoneId): SpotForecast? {
    val lines = body.lines().map { it.trim() }
    val dated = SPOT_DATED.find(body)?.destructured?.let { (y, m, d) -> runCatching { LocalDate.of(y.toInt(), m.toInt(), d.toInt()) }.getOrNull() } ?: return null
    // Saildocs leaves out columns it has no data for, so they are read by name.
    val head = lines.firstOrNull { it.startsWith("Date ") }?.split(Regex("\\s+"))?.drop(2) ?: return null
    val times = lines.mapNotNull { l ->
        val (mo, d, h, mi, rest) = SPOT_ROW.find(l)?.destructured ?: return@mapNotNull null
        val v = rest.split(Regex("\\s+")); fun col(name: String) = head.indexOf(name).takeIf { it >= 0 }?.let { v.getOrNull(it) }?.toDoubleOrNull()
        val year = if (mo.toInt() < dated.monthValue) dated.year + 1 else dated.year
        val at = runCatching { LocalDateTime.of(LocalDate.of(year, mo.toInt(), d.toInt()), LocalTime.of(h.toInt(), mi.toInt())) }.getOrNull() ?: return@mapNotNull null
        at to ::col
    }
    if (times.size < 2) return null
    val hours = Duration.between(times[0].first, times[1].first).toMinutes() / 60.0
    val rows = times.map { (at, col) -> SpotRow(at.atZone(ZoneOffset.UTC).withZoneSameInstant(zone), col("PRESS"), col("WIND"), col("DIR")?.roundToInt(), col("RAIN")?.times(hours), col("TMP"), col("CLDS")?.roundToInt()) }
    return SpotForecast(Regex("""Forecast for (\S+ \S+)""").find(body)?.groupValues?.get(1).orEmpty(), rows)
}

private val RADAR_URL = Regex("""radar\.weather\.gov/ridge/standard/([A-Z]{4,5})_""")
private val GOES_URL = Regex("""nesdis\.noaa\.gov/(GOES\d\d)/ABI/(?:SECTOR/)?(\w+)/GEOCOLOR/(\d+)x(\d+)""")

internal fun inquiryId(body: String): String? = Regex("""Inquiry ID: (\S+)""").find(body)?.groupValues?.get(1)
internal fun radarSite(subject: String): RadarSite? = RADAR_URL.find(subject)?.groupValues?.get(1)?.let { RADAR_SITES[it] }

private fun weatherPicture(subject: String): WeatherPicture? {
    radarSite(subject)?.let { s -> return WeatherPicture("Radar", s.name, 600, 550) { lat, lon -> radarSpot(s, lat, lon) } }
    if (RADAR_URL.find(subject)?.groupValues?.get(1) == "CONUS") return WeatherPicture("US radar", "The whole country", 600, 392, where = ::usRadarSpot)
    GOES_URL.find(subject)?.destructured?.let { (satellite, sector, w, h) ->
        val name = if (sector == "CONUS") "US satellite picture" to "The whole country" else "Satellite picture" to (SECTORS[satellite to sector]?.name ?: SECTORS["GOES16" to sector]?.name ?: "")
        return WeatherPicture(name.first, name.second, w.toInt(), h.toInt()) { lat, lon -> satelliteSpot(satellite, sector, lat, lon) }
    }
    if ("/fax/PYAA20." in subject) return WeatherPicture("Surface chart", "Fronts, highs and lows", 896, 796, where = ::chartSpot)
    if ("accuweather.com" in subject) return WeatherPicture("US radar", "The whole country", 400, 334, located = false) { _, _ -> null }
    return null
}

// Where a place is on each kind of picture. Measured on received pictures against towns, state lines and coasts.

private fun mercator(lat: Double) = Math.toDegrees(ln(tan(PI / 4 + Math.toRadians(lat.coerceIn(-80.0, 80.0)) / 2)))
/** Inside the map part of the picture, which the titles and the color key don't cover. */
private fun inside(x: Double, y: Double, xs: ClosedRange<Double>, ys: ClosedRange<Double>, w: Double, h: Double) = if (x in xs && y in ys) x / w to y / h else null

/** Centered on the radar, the same number of degrees across everywhere. Right to about 2 miles. */
internal fun radarSpot(s: RadarSite, lat: Double, lon: Double): Pair<Double, Double>? =
    inside(300.5 + 140 * (lon - s.lon), 283 - 128.2 * cos(Math.toRadians(s.lat)) * (mercator(lat) - mercator(s.lat)), 0.0..600.0, 24.0..526.0, 600.0, 550.0)

private fun usRadarSpot(lat: Double, lon: Double) = inside(1250.8 + 9.856 * lon, 617.25 - 10.412 * mercator(lat), 0.0..600.0, 24.0..368.0, 600.0, 392.0)
private fun chartSpot(lat: Double, lon: Double) = inside(90 + 13.775 * (lon + 120), 39 + 13.775 * (mercator(49.0) - mercator(lat)), 22.0..875.0, 17.0..603.0, 896.0, 796.0)

/** A part of what a satellite sends, in pixels of its 2500 by 1500 US picture. */
private class Sector(val name: String, val x: Int, val y: Int)
private val SECTORS = mapOf(
    ("GOES16" to "ne") to Sector("Northeast", 1501, 26), ("GOES16" to "cgl") to Sector("Great Lakes", 1169, 29), ("GOES16" to "se") to Sector("Southeast", 1213, 450),
    ("GOES16" to "umv") to Sector("Upper Midwest", 770, 23), ("GOES16" to "smv") to Sector("Gulf states", 872, 412), ("GOES16" to "sp") to Sector("Texas and southern plains", 508, 423),
    ("GOES16" to "nr") to Sector("Northern Rockies and plains", 419, 40), ("GOES16" to "sr") to Sector("Southern Rockies", 150, 327),
    ("GOES16" to "psw") to Sector("Southwest", 34, 189), ("GOES16" to "pnw") to Sector("Northwest", 101, 65),
    ("GOES18" to "psw") to Sector("Southwest", 1693, 147), ("GOES18" to "pnw") to Sector("Northwest", 1640, 21), ("GOES18" to "hi") to Sector("Hawaii", 48, 882))

/** [satellite] as the address has it: the eastern one is still called GOES16 there, though GOES-19 took over. */
internal fun satelliteSpot(satellite: String, sector: String, lat: Double, lon: Double): Pair<Double, Double>? {
    val west = satellite == "GOES18"; val key = if (west) "GOES18" else "GOES16"
    val (ax, ay) = scanAngle(lat, lon, if (west) -137.0 else -75.0) ?: return null
    val x = (ax + if (west) 0.07 else 0.10136) / 5.6e-5; val y = (0.12824 - ay) / 5.6e-5
    val s = if (sector == "CONUS") null else SECTORS[key to sector] ?: return null
    val w = if (s == null) 2500.0 else 600.0; val h = if (s == null) 1500.0 else 600.0
    // The caption covers the bottom.
    return inside(x - (s?.x ?: 0), y - (s?.y ?: 0), 0.0..w, 0.0..h * 0.95, w, h)
}

/** The direction a GOES satellite above [above] looks in to see a place, in radians (GOES-R product guide, fixed grid). Null behind the horizon. */
private fun scanAngle(lat: Double, lon: Double, above: Double): Pair<Double, Double>? {
    val h = 42_164_160.0; val a = 6_378_137.0; val b = 6_356_752.31414
    val p = atan(b * b / (a * a) * tan(Math.toRadians(lat))); val d = Math.toRadians(lon - above)
    val r = b / sqrt(1 - (1 - b * b / (a * a)) * cos(p) * cos(p))
    val sx = h - r * cos(p) * cos(d); val sy = -r * cos(p) * sin(d); val sz = r * sin(p)
    if (h * (h - sx) < sy * sy + a * a / (b * b) * sz * sz) return null
    return asin(-sy / sqrt(sx * sx + sy * sy + sz * sz)) to atan(sz / sx)
}

/** The reply without the service's thanks and terms at the end. */
fun withoutFooter(body: String): String = Regex("""\n=====+\s*\n""").find(body)?.let { body.take(it.range.first) }?.trimEnd() ?: body
