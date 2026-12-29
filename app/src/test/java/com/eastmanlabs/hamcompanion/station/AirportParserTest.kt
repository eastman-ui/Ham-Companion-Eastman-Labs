package com.eastmanlabs.hamcompanion.station

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class AirportParserTest {
    private val json = """{"asOf":"2026-12-24","source":"FAA NASR","airports":[{"id":"KTOA","name":"Zamperini Field","city":"Torrance",
        "lat":33.8034,"lon":-118.34,"freqs":[["ATIS",125.6,"ATIS"],["TWR",124.0,"TORRANCE TWR"]]}]}"""

    @Test fun oneReceiveOnlyAmStationPerFrequency() {
        val (asOf, stations) = parseAirports(json.byteInputStream())
        assertEquals(LocalDate.of(2026, 12, 24), asOf)
        assertEquals(2, stations.size)
        val atis = stations.first { it.notes!!.startsWith("ATIS") }
        assertEquals(StationKind.Airport, atis.kind)
        assertEquals("KTOA", atis.callsign)
        assertEquals("AM", atis.mode)
        assertEquals(125.6, atis.outputMhz, 1e-9)
        assertEquals(atis.outputMhz, atis.inputMhz, 1e-9) // simplex; the radio makes it receive-only (not a ham band)
        assertEquals("FAA NASR", atis.source)
        assertTrue(atis.notes!!.contains("Zamperini Field"))
        assertEquals(2, stations.map { it.id }.toSet().size)
    }

    @Test fun channelNameIsIdentAndType() {
        val (_, stations) = parseAirports(json.byteInputStream())
        assertEquals(setOf("KTOA-ATIS", "KTOA-TWR"), stations.map { defaultName(it) }.toSet())
    }
}
