package com.eastmanlabs.hamcompanion.aprs

// NWS is not here: on APRS it only sends outbound alerts and answers no requests (aprs-is.net/WX).
enum class WeatherBot { WXBOT, WXYO, WXNOW, MPAD }

/** The words each service answers, checked over APRS-IS 2026-12-28. WXYO acknowledges "metar" but never replies to it. */
fun weatherWords(bot: WeatherBot): List<String> = when (bot) {
    WeatherBot.WXBOT -> WEATHER_WHEN
    WeatherBot.WXYO -> listOf("brief", "full", "current", "cwop")
    WeatherBot.WXNOW -> emptyList()
    WeatherBot.MPAD -> listOf("", "metar", "taf", "cwop")
}

/** These look up the sender's last beacon (WXNOW always, MPAD for a keyword on its own) and take no coordinates. */
fun needsBeacon(bot: WeatherBot, query: String?) = bot == WeatherBot.WXNOW || bot == WeatherBot.MPAD && query in weatherWords(bot)

private val LAT_LON = Regex("""-?\d+(\.\d+)?/-?\d+(\.\d+)?""")

fun botWeatherQuery(bot: WeatherBot, input: String, whenWord: String, count: Int): String? {
    val value = input.trim()
    if (value.any { it in "\r\n|~{" } || count !in 1..9) return null
    val text = when (bot) {
        WeatherBot.WXBOT -> if (value.isEmpty()) return null else (value + " " + whenWord).trim()
        WeatherBot.WXYO -> if (value.isEmpty()) return null else (value + " " + whenWord).trim()
        WeatherBot.WXNOW -> "n " + count
        WeatherBot.MPAD -> if (whenWord.isNotEmpty() && value.matches(LAT_LON)) whenWord else (value + " " + whenWord).trim()
    }
    return text.takeIf { it.length in 1..67 }
}
