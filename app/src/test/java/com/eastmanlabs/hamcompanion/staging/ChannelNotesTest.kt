package com.eastmanlabs.hamcompanion.staging

import com.eastmanlabs.hamcompanion.export.Channel
import com.eastmanlabs.hamcompanion.station.rpt
import com.eastmanlabs.hamcompanion.station.uvProProblems
import org.junit.Assert.assertEquals
import org.junit.Test

class ChannelNotesTest {
    private fun notes(mhz: Double, mode: String = "FM", blocker: String? = null, read: Boolean = blocker != null) =
        Channel("X", rpt("X", mhz, input = mhz, mode = mode)).let { channelNotes(StagedRow(it, false, uvProProblems(it.station)), blocker, read) }

    @Test fun rangeIsOnlyMentionedForHf() {
        assertEquals(emptyList<String>(), notes(223.5)); assertEquals(emptyList<String>(), notes(121.5, "AM"))
        assertEquals(emptyList<String>(), notes(223.5, blocker = "Out of UV-5R Mini range"))
        assertEquals(listOf("Out of UV-Pro range"), notes(10.0, "AM"))
        assertEquals(listOf("Out of UV-5R Mini range"), notes(10.0, "AM", "Out of UV-5R Mini range"))
        assertEquals(emptyList<String>(), notes(10.0, "AM", read = true)) // the radio that was read takes it
    }

    @Test fun otherReasonsStay() {
        assertEquals(listOf("Digital mode (DMR)"), notes(446.5, "DMR"))
        assertEquals(listOf("AM — not for this radio"), notes(121.5, "AM", "AM — not for this radio"))
    }
}
