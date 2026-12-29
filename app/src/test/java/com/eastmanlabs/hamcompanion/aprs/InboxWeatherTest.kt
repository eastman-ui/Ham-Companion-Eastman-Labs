package com.eastmanlabs.hamcompanion.aprs

import org.junit.Assert.assertEquals
import org.junit.Test

class InboxWeatherTest {
    @Test fun extractsOnlyExplicitFieldsFromBots() {
        val fields = inboxWeatherFields("WXBOT", "Temp 62F Wind NW 8mph Gust 15mph Pressure 1013mb Humidity 71%")
        assertEquals(listOf("Temperature" to "62°F", "Wind" to "Northwest 8mph", "Gusts" to "15 mph",
            "Pressure" to "1013 millibars", "Humidity" to "71%"), fields)
    }
    @Test fun unknownSenderOrUnrecognizedTextStaysPlain() {
        assertEquals(emptyList<Pair<String, String>>(), inboxWeatherFields("N0CALL", "Temp 62F"))
        assertEquals(emptyList<Pair<String, String>>(), inboxWeatherFields("WXBOT", "Forecast unavailable"))
    }

    private fun msg(text: String, at: Long, from: String = "WXNOW") = InboxMessage(from = from, to = "N0CALL-7", text = text, msgId = null, at = at)

    @Test fun wxnowPairsBecomeOneCardPerStation() {
        val newestFirst = listOf(
            msg("KE8WAY Wind 205@17 Rain1h 0.05 Rain24h 0.26", 2_000),
            msg("KE8WAY 12/23 16:35 35.61km ESE 50F 92% 1003.7mbar", 0),
            msg("W8AN Wind 192@11 Rain1h 0.0 Rain24h 0.19", -60_000),
        )
        val joined = joinWxnowPairs(newestFirst)
        assertEquals(2, joined.size)
        assertEquals("KE8WAY 12/23 16:35 35.61km ESE 50F 92% 1003.7mbar · Wind 205@17 Rain1h 0.05 Rain24h 0.26", joined[0].text)
        assertEquals(2_000L, joined[0].at)
        assertEquals("W8AN Wind 192@11 Rain1h 0.0 Rain24h 0.19", joined[1].text)
    }

    @Test fun wxnowDecoded() {
        assertEquals(listOf(
            "Station" to "KE8WAY, 35.6 km ESE",
            "Observed" to "12/23 16:35 UTC",
            "Temperature" to "50°F",
            "Humidity" to "92%",
            "Pressure" to "1003.7 millibars",
            "Wind" to "17 mph from the southwest",
            "Rain" to "0.05 in last hour, 0.26 in last 24 h",
        ), inboxWeatherFields("WXNOW", "KE8WAY 12/23 16:35 35.61km ESE 50F 92% 1003.7mbar · Wind 205@17 Rain1h 0.05 Rain24h 0.26"))
    }

    // Real replies of 2026-12-28, in the parts they arrived in.
    private fun report(bot: String, vararg parts: String): String {
        val newestFirst = parts.mapIndexed { i, p -> msg(p, i * 5_000L, bot) }.reversed()
        val one = joinSplitMessages(newestFirst).single()
        return inboxWeatherFields(bot, one.text).joinToString("\n") { (a, b) -> "$a: $b" }
    }

    @Test fun wxbotNow() = assertEquals("""
        Now at: Long Beach, Long Beach Airport
        Sky: Partly cloudy
        Temperature: 63°F
        Wind: 3 mph from the southwest""".trimIndent(),
        report("WXBOT", "Currently at Long Beach, Long Beach Airport, Temp:63 wind:240@3,par", "tly cloudy"))

    @Test fun wxbotForecast() {
        assertEquals("""
            Forecast for: 4 Miles ESE Rolling Hills CA
            Tonight: Rain, 90% chance
            Low: 52°F
            Alert: High Surf Advisory""".trimIndent(),
            report("WXBOT", "4 Miles ESE Rolling Hills CA. High Surf Advisory, Tonight,Rain 90%", "Low 52"))
        assertEquals("""
            Forecast for: 4 Miles ESE Rolling Hills CA
            Tuesday: Rain, 30% chance
            High: 63°F
            Alert: High Surf Advisory""".trimIndent(),
            report("WXBOT", "4 Miles ESE Rolling Hills CA. High Surf Advisory, Tuesday,Chance Ra", "in 30% High 63"))
        assertEquals("Forecast for: Reno NV\nTuesday: Mostly sunny\nHigh: 41°F", report("WXBOT", "Reno NV. Tuesday,Mostly Sunny High 41"))
    }

    @Test fun wxyoForecasts() {
        val zone = java.util.TimeZone.getDefault()
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("America/Los_Angeles"))
        try {
            assertEquals("""
                Forecast for: San Pedro
                Sky: Scattered clouds, 41% cloud cover
                Temperature: 61°F
                Wind: 5 mph from the southwest
                Humidity: 76%
                Pressure: 1010 millibars
                Rain: None""".trimIndent(),
                report("WXYO", "San Pedro in h scattered clouds T:16.19C,W244@2.28,H76,P1010hPa,rai", "n 0mm,clouds 41 %"))
            assertEquals("""
                Forecast for: San Pedro
                Time: Mon 10:00 PM
                Sky: Scattered clouds, 41% cloud cover
                Temperature: 61°F
                Low and high: 60°F to 61°F
                Wind: 5 mph from the southwest
                Humidity: 76%
                Pressure: 1010 millibars
                Rain: None""".trimIndent(),
                report("WXYO", "San Pedro in 2026-12-29 06:00:00 scattered clouds T:16.19C Tmin 15.",
                    "38,Tmax 16.19,W244@2.28,H76,P1010hPa,rain 0mm,snow 0mm,clouds 41 %"))
        } finally { java.util.TimeZone.setDefault(zone) }
    }

    @Test fun wxyoNow() = assertEquals("""
        Now at: San Pedro
        Sky: Scattered clouds, 41% cloud cover
        Temperature: 61°F
        Wind: 5 mph from the southwest
        Humidity: 76%
        Pressure: 1010 millibars""".trimIndent(),
        report("WXYO", "San Pedro scattered clouds T:16.19C,W244@2.28,H76,P1010hPa,rain mm,", "cloud 41%"))

    /** The station itself (EW4077) reported 9 mph gusting 14 at that time. */
    @Test fun wxyoStationWindIsCorrected() = assertEquals("""
        Station: EW4077
        Temperature: 63°F
        Wind: 9 mph from the southwest, gusts to 14 (WXYO said 20 and 31, which it overstates)
        Humidity: 74%
        Pressure: 1010.8 millibars
        Rain: None""".trimIndent(),
        report("WXYO", "EW4077 63,wind:244@20 g31,1010.8mbar,rh:74%,rain:none"))

    @Test fun halfAReplyStaysAsSent() {
        assertEquals("", report("WXBOT", "Currently at Long Beach, Long Beach Airport, Temp:63 wind:240@3,par".take(50)))
        assertEquals("", report("WXYO", "San Pedro in h scattered clouds T:16.19C,W244@2.28,H76,P1010hPa,rai"))
    }
}
