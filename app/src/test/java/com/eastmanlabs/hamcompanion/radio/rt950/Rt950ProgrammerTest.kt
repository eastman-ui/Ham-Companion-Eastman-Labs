package com.eastmanlabs.hamcompanion.radio.rt950

import com.eastmanlabs.hamcompanion.export.Channel
import com.eastmanlabs.hamcompanion.radio.RadioFiles
import com.eastmanlabs.hamcompanion.staging.ChannelPlan
import com.eastmanlabs.hamcompanion.station.Tone
import com.eastmanlabs.hamcompanion.station.rpt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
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
class Rt950ProgrammerTest {
    @get:Rule val tmp = TemporaryFolder()
    private val fake = FakeRt950()
    private val prog = Rt950Programmer(fake, "AA:BB", MutableStateFlow(null))
    private val ni6bb = Channel("NI6BB2", rpt("NI6BB", 146.88, input = 146.28, tone = Tone.Ctcss(103.5)))

    @Test fun snapshotHas10ZonesOf99() = runTest {
        val s = prog.readAll {}
        assertEquals(10, s.groups.size); assertTrue(s.groups.all { it.channels.size == 99 })
        assertEquals("Zone 1", s.groups[0].name); assertEquals("N2NSA", s.groups[0].channels[1].nameText)
        assertFalse(s.groups[9].channels[68].locked); assertTrue(s.groups[9].channels[69].locked)
    }

    @Test fun placeAndWriteOneChannel() = runTest {
        val s = prog.readAll {}
        val p = ChannelPlan(s)
        assertTrue(p.place(0, ni6bb, 0, 5, null).isSuccess)
        val files = RadioFiles(tmp.root)
        val r = prog.write(s, p.changes, files) {}
        assertNull(r.error); assertTrue(r.allOk); assertNotNull(r.backup); assertTrue(r.backup!!.exists())
        val rec = Rt950Channel(5, fake.mem.copyOfRange(5 * 32, 6 * 32))
        assertEquals(146_880_000L, rec.rxHz); assertEquals("NI6BB2", rec.nameText)
        assertEquals(1, fake.writes.size)
    }

    @Test fun resetAfterWriteIsVerifiedOnFreshConnection() = runTest {
        val s = prog.readAll {}
        val p = ChannelPlan(s).apply { place(0, ni6bb, 0, 5, null) }
        fake.resetAfterWrite = true
        val r = prog.write(s, p.changes, RadioFiles(tmp.root)) {}
        assertNull(r.error); assertTrue(r.allOk)
        assertTrue(fake.reopens > 0); assertEquals(1, fake.writes.size)
    }

    @Test fun resetBeforeAckStillChecksWithoutRepeatingWrite() = runTest {
        val s = prog.readAll {}
        val p = ChannelPlan(s).apply { place(0, ni6bb, 0, 5, null) }
        fake.resetAfterWrite = true
        fake.acknowledgeBeforeReset = false
        val r = prog.write(s, p.changes, RadioFiles(tmp.root)) {}
        assertNull(r.error); assertTrue(r.allOk)
        assertEquals(1, fake.writes.size)
    }

    @Test fun waitsForRadioToReturnWithoutRewriting() = runTest {
        val s = prog.readAll {}
        val p = ChannelPlan(s).apply { place(0, ni6bb, 0, 5, null) }
        fake.resetAfterWrite = true
        fake.reopenFailures = 2
        val r = prog.write(s, p.changes, RadioFiles(tmp.root)) {}
        assertTrue(r.allOk); assertEquals(3, fake.reopens); assertEquals(1, fake.writes.size)
    }

    @Test fun unavailableRadioRemainsUnconfirmed() = runTest {
        val s = prog.readAll {}
        val p = ChannelPlan(s).apply { place(0, ni6bb, 0, 5, null) }
        fake.resetAfterWrite = true
        fake.reopenFailures = 10
        val r = prog.write(s, p.changes, RadioFiles(tmp.root)) {}
        assertFalse(r.allOk); assertNotNull(r.error); assertNotNull(r.backup)
        assertEquals(1, fake.writes.size)
    }

    @Test fun lockedSlotsRefused() = runTest {
        val p = ChannelPlan(prog.readAll {})
        assertTrue(p.place(0, ni6bb, 9, 75, null).isFailure)
        val dmr = Channel("DMR", rpt("W6DMR", 445.0, input = 440.0, mode = "DMR"))
        assertTrue(p.place(0, dmr, 0, 4, null).isFailure)
    }

    @Test fun nakStopsAndKeepsEdits() = runTest {
        val s = prog.readAll {}
        val p = ChannelPlan(s).apply { place(0, ni6bb, 0, 5, null) }
        fake.nakAt = 0x80
        val r = prog.write(s, p.changes, RadioFiles(tmp.root)) {}
        assertNotNull(r.error); assertTrue(r.results.none { it.ok })
    }
}
