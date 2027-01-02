package com.eastmanlabs.hamcompanion.winlink

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.StationQueries
import com.eastmanlabs.hamcompanion.station.Tone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy
import java.time.LocalDate
import java.time.ZoneId

private const val DENVER_LAT = 39.7392
private const val DENVER_LON = -104.9903

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "h1400dp")
class WeatherTest {
    @get:Rule val rule = createComposeRule()

    private fun mail(from: String, subject: String, body: String = "", date: Long = 0) = WlMail("M$subject", "inbox", from, "N0CALL", subject, body, date, null)
    private fun inquiry(url: String, id: String = "X") = mail("SERVICE", "INQUIRY - $url", "Resource URL: $url\n  Inquiry ID: $id\n")

    // As received on 2027-01-01, shortened.
    private val us = """
        URL: https://forecast.weather.gov/MapClick.php?lat=39.7&lon=-105.0&TextType=1
        Date: 02 Jan 2027 01:14:55 -0000

        (Converted from HTML)
        National Weather Service

        News Headlines

           Very slow start to the 2026-2027 Snow Season at Denver 7-Day Forecast 39.71°N 104.99°W (Text-Only)

        NWS Forecast for: 3 Miles W Glendale CO
        Issued by: National Weather Service Denver-Boulder, CO
        Last Update:  11:45 am MST Jan 1, 2027

        Winter Storm Warning
        Flood Watch

        Tonight:  Partly cloudy, with a low around 32. Light and variable wind becoming south around 6 mph in the evening.

        Saturday:  A 30 percent chance of snow, mainly before 10am.  Partly sunny, with a high near 60. Breezy, with a south wind 7 to 15 mph, with gusts as high as 24 mph.

        Saturday Night:  Snow.  Low around -5. Chance of precipitation is 90%.

        New Year's Day:  Mostly sunny, with a high near 51.

        3 Miles W Glendale CO
        39.71°N 104.99°W (Elev. 5282 ft)

        Comments? Questions? Please Contact Us.

        =====
        Thanks for using Saildocs
    """.trimIndent()

    private val marine = """
        Marine Point Forecast 42.3°N 70.95°W (Text-Only)
        NWS Forecast for: 7NM E Boston MA
        Last Update:  5:21 pm EST Jan 1, 2027

        Gale Warning

        Tonight:  WSW wind 10 to 15 kt becoming NW after midnight. Winds could gust as high as 20 kt. Rain. Mixed swell...W 7 ft at 9 seconds. Wind waves around 4 ft.

        Saturday:  WNW wind 15 to 25 kt, with gusts as high as 30 kt. Sunny. Mixed swell...W 8 ft at 9 seconds. Wind waves 4 to 5 ft.

        Marine Point Forecast: 42.3°N 70.95°W Associated  Zone Forecast which includes this point
    """.trimIndent()

    private val spot = """
        Data extracted from file gfs-20261231-18z.grb dated 2026/12/31 23:12:18z
        request code: spot:39.7N,105.0W|5,6|PRMSL,WIND,RAIN,AIRTMP,CLOUDS

        Forecast for 39°42N 105°00W (see notes below)
        Date   Time  PRESS  WIND DIR RAIN  TMP CLDS
                utc    hPa   kts deg mm/h   °C    %
        ----------- ------ ----- --- ---- ---- ----
        12-31 18:00 1010.0   0.9 251  0.0  8.6    0
        01-01 00:00 1010.0  10.0 215  0.5  4.1    4
        01-01 06:00 1005.0   5.9 200  0.0 -2.7    5
        01-01 12:00 1005.0   5.9 200  0.0  2.7    5

        NOTES:
        ------
        In the spot forecast the date/time is always UTC
    """.trimIndent()

