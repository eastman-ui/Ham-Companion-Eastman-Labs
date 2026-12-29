package com.eastmanlabs.hamcompanion.export

import com.eastmanlabs.hamcompanion.export.ExportResult.Ok
import com.eastmanlabs.hamcompanion.export.ExportResult.Refused
import com.eastmanlabs.hamcompanion.station.Tone
import com.eastmanlabs.hamcompanion.station.rpt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UvProCsvTest {
    private fun fixtureLines() = javaClass.classLoader!!.getResource("uvpro-btech-app_toledo.csv")!!.readText().split("\r\n")
    private val n8lpq = rpt("N8LPQ", 146.94, input = 146.34, tone = Tone.Ctcss(103.5))
    private val dmr = rpt("W6TRW", 446.05, mode = "DMR")
    private fun tone(hz: Double?) = rpt("X", 146.94, input = 146.34, tone = hz?.let { Tone.Ctcss(it) } ?: Tone.None)
    private fun ok(vararg c: Channel) = (uvProCsv(c.toList()) as Ok).csv
    private fun row(csv: String) = csv.split("\r\n")[1]

    @Test fun headerMatchesSample() = assertEquals(fixtureLines()[0], ok(Channel("N8LPQ2", n8lpq)).split("\r\n")[0])
    @Test fun rowMatchesSampleFormat() = assertEquals(
        "N8LPQ2,146340000,146940000,10350,0,H,25000,1,0,0,0,0,0,0,0", row(ok(Channel("N8LPQ2", n8lpq))))
    @Test fun crlfAndTrailingNewline() = assertTrue(ok(Channel("N8LPQ2", n8lpq)).endsWith("0\r\n"))
    @Test fun lowTone() = assertEquals("6700", row(ok(Channel("K8TIH2", tone(67.0)))).split(",")[3])
    @Test fun highTone() = assertEquals("25410", row(ok(Channel("K8TIH2", tone(254.1)))).split(",")[3])
    @Test fun noTone() = assertEquals("0", row(ok(Channel("X2", tone(null)))).split(",")[3])
    @Test fun dcsUsesCode() = assertEquals("23", row(ok(Channel("D2", rpt("D", 146.94, input = 146.34, tone = Tone.Dcs(23))))).split(",")[3])
    @Test fun narrowBandwidth() = assertEquals("12500", row(ok(Channel("N2", rpt("N", 146.94, notes = "Narrow FM")))).split(",")[6])
    @Test fun thirtyAllowed() = assertTrue(uvProCsv(List(30) { Channel("C$it", n8lpq) }) is Ok)
    @Test fun thirtyOneRefused() = assertEquals(listOf("30 channels max per group (you have 31)"),
        (uvProCsv(List(31) { Channel("C$it", n8lpq) }) as Refused).reasons)
    @Test fun longNameRefused() = assertTrue(uvProCsv(listOf(Channel("W8AK-70CM-X", n8lpq))) is Refused)
    @Test fun duplicateRefused() = assertTrue(uvProCsv(listOf(Channel("K8RPT70", n8lpq), Channel("K8RPT70", n8lpq))) is Refused)
    @Test fun dmrRefusedWithName() = assertEquals(listOf("W6TRW70: Digital mode (DMR)"), (uvProCsv(listOf(Channel("W6TRW70", dmr))) as Refused).reasons)
    @Test fun emptyRefused() = assertTrue(uvProCsv(emptyList()) is Refused)
    @Test fun commaInNameRefused() = assertTrue(uvProCsv(listOf(Channel("A,B", n8lpq))) is Refused)
    @Test fun rxToneNotExported() = assertEquals("0",
        row(ok(Channel("R2", n8lpq.copy(rxTone = Tone.Ctcss(103.5))))).split(",")[4])
    @Test fun nonHamExportsReceiveOnly() {
        val csv = (uvProCsv(listOf(Channel("MURS1", rpt(null, 151.82, input = 151.82)), Channel("FRS1", rpt(null, 462.5625, input = 462.5625)))) as ExportResult.Ok).csv
        val rows = csv.trim().lines().drop(1).map { it.split(",") }
        assertEquals(listOf("1", "1"), rows.map { it[11] })
    }

    @Test fun hamExportsTransmit() {
        val csv = (uvProCsv(listOf(Channel("NI6BB2", rpt("NI6BB", 146.88)))) as ExportResult.Ok).csv
        assertEquals("0", csv.trim().lines()[1].split(",")[11])
    }
}
