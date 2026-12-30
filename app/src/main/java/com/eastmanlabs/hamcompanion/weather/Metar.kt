package com.eastmanlabs.hamcompanion.weather

import com.eastmanlabs.hamcompanion.geo.compassOf
import java.time.Instant
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.exp
import kotlin.math.roundToInt

/** An airport weather report (METAR), taken apart. What a station didn't send is null or empty. */
class Metar(
    val station: String, val at: Instant,
    /** Where the wind comes from in degrees; null when it has no steady direction. */
    val windFrom: Int?, val windMph: Double?, val gustMph: Double?, val windVaries: String?,
    val visibility: String?, private val miles: Double?,
    /** Rain, fog and so on, in words. */
    val weather: List<String>,
    val sky: List<String>, private val ceiling: Int?,
    val celsius: Double?, val dewCelsius: Double?, val inches: Double?,
    /** Label and words, for what came after the main part. */
    val more: List<Pair<String, String>>,
    /** Parts the app doesn't know, as sent. */
    val unknown: List<String>, val raw: String,
) {
    val humidity: Int? = if (celsius == null || dewCelsius == null) null else (100 * steam(dewCelsius) / steam(celsius)).roundToInt().coerceIn(1, 100)
    /** The US flying categories, from the lowest solid clouds and how far one can see. */
    val category: String? = if (miles == null) null else when {
        miles < 1 || ceiling != null && ceiling < 500 -> "LIFR (very low)"
        miles < 3 || ceiling != null && ceiling < 1000 -> "IFR (low)"
        miles <= 5 || ceiling != null && ceiling <= 3000 -> "MVFR (marginal)"
        else -> "VFR (clear enough to fly by sight)"
    }
    /** The one line that matters most: the weather if there is any, or else the sky. */
    val headline: String? = weather.joinToString(", ").ifEmpty { sky.lastOrNull()?.substringBefore(" at ") }?.takeIf { it.isNotEmpty() }?.capital()
}

/** How much water air can hold at [c] degrees, against 0 degrees. */
private fun steam(c: Double) = exp(17.625 * c / (243.04 + c))
private fun String.capital() = replaceFirstChar { it.uppercase() }
private fun num(n: Int) = String.format(Locale.US, "%,d", n)
internal fun fahrenheit(c: Double) = (c * 9 / 5 + 32).roundToInt()

private val START = Regex("""(?:^|\s)([A-Z][A-Z0-9]{3}) (\d{2})(\d{2})(\d{2})Z(?=\s|$)(.*)""", RegexOption.DOT_MATCHES_ALL)
private val WIND = Regex("""(\d{3}|VRB|///)P?(\d{2,3}|//)(?:GP?(\d{2,3}))?(KT|MPS|KMH)""")
private val WIND_VARIES = Regex("""(\d{3})V(\d{3})""")
private val MILES = Regex("""([MP])?(\d{1,2})?(?:(\d)/(\d{1,2}))?SM""")
private val METERS = Regex("""(\d{4})(?:NDV)?""")
private val RUNWAY = Regex("""R(\d{2}[LCR]?)/([MP])?(\d{4})(?:V([MP])?(\d{4}))?(FT)?/?([UDN])?""")
private val WEATHER = Regex("""(\+|-|VC|RE)?(MI|PR|BC|DR|BL|SH|TS|FZ)?((?:DZ|RA|SN|SG|IC|PL|GR|GS|UP|BR|FG|FU|VA|DU|SA|HZ|PY|PO|SQ|FC|SS|DS)*)""")
private val CLOUD = Regex("""(FEW|SCT|BKN|OVC|VV|///)(\d{3}|///)(CB|TCU|///)?""")
private val TEMP = Regex("""(M?\d{2}|//)/(M?\d{2}|//)?""")
private val PRESSURE = Regex("""([AQ])(\d{4})""")

private val FALLING = mapOf("DZ" to "drizzle", "RA" to "rain", "SN" to "snow", "SG" to "snow grains", "IC" to "ice crystals", "PL" to "ice pellets", "GR" to "hail", "GS" to "small hail",
    "UP" to "rain or snow of some kind")
