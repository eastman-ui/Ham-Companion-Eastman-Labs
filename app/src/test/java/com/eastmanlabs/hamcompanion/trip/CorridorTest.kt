package com.eastmanlabs.hamcompanion.trip

import com.eastmanlabs.hamcompanion.map.FakeStations
import com.eastmanlabs.hamcompanion.station.Band
import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.StationKind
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
        val got = stationsAlong(q, route, corridorMiles = 10.0, kinds = setOf(TripKind.Fm), bands = setOf(Band.TwoMeter), max = 30)
        assertEquals(listOf("TWO", "TWO2"), got.map { it.station.callsign })
    }

    private val mixed = FakeStations(listOf<Station>(
        at("FM", 5.0), at("BOTH", 10.0).copy(notes = "Digital modes: Fusion"), at("STAR", 15.0, mode = "D-STAR"),
        at("DMR", 20.0, out = 445.5, mode = "DMR").copy(kind = StationKind.Dmr), at("GMRS", 25.0, out = 462.6).copy(kind = StationKind.Gmrs),
        at("DIGI", 30.0, out = 144.39, mode = "APRS").copy(kind = StationKind.AprsDigi),
        at("KAAA", 35.0, out = 121.8, mode = "AM").copy(id = "a1", kind = StationKind.Airport, notes = "GND"),
        at("KAAA", 35.0, out = 120.3, mode = "AM").copy(id = "a2", kind = StationKind.Airport, notes = "ATIS"),
    ))
    private suspend fun along(vararg kinds: TripKind, bands: Set<Band> = setOf(Band.TwoMeter), max: Int = 30) =
        stationsAlong(mixed, route, 10.0, kinds.toSet(), bands, max)

    @Test fun eachKindFindsItsOwn() = runTest {
        assertEquals(listOf("FM", "BOTH"), along(TripKind.Fm).map { it.station.callsign })
        assertEquals(listOf("BOTH", "STAR"), along(TripKind.Digital).map { it.station.callsign })
        assertEquals(listOf("FM", "BOTH", "STAR"), along(TripKind.Fm, TripKind.Digital).map { it.station.callsign })
        assertEquals(emptyList<String>(), along(TripKind.Dmr).map { it.station.callsign }) // 70 cm is off
        assertEquals(listOf("DMR"), along(TripKind.Dmr, bands = setOf(Band.SeventyCm)).map { it.station.callsign })
        assertEquals(listOf("GMRS", "DIGI", "KAAA"), along(TripKind.Gmrs, TripKind.Aprs, TripKind.Airport, bands = emptySet()).map { it.station.callsign })
        assertEquals(emptyList<AlongRoute>(), along())
    }

    @Test fun anAirportShowsOnceWithItsWeather() = runTest {
        assertEquals(listOf(120.3), along(TripKind.Airport).map { it.station.outputMhz })
    }

    @Test fun commonKindsLeaveRoomForRareOnes() {
        assertEquals(listOf(10, 18, 2), shares(listOf(10, 300, 2), 30))
        assertEquals(listOf(15, 15), shares(listOf(300, 300), 30))
        assertEquals(listOf(4, 3), shares(listOf(4, 3), 30))
    }

    @Test fun onlyWhatARadioCanHoldBecomesChannels() = runTest {
        val all = along(*TripKind.entries.toTypedArray(), bands = setOf(Band.TwoMeter, Band.SeventyCm))
        assertEquals(7, all.size)
        assertEquals(listOf("FM", "BOTH", "DMR", "GMRS", "KAAA"), tripChannels(all).map { it.callsign })
        assertTrue(channelNote(all), channelNote(all).contains("2 are for the map only"))
    }
}