    @Test fun readsTheUsForecast() {
        val f = weatherReply(mail("query-reply@saildocs.com", "https://forecast.weather...", us)) as UsForecast
        assertEquals("3 Miles W Glendale CO", f.place); assertEquals("11:45 am MST Jan 1, 2027", f.updated)
        assertEquals(listOf("Winter Storm Warning", "Flood Watch"), f.warnings)
        assertEquals(listOf("Tonight", "Saturday", "New Year's Day"), f.days.map { it.name })
        assertNull(f.days[0].day); assertEquals(32, f.days[0].night!!.degrees); assertEquals("Partly cloudy", f.days[0].night!!.short)
        val sat = f.days[1]
        assertEquals(60, sat.day!!.degrees); assertEquals(30, sat.day!!.rain); assertEquals("A 30 percent chance of snow, mainly before 10am", sat.day!!.short)
        assertEquals(-5, sat.night!!.degrees); assertEquals(90, sat.night!!.rain); assertEquals("Snow", sat.night!!.short)
        assertEquals(51, f.days[2].day!!.degrees)
    }

    @Test fun readsAForecastAtSea() {
        val f = weatherReply(mail("query-reply@saildocs.com", "https://forecast.weather...", marine)) as UsForecast
        assertEquals(listOf("Tonight", "Saturday"), f.days.map { it.name }); assertEquals(listOf("Gale Warning"), f.warnings)
        assertEquals("Rain, WSW wind 10 to 15 kt becoming NW after midnight", f.days[0].night!!.short); assertEquals("Sunny, WNW wind 15 to 25 kt, with gusts as high as 30 kt", f.days[1].day!!.short)
    }

    /** Rounding a place on the coast to a tenth of a degree lands in the harbor and gets the marine forecast. */
    @Test fun asksForTheNearestAirportNotTheSea() {
        val logan = 42.3629 to -71.0064
        assertEquals(logan, forecastPoint(42.3400, -70.9700, logan)); assertEquals(42.3 to -71.0, forecastPoint(42.3400, -70.9700, null))
        assertEquals(39.7 to -105.0, forecastPoint(DENVER_LAT, DENVER_LON, 40.5 to -105.0))
    }

    @Test fun readsThePointForecastOverNewYear() {
        val f = weatherReply(mail("query-reply@saildocs.com", "spot:39.7N,105.0W", spot), ZoneId.of("UTC")) as SpotForecast
        assertEquals(listOf(LocalDate.of(2026, 12, 31), LocalDate.of(2027, 1, 1)), f.days.map { it.first })
        val r = f.rows[1]; assertEquals(3.0, r.rainMm!!, 1e-9); assertEquals(4.1, r.celsius!!, 1e-9); assertEquals(215, r.from); assertEquals(10.0, r.knots!!, 1e-9)
        assertEquals(-2.7, f.rows[2].celsius!!, 1e-9)
    }

    @Test fun otherMailIsLeftAlone() {
        assertNull(weatherReply(mail("SERVICE", "Test Message", "hello"))); assertNull(weatherReply(mail("SERVICE", "INQUIRY: LIST", "CATEGORY")))
        assertNull(weatherReply(mail("W1XYZ", "INQUIRY - https://radar.weather.gov/ridge/standard/KFTG_0.gif", "")))
        assertNull(weatherReply(mail("query-reply@saildocs.com", "gfs:36N", "attached")))
        assertEquals("SERVICE" to "Test Message", mailHeading(mail("SERVICE", "Test Message")))
        assertEquals("text", withoutFooter("text\n\n=====\nThanks for using Winlink")); assertEquals("no footer", withoutFooter("no footer"))
    }

    private fun place(url: String, lat: Double, lon: Double, w: Int, h: Int): Pair<Int, Int>? {
        val p = weatherReply(inquiry(url)) as WeatherPicture; assertTrue(p.known(w, h))
        return p.spot(lat, lon)?.let { (x, y) -> (x * w).toInt() to (y * h).toInt() }
    }
    private fun near(x: Int, y: Int, at: Pair<Int, Int>?, by: Int = 5) = assertTrue("$at, not $x, $y", at != null && Math.abs(at.first - x) <= by && Math.abs(at.second - y) <= by)

