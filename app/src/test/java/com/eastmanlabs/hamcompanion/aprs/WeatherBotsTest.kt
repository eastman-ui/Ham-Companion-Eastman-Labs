package com.eastmanlabs.hamcompanion.aprs

import org.junit.Assert.*
import org.junit.Test

class WeatherBotsTest {
    @Test fun requestsUseServiceSpecificFormats() {
        assertEquals("34.0000/-118.0000 current", botWeatherQuery(WeatherBot.WXBOT, "34.0000/-118.0000", "current", 3))
        assertEquals("KN20ZZ full", botWeatherQuery(WeatherBot.WXYO, "KN20ZZ", "full", 3))
        assertEquals("n 3", botWeatherQuery(WeatherBot.WXNOW, "", "", 3))
        assertEquals("icao KJFK metar", botWeatherQuery(WeatherBot.MPAD, "icao KJFK", "metar", 3))
    }
    @Test fun mpadKeywordsDropCoordinates() {
        assertEquals("metar", botWeatherQuery(WeatherBot.MPAD, "34.0000/-118.0000", "metar", 3))
        assertEquals("34.0000/-118.0000", botWeatherQuery(WeatherBot.MPAD, "34.0000/-118.0000", "", 3))
        assertEquals("taf", botWeatherQuery(WeatherBot.MPAD, "", "taf", 3))
    }
    @Test fun beaconNoteOnlyWhenTheServiceLooksYouUp() {
        assertTrue(needsBeacon(WeatherBot.WXNOW, "n 3")); assertTrue(needsBeacon(WeatherBot.MPAD, "metar"))
        assertFalse(needsBeacon(WeatherBot.MPAD, "icao KJFK metar")); assertFalse(needsBeacon(WeatherBot.WXBOT, "34.0/-118.0 today"))
    }
    @Test fun wxyoDoesNotOfferMetar() = assertFalse("metar" in weatherWords(WeatherBot.WXYO))
    @Test fun refusesInvalidMessages() {
        assertNull(botWeatherQuery(WeatherBot.MPAD, " ", "", 3))
        assertNull(botWeatherQuery(WeatherBot.MPAD, "wx\nother", "", 3))
        assertNull(botWeatherQuery(WeatherBot.WXNOW, "", "", 0))
        assertNull(botWeatherQuery(WeatherBot.WXYO, "x".repeat(68), "full", 3))
    }
}
