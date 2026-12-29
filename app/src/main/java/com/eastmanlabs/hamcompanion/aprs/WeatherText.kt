package com.eastmanlabs.hamcompanion.aprs

import com.eastmanlabs.hamcompanion.geo.compassOf
import java.util.Locale
import kotlin.math.roundToInt

/** Plain-English weather, e.g. "62°F · wind NW 8 mph gusting 15 · rain 0.10 in last hour · 1013 mb · humidity 71%". */
fun weatherText(w: Weather): String = listOfNotNull(
    w.tempF?.let { "$it°F" },
    wind(w),
    w.rain1hIn?.let { "rain ${in2(it)} in last hour" }
        ?: w.rain24hIn?.let { "rain ${in2(it)} in last 24 h" }
        ?: w.rainMidnightIn?.let { "rain ${in2(it)} in since midnight" },
    w.pressureMb?.let { "${it.roundToInt()} mb" },
    w.humidityPct?.let { "humidity $it%" },
).joinToString(" · ")

private fun in2(x: Double) = String.format(Locale.US, "%.2f", x)

private fun wind(w: Weather): String? {
    val speed = w.windMph ?: return null
    if (speed == 0 && (w.gustMph ?: 0) == 0) return "wind calm"
    val dir = w.windDirDeg?.let { " " + compassOf(it.toDouble()) }.orEmpty()
    val gust = w.gustMph?.takeIf { it > speed }?.let { " gusting $it" }.orEmpty()
    return "wind$dir $speed mph$gust"
}
