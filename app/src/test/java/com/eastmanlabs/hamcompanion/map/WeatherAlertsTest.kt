package com.eastmanlabs.hamcompanion.map

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
class WeatherAlertsTest {
    @get:Rule val rule = createComposeRule()
    private val t = Instant.parse("2026-12-31T20:00:00Z").toEpochMilli()
    private val square = "[[[-106,39],[-104,39],[-104,41],[-106,41],[-106,39]],[[-105.2,39.8],[-104.8,39.8],[-104.8,40.2],[-105.2,40.2],[-105.2,39.8]]]"
    private fun f(event: String = "Winter Storm Warning", sig: String = "W", ends: String = "\"2027-01-01T05:00:00-07:00\"", geo: String = """{"type":"Polygon","coordinates":$square}""") =
        """{"type":"Feature","geometry":$geo,"properties":{"prod_type":"$event","sig":"$sig","url":"https://api.weather.gov/alerts/urn:$event","expiration":"2026-12-31T20:45:00-07:00","ends":$ends}}"""
    private fun all(vararg s: String) = """{"type":"FeatureCollection","features":[${s.joinToString(",")}]}"""
    private val denver = AirView(39.7, -105.0, 40.0)

    @Test fun knowsWhatAnAreaCovers() {
        val a = parseAlerts(all(f()), t).single()
        assertTrue(a.covers(39.5, -105.0)); assertFalse("a hole", a.covers(40.0, -105.0)); assertFalse(a.covers(42.0, -105.0)); assertFalse(a.covers(39.5, -107.0))
        val two = parseAlerts(all(f(geo = """{"type":"MultiPolygon","coordinates":[$square,[[[-90,30],[-89,30],[-89,31],[-90,30]]]]}""")), t).single()
        assertTrue(two.covers(30.2, -89.3) && two.covers(39.5, -105.0))
    }

    @Test fun worstFirstAndEndedOnesLeftOut() {
        val l = parseAlerts(all(f("Flood Watch", "A"), f("Winter Storm Warning"), f("Tornado Warning"), f("High Wind Warning", ends = "\"2026-12-31T12:00:00-07:00\""), "{}"), t)
        assertEquals(listOf("Tornado Warning", "Winter Storm Warning", "Flood Watch"), l.map { it.event }); assertEquals(listOf(true, true, false), l.map { it.warning })
        assertEquals("without an end, when it expires", Instant.parse("2027-01-01T03:45:00Z").toEpochMilli(), parseAlerts(all(f(ends = "null")), t).single().ends)
    }

    @Test fun anErrorIsNotAnEmptyList() { assertThrows(IOException::class.java) { parseAlerts("""{"error":{"code":500}}""", t) } }

    @Test fun neverSaysAllClearWithoutKnowing() = runBlocking {
        var now = t; var body: String? = null; val s = WeatherAlertState({ now }) { body ?: throw IOException() }; val me = 39.5 to -105.0
        assertEquals("Loading weather alerts…" to false, alertStatus(s, me))
        s.view = denver; s.tick(); assertEquals("No weather alerts. They need internet." to true, alertStatus(s, me))
        body = all(); now += 31_000; s.tick(); assertEquals("No warnings where you are" to false, alertStatus(s, me))
        assertEquals("the user is off this map", "No warnings on this map" to false, alertStatus(s, 25.0 to -80.0)); assertEquals("No warnings on this map" to false, alertStatus(s, null))
        body = null; now += 11 * 60_000; s.tick(); assertEquals("Alerts are 11 min old" to true, alertStatus(s, me))
        body = all(f(), f("Tornado Warning")); now += 31_000; s.tick(); assertEquals("Tornado Warning and 1 more here" to true, alertStatus(s, me))
        assertEquals("Tap a colored area to read it" to false, alertStatus(s, 25.0 to -80.0))
        now = Instant.parse("2027-01-01T12:00:01Z").toEpochMilli(); body = null; s.view = null; s.tick(); assertTrue("ended ones go away offline too", s.alerts.isEmpty())
    }

    @Test fun asksAgainOnlyWhenTheMapMovesAway() = runBlocking {
        var now = t; val asked = mutableListOf<String>(); val s = WeatherAlertState({ now }) { asked += it; all() }
        suspend fun at(v: AirView) { s.view = v; s.tick() }
        at(denver); now += 10_000; at(denver.copy(lon = -105.1)); at(denver.copy(miles = 30.0)); assertEquals(1, asked.size)
        now += 10_000; at(denver.copy(lat = 45.0)); assertEquals(2, asked.size)
        now += 3 * 60_000; at(denver.copy(lat = 45.0)); assertEquals(3, asked.size)
        now += 10_000; at(denver.copy(miles = 2000.0)); now += 10_000; at(denver); assertEquals("sharper edges after zooming in", 5, asked.size)
        assertTrue(asked[0], "geometry=-106.5,38.5,-103.5,41.0&" in asked[0])
    }

    @Test fun aPlaceNotCheckedYetIsNeverClear() = runBlocking {
        var now = t; var body: String? = all(); val s = WeatherAlertState({ now }) { body ?: throw IOException() }
        s.view = denver; s.tick(); assertEquals("No warnings on this map" to false, alertStatus(s, null))
        s.view = AirView(33.8, -109.2, 90.0); val there = 33.8 to -109.2
        assertEquals("moved, not asked yet", "Loading weather alerts…" to false, alertStatus(s, there)); assertEquals("Loading weather alerts…" to false, alertStatus(s, 39.5 to -105.0))
        body = null; now += 10_000; s.tick(); assertEquals("Couldn't check this part of the map" to true, alertStatus(s, there))
        body = all(); now += 31_000; s.tick(); assertEquals("No warnings where you are" to false, alertStatus(s, there))
    }

    @Test fun textIsJoinedAndReadable() {
        assertEquals("Head\n\n* WHAT...Snow and ice.\n\n* WHERE...Here.\n\nStay home.",
            parseAlertText("""{"properties":{"headline":"Head","description":"* WHAT...Snow\nand ice.\n\n* WHERE...Here.","instruction":"Stay\nhome."}}"""))
    }

    @Test fun cardOpensTheText() {
        val a = parseAlerts(all(f()), t); val asked = mutableListOf<String>()
        rule.setContent { WeatherAlertCard(a) { asked += it; "Heavy snow." } }
        rule.onNodeWithText("Winter Storm Warning").performClick(); rule.onNodeWithText("Heavy snow.").assertExists(); assertEquals(1, asked.size)
    }
}
