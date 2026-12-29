package com.eastmanlabs.hamcompanion.export

import com.eastmanlabs.hamcompanion.station.DmrRepeater
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.Talkgroup
import com.eastmanlabs.hamcompanion.station.Tone
import com.eastmanlabs.hamcompanion.station.dmrChannels
import com.eastmanlabs.hamcompanion.station.rpt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RadioFoundryYamlTest {
    private val dmrRpt = rpt("K6FAR", 440.2, mode = "DMR", input = 445.2, kind = StationKind.Dmr, notes = "RadioID 313374")
    private val tgs = dmrChannels(dmrRpt, DmrRepeater(3, "BM", listOf(Talkgroup(91, 1, "World"), Talkgroup(3106, 2, "Cal: North"))))
    private val fm = rpt("NI6BB", 146.94, input = 146.34, tone = Tone.Ctcss(100.0))
    private val gmrs = rpt("WSPQ", 462.6, input = 467.6, kind = StationKind.Gmrs)

    @Test fun writesQdmrYamlForRadioFoundry() {
        val got = radioFoundryYaml(listOf(Channel("K6FAR 91/1", tgs[0]), Channel("K6FAR 3106/2", tgs[1]), Channel("NI6BB2", fm), Channel("WSPQ", gmrs)),
            dmrId = 3123456, callsign = "N0CALL") as ExportResult.Ok
        assertEquals("""
version: 0.15.1
settings:
  defaultID: id1
radioIDs:
  - dmr: {id: id1, name: "N0CALL", number: 3123456}
contacts:
  - dmr: {id: cont1, name: "World", type: GroupCall, number: 91, ring: false, openGD77: {timeSlotOverride: None}}
  - dmr: {id: cont2, name: "Cal: North", type: GroupCall, number: 3106, ring: false, openGD77: {timeSlotOverride: None}}
groupLists:
  - {id: grp1, name: "K6FAR TS1", contacts: [cont1]}
  - {id: grp2, name: "K6FAR TS2", contacts: [cont2]}
channels:
  - dmr: {id: ch1, name: "K6FAR 91/1", rxFrequency: 440.2, txFrequency: 445.2, rxOnly: false, power: High, colorCode: 3, timeSlot: TS1, contact: cont1, groupList: grp1}
  - dmr: {id: ch2, name: "K6FAR 3106/2", rxFrequency: 440.2, txFrequency: 445.2, rxOnly: false, power: High, colorCode: 3, timeSlot: TS2, contact: cont2, groupList: grp2}
  - fm: {id: ch3, name: "NI6BB2", rxFrequency: 146.94, txFrequency: 146.34, rxOnly: false, power: High, bandwidth: Wide, txTone: {ctcss: 100.0}, squelch: 1}
  - fm: {id: ch4, name: "WSPQ", rxFrequency: 462.6, txFrequency: 467.6, rxOnly: true, power: High, bandwidth: Wide, squelch: 1}
zones:
  - {id: zone1, name: "Ham Companion", A: [ch1, ch2, ch3, ch4]}
""".trimStart(), got.csv)
    }

    @Test fun refusesWithoutDmrIdOrOutOfRange() {
        val r = radioFoundryYaml(listOf(Channel("K6FAR 91/1", tgs[0]), Channel("KTOA-ATIS", rpt("KTOA", 125.6, mode = "AM", input = 125.6, kind = StationKind.Airport))),
            dmrId = null, callsign = "N0CALL") as ExportResult.Refused
        assertTrue(r.reasons.any { "DMR ID" in it })
        assertTrue(r.reasons.any { it.startsWith("KTOA-ATIS") })
    }

    @Test fun zonesHoldEightyChannels() {
        val many = (1..81).map { Channel("FM$it", rpt("W$it", 146.0 + it * 0.001, input = 146.0 + it * 0.001)) }
        val text = (radioFoundryYaml(many, dmrId = null, callsign = null) as ExportResult.Ok).csv
        assertTrue(text.contains("name: \"Ham Companion 1\"")); assertTrue(text.contains("{id: zone2, name: \"Ham Companion 2\", A: [ch81]}"))
    }
}
