package com.eastmanlabs.hamcompanion.weather

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MetarTest {
    @get:Rule val compose = createComposeRule()
    private val now = Instant.parse("2026-12-30T20:10:00Z")
    private fun read(s: String) = parseMetar(s, now)!!
    private fun Metar.said(label: String) = more.firstOrNull { it.first == label }?.second

    @Test fun rainyAirport() {
        val m = read("METAR KLAX 301853Z 10005KT 3/4SM R25L/2400V6000FT +RA BR SCT007 BKN012 OVC018 15/14 A3005 RMK AO2 RAB01 SLP174 P0011 T01500139")
        assertEquals("KLAX", m.station); assertEquals(Instant.parse("2026-12-30T18:53:00Z"), m.at)
        assertEquals("Heavy rain, mist", m.headline); assertEquals("¾ mile", m.visibility)
        assertEquals(listOf("scattered clouds at 700 ft", "mostly cloudy at 1,200 ft", "overcast at 1,800 ft"), m.sky)
        assertEquals(100, m.windFrom); assertEquals(5.75, m.windMph!!, 0.01); assertNull(m.gustMph)
        assertEquals("the exact ones", 13.9, m.dewCelsius!!, 0.0); assertEquals(93, m.humidity); assertEquals(30.05, m.inches!!, 0.001)
        assertEquals("Can see 2,400 to 6,000 feet", m.said("Runway 25L")); assertEquals("Began 1 min past the hour", m.said("Rain")); assertEquals("0.11 inches", m.said("Rain, last hour"))
        assertEquals("LIFR (very low)", m.category); assertTrue(m.unknown.toString(), m.unknown.isEmpty())
    }

    @Test fun visibilityForms() {
        assertEquals("1¾ miles", read("KLAX 301828Z 11006KT 1 3/4SM BKN007 14/13 A3005").visibility)
        assertEquals("Less than ¼ mile", read("KLAX 301828Z 11006KT M1/4SM FG VV002 14/13 A3005").visibility)
        assertEquals("10 miles or more", read("KLAX 301828Z 11006KT 10SM CLR 14/13 A3005").visibility)
        assertEquals("1 mile", read("KLAX 301828Z 11006KT 1SM BR 14/13 A3005").visibility)
        assertEquals("2,600 feet", read("EGLL 301820Z 21009KT 0800 FG OVC001 06/06 Q0995").visibility)
    }

    @Test fun abroadAndMetric() {
        val m = read("METAR EGLL 301850Z COR AUTO 22012G22KT 180V250 9999 NCD 06/M04 Q0996 NOSIG")
        assertEquals(25.3, m.gustMph!!, 0.1); assertEquals("between south and west", m.windVaries); assertEquals("6 miles or more", m.visibility)
        assertEquals(-4.0, m.dewCelsius!!, 0.0); assertEquals(29.41, m.inches!!, 0.01); assertEquals("No clouds seen", m.headline); assertEquals("No big change expected", m.said("Next 2 hours"))
        assertEquals(11.2, read("UUEE 301900Z 36005MPS CAVOK M10/M12 Q1030").windMph!!, 0.1)
        assertEquals(listOf("TEMPO 3000 SHRA"), read("LFPG 301900Z 24010KT 9999 BKN020 10/08 Q1001 TEMPO 3000 SHRA").unknown)
    }

    @Test fun windWithoutDirection() {
        val calm = read("KABQ 301952Z 00000KT 10SM CLR 09/M11 A3011"); assertNull(calm.windFrom); assertEquals(0.0, calm.windMph!!, 0.0); assertEquals("Clear", calm.headline)
        val m = read("KABQ 301952Z VRB03KT 10SM CLR 09/M11 A3011"); assertNull(m.windFrom); assertEquals(3.45, m.windMph!!, 0.01)
    }

    @Test fun weatherCodes() {
        for ((code, words) in mapOf("-SHRA" to "light rain showers", "TSRA" to "thunderstorm with rain", "+TSRAGR" to "thunderstorm with heavy rain and hail", "VCTS" to "thunderstorm nearby", "VCSH" to "showers nearby",
            "FZRA" to "freezing rain", "BLSN" to "blowing snow", "-RASN" to "light rain and snow", "BCFG" to "patches of fog", "+FC" to "tornado or waterspout", "FC" to "funnel cloud", "HZ" to "haze"))
            assertEquals(code, words, weatherWords(code))
        assertNull(weatherWords("")); assertNull(weatherWords("-")); assertNull(weatherWords("XX")); assertNull(weatherWords("CIG"))
    }

    @Test fun remarks() {
        val m = read("KDEN 301753Z 28030G45KT 10SM FEW080CB M03/M13 A2990 RMK AO2 PK WND 28052/1725 WSHFT 1705 FROPA SNB20E55 PRESRR SLP130 60013 70123 4/004 T10331128 10006 21044 400001050 53010 PNO TSNO ACSL DSNT W $")
        assertEquals("60 mph from the west, 17:25 UTC", m.said("Strongest gust")); assertEquals("17:05 UTC", m.said("Wind changed direction")); assertEquals("Passed through", m.said("Front"))
        assertEquals("Began 20 min past the hour, ended 55 min past the hour", m.said("Snow")); assertEquals("Rising fast", m.said("Pressure"))
        assertEquals("0.13 inches", m.said("Rain, last 6 hours")); assertEquals("1.23 inches", m.said("Rain, last 24 hours")); assertEquals("4 inches", m.said("Snow on the ground"))
        assertEquals(-3.3, m.celsius!!, 0.001); assertEquals("33°F", m.said("High, last 6 hours")); assertEquals("24°F", m.said("Low, last 6 hours")); assertEquals("32°F and 23°F", m.said("High and low, 24 hours"))
        assertEquals("Up 1.0 millibars", m.said("Pressure, last 3 hours")); assertEquals("rain amount, lightning", m.said("Not reported here")); assertEquals("Needs maintenance", m.said("Station"))
        assertEquals("a few clouds at 8,000 ft (thunderstorm clouds)", m.sky.single()); assertEquals("Far off in the west", m.said("Mountain wave clouds")); assertTrue(m.unknown.isEmpty())
        val l = read("KDEN 302053Z 28010KT 10SM -SN CLR 03/M13 A2990 RMK FRQ LTGICCG DSNT SW-NW CIG 007V012 VIRGA P0004 TS SE MOV NE")
        assertEquals("Often, far off in the southwest to northwest", l.said("Lightning")); assertEquals("700 to 1,200 ft", l.said("Lowest solid clouds")); assertEquals("Seen", l.said("Rain that dries up in the air"))
        assertEquals("0.04 inches", l.said("Rain and melted snow, last hour")); assertEquals(listOf("TS SE MOV NE"), l.unknown)
        assertEquals("1,400 ft", read("KLAX 301953Z 15008KT 9SM OVC039 16/14 A3001 RMK CIG 014 RWY24").said("Lowest solid clouds, runway 24"))
        assertEquals("0.02 inches", read("KDEN 302053Z 28010KT 10SM CLR 03/M13 A2990 RMK 60002").said("Rain, last 3 hours"))
    }

    @Test fun flyingCategories() {
        fun c(s: String) = read("KLAX 301953Z 15008KT $s 16/14 A3001").category?.substringBefore(' ')
        assertEquals("VFR", c("10SM BKN040")); assertEquals("MVFR", c("10SM BKN030")); assertEquals("MVFR", c("5SM CLR")); assertEquals("IFR", c("10SM OVC009")); assertEquals("IFR", c("2SM CLR")); assertEquals("LIFR", c("10SM OVC004"))
        assertEquals("thin clouds don't count", "VFR", c("10SM SCT004")); assertNull(c("CLR"))
    }

    @Test fun onlyRealReports() {
        assertNull(parseMetar("TAF KMCI 301720Z 3018/3118 17012KT P6SM FEW250", now)); assertNull(parseMetar("KMCI 301720Z 3018/3118 17012KT P6SM FEW250", now))
        assertNull(parseMetar("TAF AMD KMCI 301720Z 17012KT", now)); assertNull(parseMetar("See you at the net, 73", now)); assertNull(parseMetar("KMCI 301720Z see you there", now)); assertNull(parseMetar("KMCI 301720Z NIL", now)); assertNull(parseMetar("KMCI 319920Z 17012KT", now))
        // From a weather service over APRS, cut off by the message length.
        val m = read("KJFK 301951Z 31015G25KT 10SM FEW250 03/M10 A30"); assertEquals("KJFK", m.station); assertNull(m.inches); assertEquals(listOf("A30"), m.unknown)
    }

    @Test fun dayBelongsToTheLastMonth() {
        assertEquals(Instant.parse("2026-12-31T23:53:00Z"), parseMetar("KLAX 312353Z 15008KT 10SM CLR 16/14 A3001", Instant.parse("2027-01-01T00:10:00Z"))!!.at)
        assertEquals("phone's clock is slow", Instant.parse("2027-01-01T00:01:00Z"), parseMetar("KLAX 010001Z 15008KT 10SM CLR 16/14 A3001", Instant.parse("2026-12-31T23:59:00Z"))!!.at)
    }

    @Test fun codes() { assertEquals("KLAX", airportCode(" lax ")); assertEquals("EGLL", airportCode("egll")); assertNull(airportCode("LA")); assertNull(airportCode("1O2X")); assertNull(airportCode("K&A=")) }

    private val lax = """[{"icaoId":"KLAX","rawOb":"METAR KLAX 301953Z 15008KT 9SM FEW008 16/14 A3001","name":"Los Angeles Intl, CA, US"}]"""

    @Test fun asksOnceIn5Minutes() {
        var t = 0L; var asked = 0; var answer: String? = lax
        val s = MetarSource({ t }) { asked++; if (answer == "down") throw IOException() else answer }
        assertEquals("Los Angeles Intl, CA, US", s.report("KLAX")!!.name); s.report("KLAX"); assertEquals(1, asked)
        t = 300_001; answer = null; assertNull(s.report("KLAX")); assertEquals(2, asked)
        t = 700_000; answer = "down"; try { s.report("KLAX"); fail() } catch (_: IOException) {}
        answer = "<html>"; try { s.report("KLAX"); fail() } catch (_: IOException) {}
        answer = lax; assertNotNull("a failure isn't kept", s.report("KLAX"))
    }

    private fun at(code: String, lat: Double, lon: Double, raw: String = "METAR $code 301953Z 15008KT 9SM FEW008 16/14 A3001") = """{"icaoId":"$code","rawOb":"$raw","name":"Field $code, CA, US","lat":$lat,"lon":$lon}"""

    @Test fun nearestAirports() {
        val asked = ArrayList<String>()
        val s = MetarSource({ 0L }) { q -> asked += q; if (asked.size == 1) "[${at("KBBB", 39.9, -100.0)},${at("KAAA", 39.1, -100.0)},${at("KBAD", 39.0, -100.0, "")}]" else "[${at("KAAA", 39.1, -100.0)},${at("KBBB", 39.9, -100.0)},${at("KCCC", 36.0, -100.0)}]" }
        val l = s.near(39.0123, -100.0456)
        assertEquals("not the exact place, then farther out", listOf("bbox=38.0,-101.0,40.0,-99.0", "bbox=35.0,-104.0,43.0,-96.0"), asked)
        assertEquals(listOf("KAAA", "KBBB", "KCCC"), l.map { it.code }); assertEquals("Field KAAA", l[0].name); assertEquals("S", l[2].way); assertEquals(6.5, l[0].miles, 0.5)
        assertNotNull(s.report("KCCC")); assertEquals("already has it", 2, asked.size)
        assertTrue(MetarSource { null }.near(0.0, 0.0).isEmpty())
    }

    @Test fun pickingANearOne() {
        compose.setContent { AirportWeather(39.0 to -100.0, MetarSource { "[${at("KAAA", 39.1, -100.0)}]" }) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Field KAAA").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("KAAA · 7 mi N").assertExists(); compose.onNodeWithText("Field KAAA").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("9 miles").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Nearest airports").performClick(); compose.waitForIdle(); compose.onNodeWithText("Field KAAA").assertExists()
    }

    @Test fun screen() {
        compose.setContent { AirportWeather(source = MetarSource { if (it == "ids=KLAX") lax else null }) }
        compose.onNodeWithText("Get").assertIsNotEnabled()
        compose.onNodeWithText("Airport code").performTextInput("lax"); compose.onNodeWithText("Get").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Los Angeles Intl, CA, US").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("9 mph").assertExists(); compose.onNodeWithText("from the southeast").assertExists(); compose.onNodeWithText("9 miles").assertExists()
        compose.onNodeWithText("LAX").performTextInput("X"); compose.onNodeWithText("Get").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("has no weather report", substring = true).fetchSemanticsNodes().isNotEmpty() }
    }
}
