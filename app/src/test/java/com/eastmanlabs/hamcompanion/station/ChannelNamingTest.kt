package com.eastmanlabs.hamcompanion.station

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelNamingTest {
    @Test fun twoMeterNameHasNoBandSuffix() = assertEquals("NI6BB", defaultName(rpt("NI6BB", 146.88)))
    @Test fun seventyName() = assertEquals("K8RPT", defaultName(rpt("K8RPT", 444.55)))
    @Test fun sixCharCallFits() = assertEquals("KB8YVY", defaultName(rpt("KB8YVY", 444.65)))
    @Test fun spacesRemoved() = assertEquals("W8AK", defaultName(rpt("w8ak ", 444.275)))
    @Test fun noCallsignUsesFreq() = assertEquals("146520", defaultName(rpt(null, 146.52)))
    @Test fun gmrsSuffix() = assertEquals("WRAB123", defaultName(rpt("WRAB123", 462.675)))
    @Test fun nineCharsFit() = assertEquals("WRAB1234", defaultName(rpt("WRAB1234", 462.675)))
    @Test fun neverOverTen() = assertEquals("WRAB123456", defaultName(rpt("WRAB1234567", 462.675)))
    @Test fun clashDetected() = assertEquals(setOf("K8RPT70"), nameClashes(listOf("K8RPT70", "K8RPT70", "N8LPQ2", "K8RPT70")))
    @Test fun twoTwentyFlagged() = assertEquals(listOf("Out of UV-Pro range"), uvProProblems(rpt("W6X", 224.5)))
    @Test fun dmrFlagged() = assertTrue("Digital mode (DMR)" in uvProProblems(rpt("W6TRW", 446.05, mode = "DMR")))
    @Test fun gmrsNotAProblem() = assertTrue(uvProProblems(rpt("WRAB123", 462.675, kind = StationKind.Gmrs)).isEmpty())
    @Test fun amateurBands() {
        assertTrue(isAmateur(146.52)); assertTrue(isAmateur(223.5)); assertTrue(isAmateur(446.0))
        assertTrue(!isAmateur(151.82)); assertTrue(!isAmateur(462.5625)); assertTrue(!isAmateur(156.8))
    }
    @Test fun normalRepeaterOk() = assertEquals(emptyList<String>(), uvProProblems(rpt("NI6BB", 146.88)))
    @Test fun inputOutOfRangeFlagged() = assertEquals(listOf("Out of UV-Pro range"), uvProProblems(rpt("X", 146.88, input = 53.0)))
}
