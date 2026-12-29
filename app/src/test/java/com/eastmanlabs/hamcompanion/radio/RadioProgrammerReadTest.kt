package com.eastmanlabs.hamcompanion.radio

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class RadioProgrammerReadTest {
    private fun radio(start: Int = 0) = FakeRadio(List(3) { g -> List(4) { ch(it, "G${g}C$it", rxHz = 146_000_000L + g * 100_000 + it * 10_000) } }, current = start)
    private val busy = MutableStateFlow<String?>(null)
    private fun prog(r: FakeRadio) = RadioProgrammer(r, "AA:BB", busy) { 1_000L }

    @Test fun readsEveryGroup() = runTest {
        val r = radio()
        val s = prog(r).readAll()
        assertEquals(3, s.groups.size)
        assertEquals(listOf("G1", "G2", "G3"), s.groups.map { it.name })
        s.groups.forEach { g -> assertEquals(List(4) { r.channel(g.index, it) }, g.channels) }
        assertTrue(s.writable); assertEquals("1.5", s.firmware); assertEquals(listOf(TxBand(136, 174), TxBand(400, 520)), s.txBands)
        assertEquals("AA:BB", s.address); assertEquals(1_000L, s.readAt)
    }

    @Test fun endsOnStartingGroup() = runTest {
        val r = radio(start = 2)
        val s = prog(r).readAll()
        assertEquals(2, s.startGroup); assertEquals(2, r.current)
    }

    @Test fun unconfirmedSwitchReadsCurrentGroupOnly() = runTest {
        val r = radio(start = 1).apply { reportsGroup = false }
        val s = prog(r).readAll()
        assertEquals(1, s.groups.size)
        assertEquals(List(4) { r.channel(1, it) }, s.groups[0].channels)
        assertTrue(s.notes.contains("The radio doesn't report its group, so only the current group was read."))
        assertTrue(r.sent.none { it[3].toInt() == 60 })
    }

    @Test fun encoderMismatchBlocksWriting() = runTest {
        val r = radio()
        r.rawOverride[0 to 3] = ch(3).encode().copyOf(26)
        val s = prog(r).readAll()
        assertFalse(s.writable)
        assertTrue(s.notes.toString(), s.notes.contains("Group 1 channel 4 couldn't be decoded exactly — writing is off for this radio."))
        assertEquals(4, s.groups[0].channels.size)
    }

    @Test fun failedSwitchBackNoted() = runTest {
        val r = radio(start = 0)
        r.onCall = { if (r.sent.count { it[3].toInt() == 0x0D } == 12) r.switchDelayPolls = 100 }
        val s = prog(r).readAll()
        assertTrue(s.notes.toString(), s.notes.any { it.contains("didn't switch back to group 1") })
    }

    @Test fun busyWhileReading() = runTest {
        val r = radio()
        val seen = mutableSetOf<String?>()
        r.onCall = { seen += busy.value }
        prog(r).readAll()
        assertEquals(setOf<String?>("reading radio"), seen); assertNull(busy.value)
        r.onCall = { throw RadioError("Disconnected") }
        try { prog(r).readAll(); fail() } catch (_: RadioError) {}
        assertNull(busy.value)
    }
}
