package com.eastmanlabs.hamcompanion.station

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class TprfnTest {
    @Test fun frequenciesInAnyUnit() {
        assertEquals(listOf(3.596, 145.09, 7.1032, 14.1065, 10.143, 50.65, 7.1032),
            listOf("3.596000", "145090.", "71032", "141065", "10143", "50650", "7.1032   13:00 - 23:59 UTC VARA HF").map { tprfnMhz(it) })
        assertEquals(null, tprfnMhz("See"))
        assertEquals(null, tprfnMhz("1234567"))
    }

    private val hubs = """{"asOf":"2026-12-25","hubs":[
        {"id":"N4SD-11","description":"Virginia","lat":36.8897,"lon":-76.1248,"grid":"FM16","info":{"frequencies":["3596.000","7103.200","145090.","440450."],
          "modes":["VARA HF","VARA FM","Packet"],"services":["BPQ BBS/Mail","TPRFN Routing"],"hours":"24/7","power":"100"}},
        {"id":"K1AJD-7","description":"Augusta, GA","lat":33.2544,"lon":-82.01,"grid":"EM83","info":{"frequencies":["3.596000","7.103200"],"modes":["VARA HF"],"services":["Winlink Gateway"]}}]}"""

    @Test fun hubsBecomePacketBbsStations() {
        val (vhf, hf) = parseTprfn(hubs.byteInputStream())
        assertEquals(StationKind.PacketBbs, vhf.kind); assertEquals("N4SD-11", vhf.callsign)
        assertEquals(145.09, vhf.outputMhz, 1e-6); assertEquals(vhf.outputMhz, vhf.inputMhz, 0.0); assertEquals("PACKET", vhf.mode)
        assertTrue(vhf.notes!!.contains("145.090, 440.450, 3.596, 7.1032 MHz"))
        assertTrue(vhf.notes!!.contains("BPQ BBS/Mail"))
        assertEquals("tprfn", vhf.source); assertEquals(LocalDate.of(2026, 12, 25), vhf.asOf)
        // HF-only hub: shown, but not a VHF packet channel
        assertEquals(3.596, hf.outputMhz, 1e-6); assertEquals("VARA HF", hf.mode)
        assertFalse(hf.notes!!.contains("@"))
    }
}