private val IN_AIR = mapOf("BR" to "mist", "FG" to "fog", "FU" to "smoke", "VA" to "volcanic ash", "DU" to "dust", "SA" to "sand", "HZ" to "haze", "PY" to "spray", "PO" to "dust whirls", "SQ" to "squalls",
    "FC" to "funnel cloud", "SS" to "sandstorm", "DS" to "dust storm")

/** "-SHRA" to "light rain showers". Null when [code] isn't weather. */
internal fun weatherWords(code: String): String? {
    if (code == "+FC") return "tornado or waterspout"
    val (strength, kind, rest) = WEATHER.matchEntire(code)?.destructured ?: return null
    if (kind.isEmpty() && rest.isEmpty()) return null
    val parts = rest.chunked(2); val what = parts.map { FALLING[it] ?: IN_AIR.getValue(it) }.let { if (it.size < 2) it.joinToString("") else it.dropLast(1).joinToString(", ") + " and " + it.last() }
    val named = when (kind) {
        "" -> what
        "TS" -> if (what.isEmpty()) "thunderstorm" else "thunderstorm with " + (if (strength == "-") "light " else if (strength == "+") "heavy " else "") + what
        "SH" -> if (what.isEmpty()) "showers" else "$what showers"
        "FZ" -> "freezing $what"
        "MI" -> "shallow $what"
        "PR" -> "$what over part of the airport"
        "BC" -> "patches of $what"
        "DR" -> "low drifting $what"
        else -> "blowing $what"
    }
    return when (strength) { "VC" -> "$named nearby"; "RE" -> "recent $named"; "-" -> if (kind == "TS") named else "light $named"; "+" -> if (kind == "TS") named else "heavy $named"; else -> named }
}

private val COVER = mapOf("FEW" to "a few clouds", "SCT" to "scattered clouds", "BKN" to "mostly cloudy", "OVC" to "overcast")
private val CLEAR = mapOf("SKC" to "clear", "CLR" to "clear", "NSC" to "no low clouds", "NCD" to "no clouds seen", "CAVOK" to "no low clouds")
private val FRACTIONS = mapOf("1/2" to "½", "1/4" to "¼", "3/4" to "¾", "1/8" to "⅛", "3/8" to "⅜", "5/8" to "⅝", "7/8" to "⅞")
private val BROKEN = mapOf("RVRNO" to "runway visibility", "PWINO" to "rain and snow type", "PNO" to "rain amount", "FZRANO" to "freezing rain", "TSNO" to "lightning", "SLPNO" to "sea level pressure")

private fun celsius(s: String) = s.replace("M", "-").toDoubleOrNull()?.let { if (it == 0.0) 0.0 else it }
/** A sign digit and tenths of a degree: "1033" is -3.3. */
private fun tenths(s: String) = s.drop(1).toInt() / 10.0 * if (s[0] == '1') -1 else 1
private fun inches(hundredths: String) = hundredths.toInt().let { if (it == 0) "Less than 0.01 inch" else String.format(Locale.US, "%.2f inches", it / 100.0) }

/** [day] and time of a report, in the month that puts it closest before [now]. */
private fun time(day: Int, hour: Int, minute: Int, now: Instant): Instant? {
    val today = now.atOffset(ZoneOffset.UTC).truncatedTo(ChronoUnit.DAYS)
    // A report can be a few minutes ahead of a phone whose clock is slow.
    return (-1L..31L).firstNotNullOfOrNull { back -> today.minusDays(back).takeIf { it.dayOfMonth == day } }?.takeIf { hour < 24 && minute < 60 }?.plusHours(hour.toLong())?.plusMinutes(minute.toLong())?.toInstant()
}