    /** Against places read off received pictures. */
    @Test fun marksPlacesWhereThePicturesShowThem() {
        val radar = "https://radar.weather.gov/ridge/standard/"
        near(115, 103, place(radar + "KGJX_0.gif", 40.4555, -109.5287, 600, 550)) // Vernal
        near(468, 509, place(radar + "KGJX_0.gif", 37.2695, -107.0098, 600, 550)) // Pagosa Springs
        near(540, 94, place(radar + "KBLX_0.gif", 47.3208, -106.9101, 600, 550)) // Jordan
        near(490, 500, place(radar + "KIWA_0.gif", 31.5455, -110.2773, 600, 550)) // Sierra Vista
        assertNull(place(radar + "KGJX_0.gif", DENVER_LAT, DENVER_LON, 600, 550))
        near(225, 149, place(radar + "CONUS_0.gif", 41.0, -104.05, 600, 392)) // corner of Wyoming, Colorado and Nebraska
        near(365, 39, place("https://tgftp.nws.noaa.gov/fax/PYAA20.gif", 49.0, -100.0, 896, 796))
        val goes = "https://cdn.star.nesdis.noaa.gov/"
        near(440, 171, place(goes + "GOES16/ABI/SECTOR/sr/GEOCOLOR/600x600.jpg", 37.0, -102.99, 600, 600), 100)
        near(326, 172, place(goes + "GOES16/ABI/SECTOR/sr/GEOCOLOR/600x600.jpg", 37.0, -109.045, 600, 600)) // Four Corners
        near(163, 86, place(goes + "GOES16/ABI/SECTOR/sr/GEOCOLOR/300x300.jpg", 37.0, -109.045, 300, 300))
        near(57, 187, place(goes + "GOES18/ABI/SECTOR/psw/GEOCOLOR/600x600.jpg", 40.44, -124.41, 600, 600)) // Cape Mendocino
        near(256, 403, place(goes + "GOES18/ABI/SECTOR/hi/GEOCOLOR/600x600.jpg", 18.91, -155.68, 600, 600)) // south end of Hawaii
        assertFalse((weatherReply(inquiry(radar + "KGJX_0.gif")) as WeatherPicture).known(800, 800))
        assertEquals("Radar" to "Grand Junction", mailHeading(inquiry(radar + "KGJX_0.gif")))
    }

    @Test fun everyRadarPictureHasASite() {
        assertEquals(136, RADAR_PICTURES.size); assertEquals(RADAR_PICTURES.size, RADAR_PICTURES.map { it.id }.toSet().size)
        for (s in RADAR_SITES.values) { val (x, y) = radarSpot(s, s.lat, s.lon)!!; assertEquals(0.5, x, 0.02); assertEquals(0.5, y, 0.02) }
    }

    @Test fun offersWhatIsNearest() {
        val l = weatherItems(DENVER_LAT, DENVER_LON, usa = true)
        assertEquals(listOf("7-day forecast", "5-day outlook", "Radar", "Satellite picture"), l.map { it.title })
        assertEquals("send https://forecast.weather.gov/MapClick.php?lat=39.70&lon=-105.00&TextType=1", l[0].line)
        assertEquals("send spot:39.7N,105.0W|5,6|PRMSL,WIND,RAIN,AIRTMP,CLOUDS", l[1].line)
        assertEquals("US.RAD.CCO", l[2].line); assertEquals("SPLSTATE.JPG", l[3].line)
        assertEquals("HISTATE.JPG", weatherItems(20.8, -156.5, true).last().line)
        val sydney = weatherItems(-33.87, 151.21, usa = false)
        assertEquals(listOf("send spot:33.9S,151.2E|5,6|PRMSL,WIND,RAIN,AIRTMP,CLOUDS"), sydney.map { it.line }); assertTrue(nationalItems(-33.87, 151.21).isEmpty())
        // A reply said this name stands for another radar.
        val seen = radarPictures(listOf(inquiry("https://radar.weather.gov/ridge/standard/KPUX_0.gif", "US.RAD.CCO")))
        assertEquals("KPUX", seen.first { it.id == "US.RAD.CCO" }.site.id)
    }

