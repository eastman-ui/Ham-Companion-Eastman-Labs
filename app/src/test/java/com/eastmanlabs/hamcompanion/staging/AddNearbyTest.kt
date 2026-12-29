package com.eastmanlabs.hamcompanion.staging

import com.eastmanlabs.hamcompanion.map.FakeStations
import com.eastmanlabs.hamcompanion.station.Band
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.rpt
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class AddNearbyTest {
    private val here = 33.74 to -118.29
    private val q = FakeStations(listOf(
        rpt("FAR2", 146.94, lat = 34.6),           // ~60 mi north
        rpt("NEAR70", 445.5, lat = 33.80),
        rpt("NEAR2", 146.88, lat = 33.76),
        rpt("DMR70", 445.0, mode = "DMR", lat = 33.75),
        rpt("MID2", 147.06, lat = 34.0),
        rpt("W6X", 223.94, input = 222.34, lat = 33.79),
        rpt("WSPQ", 462.6, input = 467.6, lat = 33.77, kind = StationKind.Gmrs),
        rpt("W6WL-10", 145.05, mode = "PACKET", lat = 33.78, kind = StationKind.WinlinkGateway),
        rpt("K6DMR", 440.1, mode = "DMR", input = 445.1, lat = 33.76, kind = StationKind.Dmr, notes = "RadioID 110701"),
        rpt("K6FAR", 440.2, mode = "DMR", input = 445.2, lat = 33.79, kind = StationKind.Dmr, notes = "RadioID 313374"),
    ))

    @Test fun twoMeterWithinRangeNearestFirst() = runTest {
        val got = repeatersNear(q, here.first, here.second, miles = 25.0, bands = setOf(Band.TwoMeter), max = 30)
        assertEquals(listOf("NEAR2", "MID2"), got.map { it.callsign })
    }

    @Test fun bothBandsSkipsDigitalAndCaps() = runTest {
        val got = repeatersNear(q, here.first, here.second, miles = 100.0, bands = setOf(Band.TwoMeter, Band.SeventyCm), max = 3)
        assertEquals(listOf("NEAR2", "NEAR70", "MID2"), got.map { it.callsign })
    }

    @Test fun gmrsAndWinlinkByType() = runTest {
        val got = stationsNear(q, here.first, here.second, miles = 25.0,
            kinds = setOf(StationKind.Gmrs, StationKind.WinlinkGateway), bands = setOf(Band.TwoMeter), max = 99)
        assertEquals(listOf("WSPQ", "W6WL-10"), got.map { it.callsign })
    }

    @Test fun repeaterTypeLeavesOthersOut() = runTest {
        val got = stationsNear(q, here.first, here.second, miles = 25.0,
            kinds = setOf(StationKind.Repeater), bands = setOf(Band.TwoMeter, Band.SeventyCm), max = 99)
        assertEquals(listOf("NEAR2", "NEAR70", "MID2"), got.map { it.callsign })
    }

    @Test fun oneTwentyFiveBand() = runTest {
        val got = stationsNear(q, here.first, here.second, miles = 25.0, kinds = setOf(StationKind.Repeater), bands = setOf(Band.OneTwentyFive), max = 99)
        assertEquals(listOf("W6X"), got.map { it.callsign })
        assertEquals("W6X", com.eastmanlabs.hamcompanion.station.defaultName(got.single()))
    }

    @Test fun dmrRepeatersBecomeOneChannelPerTalkgroup() = runTest {
        com.eastmanlabs.hamcompanion.station.DmrIndex.repeaters = mapOf(
            "110701" to com.eastmanlabs.hamcompanion.station.DmrRepeater(1, "SARGE", listOf(com.eastmanlabs.hamcompanion.station.Talkgroup(2, 2, "Local"))),
            "313374" to com.eastmanlabs.hamcompanion.station.DmrRepeater(3, "BM", listOf(com.eastmanlabs.hamcompanion.station.Talkgroup(313374, 1, "Home"),
                com.eastmanlabs.hamcompanion.station.Talkgroup(31093, 2, "Ohio"))))
        val got = stationsNear(q, here.first, here.second, 25.0, setOf(StationKind.Dmr), setOf(Band.SeventyCm), max = 2)
        assertEquals(listOf("K6DMR 2/2", "K6FAR 313374/1"), got.map { com.eastmanlabs.hamcompanion.station.defaultName(it) }) // max counts channels
        assertEquals(emptyList<Any>(), stationsNear(q, here.first, here.second, 25.0, setOf(StationKind.Dmr), setOf(Band.TwoMeter), max = 9))
    }
}
