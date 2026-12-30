package com.eastmanlabs.hamcompanion.map

import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.eastmanlabs.hamcompanion.sdr.BalloonFix
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.time.Instant
import java.time.ZoneId

/** Messages are laid out as SondeHub sends them, with made-up balloons. */
@RunWith(RobolectricTestRunner::class)
class SondeHubTest {
    @get:Rule val rule = createComposeRule()
    private var now = Instant.parse("2026-12-30T18:13:00Z").toEpochMilli()
    private fun sonde(serial: String = "X0000001", at: String = "2026-12-30T18:12:50.000000Z", lat: Double = 39.5, more: String = "\"temp\": -57.1, \"humidity\": 59.0, \"pressure\": 264.89, \"vel_v\": 5.0, \"vel_h\": 20.0, \"heading\": 90.0,") =
        """{"manufacturer": "Vaisala", "type": "RS41", "subtype": "RS41-SGP", "serial": "$serial", "datetime": "$at", "lat": $lat, "lon": -104.9, "alt": 9831.5, $more "frequency": 404.00125}"""
    private fun prediction(at: String, lat: Double = 39.6) = """{"serial": "X0000001", "type": "RS41", "subtype": null, "datetime": "$at", "position": [-104.8, $lat], "altitude": 10131.5, "ascent_rate": 5.1, "descent_rate": 6.0, "burst_altitude": 31000.0, "descending": false, "landed": false,
        "data": [{"time": 1798654490, "lat": 39.6, "lon": -104.8, "alt": 10131}, {"time": 1798656400, "lat": 39.7, "lon": 255.5, "alt": 1623}], "last_position": [-104.5, 39.7]}"""

    private class Quiet : BalloonFeed { override val live = true; var wanted = emptySet<String>(); override fun want(topics: Set<String>) { wanted = topics }; override suspend fun run(onMessage: (String, ByteArray) -> Unit) {} }
    private val feed = Quiet(); private val asked = ArrayList<Triple<Double, Double, Double>>(); private var answer: () -> String = { """{"X0000001": ${sonde()}, "X0000002": ${sonde("X0000002", "2026-12-30T16:00:00Z")}, "bad": {"serial": "a#b"}}""" }
    private val hub = SondeHub({ now }, feed) { a, b, m -> asked += Triple(a, b, m); answer() }
    private val view = AirView(39.7, -104.9, 60.0)
    private fun step(v: AirView = view, selected: Int? = null) = runBlocking { hub.step(v, selected) }

    @Test fun readsTheWeather() {
        val b = parseSonde(org.json.JSONObject(sonde()), now)!!; assertEquals(AirReading(-57.1, 59.0, 264.89), b.air); assertEquals("Vaisala RS41-SGP", b.fix.model); assertEquals(404_001_250, b.hz)
        val zone = ZoneId.of("America/Denver"); val land = Landing(39.7, -104.5, now + 3_600_000, emptyList())
        assertEquals(listOf(Reading("Temperature", "−71 °F", "−57 °C"), Reading("Humidity", "59%"), Reading("Pressure", "265 hPa")), airReadings(b.air)); assertEquals(Reading("Wind", "45 mph", "from the W"), flightReadings(b)[1])
        val (time, place) = landingText(land, 39.5 to -104.9, now, zone); assertEquals("Should land around 12:13 PM", time); assertTrue(place, place.startsWith("25") && place.endsWith("of you · 39.700, -104.500"))
        assertEquals("Should have landed around 11:12 AM" to "39.700, -104.500", landingText(land.copy(at = now - 1), null, now, zone))
        val few = parseSonde(org.json.JSONObject(sonde(more = "\"temp\": \"-4.0\",")), now)!!; assertEquals("numbers may come as text", listOf(Reading("Temperature", "25 °F", "−4 °C")), airReadings(few.air)); assertFalse(few.falling)
        assertEquals("no wind or climb known", listOf(Reading("Height", "32,256 ft")), flightReadings(few))
        assertNull(parseSonde(org.json.JSONObject(sonde(more = "")), now)!!.air); assertTrue(parseSondes("[]", now).isEmpty())
    }

    @Test fun leavesOutPlacesThatDontExist() {
        assertNull(parseSonde(org.json.JSONObject(sonde(lat = 139.5)), now)); assertNull(parseSonde(org.json.JSONObject(sonde().replace("-104.9", "-1049")), now))
        val at = "2026-12-30T18:12:50Z"
        assertNull(parsePrediction(prediction(at, lat = -139.6), now)); assertEquals(-104.8, parsePrediction(prediction(at).replace("[-104.8,", "[255.2,"), now)!!.lon, 1e-6)
        assertNull("a landing off the earth", parsePrediction(prediction(at).replace("\"lat\": 39.7,", "\"lat\": 397,"), now)!!.landing)
    }

    @Test fun loadsOnceAndThenFollows() {
        step(); assertEquals(1, asked.size); assertTrue(hub.loaded); assertEquals(listOf("X0000001", "X0000002"), hub.list().map { it.title })
        repeat(100) { now += 1000; step() }; step(view.copy(lat = 39.8)); assertEquals("never asks again for the same place", 1, asked.size)
        step(view.copy(lon = -80.0)); assertEquals("a new place", 2, asked.size)
    }

    @Test fun followsOnlyWhatFlies() {
        step(); assertEquals(setOf("prediction/X0000001", "sondes-new/#"), feed.wanted)
        step(selected = hub.list().first().id); assertEquals(setOf("prediction/X0000001", "sondes/X0000001", "sondes-new/#"), feed.wanted)
    }

