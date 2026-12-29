package com.eastmanlabs.hamcompanion.radio

import com.eastmanlabs.hamcompanion.winlink.currentRxMhz
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
class UvProTuneTest {
    private val pkt = 145_050_000L
    private fun big(vararg set: RfChannel) = (0 until 32).map { i -> set.firstOrNull { it.id == i } ?: emptyCh(i) }
    private fun radio() = FakeRadio(listOf(big(ch(0, "HOME"), ch(20, "PKT", pkt)), big(ch(3, "APRS", 144_390_000)))).apply { current = 1; chA = 3 }
    private fun snap(r: FakeRadio) = RadioSnapshot("AA:BB", "1", r.groups.mapIndexed { g, l -> RadioGroup(g, "G$g", l.map { decodeRfChannel(it)!! }) }, 0, emptyList(), 0, true, emptyList())
    private suspend fun refused(r: FakeRadio, p: TunePlan): String {
        try { r.applyTune(p) } catch (e: RadioError) { return e.message!! }
        fail("should have been refused"); return ""
    }

    @Test fun planningChangesNothing() = runTest {
        val r = radio()
        assertEquals(TunePlan.Use(pkt, 0, 20, "PKT"), r.planTune(pkt, snap(r)))
        assertEquals(TunePlan.OnIt(144_390_000), r.planTune(144_390_000, null))
        assertEquals("no saved read: added to this group's last empty slot", TunePlan.Add(pkt, 1, 31), r.planTune(pkt, null))
        assertTrue(r.settingsWrites.isEmpty() && r.writes.isEmpty()); assertEquals(1, r.current)
    }

    @Test fun switchesGroupAndChannelThenBack() = runTest {
        val r = radio().apply { chB = 17; dual = 2; scan = true } // side B selected, dual watch and scan on
        val before = r.settingsBody
        val spot = r.applyTune(r.planTune(pkt, snap(r)))!!
        assertEquals(listOf(0, 20, 0, false), listOf(r.current, r.chA, r.dual, r.scan))
        assertArrayEquals("only channel A, scan and dual watch change", before.copyOfRange(2, 9) + before.copyOfRange(10, 22),
            r.settingsWrites.last().let { it.copyOfRange(2, 9) + it.copyOfRange(10, 22) })
        assertNull(r.restoreSpot(spot))
        assertEquals(1, r.current); assertEquals(2, r.dual); assertEquals(17, r.selected); assertTrue(r.scan)
        assertTrue(r.writes.isEmpty() && r.transmitted.isEmpty() && r.kissWrites.isEmpty())
    }

    @Test fun leavesVfoModeAndGoesBack() = runTest {
        val r = radio().apply { current = 0; chA = 252 }
        val spot = r.applyTune(r.planTune(pkt, null))!!
        assertEquals(20, r.chA); assertNull(r.restoreSpot(spot)); assertEquals(252, r.chA)
    }

    @Test fun addsAChannelOnlyInAnEmptySlot() = runTest {
        val r = radio(); val p = r.planTune(pkt, null)
        r.applyTune(p)
        assertEquals(listOf(1 to 31), r.writes); assertEquals(31, r.chA)
        r.channel(1, 31).let { assertEquals("PKT145.050", it.nameText); assertEquals(pkt, it.txHz); assertEquals(false, it.txDisabled) }
    }

    /** Anything short of confirmed on the frequency is an error, so the caller never transmits. */
    @Test fun unconfirmedIsRefusedAndPutBack() = runTest {
        val deaf = radio().apply { ignoresSettings = true }
        assertTrue(refused(deaf, TunePlan.Use(pkt, 0, 20, "PKT")).contains("didn't switch to channel 21")); assertEquals(1, deaf.current)
        val stale = radio(); val p = stale.planTune(pkt, snap(stale)); stale.groups[0][20] = ch(20, "OTHER").encode()
        assertTrue(refused(stale, p).contains("no longer has 145.050")); assertEquals(1, stale.current); assertEquals(3, stale.chA)
        assertTrue(refused(radio(), TunePlan.OnIt(pkt)).contains("moved off"))
    }

    /** The APRS channel's group is full: a free slot in another group does, and it goes back to the first group after. */
    @Test fun fullGroupUsesAnEmptySlotInAnotherGroup() = runTest {
        fun full() = FakeRadio(listOf(big(*(0 until 32).map { ch(it) }.toTypedArray()), big(ch(31)), big())).apply { chA = 21 }
        val r = full(); val p = r.planTune(pkt, snap(r))
        assertEquals(TunePlan.Add(pkt, 1, 30), p); assertTrue(r.writes.isEmpty())
        val spot = r.applyTune(p)!!
        assertEquals(listOf(1 to 30), r.writes); assertEquals(1, r.current); assertEquals(30, r.chA)
        assertNull(r.restoreSpot(spot)); assertEquals(0, r.current); assertEquals(21, r.chA)
        // The last read is out of date and that slot is used now: it isn't overwritten, the next free one is used.
        val old = full(); val q = old.planTune(pkt, snap(old)); old.groups[1][30] = ch(30, "NEW").encode()
        assertEquals("channel 30 in group 2", old.applyTune(q)!!.at); assertEquals(listOf(1 to 29), old.writes); assertEquals("NEW", old.channel(1, 30).nameText)
        val none = full(); val z = none.planTune(pkt, snap(none)); none.groups[1] = big(*(0 until 32).map { ch(it) }.toTypedArray()).map { it.encode() }.toMutableList()
        assertTrue(refused(none, z).contains("no empty channel")); assertTrue(none.writes.isEmpty()); assertEquals(0, none.current)
        assertTrue((full().planTune(pkt, null) as TunePlan.Cannot).why.contains("Read the radio on the Radio tab"))
    }

