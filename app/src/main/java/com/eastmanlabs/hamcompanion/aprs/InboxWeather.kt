package com.eastmanlabs.hamcompanion.aprs

/** Extracts explicitly labelled measurements from weather-bot text. Unknown text stays available in the original. */
fun inboxWeatherFields(sender: String, text: String): List<Pair<String, String>> {
    if (sender.uppercase().substringBefore('-') !in WeatherBot.entries.map { it.name }) return emptyList()
    val report = when (sender.uppercase().substringBefore('-')) {
        "WXNOW" -> return wxnowFields(text)
        "WXBOT" -> wxbotReport(text)
        "WXYO" -> wxyoReport(text)
        else -> null
    }
    if (report != null) return report
    fun match(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)
    val temp = match("""(?:temp(?:erature)?\s*[:=]?\s*)(-?\d{1,3}(?:\.\d+)?)\s*°?F\b""")
        ?: match("""(-?\d{1,3}(?:\.\d+)?)\s*°F\b""")
        ?: return emptyList() // a card with the temperature missing would hide most of the reply: show the text instead
    val wind = match("""wind\s*[:=]?\s*((?:N|NE|E|SE|S|SW|W|NW)\s+\d+(?:\.\d+)?\s*mph|\d+(?:\.\d+)?\s*mph|calm)\b""")
    val gust = match("""gust(?:s|ing)?\s*(?:to\s*)?[:=]?\s*(\d+(?:\.\d+)?)\s*mph\b""")
    val rain = match("""rain\s*[:=]?\s*(\d+(?:\.\d+)?\s*(?:inches|inch|in)\b(?:\s+(?:in\s+)?(?:the\s+)?(?:last\s+hour|last\s+24\s+hours|since\s+midnight))?)""")
    val pressure = match("""(?:pressure|baro(?:meter)?)\s*[:=]?\s*(\d+(?:\.\d+)?)\s*(?:mb|hpa)\b""")
    val humidity = match("""(?:humidity|rh)\s*[:=]?\s*(\d{1,3})\s*%""")
    return listOfNotNull(
        temp?.let { "Temperature" to "$it°F" },
        wind?.let { "Wind" to it.replace(Regex("""\b(NW|NE|SW|SE|N|E|S|W)\b""", RegexOption.IGNORE_CASE)) { d ->
            mapOf("N" to "North", "NE" to "Northeast", "E" to "East", "SE" to "Southeast", "S" to "South",
                "SW" to "Southwest", "W" to "West", "NW" to "Northwest")[d.value.uppercase()] ?: d.value
        } },
        gust?.let { "Gusts" to "$it mph" },
        rain?.let { "Rain" to it.replace(Regex("""\bin\b""", RegexOption.IGNORE_CASE), "inches") },
        pressure?.let { "Pressure" to "$it millibars" },
        humidity?.takeIf { it.toInt() <= 100 }?.let { "Humidity" to "$it%" },
    )
}


private val WXBOT_NOW = Regex("""^Currently at (.+), ?Temp:(-?\d+) wind:(\d+)@(\d+)(?: ?g(\d+))?, ?(.+)$""")
private val WXBOT_FORECAST = Regex("""^(.+? [A-Z]{2})\. (?:(.+), )?([^,]+),(.+?)(?: (\d+)%)? ?(Low|High) (-?\d+)$""")
private val CHANCE = Regex("""^(Slight Chance|Chance) (of )?""", RegexOption.IGNORE_CASE)

/** WXBOT relays the US National Weather Service point forecast: Fahrenheit and mph. */
private fun wxbotReport(text: String): List<Pair<String, String>>? {
    WXBOT_NOW.find(text)?.destructured?.let { (place, temp, dir, speed, gust, sky) ->
        return listOf("Now at" to place, "Sky" to sky.sentence(), "Temperature" to "$temp°F",
            "Wind" to windText(dir.toDouble(), speed.toDouble(), gust.toDoubleOrNull()))
    }
    return WXBOT_FORECAST.find(text)?.destructured?.let { (place, alert, period, sky, chance, lowHigh, temp) ->
        listOfNotNull(
            "Forecast for" to place,
            period to if (chance.isEmpty()) sky.sentence() else "${sky.replace(CHANCE, "").sentence()}, $chance% chance",
            lowHigh to "$temp°F",
            alert.takeIf { it.isNotEmpty() }?.let { "Alert" to it },
        )
    }
}

