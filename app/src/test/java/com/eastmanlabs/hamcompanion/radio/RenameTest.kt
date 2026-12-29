package com.eastmanlabs.hamcompanion.radio

import com.eastmanlabs.hamcompanion.radio.rt950.Rt950Channel
import com.eastmanlabs.hamcompanion.radio.rt950.simRecord
import com.eastmanlabs.hamcompanion.staging.ChannelPlan
import com.eastmanlabs.hamcompanion.staging.NOTE_NOT_HAM
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RenameTest {
    @Test fun uvProRenameKeepsEverythingElse() {
        val c = ch(3, "OLD", rxHz = 146_940_000)
        val r = c.withName("new name 123") as RfChannel
        assertEquals("NEW NAME 1", r.nameText); assertEquals(146_940_000L, r.rxHz)
        assertEquals(c.copy(name = r.name), r)
    }

    @Test fun rt950RenameOnlyTouchesNameBytes() {
        val c = Rt950Channel(7, simRecord(443.3, 448.3, 1230, 885, 0x06, "N2NSA"))
        val r = c.withName("repeater-west") as Rt950Channel
        assertEquals("REPEATER-WES", r.nameText)
        assertArrayEquals(c.bytes.copyOf(20), r.bytes.copyOf(20))
    }

    @Test fun planRenamesUsedSlotOnly() {
        val snap = RadioSnapshot("AA:BB", "1.5", listOf(RadioGroup(0, "G1", listOf(ch(0, "OLD"), emptyCh(1)))), 0, emptyList(), 0, true, emptyList())
        val p = ChannelPlan(snap)
        assertTrue(p.rename(0, 0, "HOME").isSuccess)
        assertEquals("HOME", p.changes.single().after.nameText)
        assertTrue(p.rename(0, 1, "X").isFailure)
        assertTrue(p.rename(0, 0, "  ").isFailure)
        assertTrue(p.rename(0, 0, "OLD").isSuccess); assertTrue(p.changes.isEmpty()) // back to its own name = no change
    }

    @Test fun groupNameMessage() {
        assertArrayEquals(byteArrayOf(0, 2, 0, 59, 2) + "HOME".toByteArray() + ByteArray(6), encodeWriteRegionName(2, "home"))
    }

    @Test fun renameGroupWritesAndChecks() = runTest {
        val r = FakeRadio(listOf(listOf(ch(0)), listOf(ch(0))))
        assertEquals(null, r.renameGroup(1, "Trip"))
        assertEquals("TRIP", r.groupNames[1])
    }

    private fun snap() = RadioSnapshot("AA:BB", "1.5", listOf(RadioGroup(0, "G1", listOf(ch(0, "OLD"), emptyCh(1)))), 0, emptyList(), 0, true, emptyList())

    @Test fun editSetsFrequencyOffsetTone() {
        val p = ChannelPlan(snap())
        assertTrue(p.edit(0, 0, "RPT", 146.94, -0.6, "100.0").isSuccess)
        val a = p.changes.single().after
        assertEquals(146_940_000L, a.rxHz); assertEquals(146_340_000L, a.txHz); assertEquals("100.0", a.toneText); assertEquals("RPT", a.nameText)
        assertEquals(null, p.changes.single().note)
    }

    @Test fun addFillsEmptySlotAndChecksRange() {
        val p = ChannelPlan(snap())
        assertTrue(p.edit(0, 1, "SIMPLEX", 146.52, 0.0, "D023").isSuccess)
        assertEquals("D023", p.changes.single().after.toneText)
        assertTrue(p.edit(0, 1, "X", 300.0, 0.0, "").isFailure)  // outside UV-Pro receive range
        assertTrue(p.edit(0, 1, "X", 146.52, 0.0, "abc").isFailure) // unreadable tone
    }

    @Test fun editOffHamIsReceiveOnly() {
        val p = ChannelPlan(snap())
        assertTrue(p.edit(0, 1, "NOAA", 162.55, 0.0, "").isSuccess)
        assertEquals(NOTE_NOT_HAM, p.changes.single().note)
    }
}