    @Test fun oneMessageForEachService() {
        val (a, b) = weatherRequests(weatherItems(DENVER_LAT, DENVER_LON, true) + nationalItems(DENVER_LAT, DENVER_LON), "N0CALL")
        assertEquals("query@saildocs.com", a.to); assertEquals(3, a.body.lines().size); assertEquals("-----", a.body.lines().last())
        assertEquals("INQUIRY", b.to); assertEquals("REQUEST", b.subject); assertEquals(listOf("US.RAD.CCO", "SPLSTATE.JPG", "US.RAD.CONUS", "COSTATE.JPG", "PYAA20.TIF"), b.body.lines())
        assertTrue(weatherRequests(emptyList(), "N0CALL").isEmpty())
        assertEquals("20 s", radioTime(1_600)); assertEquals("2 min", radioTime(11_000)); assertEquals("1.6 KB", sizeText(1_600)); assertEquals("11 KB", sizeText(11_000))
    }

    @Test fun saysWhenNothingCameBack() {
        val h = 3_600_000L; val asked = weatherRequests(nationalItems(DENVER_LAT, DENVER_LON), "N0CALL", at = h).map { it.copy(folder = "sent") }
        assertFalse(repliesMissing(emptyList(), emptyList(), h)); assertFalse(repliesMissing(asked, emptyList(), h + 60_000))
        assertTrue(repliesMissing(asked, listOf(mail("SERVICE", "old", date = 0)), 2 * h)); assertFalse(repliesMissing(asked, listOf(mail("SERVICE", "new", date = h + 90_000)), 2 * h))
    }