/** Finds a METAR in [text] and reads it, or null when there is none. A forecast (TAF) starts the same way, and isn't one. */
fun parseMetar(text: String, now: Instant = Instant.now()): Metar? {
    val found = START.find(text.uppercase()) ?: return null
    val (station, day, hour, minute, rest) = found.destructured
    val words = rest.replace("=", " ").split(Regex("""\s+""")).filter { it.isNotEmpty() }
    if (words.firstOrNull()?.matches(Regex("""\d{4}/\d{4}""")) == true || Regex("""\bTAF\b""").containsMatchIn(text.uppercase().substring(0, found.range.first + 1))) return null
    val at = time(day.toInt(), hour.toInt(), minute.toInt(), now) ?: return null
    val main = words.takeWhile { it != "RMK" }.toMutableList(); val remarks = words.drop(main.size + 1)
    var from: Int? = null; var mph: Double? = null; var gust: Double? = null; var varies: String? = null
    var seen: String? = null; var miles: Double? = null; var ceiling: Int? = null; var temp: Double? = null; var dew: Double? = null; var inches: Double? = null
    val weather = ArrayList<String>(); val sky = ArrayList<String>(); val more = ArrayList<Pair<String, String>>(); val unknown = ArrayList<String>()
    var i = 0
    while (i < main.size) {
        val w = main[i++]
        if (w == "AUTO" || w == "COR" || w == "METAR" || w == "SPECI" || w.matches(Regex("CC[A-Z]"))) continue
        if (w == "NIL") return null
        if (w == "NOSIG") { more += "Next 2 hours" to "No big change expected"; continue }
        if (w == "TEMPO" || w == "BECMG") { unknown += main.subList(i - 1, main.size).joinToString(" "); break }
        if (w == "CAVOK") { seen = "6 miles or more"; miles = 6.2; sky += CLEAR.getValue(w); continue }
        CLEAR[w]?.let { sky += it; continue }
        WIND.matchEntire(w)?.destructured?.let { (d, s, g, unit) ->
            val k = when (unit) { "KT" -> 1.15078; "MPS" -> 2.23694; else -> 0.621371 }
            mph = s.toIntOrNull()?.times(k); from = d.toIntOrNull()?.takeIf { (mph ?: 0.0) > 0 }; gust = g.toIntOrNull()?.times(k)
        }?.let { continue }
        WIND_VARIES.matchEntire(w)?.destructured?.let { (a, b) -> varies = "between ${compassWord(a.toInt())} and ${compassWord(b.toInt())}" }?.let { continue }
        // "1 1/2SM" is two words.
        val whole = w.takeIf { it.length == 1 && it[0].isDigit() && main.getOrNull(i)?.matches(Regex("""\d/\d{1,2}SM""")) == true }
        MILES.matchEntire(if (whole != null) main[i] else w)?.takeIf { it.value != "SM" }?.destructured?.let { (edge, n, a, b) ->
            if (whole != null) i++
            val full = (whole ?: n).toIntOrNull() ?: 0; val part = if (a.isEmpty()) 0.0 else a.toDouble() / b.toDouble()
            miles = full + part
            val words1 = (if (full > 0) "$full" else "") + (if (a.isEmpty()) "" else FRACTIONS["$a/$b"] ?: "${if (full > 0) " " else ""}$a/$b")
            seen = (when { edge == "M" -> "Less than "; edge == "P" -> "More than "; else -> "" }) + words1 + (if (miles!! <= 1.0) " mile" else " miles") + if (full >= 10 && edge.isEmpty()) " or more" else ""
        }?.let { continue }
        METERS.matchEntire(w)?.takeIf { seen == null }?.let { m ->
            val n = m.groupValues[1].toInt(); miles = n / 1609.344
            seen = if (n == 9999) { miles = 6.2; "6 miles or more" } else if (n < 1600) "${num((n * 3.28084 / 100).roundToInt() * 100)} feet" else String.format(Locale.US, "%.1f miles", miles)
        }?.let { continue }
        RUNWAY.matchEntire(w)?.destructured?.let { (name, e1, a, e2, b, feet, trend) ->
            fun far(e: String, n: String) = (if (e == "M") "less than " else if (e == "P") "more than " else "") + num(if (feet.isEmpty()) (n.toInt() * 3.28084 / 100).roundToInt() * 100 else n.toInt())
            more += "Runway $name" to "Can see ${far(e1, a)}${if (b.isEmpty()) "" else " to ${far(e2, b)}"} feet" + when (trend) { "U" -> ", getting better"; "D" -> ", getting worse"; else -> "" }
        }?.let { continue }
        CLOUD.matchEntire(w)?.destructured?.let { (cover, height, type) ->
            val feet = height.toIntOrNull()?.times(100)
            if (cover in listOf("BKN", "OVC", "VV") && feet != null) ceiling = minOf(ceiling ?: feet, feet)
            val storm = when (type) { "CB" -> " (thunderstorm clouds)"; "TCU" -> " (tall storm-building clouds)"; else -> "" }
            if (cover == "VV") sky += "sky hidden" + (feet?.let { ", can see up ${num(it)} ft" } ?: "")
            else if (cover != "///") sky += COVER.getValue(cover) + (feet?.let { " at " + if (it == 0) "the ground" else "${num(it)} ft" } ?: " below the airport's height") + storm
            else if (storm.isNotEmpty()) sky += "clouds$storm"
        }?.let { continue }
        TEMP.matchEntire(w)?.destructured?.let { (t, d) -> temp = celsius(t); dew = celsius(d) }?.let { continue }
        PRESSURE.matchEntire(w)?.destructured?.let { (unit, n) -> inches = if (unit == "A") n.toInt() / 100.0 else n.toInt() / 33.8639 }?.let { continue }
        weatherWords(w)?.let { weather += it; continue }
        if (!w.all { it == '/' }) unknown += w
    }
    readRemarks(remarks, at, if (weather.any { "snow" in it }) "Rain and melted snow" else "Rain", more, unknown) { t, d -> temp = t; if (d != null) dew = d }
    // A callsign, a time and nothing else is no report.
    if (mph == null && temp == null && inches == null && sky.isEmpty()) return null
    return Metar(station, at, from, mph, gust, varies, seen, miles, weather, sky, ceiling, temp, dew, inches, more, unknown, found.value.trim())
}

