package com.eastmanlabs.hamcompanion.settings

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class MoreSummaryTest {
    @Test fun mapsSummaryCountsSavedAndImported() {
        assertEquals("None saved", mapsSummary(0, 0))
        assertEquals("1 saved area", mapsSummary(1, 0))
        assertEquals("2 saved areas · 1 imported map", mapsSummary(2, 1))
    }

    @Test fun stationsSummaryUsesNewestDate() {
        assertEquals("None yet", stationsSummary(emptyMap()))
        assertEquals(
            "2 sources · as of 2026-12-20",
            stationsSummary(mapOf("HearHam" to LocalDate.parse("2026-12-01"), "Winlink" to LocalDate.parse("2026-12-20"))),
        )
    }

    @Test fun atakSummaryPrefersTheServerError() {
        assertEquals("Off", atakSummary(on = false, linked = false, error = null))
        assertEquals("Waiting for ATAK", atakSummary(on = true, linked = false, error = null))
        assertEquals("Linked", atakSummary(on = true, linked = true, error = null))
        assertEquals("Server didn't start", atakSummary(on = true, linked = false, error = "port busy"))
    }
}
