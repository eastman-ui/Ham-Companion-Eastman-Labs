package com.eastmanlabs.hamcompanion.station

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class MyRepeatersTest {
    private val today = LocalDate.of(2026, 12, 27)
    private fun one(text: String) = parseRepeaterFile(text, today).let { (it.placed + it.unplaced).single() }

    // ---- files ----
    @Test fun plainCsvWithCoordinates() {
        val r = parseRepeaterFile("""
            Output,Offset,Input,Tone up / down,Call,State,County,City,Band,Modes,Club / sponsor,Latitude,Longitude
            146.880,−0.600,146.280,88.5 / same,NI6BB,CA,Los Angeles County,San Pedro,2m,FM,,33.7420,-118.2770
            147.360,+0.600,147.960,97.4 / 100.0,K6VGP,CA,Los Angeles County,Rancho Palos Verdes,2m,FM,DARN,33.7460,-118.3360
            446.060,−5.000,441.060,none,N6DVA,CA,Los Angeles County,Rancho Palos Verdes,70cm,DMR CC/NAC 1,,33.7460,-118.3360
        """.trimIndent(), today)
        assertEquals(3, r.placed.size); assertEquals(0, r.unplaced.size)
        val (a, b, c) = r.placed
        assertEquals("NI6BB", a.callsign); assertEquals(146.88, a.outputMhz, 1e-9); assertEquals(146.28, a.inputMhz, 1e-9)
        assertEquals(Tone.Ctcss(88.5), a.txTone); assertEquals(Tone.Ctcss(88.5), a.rxTone); assertEquals("San Pedro, CA", a.city); assertEquals(MY_SOURCE, a.source)
        assertEquals(Tone.Ctcss(97.4), b.txTone); assertEquals(Tone.Ctcss(100.0), b.rxTone)
        assertEquals(StationKind.Dmr, c.kind); assertEquals("CC1", c.notes); assertEquals(Tone.None, c.txTone)
    }
    @Test fun offsetOnlyCsv() {
        assertEquals(444.08, one("Callsign;Frequency (MHz);Offset;Lat;Lon\nKA6WIN;449.080;-5.0;33.7;-118.3").inputMhz, 1e-9)
        assertEquals(146.28, one("Callsign,Frequency,Duplex,Offset,Lat,Lon\nNI6BB,146.88,-,600,33.7,-118.3").inputMhz, 1e-9)
    }
    @Test fun chirpCsvHasNoLocations() {
        val r = parseRepeaterFile("""
            Location,Name,Frequency,Duplex,Offset,Tone,rToneFreq,cToneFreq,DtcsCode,DtcsPolarity,RxDtcsCode,CrossMode,Mode,TStep,Skip,Power,Comment
            0,NI6BB,146.880000,-,0.600000,TSQL,88.5,88.5,023,NN,023,Tone->Tone,FM,5.00,,5.0W,"San Pedro, Battleship"
            1,K6CHE,146.145000,+,0.600000,Tone,156.7,88.5,023,NN,023,Tone->Tone,FM,5.00,,5.0W,
            2,SIMPLEX,146.520000,,0.600000,,88.5,88.5,023,NN,023,Tone->Tone,FM,5.00,,5.0W,
            3,X,446.000000,-,5.000000,DTCS,88.5,88.5,047,NN,047,Tone->Tone,NFM,5.00,,5.0W,
            4,BAD,,,,,,,,,,,,,,,
        """.trimIndent(), today)
        assertEquals(0, r.placed.size); assertEquals(4, r.unplaced.size); assertEquals(1, r.skipped)
        val (a, b, c, d) = r.unplaced
        assertEquals(146.28, a.inputMhz, 1e-9); assertEquals(Tone.Ctcss(88.5), a.rxTone); assertEquals("San Pedro, Battleship", a.notes); assertNull(a.city)
        assertEquals(Tone.Ctcss(156.7), b.txTone); assertEquals(Tone.None, b.rxTone)
        assertEquals(146.52, c.inputMhz, 1e-9); assertEquals(Tone.None, c.txTone)
        assertEquals(Tone.Dcs(47), d.txTone)
        assertTrue(r.place(33.7, -118.3).all { it.lat == 33.7 && it.notes!!.startsWith("Location not in") })
    }
    @Test fun jsonList() {
        val s = one("""{"count":1,"repeaters":[{"callsign":"NI6BB","output":146.88,"input":146.28,"uplink_tone":"88.5","modes":["FM"],"location":{"lat":33.742,"lon":-118.277},"club":null}]}""")
        assertEquals(33.742, s.lat, 1e-9); assertEquals(Tone.Ctcss(88.5), s.txTone); assertEquals("FM", s.mode)
    }
    @Test fun wrongFilesSayWhatToDo() {
        for (bad in listOf("<?xml version='1.0'?><gpx/>", "hello", "", "Frequency,Call\n,\n"))
            assertTrue(bad, runCatching { parseRepeaterFile(bad, today) }.exceptionOrNull() is IllegalArgumentException)
    }

    // ---- form ----
    private val draft = RepeaterDraft("ni6bb", "146.880", "-0.6", "88.5", "", "FM", "", "San Pedro, CA", "33.742", "-118.277", "Battleship")
    @Test fun draftSavesAndEditsBack() {
        val s = draft.toStation(today).getOrThrow()
        assertEquals("NI6BB", s.callsign); assertEquals(146.28, s.inputMhz, 1e-9); assertEquals(Tone.Ctcss(88.5), s.txTone)
        assertEquals(draft.copy(callsign = "NI6BB", output = "146.88"), s.toDraft())
        val dmr = draft.copy(mode = "DMR", colorCode = "7", txTone = "").toStation(today).getOrThrow()
        assertEquals("CC7\nBattleship", dmr.notes); assertEquals("7", dmr.toDraft().colorCode); assertEquals("Battleship", dmr.toDraft().notes)
    }
    @Test fun draftSaysWhatIsWrong() {
        fun msg(d: RepeaterDraft) = d.toStation(today).exceptionOrNull()?.message.orEmpty()
        assertTrue(msg(draft.copy(output = "")).contains("output frequency"))
        assertTrue(msg(draft.copy(lat = "")).contains("where the repeater is"))
        assertTrue(msg(draft.copy(txTone = "abc")).contains("Tone to send"))
        assertTrue(msg(draft.copy(offset = "600")).contains("MHz"))
    }

    // ---- photo text ----
    @Test fun readsUsRepeatersPage() {
        val d = readRepeaterText("USRepeaters.com\nNI6BB · 146.880\nSan Pedro, California · 2m\nWinter Storm Watch until 10:00 AM Sat, Jan 2\nOutput (you listen)\n146.880\nInput (you transmit)\n146.280\nOffset\n−0.600\nUplink tone (you send)\n88.5\nDownlink tone (repeater sends)\n88.5\nModes\nFM\nNOAA 162.525 MHz (WX7) · WNG584")!!
        assertEquals(RepeaterDraft("NI6BB", "146.88", "-0.6", "88.5", "88.5", "FM", city = "San Pedro, California"), d)
    }
    @Test fun readsTableRowAndColumnOrder() {
        val row = readRepeaterText("147.360 +0.600 147.960 97.4 / 100.0 K6VGP CA Los Angeles County Rancho Palos Verdes 2m FM Downlink")!!
        assertEquals("K6VGP", row.callsign); assertEquals("+0.6", row.offset); assertEquals("97.4", row.txTone); assertEquals("100.0", row.rxTone)
        val split = readRepeaterText("Output\nInput\nTone\n449.080\n444.080\n100.0\nKA6WIN")!!
        assertEquals("449.08", split.output); assertEquals("-5", split.offset); assertEquals("100.0", split.txTone); assertEquals("", split.rxTone)
    }
    @Test fun readsHandwrittenStyleNotes() {
        val d = readRepeaterText("K6CHE repeater\n146.145+ PL 156.7")!!
        assertEquals("+0.6", d.offset); assertEquals("156.7", d.txTone); assertEquals("K6CHE", d.callsign)
        val minus = readRepeaterText("W6XYZ 147.105 (-) PL 100")!!
        assertEquals("-0.6", minus.offset); assertEquals("100.0", minus.txTone)
        assertEquals("146.88", readRepeaterText("146,880 MHz")!!.output)
        assertEquals("DCS 023", readRepeaterText("445.500 DCS 023")!!.txTone)
    }
    @Test fun readsDmrAndCoordinates() {
        val d = readRepeaterText("N6DVA 446.060 -5.000 DMR Color Code 1\n33.7460, -118.3360")!!
        assertEquals("DMR", d.mode); assertEquals("1", d.colorCode); assertEquals("33.746", d.lat); assertEquals("-118.336", d.lon)
    }
    @Test fun fixesAMisreadDigitInTheCallsign() {
        // What the phone's text reader really returned for a USRepeaters page.
        val d = readRepeaterText("A USRepeaters.com\nSan Pedro/ NIGBB 146.880\nNIGBB146.880\nSan Pedro, California 2m\nOutput (you listen)\nFrom the National Weather Service. Tap an alert\n146.880\nModes\nFM\nInput (you transmit)\n146.280\nOffset\n-0.600\nUplink tone (you send)\n88.5\nDownlink tone (repeater\nsends)\n88.5")!!
        assertEquals(RepeaterDraft("NI6BB", "146.88", "-0.6", "88.5", "88.5", "FM", city = "San Pedro, California"), d)
        assertEquals("", readRepeaterText("SWISS 146.880 NOTES WIND")!!.callsign)
        assertEquals("K6CHE", readRepeaterText("NOAA 146.145 K6CHE")!!.callsign)
    }
    @Test fun noFrequencyNoDraft() { assertNull(readRepeaterText("Lunch menu 12.50 and 162.550 weather")) }

    // ---- storage ----
    @Test fun mineSurvivesRefreshAndHidesTheDownloadedCopy() = runTest {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), StationDb::class.java).allowMainThreadQueries().build()
        val dao = db.stations()
        val mine = draft.toStation(today).getOrThrow()
        dao.saveMine(listOf(mine))
        dao.replaceSource("hearham", listOf(rpt("NI6BB", 146.88).copy(source = "hearham"), rpt("K6CHE", 146.145).copy(source = "hearham")))
        assertEquals(setOf(mine.id, "K6CHE_146.145"), dao.inBox(33.0, -119.0, 34.5, -117.5, StationKind.entries.toSet(), 33.7, -118.3).map { it.id }.toSet())
        assertEquals(listOf(mine), dao.search("NI6BB"))
        val moved = draft.copy(lat = "33.9").toStation(today).getOrThrow()
        dao.saveMine(listOf(moved), replaces = mine.id)
        assertEquals(listOf(moved), dao.mine())
        dao.deleteMine("K6CHE_146.145"); assertEquals(1, dao.search("K6CHE").size) // only the user's own can be deleted
        dao.deleteMine(moved.id); assertEquals(emptyList<Station>(), dao.mine())
        db.close()
    }

    @Test fun myCopyHidesDownloadedOneWithoutLocation() {
        val lost = rpt("K2GXT", 442.075, lat = 0.0, lon = 0.0).copy(source = "hearham")
        val mine = rpt("K2GXT", 442.075, lat = 43.1, lon = -77.6).copy(id = "mine:1", source = MY_SOURCE)
        assertEquals(listOf(mine), preferMine(listOf(lost, mine)))
    }
}