private val WXYO_MAIN = Regex("""^(.+?) T:(-?[\d.]+)C,? ?(?:Tmin (-?[\d. ]+?),Tmax (-?[\d.]+),)?W(\d+)@([\d.]+),H(\d+),P(\d+)hPa,rain ?([\d.]*) ?mm,(?:snow ?([\d.]*) ?mm,)? ?clouds? ?(\d+) ?%""")
private val WXYO_WHEN = Regex("""^(.+) in (?:h|\d+ ?h|(\d{4}-\d\d-\d\d \d\d:\d\d:\d\d)) (.+)$""")
private val PLACE_THEN_SKY = Regex("""^(.*\p{Lu}\S*) (\p{Ll}[\p{Ll}/ ]*)$""")
private val WXYO_CWOP = Regex("""^(\S+) (-?\d+), ?wind:(\d+)@(\d+)(?: ?g(\d+))?, ?([\d.]+)mbar, ?rh:(\d+)%, ?rain:(.+)$""")
private const val MPH_PER_MPS = 2.23694

/** WXYO relays OpenWeather (Celsius, m/s, UTC) or, for "cwop", the nearest home weather station. */
private fun wxyoReport(text: String): List<Pair<String, String>>? {
    WXYO_CWOP.find(text)?.destructured?.let { (station, temp, dir, speed, gust, pressure, humidity, rain) ->
        // WXYO converts this wind to mph twice. On 2026-12-28 the station sent 9 gusting 14 and WXYO said 20 gusting 31.
        val wind = windText(dir.toDouble(), speed.toDouble() / MPH_PER_MPS, gust.toDoubleOrNull()?.div(MPH_PER_MPS))
        val sent = speed + if (gust.isEmpty()) "" else " and $gust"
        return listOf("Station" to station, "Temperature" to "$temp°F",
            "Wind" to if (speed.toInt() == 0) wind else "$wind (WXYO said $sent, which it overstates)",
            "Humidity" to "$humidity%", "Pressure" to "$pressure millibars", "Rain" to rain.sentence())
    }
    val g = WXYO_MAIN.find(text)?.groupValues ?: return null
    val ahead = WXYO_WHEN.find(g[1])?.groupValues
    val (place, sky) = if (ahead != null) ahead[1] to ahead[3]
        else PLACE_THEN_SKY.find(g[1])?.destructured?.let { (p, s) -> p to s } ?: (g[1] to "")
    fun amount(mm: String) = mm.toDoubleOrNull()?.let { if (it == 0.0) "None" else "%.2f inches".format(java.util.Locale.US, it / 25.4) }
    return listOfNotNull(
        (if (ahead == null) "Now at" else "Forecast for") to place,
        ahead?.get(2)?.takeIf { it.isNotEmpty() }?.let { "Time" to localTime(it) },
        sky.takeIf { it.isNotEmpty() }?.let { "Sky" to "${it.sentence()}, ${g[11]}% cloud cover" },
        "Temperature" to fahrenheit(g[2]),
        // A split between the digits of a number can be rejoined with a space in it.
        g[3].replace(" ", "").toDoubleOrNull()?.let { "Low and high" to "${fahrenheit(it.toString())} to ${fahrenheit(g[4])}" },
        "Wind" to windText(g[5].toDouble(), g[6].toDouble() * MPH_PER_MPS, null),
        "Humidity" to "${g[7]}%",
        "Pressure" to "${g[8]} millibars",
        amount(g[9])?.let { "Rain" to it },
        amount(g[10])?.takeIf { it != "None" }?.let { "Snow" to it },
    )
}

