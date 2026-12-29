package com.eastmanlabs.hamcompanion.export

import com.eastmanlabs.hamcompanion.export.ExportResult.Ok
import com.eastmanlabs.hamcompanion.export.ExportResult.Refused
import com.eastmanlabs.hamcompanion.station.Tone
import com.eastmanlabs.hamcompanion.station.rpt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Dm32CsvTest {
    private val fixture = javaClass.classLoader!!.getResource("dm32-official-cps_channels.csv")!!.readText().split("\r\n")
    private val ni6bb = rpt("NI6BB", 146.88, input = 146.28, tone = Tone.Ctcss(88.5))
    private fun rows(vararg c: Channel) = (dm32Csv(c.toList()) as Ok).csv.split("\r\n")
    private fun field(c: Channel, i: Int) = rows(c)[1].split(",")[i]

    @Test fun headerMatchesSample() = assertEquals(fixture[0], rows(Channel("NI6BB2", ni6bb))[0])
    @Test fun rowMatchesSample() = assertEquals(fixture[1].replace("L 2M-1 NI6BB", "NI6BB2"), rows(Channel("NI6BB2", ni6bb))[1])
    @Test fun numbersFromOne() = assertEquals(listOf("1", "2"), rows(Channel("A2", ni6bb), Channel("B2", ni6bb)).drop(1).take(2).map { it.substringBefore(",") })
    @Test fun noTone() = assertEquals("None", field(Channel("X2", rpt("X", 146.52, input = 146.52)), 33))
    @Test fun dcsTone() = assertEquals("D023N", field(Channel("X2", rpt("X", 146.52, tone = Tone.Dcs(23))), 33))
    @Test fun fiveDecimals() = assertEquals("449.03750", field(Channel("X70", rpt("X", 449.0375)), 3))
    @Test fun narrow() = assertEquals("12.5KHz", field(Channel("X2", rpt("X", 146.52, notes = "narrow")), 6))
    @Test fun dmrRefused() = assertTrue(dm32Csv(listOf(Channel("W6TRW70", rpt("W6TRW", 446.05, mode = "DMR")))) is Refused)
    @Test fun longNameRefused() = assertTrue(dm32Csv(listOf(Channel("A".repeat(17), ni6bb))) is Refused)
    @Test fun outOfBandRefused() = assertTrue(dm32Csv(listOf(Channel("W6X", rpt("W6X", 224.5)))) is Refused)
    @Test fun emptyRefused() = assertTrue(dm32Csv(emptyList()) is Refused)
    @Test fun rxToneNotExported() = assertEquals("None", field(Channel("R2", ni6bb.copy(rxTone = Tone.Ctcss(88.5))), 32))
}
