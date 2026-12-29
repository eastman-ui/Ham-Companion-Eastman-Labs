package com.eastmanlabs.hamcompanion.trip

import com.eastmanlabs.hamcompanion.map.FakeStations
import com.eastmanlabs.hamcompanion.station.Band
import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.rpt
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CorridorTest {
    // Straight north from San Pedro, about 69 miles.
    private val route = listOf(LatLon(33.74, -118.29), LatLon(34.74, -118.29))
    private val milesPerDegLon = 69.0 * kotlin.math.cos(Math.toRadians(34.0))
    private fun at(call: String, mileNorth: Double, mileEast: Double = 0.0, out: Double = 146.88, mode: String = "FM") =
        rpt(call, out, mode = mode, lat = 33.74 + mileNorth / 69.0, lon = -118.29 + mileEast / milesPerDegLon)

    @Test fun densifyKeepsEndsAndStepsAboutAMile() {
        val d = densify(route, 1.0)
        assertEquals(route.first(), d.first()); assertEquals(route.last(), d.last())
        assertTrue(d.size in 69..72)
    }

    @Test fun drivingOrderWithinCorridor() {
        val s = listOf(at("LATE", 50.0, 3.0), at("EARLY", 10.0, -2.0), at("FAROFF", 30.0, 20.0), at("MID", 30.0, 8.0))
        val got = alongRoute(route, s, corridorMiles = 10.0)
        assertEquals(listOf("EARLY", "MID", "LATE"), got.map { it.station.callsign })
        assertEquals(10.0, got[0].mile, 1.5)
        assertEquals(8.0, got[1].offMiles, 1.0)
    }

    @Test fun thinKeepsEvenSpread() {
        fun a(m: Double) = AlongRoute(at("M${m.toInt()}", m), m, 0.0)
        val got = thin(listOf(a(0.0), a(1.0), a(2.0), a(30.0), a(60.0)), max = 3)
        assertEquals(listOf(0.0, 30.0, 60.0), got.map { it.mile })
    }

    @Test fun thinUnderMaxUnchanged() {
        val l = listOf(AlongRoute(at("A", 1.0), 1.0, 0.0))
        assertEquals(l, thin(l, 30))
    }

    @Test fun repeatersAlongFiltersBandModeAndDedupes() = runTest {
        val q = FakeStations(listOf<Station>(
            at("TWO", 5.0), at("SEVENTY", 20.0, out = 445.5), at("DMR", 25.0, mode = "DMR"), at("TWO2", 60.0, 1.0),
        ))
        val got = repeatersAlong(q, route, corridorMiles = 10.0, bands = setOf(Band.TwoMeter), max = 30)
        assertEquals(listOf("TWO", "TWO2"), got.map { it.station.callsign })
    }
}