    private val denverAirport = Station("apt", StationKind.Airport, "KAPA", 118.9, 118.9, Tone.None, Tone.None, "AM", 39.57, -104.85, "Denver", null, "test", LocalDate.now())
    private val queries = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(StationQueries::class.java)) { self, m, args ->
        when (m.name) { "equals" -> self === args[0]; "hashCode" -> 1; "toString" -> "one airport"; else -> listOf(denverAirport) }
    } as StationQueries

    @Test fun startsWithTheForecastForHere() {
        var added = emptyList<WeatherItem>()
        rule.setContent { androidx.compose.foundation.layout.Column {
            val picked = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(emptyList<WeatherItem>()) }
            WeatherPage(DENVER_LAT to DENVER_LON, queries, emptyList()) { picked.value = it }
            WeatherFooter(picked.value, true) { added = picked.value }
        } }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("7-day forecast").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Near Denver").assertExists(); rule.onAllNodesWithContentDescription("Selected", useUnmergedTree = true).assertCountEquals(1)
        rule.onNodeWithText("Radar").performClick()
        rule.onNodeWithText("Add 2 requests to outbox").assertIsEnabled().performClick()
        assertEquals(listOf(WeatherKind.Forecast, WeatherKind.Radar), added.map { it.kind })
    }

    @Test fun listsEveryPictureNearestFirst() {
        val r = radarChoices(DENVER_LAT, DENVER_LON); assertEquals(136, r.size); assertEquals("US.RAD.CCO", r[0].item.line); assertEquals("Denver radar, 24 mi", r[0].note); assertEquals("US.RAD.GUAM", r.last().item.line)
        val s = satelliteChoices(DENVER_LAT, DENVER_LON); assertEquals(11, s.size); assertTrue(s[0].near); assertEquals("HISTATE.JPG", s.last { !it.near }.item.line)
        assertNull(radarChoices(-33.87, 151.21).nearest()); assertNull(satelliteChoices(-33.87, 151.21).nearest())
    }

    @Test fun anotherRadarAndSatelliteCanBePicked() {
        var picked = emptyList<WeatherItem>()
        rule.setContent { WeatherPage(DENVER_LAT to DENVER_LON, queries, emptyList()) { picked = it } }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Radar").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithContentDescription("Other radars").performClick(); rule.onNode(hasSetTextAction()).performTextInput("ohio")
        rule.onNodeWithText("Western Ohio").assertExists(); rule.onNodeWithText("Northeast Ohio").performClick()
        rule.onNodeWithContentDescription("Other satellite pictures").performClick(); rule.onNodeWithText("Northeast").performClick()
        rule.waitForIdle(); assertEquals(listOf("US.RAD.NEOH", "NESTATE.JPG"), picked.filter { !it.saildocs }.map { it.line })
    }

    @Test fun otherPicturesAreAddedFromTheFullList() {
        var picked = emptyList<WeatherItem>()
        rule.setContent { WeatherPage(37.8 to -122.4, queries, emptyList()) { picked = it } }
        rule.onNodeWithText("Add from the full list").performClick(); rule.onNodeWithText("US West Coast, infrared").performClick()
        rule.onNodeWithText("Satellite and radar").performClick(); rule.onNodeWithText("North Pacific").performClick(); rule.onNodeWithText("Wind and waves, in 24 hours").performClick()
        rule.onNodeWithText("1 of 14").assertExists(); rule.onNodeWithText("Done").performClick()
        rule.waitForIdle(); assertEquals(listOf("WCIR.JPG", "PWBE10.TIF"), picked.filter { !it.saildocs }.map { it.line })
        rule.onNodeWithText("US West Coast, infrared").performClick() // and taken off again
        rule.waitForIdle(); assertEquals(listOf("PWBE10.TIF"), picked.filter { !it.saildocs }.map { it.line })
    }

    @Test fun widePicturesOpenSidewaysAndFillTheScreen() {
        val wide = android.graphics.Bitmap.createBitmap(200, 100, android.graphics.Bitmap.Config.ARGB_8888)
        rule.setContent { MarkedPicture(wide, "chart", null, null) }
        fun shown() = rule.onAllNodesWithContentDescription("chart", useUnmergedTree = true).fetchSemanticsNodes().last().boundsInRoot
        rule.onNodeWithText("Tap to enlarge.").assertExists(); rule.onNodeWithContentDescription("chart").performClick()
        rule.waitForIdle(); assertTrue("${shown()}", shown().height > shown().width)
        rule.onNodeWithContentDescription("Turn").performClick(); rule.waitForIdle(); assertTrue("${shown()}", shown().width > shown().height)
        rule.onNodeWithContentDescription("Close").performClick(); rule.onNodeWithContentDescription("Turn").assertDoesNotExist()
    }

    @Test fun showsTheForecastAsACardAndTheOriginalOnRequest() {
        rule.setContent { androidx.compose.foundation.layout.Column { ReadMail(mail("query-reply@saildocs.com", "https://forecast.weather...", us), onBack = {}) {} } }
        rule.onNodeWithText("3 Miles W Glendale CO").assertExists(); rule.onNodeWithText("60°").assertExists(); rule.onNodeWithText("−5°").assertExists(); rule.onNodeWithText("30%").assertExists(); rule.onNodeWithText("At night 90% chance", substring = true).assertExists(); rule.onNodeWithText("Winter Storm Warning").assertExists()
        rule.onAllNodesWithText("Saildocs", substring = true).assertCountEquals(0); rule.onAllNodesWithText("Reply").assertCountEquals(0)
        rule.onNodeWithText("Saturday").performClick(); rule.onNodeWithText("Breezy, with a south wind", substring = true).assertExists()
        rule.onNodeWithText("View original").performClick(); rule.onNodeWithText("News Headlines", substring = true).assertExists()
    }

    @Test fun parsersTakeNonsense() {
        for (b in listOf("", "NWS Forecast for: X", "NWS Forecast for: X\nLast Update: now\n", "dated 2026/13/45", "dated 2026/12/31\nDate Time PRESS\n99-99 99:99 1", "Date Time\n"))
            assertNull(b, runCatching { weatherReply(mail("query-reply@saildocs.com", "x", b)) }.getOrThrow())
        assertNotNull(weatherReply(inquiry("https://radar.weather.gov/ridge/standard/CONUS_0.gif")))
    }
}
