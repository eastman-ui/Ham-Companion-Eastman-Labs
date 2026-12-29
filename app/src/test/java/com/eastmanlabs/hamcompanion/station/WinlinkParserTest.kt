package com.eastmanlabs.hamcompanion.station

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class WinlinkParserTest {
    private val all = parseWinlinkGateways(javaClass.classLoader!!.getResourceAsStream("winlink-sample.json")!!)

    @Test fun onlyVhfUhfPacket() = assertEquals(listOf("AA3E-10", "W8HHF-10"), all.mapNotNull { it.callsign }.sorted())
    @Test fun w8hhf() {
        val s = all.single { it.callsign == "W8HHF-10" }
        assertEquals(StationKind.WinlinkGateway, s.kind)
        assertEquals(145.05, s.outputMhz, 1e-6); assertEquals(145.05, s.inputMhz, 1e-6)
        assertEquals("PACKET", s.mode); assertEquals(Tone.None, s.txTone)
        assertEquals(41.639, s.lat, 1e-3); assertEquals("winlink", s.source)
        assertTrue(s.notes!!.contains("EN81FP")); assertTrue(s.notes!!.contains("Downtown Toledo"))
    }
    @Test fun asOfFromLastStatus() = all.forEach { assertEquals(LocalDate.of(2026, 12, 6), it.asOf) }
    @Test fun packetIsUsableOnUvPro() = assertFalse(uvProProblems(all.first()).any { it.startsWith("Digital") })
    @Test fun aprsChipAvailable() {
        assertTrue(APRS_KINDS.all { it in AVAILABLE_KINDS })
        assertTrue(StationKind.WinlinkGateway in AVAILABLE_KINDS)
    }
    @Test fun keepsOnly1200Baud() {
        val json = """{"Gateways":[{"Callsign":"W8NINE-10","BaseCallsign":"W8NINE","Latitude":41.6,"Longitude":-83.6,"LastStatus":"Sun, 06 Dec 2026 15:30:00 UTC","Comments":"",
            "GatewayChannels":[{"SupportedModes":"Packet 9600","Frequency":441000000,"Gridsquare":"EN81"},
                               {"SupportedModes":"VARA FM","Frequency":145070000,"Gridsquare":"EN81"},
                               {"SupportedModes":"Packet 1200","Frequency":145010000,"Gridsquare":"EN81"}]}]}"""
        val rows = parseWinlinkGateways(json.byteInputStream())
        assertEquals(listOf(145.01), rows.map { it.outputMhz })
        assertTrue(rows.single().notes!!.startsWith(PACKET_1200_NOTE))
    }
}
