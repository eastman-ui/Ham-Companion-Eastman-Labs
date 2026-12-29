package com.eastmanlabs.hamcompanion.station

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class DmrTest {
    private val index = """{"asOf":"2026-12-25","repeaters":{"110701":{"cc":1,"net":"SARGE","tgs":[[2,2,"Local"]]},
        "313374":{"cc":3,"net":"Brandmeister","tgs":[[313374,1,"Home"],[31093,2,"Ohio"]]},"110609":{"cc":1,"net":"Mountain West DMR","tgs":[]}}}"""

    private val hearham = """[{"id":13796,"callsign":"wn2xfo","latitude":40.5,"longitude":-79.9,"city":"Etna, PA","mode":"DMR","encode":"CC3",
        "decode":"","frequency":442725000,"offset":5000000,"description":"Network: BM","operational":1,"internet_node":"313374"},
        {"id":1,"callsign":"NI6BB","latitude":33.7,"longitude":-118.3,"city":"San Pedro","mode":"FM","encode":"100.0","decode":"",
        "frequency":146940000,"offset":-600000,"description":"","operational":1,"internet_node":""}]"""

    @Test fun hearHamDmrIsItsOwnKindWithRadioId() {
        val (dmr, fm) = parseHearHam(hearham.byteInputStream(), LocalDate.of(2026, 12, 25))
        assertEquals(StationKind.Dmr, dmr.kind); assertEquals("DMR", dmr.mode)
        assertEquals("313374", dmr.radioId)
        assertEquals(StationKind.Repeater, fm.kind); assertNull(fm.radioId)
    }

    @Test fun oneChannelPerTalkgroupAndSlot() {
        val (_, idx) = parseDmrIndex(index.byteInputStream())
        val rpt = parseHearHam(hearham.byteInputStream(), LocalDate.of(2026, 12, 25)).first()
        val ch = dmrChannels(rpt, idx[rpt.radioId])
        assertEquals(listOf(DmrTarget(3, 1, 313374, "Home", false), DmrTarget(3, 2, 31093, "Ohio", false)), ch.map { dmrTarget(it) })
        assertEquals(2, ch.map { it.id }.toSet().size)
        assertEquals(listOf("WN2XFO 313374/1", "WN2XFO 31093/2"), ch.map { defaultName(it) })
        assertEquals(rpt.outputMhz, ch[0].outputMhz, 0.0); assertEquals(rpt.inputMhz, ch[0].inputMhz, 0.0)
    }

    @Test fun noTalkgroupListFallsBackToLocalGuess() {
        val (_, idx) = parseDmrIndex(index.byteInputStream())
        val rpt = rpt("WX6D", 443.4375, mode = "DMR", input = 448.4375, kind = StationKind.Dmr, notes = "RadioID 110609")
        assertEquals(listOf(DmrTarget(1, 2, 9, "Local", true)), dmrChannels(rpt, idx["110609"]).map { dmrTarget(it) })
        // unknown repeater: color code from HearHam's CC note, else 1
        assertEquals(DmrTarget(7, 2, 9, "Local", true), dmrTarget(dmrChannels(rpt.copy(notes = "RadioID 999 · CC7"), null).single()))
    }
}
