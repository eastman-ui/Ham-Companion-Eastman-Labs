package com.eastmanlabs.hamcompanion.radio

import com.eastmanlabs.hamcompanion.export.Channel
import com.eastmanlabs.hamcompanion.staging.ChannelPlan
import com.eastmanlabs.hamcompanion.staging.SlotChange
import com.eastmanlabs.hamcompanion.station.rpt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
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
class RadioProgrammerWriteTest {
    @get:Rule val tmp = TemporaryFolder()
    private val busy = MutableStateFlow<String?>(null)
    private fun radio(start: Int = 0) = FakeRadio(List(3) { g -> List(4) { if (it >= 2) emptyCh(it) else ch(it, "G${g}C$it") } }, current = start)
    private fun prog(r: FakeRadio) = RadioProgrammer(r, "AA:BB", busy)
    private fun files() = RadioFiles(tmp.root)
    private fun st(call: String, mhz: Double) = Channel(call.take(6), rpt(call, mhz))

    /** Plans fills of empty slot 2 (and 3) in the given groups. */
    private fun plan(s: RadioSnapshot, vararg at: Pair<Int, Int>): List<SlotChange> {
        val p = ChannelPlan(s)
        at.forEachIndexed { i, (g, slot) -> p.place(i, st("W${i}AAA", 146.52 + i * 0.03), g, slot, null).getOrThrow() }
        return p.changes
    }

    @Test fun writesAndVerifies() = runTest {
        val r = radio(); val f = files()
        val s = prog(r).readAll()
        val changes = plan(s, 0 to 2, 1 to 3)
        val res = prog(r).write(s, changes, f)
        assertTrue(res.error, res.allOk)
        assertEquals(listOf(0 to 2, 1 to 3), r.writes)
        changes.forEach { assertEquals(it.after, r.channel(it.group, it.slot)) }
        assertNotNull(res.backup); assertEquals(s.groups, f.loadBackup(res.backup!!).groups)
        assertNull(busy.value)
    }

    @Test fun writeEndsOnStartingGroup() = runTest {
        val r = radio(start = 2)
        val s = prog(r).readAll()
        prog(r).write(s, plan(s, 0 to 2), files())
        assertEquals(2, r.current)
    }

    @Test fun changedOnRadioSinceRead() = runTest {
        val r = radio(); val f = files()
        val s = prog(r).readAll()
        r.groups[0][2] = ch(2, "SNEAKY").encode()
        val res = prog(r).write(s, plan(s, 0 to 2), f)
        assertEquals("Group 1 channel 3 changed on the radio since it was read. Read the radio again.", res.error)
        assertTrue(r.writes.isEmpty()); assertNull(res.backup); assertTrue(f.backups().isEmpty())
    }

    @Test fun noBackupNoWrite() = runTest {
        val r = radio()
        val s = prog(r).readAll()
        tmp.root.setWritable(false)
        try {
            val res = prog(r).write(s, plan(s, 0 to 2), files())
            assertTrue(res.error, res.error!!.startsWith("Backup didn't save"))
            assertTrue(r.writes.isEmpty())
        } finally { tmp.root.setWritable(true) }
    }

    @Test fun stopsOnReadBackMismatch() = runTest {
        val r = radio()
        val s = prog(r).readAll()
        r.corruptWriteAt = 2
        val res = prog(r).write(s, plan(s, 0 to 2, 0 to 3, 1 to 2), files())
        assertEquals(listOf(true, false, false), res.results.map { it.ok })
        assertEquals(listOf("written and checked", "read-back didn't match", "not attempted"), res.results.map { it.message })
        assertEquals(2, r.writes.size)
        assertTrue(res.error!!.contains(res.backup!!.name))
        assertEquals(0, r.current)
    }

    @Test fun stopsOnLinkDrop() = runTest {
        val r = radio()
        val s = prog(r).readAll()
        r.dropAfterWrites = 1
        val res = prog(r).write(s, plan(s, 0 to 2, 0 to 3, 1 to 2), files())
        assertEquals(listOf("written and checked", "Disconnected", "not attempted"), res.results.map { it.message })
        assertEquals(listOf(0 to 2), r.writes)
        assertFalse(res.allOk)
    }

    @Test fun unconfirmedSwitchWritesNothing() = runTest {
        val r = radio()
        val s = prog(r).readAll()
        r.switchDelayPolls = 100
        val res = prog(r).write(s, plan(s, 1 to 2), files())
        assertTrue(res.error, res.error!!.startsWith("Writing is off") && res.error!!.contains("didn't switch to group 2"))
        assertTrue(r.writes.isEmpty())
    }

    @Test fun cancelledWriteStillRestoresStartGroup() = runTest {
        val r = radio(start = 2)
        val s = prog(r).readAll()
        val job = launch { prog(r).write(s, plan(s, 0 to 2, 0 to 3), files()) }
        r.onCall = { if (r.writes.size == 1) job.cancel() }
        job.join()
        r.onCall = null
        assertEquals(2, r.current)
    }

    @Test fun failedSwitchBackIsReported() = runTest {
        val r = radio(start = 2)
        val s = prog(r).readAll()
        r.onCall = { if (r.writes.size == 1 && r.current == 0) r.switchDelayPolls = 100 }
        val res = prog(r).write(s, plan(s, 0 to 2), files())
        assertTrue(res.error, res.error!!.contains("didn't switch back to group 3"))
        assertFalse(res.allOk)
    }

    @Test fun backupIsRadioStateAtWrite() = runTest {
        val r = radio(); val f = files()
        val s = prog(r).readAll()
        r.groups[1][0] = ch(0, "EDITED").encode() // changed elsewhere, not a slot we write
        val res = prog(r).write(s, plan(s, 0 to 2), f)
        assertTrue(res.error, res.allOk)
        assertEquals("EDITED", f.loadBackup(res.backup!!).groups[1].channels[0].nameText)
    }

    @Test fun moveDestinationWrittenFirst() = runTest {
        val r = radio()
        val s = prog(r).readAll()
        val p = ChannelPlan(s)
        p.place(0, st("W1AAA", 146.52), 0, 0, com.eastmanlabs.hamcompanion.staging.OldChannel.MoveTo(2)).getOrThrow()
        prog(r).write(s, p.changes, files())
        assertEquals(listOf(0 to 2, 0 to 0), r.writes)
    }

    @Test fun refusesWhenNotWritable() = runTest {
        val r = radio()
        val s = prog(r).readAll()
        val res = prog(r).write(s.copy(writable = false), plan(s, 0 to 2), files())
        assertNotNull(res.error); assertTrue(r.writes.isEmpty())
    }

    @Test fun restoreRoundTrip() = runTest {
        val r = radio(); val f = files()
        val s = prog(r).readAll()
        val backup = f.loadBackup(prog(r).write(s, plan(s, 0 to 2, 1 to 3), f).backup!!)
        val current = prog(r).readAll()
        val undo = restoreChanges(current, backup)
        assertEquals(2, undo.size); assertTrue(undo.all { it.note == "restore" })
        assertTrue(prog(r).write(current, undo, f).allOk)
        backup.groups.forEach { g -> g.channels.forEachIndexed { i, c -> assertArrayEquals((c as RfChannel).encode(), r.groups[g.index][i]) } }
    }
}
