package com.eastmanlabs.hamcompanion.aprs

import org.junit.Assert.assertEquals
import org.junit.Test

class WeatherTextTest {
    @Test fun fullLine() = assertEquals(
        "62°F · wind NW 8 mph gusting 15 · rain 0.10 in last hour · 1013 mb · humidity 71%",
        weatherText(Weather(windDirDeg = 315, windMph = 8, gustMph = 15, tempF = 62, rain1hIn = 0.10, pressureMb = 1013.2, humidityPct = 71)),
    )
    @Test fun onlyPresentFields() = assertEquals("62°F", weatherText(Weather(tempF = 62)))
    @Test fun calmNoGust() = assertEquals("wind calm", weatherText(Weather(windDirDeg = 0, windMph = 0, gustMph = 0)))
    @Test fun windNoGust() = assertEquals("wind S 12 mph", weatherText(Weather(windDirDeg = 180, windMph = 12)))
    @Test fun negativeTemp() = assertEquals("-5°F", weatherText(Weather(tempF = -5)))
    @Test fun rainFallsBackTo24h() = assertEquals("rain 0.40 in last 24 h", weatherText(Weather(rain24hIn = 0.4)))
    @Test fun rainFallsBackToMidnight() = assertEquals("rain 0.40 in since midnight", weatherText(Weather(rainMidnightIn = 0.4)))
    @Test fun nothing() = assertEquals("", weatherText(Weather()))
}