private fun fahrenheit(c: String) = "${Math.round(c.toDouble() * 9 / 5 + 32)}°F"
private fun String.sentence() = trim().lowercase().replaceFirstChar { it.uppercase() }

private fun localTime(utc: String): String = java.time.LocalDateTime.parse(utc.replace(' ', 'T')).atOffset(java.time.ZoneOffset.UTC)
    .atZoneSameInstant(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("EEE h:mm a", java.util.Locale.US))

private val DIRECTIONS = mapOf("N" to "north", "NE" to "northeast", "E" to "east", "SE" to "southeast",
    "S" to "south", "SW" to "southwest", "W" to "west", "NW" to "northwest")

private fun windText(deg: Double, mph: Double, gust: Double?): String {
    val speed = Math.round(mph)
    if (speed == 0L && (gust ?: 0.0) < 0.5) return "Calm"
    val from = com.eastmanlabs.hamcompanion.geo.compassOf(deg).let { DIRECTIONS[it] ?: it }
    return "$speed mph from the $from" + (gust?.let { ", gusts to ${Math.round(it)}" } ?: "")
}

private val WXNOW_OBS = Regex("""^(\S+) (\d\d/\d\d) (\d\d:\d\d) ([\d.]+)km ([NSEW]{1,3}) (-?\d+)F (\d+)% ([\d.]+)mbar""")
private val WXNOW_WIND = Regex("""Wind (\d+)@(\d+)""")
private val WXNOW_RAIN1 = Regex("""Rain1h ([\d.]+)""")
private val WXNOW_RAIN24 = Regex("""Rain24h ([\d.]+)""")

/** WXNOW's two lines per station (observation, then wind/rain); times are UTC, wind mph, rain inches. */
private fun wxnowFields(text: String): List<Pair<String, String>> {
    val o = WXNOW_OBS.find(text)?.groupValues
    val w = WXNOW_WIND.find(text)?.groupValues
    val r1 = WXNOW_RAIN1.find(text)?.groupValues?.get(1)
    val r24 = WXNOW_RAIN24.find(text)?.groupValues?.get(1)
    if (text.startsWith("Unable to find location"))
        return listOf("No report" to "WXNOW has no position for you. Send a position beacon, then ask again.")
    if (o == null && w == null) return emptyList()
    return listOfNotNull(
        o?.let { "Station" to "${it[1]}, ${"%.1f".format(java.util.Locale.US, it[4].toDouble())} km ${it[5]}" },
        o?.let { "Observed" to "${it[2]} ${it[3]} UTC" },
        o?.let { "Temperature" to "${it[6]}°F" },
        o?.let { "Humidity" to "${it[7]}%" },
        o?.let { "Pressure" to "${it[8]} millibars" },
        w?.let { "Wind" to windText(it[1].toDouble(), it[2].toDouble(), null) },
        if (r1 != null || r24 != null) "Rain" to listOfNotNull(r1?.let { "$it in last hour" }, r24?.let { "$it in last 24 h" }).joinToString(", ") else null,
    )
}

/** WXNOW answers each station in two messages; shows them as one (observation first). [newestFirst] in and out. */
fun joinWxnowPairs(newestFirst: List<InboxMessage>): List<InboxMessage> {
    val out = mutableListOf<InboxMessage>()
    for (m in newestFirst) {
        val prev = out.lastOrNull()
        val station = m.text.substringBefore(' ')
        if (prev != null && m.from.uppercase().startsWith("WXNOW") && prev.from == m.from && prev.text.substringBefore(' ') == station &&
            prev.at - m.at in 0..60_000 && " · " !in prev.text) {
            val (obs, wind) = if (WXNOW_WIND.containsMatchIn(prev.text)) m to prev else prev to m
            out[out.lastIndex] = prev.copy(text = obs.text + " · " + wind.text.removePrefix("$station ").trim())
        } else out += m
    }
    return out
}