internal fun compassWord(d: Int) = mapOf("N" to "north", "NE" to "northeast", "E" to "east", "SE" to "southeast", "S" to "south", "SW" to "southwest", "W" to "west", "NW" to "northwest").getValue(compassOf(d.toDouble()))

/** "05" or "1805" as minutes past the hour or a UTC time. */
private fun past(t: String) = if (t.length == 2) "${t.toInt()} min past the hour" else "${t.take(2)}:${t.takeLast(2)} UTC"

private fun readRemarks(words: List<String>, at: Instant, rain: String, more: MutableList<Pair<String, String>>, unknown: MutableList<String>, exact: (Double, Double?) -> Unit) {
    val broken = ArrayList<String>(); val odd = ArrayList<String>(); var i = 0
    // Reports go out a few minutes before the hour they are for.
    val hour = at.plusSeconds(1800).atOffset(ZoneOffset.UTC).hour
    while (i < words.size) {
        val w = words[i++]; val next = words.getOrNull(i)
        fun m(p: String) = Regex(p).matchEntire(w)?.groupValues
        val peak = if (w == "PK" && next == "WND") words.getOrNull(i + 1)?.let { Regex("""(\d{3})(\d{2,3})/(\d{2}|\d{4})""").matchEntire(it)?.groupValues } else null
        when {
            w == "AO1" || w == "A01" || w == "AO2" || w == "AO2A" -> {}
            m("""SLP\d{3}""") != null -> {} // the same as the pressure above, to a hair
            w in BROKEN -> broken += BROKEN.getValue(w)
            w == "$" -> more += "Station" to "Needs maintenance"
            m("""T[01]\d{3}([01]\d{3})?""") != null -> exact(tenths(w.substring(1, 5)), if (w.length > 5) tenths(w.substring(5)) else null)
            m("""P\d{4}""") != null -> more += "$rain, last hour" to inches(w.drop(1))
            m("""6\d{4}""") != null -> more += "$rain, last ${if (hour % 6 == 0) 6 else 3} hours" to inches(w.drop(1))
            m("""7\d{4}""") != null -> more += "$rain, last 24 hours" to inches(w.drop(1))
            m("""4/\d{3}""") != null -> more += "Snow on the ground" to w.drop(2).toInt().let { if (it == 1) "1 inch" else "$it inches" }
            m("""1[01]\d{3}""") != null -> more += "High, last 6 hours" to "${fahrenheit(tenths(w.drop(1)))}°F"
            m("""2[01]\d{3}""") != null -> more += "Low, last 6 hours" to "${fahrenheit(tenths(w.drop(1)))}°F"
            m("""4[01]\d{3}[01]\d{3}""") != null -> more += "High and low, 24 hours" to "${fahrenheit(tenths(w.substring(1, 5)))}°F and ${fahrenheit(tenths(w.substring(5)))}°F"
            m("""5[0-8]\d{3}""") != null -> more += "Pressure, last 3 hours" to w.drop(2).toInt().let { n -> if (n == 0) "Steady" else (if (w[1] in '0'..'3') "Up" else "Down") + String.format(Locale.US, " %.1f millibars", n / 10.0) }
            w == "PRESRR" -> more += "Pressure" to "Rising fast"
            w == "PRESFR" -> more += "Pressure" to "Falling fast"
            peak != null -> { i += 2; more += "Strongest gust" to "${(peak[2].toInt() * 1.15078).roundToInt()} mph from the ${compassWord(peak[1].toInt())}, ${past(peak[3])}" }
            w == "WSHFT" && next?.matches(Regex("""\d{2}|\d{4}""")) == true -> { i++; more += "Wind changed direction" to past(next).capital(); if (words.getOrNull(i) == "FROPA") { i++; more += "Front" to "Passed through" } }
            m("""(?:[A-Z]{2}|[A-Z]{4}|[A-Z]{6})(?:[BE](?:\d{4}|\d{2}))+(?:[A-Z]{2,6}(?:[BE](?:\d{4}|\d{2}))+)*""") != null && startsAndEnds(w).isNotEmpty() -> more += startsAndEnds(w)
            w in OFTEN && next?.startsWith("LTG") == true -> {} // said below
            w.startsWith("LTG") -> { val (n, place) = where(words, i); val often = OFTEN[words.getOrNull(i - 2)]; i += n; more += "Lightning" to listOfNotNull(often, place).joinToString(", ").ifEmpty { "Seen" }.capital() }
            w == "ACSL" || w == "VIRGA" -> { val (n, place) = where(words, i); i += n; more += (if (w == "ACSL") "Mountain wave clouds" else "Rain that dries up in the air") to (place ?: "Seen").capital() }
            w == "CIG" && next?.matches(Regex("""\d{3}(V\d{3})?""")) == true -> {
                i++; val runway = words.getOrNull(i)?.takeIf { it.matches(Regex("""RWY\d{2}[LCR]?""")) }?.also { i++ }
                more += (if (runway != null) "Lowest solid clouds, runway ${runway.drop(3)}" else "Lowest solid clouds") to next.split("V").joinToString(" to ") { num(it.toInt() * 100) } + " ft"
            }
            else -> odd += w
        }
    }
    if (broken.isNotEmpty()) more += "Not reported here" to broken.joinToString(", ")
    if (odd.isNotEmpty()) unknown += odd.joinToString(" ")
}

