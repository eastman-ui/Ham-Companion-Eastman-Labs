package com.eastmanlabs.hamcompanion.aprs

import org.junit.Assert.assertEquals
import org.junit.Test

class InboxJoinTest {
    private fun m(text: String, at: Long, from: String = "WXBOT") = InboxMessage(from = from, to = "N0CALL-7", text = text, msgId = null, at = at)
    private val part1 = "Ottawa Hills OH. Hazardous Weather Outlook, Today,Slight Chance Rai"

    @Test fun joinsFullMessageWithFollowUp() {
        // newest first, as the inbox lists them
        val out = joinSplitMessages(listOf(m("n then Partly Sunny 20% High 56", 44_000), m(part1, 40_000)))
        assertEquals(listOf(part1 + "n then Partly Sunny 20% High 56"), out.map { it.text })
        assertEquals(44_000L, out.single().at)
    }

    @Test fun keepsUnrelatedApart() {
        assertEquals(2, joinSplitMessages(listOf(m("short", 44_000), m("hi there", 40_000))).size)           // first not full
        assertEquals(2, joinSplitMessages(listOf(m("tail", 44_000, from = "W8XYZ"), m(part1, 40_000))).size) // other sender
        assertEquals(2, joinSplitMessages(listOf(m("tail", 140_000), m(part1, 40_000))).size)                // too late
    }

    @Test fun joinsThreeParts() {
        val out = joinSplitMessages(listOf(m("c", 48_000), m(part1, 44_000), m(part1, 40_000)))
        assertEquals(listOf(part1 + part1 + "c"), out.map { it.text })
    }

    @Test fun joinsWordBoundarySplitWithin60s() {
        val a = "Ottawa Hills OH. Current conditions: Cloudy, 41F, wind W 8 mph, " // 64 chars, split between words
        val out = joinSplitMessages(listOf(m("humidity 71%", 85_000), m(a, 40_000)))
        assertEquals(listOf(a + "humidity 71%"), out.map { it.text })
    }

    @Test fun wordBoundarySplitGetsItsSpaceBack() {
        // real WXBOT pair (raw packets via N8LPQ-10): the space at the split is dropped, so part 1 is 66 chars
        val a = "Sylvania OH. Hazardous Weather Outlook, Tonight,Partly Cloudy then"
        val out = joinSplitMessages(listOf(m("Chance Rain 40% Low 45", 44_000), m(a, 40_000)))
        assertEquals(listOf("$a Chance Rain 40% Low 45"), out.map { it.text })
    }

    @Test fun fullLengthWithoutFollowUpLooksCut() {
        assertEquals(true, looksCut(m("Sylvania OH. Hazardous Weather Outlook, Wednesday,Rain then Rain Li", 0)))
        assertEquals(false, looksCut(m("Chance Rain 40% Low 45", 0)))
    }
}
