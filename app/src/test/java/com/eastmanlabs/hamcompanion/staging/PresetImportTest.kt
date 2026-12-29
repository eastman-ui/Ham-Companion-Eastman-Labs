package com.eastmanlabs.hamcompanion.staging

import com.eastmanlabs.hamcompanion.export.Channel
import com.eastmanlabs.hamcompanion.export.ExportResult
import com.eastmanlabs.hamcompanion.export.dm32Csv
import com.eastmanlabs.hamcompanion.export.uvProCsv
import com.eastmanlabs.hamcompanion.station.Tone
import com.eastmanlabs.hamcompanion.station.rpt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PresetImportTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun facts(c: Channel) = c.station.run { listOf(c.name, outputMhz, inputMhz, txTone, rxTone, mode, notes) }
    private fun one(csv: String) = parsePresetFile(csv.trimIndent()).channels.single()

    private val master = """
        Channel #,Bank/Group,Name,RX Freq,TX Freq,RX Tone,TX Tone,Color Code,Timeslot,Talk Group,Mode,Scan Skip,Notes
        1,0-10 mi,PV-564,447.12,442.12,,,1,1,TG 310564,DMR,No,was K6PV 310564
        106,25-35 mi,WR6JPL,147.15,147.75,D365N,100.0,,,,FM,No,was WR6JPL 147.150
        84,10-25 mi,K6PI-Y,145.28,144.68,,,,,,YSF,No,
        247,Simplex & Local,APRS,144.39,RX only,,,,,,FM,Yes,Receive only; was APRS 144.390
        361,Air ATIS,LAXATI,133.8,RX only,,,,,,AM,Yes,Receive only
        371,News FM,KNX,97.1,RX only,,,,,,FM,Yes,Receive only
    """.trimIndent()

    @Test fun channelListWithBothFrequencies() {
        val r = parsePresetFile(master)
        assertEquals(listOf(
            listOf("WR6JPL", 147.15, 147.75, Tone.Ctcss(100.0), Tone.Dcs(365), "FM", null),
            listOf("APRS", 144.39, 144.39, Tone.None, Tone.None, "FM", "Receive only"),
            listOf("LAXATI", 133.8, 133.8, Tone.None, Tone.None, "AM", "Receive only"),
        ), r.channels.map(::facts))
        assertEquals("3 channels, 2 receive-only. Left out: 1 DMR (PV-564), 1 YSF (K6PI-Y), 1 outside 108-520 MHz (KNX).", r.summary)
    }

    @Test fun savedAndLoadedUnchanged() {
        val from = parsePresetFile(master)
        val loaded = SavedPresets(tmp.newFile().also { it.delete() }).save("Mine", from.channels).single()
        assertEquals(from.channels.map(::facts), loaded.channels.map(::facts))
        assertEquals(listOf(false, true, true), loaded.channels.map { it.station.savedReceiveOnly })
    }

    @Test fun neverTransmitsWithoutAClearFrequency() {
        fun rxOnly(row: String, header: String = "Name,RX Freq,TX Freq,Notes") = one("$header\n$row").station.savedReceiveOnly
        assertTrue(rxOnly("A,146.52,,")); assertTrue(rxOnly("A,146.52,none,")); assertTrue(rxOnly("A,146.52,0,")); assertTrue(rxOnly("A,146.52,146.52,RX only"))
        assertTrue(rxOnly("A,146.52,146.52 (receive),"))
        assertTrue(!rxOnly("A,146.52,146.52,Calling")); assertTrue(!rxOnly("A,146.52,Calling", "Name,Frequency,Notes"))
    }

    @Test fun chirp() {
        val r = parsePresetFile("""
            Location,Name,Frequency,Duplex,Offset,Tone,rToneFreq,cToneFreq,DtcsCode,DtcsPolarity,RxDtcsCode,CrossMode,Mode,TStep,Skip,Power,Comment
            0,NI6BB,146.880000,-,0.600000,TSQL,88.5,88.5,023,NN,023,Tone->Tone,FM,5.00,,5.0W,
            1,SIMPLX,146.520000,,0.600000,,88.5,88.5,023,NN,023,Tone->Tone,FM,5.00,,5.0W,
            2,WX1,162.550000,off,0.000000,,88.5,88.5,023,NN,023,Tone->Tone,NFM,5.00,,5.0W,
            3,REV,446.000000,-,5.000000,DTCS,88.5,88.5,047,RN,047,Tone->Tone,FM,5.00,,5.0W,
        """.trimIndent())
        assertEquals(listOf(
            listOf("NI6BB", 146.88, 146.28, Tone.Ctcss(88.5), Tone.Ctcss(88.5), "FM", null),
            listOf("SIMPLX", 146.52, 146.52, Tone.None, Tone.None, "FM", null),
            listOf("WX1", 162.55, 162.55, Tone.None, Tone.None, "FM", "Narrow FM · Receive only"),
        ), r.channels.map(::facts).map { f -> f.toMutableList().also { it[2] = Math.round((it[2] as Double) * 1e6) / 1e6 } })
        assertEquals(listOf("REV"), r.leftOut["with a tone the app can't use"])
    }

    /** Files this app exports come back as the same channels (exports leave the receive tone off on purpose). */
    @Test fun ownExports() {
        val made = listOf(Channel("NI6BB", rpt("NI6BB", 146.88, input = 146.28, tone = Tone.Ctcss(88.5))),
            Channel("K6CHE", rpt("K6CHE", 449.78, input = 444.78, tone = Tone.Dcs(23), notes = "Narrow FM")))
        val want = made.map { it.station.run { listOf(it.name, outputMhz, inputMhz, txTone, Tone.None, "FM", notes) } }
        for (e in listOf(uvProCsv(made), dm32Csv(made))) assertEquals(want, parsePresetFile((e as ExportResult.Ok).csv).channels.map(::facts))
    }

    @Test fun unreadableToneIsLeftOutNotDropped() {
        val r = parsePresetFile("Name,RX Freq,TX Freq,TX Tone\nA,146.88,146.28,88.5\nB,147.36,147.96,D023I\nC,147.36,147.96,see notes")
        assertEquals(listOf("A"), r.channels.map { it.name }); assertEquals(listOf("B", "C"), r.leftOut.values.single())
    }

    @Test fun saysWhyNothingCouldBeUsed() {
        fun why(s: String) = assertThrows(IllegalArgumentException::class.java) { parsePresetFile(s) }.message!!
        assertEquals("No channels these radios can use in this file. Left out: 1 DMR (A).", why("Name,RX Freq,TX Freq,Mode\nA,446.5,441.5,DMR"))
        assertTrue(why("hello,there\n1,2").startsWith("No frequency column")); assertTrue(why("%PDF-1.4").startsWith("This isn't a CSV"))
    }
}