private val OFTEN = mapOf("OCNL" to "now and then", "FRQ" to "often", "CONS" to "all the time")
private val PLACE = mapOf("DSNT" to "far off", "VC" to "nearby", "OHD" to "overhead", "ALQDS" to "all around", "AND" to "and")
private val DIRECTIONS = Regex("""(?:N|NE|E|SE|S|SW|W|NW)(?:-(?:N|NE|E|SE|S|SW|W|NW))*""")
private val COMPASS = (0..315 step 45).associateBy({ compassOf(it.toDouble()) }, ::compassWord)

/** "DSNT SW-NW" after word [from]: how many words it takes, and what they say. */
private fun where(words: List<String>, from: Int): Pair<Int, String?> {
    val l = words.drop(from).takeWhile { it in PLACE || it.matches(DIRECTIONS) }
    return l.size to l.joinToString(" ") { w -> PLACE[w] ?: ("in the " + w.split("-").joinToString(" to ") { COMPASS.getValue(it) }) }.ifEmpty { null }
}

/** "RAB05E30SNB20": when rain and snow began and ended. Empty when a part of it isn't weather. */
private fun startsAndEnds(w: String): List<Pair<String, String>> {
    return Regex("""([A-Z]+?)((?:[BE](?:\d{4}|\d{2}))+)""").findAll(w).toList().map { f ->
        val what = weatherWords(f.groupValues[1]) ?: return emptyList()
        what.capital() to Regex("""([BE])(\d+)""").findAll(f.groupValues[2]).joinToString(", ") { (if (it.groupValues[1] == "B") "began " else "ended ") + past(it.groupValues[2]) }.capital()
    }
}
