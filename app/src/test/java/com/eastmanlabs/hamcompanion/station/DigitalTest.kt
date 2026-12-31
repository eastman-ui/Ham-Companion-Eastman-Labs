package com.eastmanlabs.hamcompanion.station

import com.eastmanlabs.hamcompanion.map.REPEATER_MODES
import com.eastmanlabs.hamcompanion.map.allows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class DigitalTest {
    private val day = LocalDate.of(2026, 12, 31)
    private fun hearham(mode: String, encode: String = "", description: String = "", node: String = "") = readHearHam(
        """[{"id":1,"callsign":"N0CALL","latitude":40.0,"longitude":-105.0,"city":"Denver, CO","mode":"$mode","encode":"$encode","decode":"",
        "frequency":447000000,"offset":-5000000,"description":"$description","operational":1,"internet_node":"$node"}]""".byteInputStream(), day).single()

    @Test fun keepsEveryModeAndItsCodes() {
        val s = hearham("P25YSFD-STARM17NXDNDMR/FM ", "77.0/CC5/C/RAN2/NAC250/CAN0", "On a hill")
        assertEquals("FM", s.mode); assertEquals(Tone.Ctcss(77.0), s.txTone)
        assertEquals("Fusion · D-STAR module C · P25 NAC 250 · NXDN RAN 2 · M17 CAN 0 · DMR CC 5", s.digitalText)
        assertEquals("On a hill", s.plainNotes); assertEquals(VoiceMode.entries.toSet(), s.voiceModes)
        assertEquals("FM + Fusion", modeLabel(hearham("YSF/FM", "100.0"))); assertEquals("FM + Fusion", modeLabel(hearham("FM+YSF")))
        assertNull(hearham("YSF/FM", "100.0").digitalCodes); assertEquals("P25 NAC 293", hearham("P25YSFD-STAR/FM", "NAC293").digitalCodes)
    }

    @Test fun oneNamePerMode() {
        listOf("D-star", "DSTAR", "D-STAR    ").forEach { assertEquals("D-STAR", hearham(it).mode) }
        assertEquals("D-STAR module B, linked to REF050 C", hearham("D-STAR", "B", "D-STAR REF050 C").digitalText)
        assertEquals("FM", modeLabel(hearham("NFM"))); assertNull(hearham("NFM").digitalText)
        assertEquals("ATV", modeLabel(hearham("ATV")))
    }

    @Test fun dmrKeepsItsTalkgroupsWhateverElseItDoes() {
        val s = hearham("D-STARDMR", "CC3", node = "310012")
        assertEquals(StationKind.Dmr, s.kind); assertEquals("310012", s.radioId); assertEquals("D-STAR + DMR", modeLabel(s))
        assertEquals("RadioID 310012 · CC3", hearham("DMR", "CC3", node = "310012").notes)
    }

    @Test fun modeFilterIsForRepeaters() {
        val dstar = setOf(VoiceMode.DStar)
        assertEquals(true, dstar.allows(hearham("D-STAR/FM"))); assertEquals(false, dstar.allows(hearham("FM")))
        assertEquals(true, dstar.allows(hearham("DMR"))); assertEquals(false, dstar.allows(hearham("ATV"))); assertEquals(true, REPEATER_MODES.allows(hearham("ATV")))
    }

    private val device = """{"id":310012,"callsign":"n0call","tx":"447.0000","rx":"442.0000","colorcode":1,"lat":40.0,"lng":-105.0,"city":"Denver","last_seen":"2026-12-31 03:17:51","status":3}"""

    @Test fun brandMeisterRepeatersButNotHotspots() {
        val list = "[$device," + listOf(""""id":310012""" to """"id":3100123""", """"rx":"442.0000"""" to """"rx":"447.0000"""", """"lat":40.0,"lng":-105.0""" to """"lat":0,"lng":0""", """"lat":40.0""" to """"lat":null""")
            .joinToString(",") { (a, b) -> device.replace(a, b).also { check(it != device) } } + "]"
        val s = parseBrandMeister(list.byteInputStream(), day).single()
        assertEquals("N0CALL", s.callsign); assertEquals(447.0, s.outputMhz, 0.0); assertEquals(442.0, s.inputMhz, 0.0); assertEquals("310012", s.radioId)
        assertEquals(1, dmrTarget(dmrChannels(s, null).single())!!.colorCode)
        assertEquals(listOf(s), missingFrom(emptyList(), listOf(s)))
        assertEquals(emptyList<Station>(), missingFrom(listOf(hearham("DMR", node = "310012").copy(lat = 10.0)), listOf(s)))
        assertEquals(emptyList<Station>(), missingFrom(listOf(hearham("DMR")), listOf(s)))
        assertEquals(listOf(s), missingFrom(listOf(hearham("DMR").copy(lat = 42.0)), listOf(s)))
    }

    @Test fun brandMeisterNow() {
        val l = parseBmLive(device.dropLast(1) + ""","statusText":"Both Slots Linked","priorityDescription":null}""",
            """[{"talkgroup":"3108","slot":"2","repeaterid":"310012"},{"talkgroup":"93","slot":"1"},{"talkgroup":"0","slot":"1"}]""", mapOf(93 to "North America"))
        assertEquals("Both Slots Linked", l.status); assertNull(l.note)
        assertEquals(listOf(Talkgroup(93, 1, "North America"), Talkgroup(3108, 2, "")), l.repeater.talkgroups)
        assertEquals("Both Slots Linked · last seen 2 hours ago", l.summary(Instant.parse("2026-12-31T05:20:00Z")))
        assertEquals("not connected, last seen 4 years ago", l.summary(Instant.parse("2031-06-01T00:00:00Z")))
        assertEquals("2 hours ago", ago(l.seen!!, Instant.parse("2026-12-31T05:20:00Z"))); assertEquals("1 day ago", ago(l.seen!!, Instant.parse("2027-01-01T04:20:00Z")))
    }
}