    /** Seen on a UV-Pro: the channel saved, but one flag read back differently and tuning gave up. */
    @Test fun aFlagTheRadioSetsItselfIsFine() = runTest {
        val r = radio().apply { forcesFlag = true }
        r.applyTune(r.planTune(pkt, null)); assertEquals(31, r.chA)
        r.channel(1, 31).let { assertEquals(pkt, it.txHz); assertTrue(it.flags and FLAG_WIDE != 0) }
    }

    /** The old plan again after the channel did save: use it, don't write or complain. */
    @Test fun channelAlreadyAddedIsUsed() = runTest {
        val r = radio().apply { groups[1][31] = ch(31, "PKT", pkt).encode() }
        r.applyTune(TunePlan.Add(pkt, 1, 31)); assertEquals(31, r.chA); assertTrue(r.writes.isEmpty())
    }

    /** Packet first, then Winlink on another frequency, both from the same old read of the radio. */
    @Test fun secondFrequencyFromAnOldReadGetsItsOwnSlot() = runTest {
        val r = FakeRadio(listOf(big(*(0 until 32).map { ch(it) }.toTypedArray()), big())).apply { chA = 21 }
        val old = snap(r); val other = 145_710_000L
        r.restoreSpot(r.applyTune(r.planTune(pkt, old))!!)
        assertEquals(TunePlan.Add(other, 1, 31), r.planTune(other, old))
        assertEquals("channel 31 in group 2", r.applyTune(r.planTune(other, old))!!.at)
        assertEquals(pkt, r.channel(1, 31).rxHz); assertEquals(other, r.channel(1, 30).rxHz)
    }

    /** What it saw goes into the saved copy, so the next time it finds the channel and doesn't ask. */
    @Test fun addedChannelIsRemembered() = runTest {
        val r = FakeRadio(listOf(big(*(0 until 32).map { ch(it) }.toTypedArray()), big())).apply { chA = 21 }
        val dir = java.nio.file.Files.createTempDirectory("radio").toFile(); val files = RadioFiles(dir)
        files.saveSnapshot(snap(r)); files.markNeedsRead(RadioModel.UvPro)
        r.restoreSpot(r.applyTune(r.planTune(pkt, files.loadSnapshot()), learned = { g, l -> files.updateGroup("AA:BB", g, l) })!!)
        assertEquals(TunePlan.Use(pkt, 1, 31, "PKT145.050"), r.planTune(pkt, files.loadSnapshot()))
        assertTrue("still marked for a full read", files.needsRead(RadioModel.UvPro))
        val was = files.loadSnapshot(); files.updateGroup("OTHER", 1, emptyList()); assertEquals(was, files.loadSnapshot())
        dir.deleteRecursively()
    }

    @Test fun badSaveIsRefused() = runTest {
        val r = radio().apply { ignoresChannelWrites = true }
        assertTrue(refused(r, TunePlan.Add(pkt, 1, 31)).contains("didn't save")); assertEquals(3, r.chA)
    }

    /** Seen on a UV-Pro: it had switched, but its status kept the old channel number, and the app undid the switch. */
    @Test fun staleStatusChannelIsNotBelieved() = runTest {
        val r = radio().apply { staleChannel = 3 }
        val seen = mutableListOf<String>()
        val spot = r.applyTune(r.planTune(pkt, snap(r))) { seen += it }!!
        assertEquals(0, r.current); assertEquals(20, r.selected)
        assertEquals("the screen shows the real frequency", 145.05, r.currentRxMhz()!!, 0.0001)
        assertTrue("$seen", seen.any { "status" in it && "settings" in it })
        assertNull(r.restoreSpot(spot)); assertEquals(1, r.current); assertEquals(3, r.selected)
    }

    /** The dangerous way round: status still shows the packet channel, but the radio is somewhere else. */
    @Test fun staleStatusIsNotOnFrequency() = runTest {
        val r = radio().apply { current = 0; chA = 0; staleChannel = 20 }
        assertEquals(TunePlan.Use(pkt, 0, 20, "PKT"), r.planTune(pkt, null))
        assertTrue(refused(r, TunePlan.OnIt(pkt)).contains("moved off"))
        assertEquals(146.52, r.currentRxMhz()!!, 0.0001)
    }

    @Test fun skipsChannelsThatCantCall() = runTest {
        val c = ch(20, "PKT", pkt)
        for (bad in listOf(c.copy(flags = c.flags or FLAG_TX_DISABLE), c.copy(txHz = pkt - 600_000), c.copy(txSub = 10000))) {
            val r = radio().apply { current = 0; chA = 20; groups[0][20] = bad.encode() }
            assertEquals(TunePlan.Add(pkt, 0, 31), r.planTune(pkt, null))
        }
        assertTrue(radio().planTune(151_820_000, null) is TunePlan.Cannot)
        val full = FakeRadio(listOf((0 until 32).map { ch(it) }))
        assertTrue((full.planTune(pkt, null) as TunePlan.Cannot).why.contains("is full"))
    }

    @Test fun knobTurnedByHandIsLeftAlone() = runTest {
        val r = radio(); val spot = r.applyTune(r.planTune(pkt, snap(r)))!!
        r.chA = 0
        assertNull(r.restoreSpot(spot)); assertEquals(0, r.current); assertEquals(0, r.chA)
    }
}