    @Test fun keepsUpWithTheFeed() {
        step(); hub.message("sondes/X0000001", sonde(at = "2026-12-30T18:12:55Z", lat = 39.55).toByteArray()); var b = hub.list().first(); assertEquals(39.55, b.fix.lat, 0.0); assertEquals(2, b.path.size)
        hub.message("sondes/X0000001", sonde(at = "2026-12-30T18:12:52Z", lat = 39.52).toByteArray()); assertEquals("late ones don't move it back", 39.55, hub.list().first().fix.lat, 0.0)
        now += 60_000; hub.message("prediction/X0000001", prediction("2026-12-30T18:13:50Z").toByteArray()); b = hub.list().first()
        assertEquals(39.6, b.fix.lat, 0.0); assertEquals(-104.5, b.landing!!.lon, 1e-9); assertEquals(1798656400000, b.landing!!.at); assertNull("300 m higher: that temperature is old", b.air)
        hub.message("sondes-new/X0000003", sonde("X0000003").toByteArray()); hub.message("sondes-new/X0000004", sonde("X0000004", lat = 10.0).toByteArray()); hub.message("sondes/X0000001", "junk".toByteArray())
        assertEquals("a new one nearby, not one far away", listOf("X0000001", "X0000002", "X0000003"), hub.list().map { it.title })
    }

    @Test fun backsOffWhenRefused() {
        answer = { throw HubRefused() }; step(); assertTrue(hub.refusedUntil > now); repeat(9) { now += 60_000; step() }; assertEquals(1, asked.size)
        now += 61_000; answer = { throw IOException() }; step(); assertEquals(2, asked.size); step(); assertEquals("waits before trying again", 2, asked.size); assertTrue(hub.failed)
        now += 31_000; answer = { "{}" }; step(); assertFalse(hub.failed); assertEquals(3, asked.size)
    }

    @Test fun speaksMqtt() {
        assertArrayEquals(byteArrayOf(0x10, 13, 0, 4, 77, 81, 84, 84, 4, 2, 0, 60, 0, 1, 65), Mqtt.connect("A")); assertArrayEquals(byteArrayOf(0x82.toByte(), 6, 0, 1, 0, 1, 66, 0), Mqtt.subscribe(listOf("B"))); assertArrayEquals(byteArrayOf(0xA2.toByte(), 5, 0, 1, 0, 1, 66), Mqtt.unsubscribe(listOf("B")))
        val got = ArrayList<Pair<String, Int>>(); var ready: Boolean? = null; val body = ByteArray(300) { 1 }; val topic = "sondes/X".toByteArray()
        val all = byteArrayOf(0x20, 2, 0, 0) + byteArrayOf(0x30, (310 and 127 or 128).toByte(), 2, 0, 8) + topic + body + byteArrayOf(0xD0.toByte(), 0) + byteArrayOf(0x30, 11, 0, 8) + topic + 1
        for (size in listOf(1, 7, all.size)) { got.clear(); val r = Mqtt.Reader({ ready = it }) { t, b -> got += t to b.size }; all.toList().chunked(size).forEach { r.add(it.toByteArray()) }; assertEquals(true, ready); assertEquals(listOf("sondes/X" to 300, "sondes/X" to 1), got) }
    }

    @Test fun barSaysWhatIsThere() {
        fun b(id: Int, lat: Double, ago: Long) = Balloon(id, BalloonFix("RS41", "S$id", lat, -104.9, 1000.0, null, null, null), 0, now - ago, 1, listOf(lat to -104.9), 1000.0)
        val l = listOf(b(1, 39.8, 3_600_000), b(2, 41.0, 5_000), b(3, 40.0, 5_000)); val me = 39.7 to -104.9
        assertEquals("2 flying near here, 1 earlier" to false, hubStatus(l, true, false, 0, now, "")); assertEquals("flying ones first", 3, nearest(l, me, now)!!.id); assertNull(nearest(emptyList(), me, now))
        assertEquals("No balloons near here. Most go up around 4 AM and 4 PM.", hubStatus(emptyList(), true, false, 0, now, "4 AM and 4 PM").first); assertEquals("Loading balloons…", hubStatus(emptyList(), false, false, 0, now, "").first)
        assertEquals("SondeHub is busy. Trying again in 10 min." to true, hubStatus(l, true, true, now + 600_000, now, ""))
    }

    @Test fun cardShowsTheWeather() {
        val b = parseSonde(org.json.JSONObject(sonde()), now)!!.copy(landing = Landing(39.7, -104.5, now + 3_600_000, emptyList())); var more = false
        rule.setContent { BalloonCard(b, null, now) { more = true } }
        for (t in listOf("Temperature", "−71 °F", "59%", "265 hPa", "45 mph", "from the W", "rising 980 ft a minute")) rule.onNodeWithText(t).assertExists()
        rule.onNodeWithText("SondeHub").performClick(); assertTrue(more)
    }

    @Test fun picksWhereFrom() {
        var own = false; rule.setContent { HubBar(BalloonState(), hub, null, onSee = {}, onOwn = { own = it }) }
        rule.onNodeWithText("SondeHub contributors · CC BY-SA 2.0").assertExists(); rule.onNodeWithContentDescription("Where balloons come from").performClick(); rule.onNodeWithText("My receiver").performClick(); assertTrue(own)
    }

    @Test fun internetBalloonsShareTheMap() {
        val ctx = ApplicationProvider.getApplicationContext<Context>(); val p = ctx.getSharedPreferences("map", Context.MODE_PRIVATE); p.edit().putBoolean("showBalloons", true).putBoolean("ownBalloons", false).commit()
        showOwnShips(ctx); assertTrue(p.getBoolean("showBalloons", false)); showOwnAircraft(ctx, true); assertTrue(p.getBoolean("showBalloons", false))
        showOwnBalloons(ctx); showOwnShips(ctx); assertFalse("the receiver hears one thing", p.getBoolean("showBalloons", true))
    }
}
