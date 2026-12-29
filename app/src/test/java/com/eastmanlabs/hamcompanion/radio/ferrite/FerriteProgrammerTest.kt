package com.eastmanlabs.hamcompanion.radio.ferrite

import com.eastmanlabs.hamcompanion.export.Channel
import com.eastmanlabs.hamcompanion.radio.RadioFiles
import com.eastmanlabs.hamcompanion.staging.ChannelPlan
import com.eastmanlabs.hamcompanion.staging.OldChannel
import com.eastmanlabs.hamcompanion.staging.SlotChange
import com.eastmanlabs.hamcompanion.station.Tone
import com.eastmanlabs.hamcompanion.station.rpt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FerriteProgrammerTest {
    @get:Rule val tmp = TemporaryFolder()
    private val radio = FakeFerrite()
    private val prog = FerriteProgrammer(radio, "50:F8", MutableStateFlow(null), { null }, quietMs = 300)
    private val ni6bb = Channel("NI6BB2", rpt("NI6BB", 146.88, input = 146.28, tone = Tone.Ctcss(103.5)))
    private fun files() = RadioFiles(tmp.root)
    private fun name(n: Int) = FerriteChannel(n, radio.channels[n], 0).nameText

    @Test fun readShowsZoneAndBattery() = runBlocking {
        val s = prog.readAll {}
        assertEquals("Weather", s.groups[0].name); assertEquals("WX1", s.groups[0].channels[0].nameText)
        assertEquals(64, com.eastmanlabs.hamcompanion.radio.rt950.Rt950Health.last.value?.batteryPercent)
    }

    @Test fun placeAndWrite() = runBlocking {
        val s = prog.readAll {}
        val p = ChannelPlan(s); assertTrue(p.place(0, ni6bb, 0, 1, null).isSuccess)
        val r = prog.write(s, p.changes, files()) {}
        assertNull(r.error); assertTrue(r.allOk); assertNotNull(r.backup)
        assertEquals("NI6BB2", name(991)); assertEquals(0, radio.channels[991]!!.u16(2)); assertEquals(991, radio.channels[991]!!.u16(0))
        assertEquals("NI6BB2", r.snapshot!!.groups[0].channels[1].nameText)
    }

    @Test fun renameExisting() = runBlocking {
        val s = prog.readAll {}
        val p = ChannelPlan(s); p.rename(0, 0, "noaa 1").getOrThrow()
        assertTrue(prog.write(s, p.changes, files()) {}.allOk)
        assertEquals("NOAA 1", name(990)); assertEquals(setOf(990), radio.channels.keys)
    }

    @Test fun deleteChannel() = runBlocking {
        val s = prog.readAll {}
        val p = ChannelPlan(s); p.clear(0, 0)
        assertTrue(prog.write(s, p.changes, files()) {}.allOk)
        assertTrue(radio.channels.isEmpty())
    }

    @Test fun replaceAndMoveKeepsBoth() = runBlocking {
        val s = prog.readAll {}
        val p = ChannelPlan(s); p.place(0, ni6bb, 0, 0, OldChannel.MoveTo(1)).getOrThrow()
        assertTrue(prog.write(s, p.changes, files()) {}.allOk)
        assertEquals("NI6BB2", name(990)); assertEquals("WX1", name(991))
    }

    @Test fun clearedSlotTakenByMovedChannelStillDeletes() = runBlocking {
        val s = prog.readAll {}
        val moved = FerriteChannel(null, (FerriteChannel(990, FE_CH990, 0).withName("MOVED") as FerriteChannel).bytes, 0)
        val c = SlotChange(0, 0, s.groups[0].channels[0], moved, null, null)
        assertTrue(prog.write(s, listOf(c), files()) {}.allOk)
        assertEquals(setOf(991), radio.channels.keys); assertEquals("MOVED", name(991))
    }

    @Test fun writeOfANumberWinsOverItsClear() = runBlocking {
        val s = prog.readAll {}
        val keep = FerriteChannel(990, (FerriteChannel(990, FE_CH990, 0).withName("KEEP") as FerriteChannel).bytes, 0)
        val clear = SlotChange(0, 1, FerriteChannel(990, FE_CH990, 0), FerriteChannel(990, null, 0), null, null)
        val write = SlotChange(0, 0, s.groups[0].channels[0], keep, null, null)
        assertTrue(prog.write(s, listOf(write, clear), files()) {}.allOk)
        assertEquals("KEEP", name(990))
    }

    @Test fun fullZoneRefused() = runBlocking {
        for (n in 0 until FE_ZONE_MAX - 1) radio.channels[n] = FE_CH990.copyOf().also { it.put16(0, n) }
        val s = prog.readAll {}
        val g = s.groups[0]; assertEquals(FE_ZONE_MAX, g.channels.size)
        val extra = SlotChange(0, 0, FerriteChannel(null, null, 0), FerriteChannel(null, FE_CH990.copyOf(), 0), null, null)
        val types = radio.types.size
        val r = prog.write(s, listOf(extra), files()) {}
        assertTrue(r.error!!, r.error!!.contains("256")); assertNull(r.backup)
        assertFalse(radio.types.drop(types).contains(0x13))
    }

    @Test fun staleKeepsBackupAndWritesNothing() = runBlocking {
        val s = prog.readAll {}
        val p = ChannelPlan(s); p.rename(0, 0, "APP").getOrThrow()
        radio.channels[990] = (FerriteChannel(990, FE_CH990, 0).withName("KEYPAD") as FerriteChannel).bytes!!
        val r = prog.write(s, p.changes, files()) {}
        assertFalse(r.allOk); assertNotNull(r.backup); assertTrue(r.error!!.contains("changed on the radio"))
        assertEquals("KEYPAD", name(990))
    }
}
