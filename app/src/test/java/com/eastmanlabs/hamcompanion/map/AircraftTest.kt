package com.eastmanlabs.hamcompanion.map

import com.eastmanlabs.hamcompanion.sdr.SdrLink
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class AircraftTest {
    private val now = 1_798_569_951_500L
    private val json = """{"ac":[
        {"hex":"ab84ab","flight":"DAL958  ","r":"N841MH","t":"B764","alt_baro":35000,"gs":486.5,"track":56.15,"baro_rate":0,"squawk":"6666","lat":39.09,"lon":-109.85,"seen_pos":6.5},
        {"hex":"a1","flight":"GND1","alt_baro":"ground","lat":39.8,"lon":-104.7,"seen_pos":1},
        {"hex":"a2","flight":"OLD1","alt_baro":9000,"lat":39.8,"lon":-104.7,"seen_pos":90},
        {"hex":"a3","alt_baro":9000},
        {"hex":"~b4","flight":"        ","alt_geom":2500,"lat":39.7,"lon":-105.0}],"total":5}"""

    @Test fun readsPlanesInTheAir() {
        val l = parseAircraft(json, now)
        assertEquals(listOf("DAL958", "~B4"), l.map { it.name })
        assertEquals(Aircraft("ab84ab", "DAL958", "N841MH", "B764", 39.09, -109.85, 35000, 486.5, 56.15, 0, "6666", now - 6_500), l[0])
        assertEquals(2500, l[1].altitudeFt); assertNull(l[1].track)
    }

    @Test fun cardText() {
        val a = parseAircraft(json, now)[0]
        assertEquals(listOf("N841MH · B764", "35,000 ft · 487 kt (560 mph) · heading NE", "Position 16 s old"), aircraftLines(a, null, now + 10_000))
        assertTrue(aircraftLines(a.copy(squawk = "7700", climbFpm = -900), 39.0 to -105.0, now).containsAll(listOf("Squawking 7700, emergency", "35,000 ft · descending · 487 kt (560 mph) · heading NE")))
    }

    @Test fun forecastUsesWhatTheServerSaid() {
        assertEquals("lasts about 41 min", forecast(null, 5, now)); assertEquals("lasts about 2 h 5 min", forecast(null, 15, now))
        val a = parseAllowance("500, 500;w=86400", "498", "18851", now)!!
        assertEquals(Allowance(500, 498, now + 18_851_000), a)
        assertEquals("lasts about 2 h 4 min", forecast(a, 15, now)); assertEquals("lasts about 4 h 9 min", forecast(a, 30, now))
        assertEquals("the count starts over first", "enough until it resets", forecast(a, 60, now))
        assertEquals("a new day", "lasts about 2 h 5 min", forecast(a, 15, a.resetsAt))
        assertNull(parseAllowance(null, "1", "1", now)); assertNull(parseAllowance("500", null, "1", now))
    }

    private val denver = AirView(39.74, -104.99, 20.0)

    @Test fun asksAtTheChosenRateAndSoonerOnlyForNewPlaces() = runBlocking {
        var t = now; val asked = mutableListOf<Int>()
        val s = AircraftState({ t }) { _, _, nm -> asked += nm; AirAnswer(parseAircraft(json, t), Allowance(500, 499, t + 1_000_000)) }
        s.update(denver)
        assertEquals("a bit more than the screen", listOf(23), asked); assertEquals(2, s.aircraft.size)
        t += 4_000
        assertEquals(11_000, s.waitMs(denver, 15)); assertEquals(1_000, s.waitMs(denver, 5))
        assertEquals("small move", 11_000, s.waitMs(denver.copy(lat = 39.78), 15))
        assertEquals("somewhere else", 500, s.waitMs(denver.copy(lat = 41.0), 15))
        t -= 3_000; assertEquals("but not all at once", 2_000, s.waitMs(denver.copy(lat = 41.0), 15))
    }

    @Test fun aWholeCountryOnScreenDoesNotKeepAsking() = runBlocking {
        var t = now
        val s = AircraftState({ t }) { _, _, nm -> assertEquals(250, nm); AirAnswer(emptyList(), null) }
        val usa = AirView(39.5, -98.35, 1500.0); s.update(usa); t += 1_000
        assertEquals(14_000, s.waitMs(usa, 15))
    }

    @Test fun stopsWhenUsedUpAndClearsOldPlanes() = runBlocking {
        var t = now; var mode = 0
        val s = AircraftState({ t }) { _, _, _ -> when (mode) { 0 -> AirAnswer(parseAircraft(json, t), null); 1 -> throw IOException("offline"); else -> throw NoRequestsLeft(t + 3_600_000) } }
        s.update(denver); mode = 1; t += 20_000; s.update(denver)
        assertTrue(s.failed); assertEquals("kept for a moment", 2, s.aircraft.size); assertEquals("no hurry when offline", 15_000, s.waitMs(denver, 5))
        t += 130_000; s.update(denver); assertTrue(s.aircraft.isEmpty())
        mode = 2; s.update(denver)
        assertEquals(3_600_000, s.waitMs(denver, 5))
        assertEquals("Today's updates are used up. More in 1 h." to true, aircraftStatus(0, null, s.failed, s.blockedUntil, t))
        mode = 0; t += 3_600_001; assertEquals(0, s.waitMs(denver, 15)); s.update(denver)
        assertFalse(s.failed); assertNull(s.blockedUntil); assertEquals("2 aircraft nearby · 0 s ago" to false, aircraftStatus(2, s.updatedAt, s.failed, s.blockedUntil, t))
    }

    @Test fun listeningBarText() {
        fun t(count: Int, messages: Long, link: SdrLink = SdrLink.On, error: String? = null, ready: Boolean = true, forMs: Long = 0) = listeningStatus(count, messages, link, error, ready, forMs)
        assertEquals("Plug in your receiver." to true, t(0, 0, SdrLink.Off, ready = false)); assertEquals("The receiver disconnected." to true, t(3, 9, SdrLink.Off, "The receiver disconnected."))
        assertEquals("Listening…" to false, t(0, 0)); assertTrue(t(0, 0, forMs = 20_000).second); assertEquals("2 aircraft heard" to false, t(2, 50))
        val l = parseAircraft(json, now)
        assertEquals("1,234 messages · farthest 263 mi", listeningDetail(1234, l.map { it.lat to it.lon }, 39.74 to -104.99)); assertEquals("0 messages", listeningDetail(0, emptyList(), 39.0 to -105.0))
    }

    @Test fun changingTheSourceStartsOver() = runBlocking {
        val s = AircraftState({ now }) { _, _, _ -> AirAnswer(parseAircraft(json, now), null) }
        s.update(denver); s.selected = "ab84ab"; s.reset(); assertTrue(s.aircraft.isEmpty()); assertNull(s.shown); assertNull(s.updatedAt)
        s.heard(parseAircraft(json, now)); assertEquals(2, s.aircraft.size); s.reset(); assertEquals("asks right away", 3_000, s.waitMs(denver, 60))
    }
}
