package com.eastmanlabs.hamcompanion.radio.rt950

import com.eastmanlabs.hamcompanion.radio.RadioError
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class Rt950SessionTest {
    private val radio = FakeRt950()

    @Test fun handshakeAndReadAll() = runTest {
        var steps = 0
        val img = Rt950Session(radio).readAll { _, _ -> steps++ }
        assertArrayEquals(radio.mem, img.mem); assertArrayEquals(radio.aprs, img.aprs)
        assertEquals("RT-950", img.model); assertEquals(513, steps)
        assertEquals("E", String(radio.sent.last()))
    }

    @Test fun readRecoversFromSilence() = runTest {
        radio.silentAfter = 40
        val img = Rt950Session(radio).readAll { _, _ -> }
        assertArrayEquals(radio.mem, img.mem)
        assertTrue(radio.handshakes >= 2)
    }

    @Test fun readRecoversFromDrop() = runTest {
        radio.dieAfter = 100
        val img = Rt950Session(radio).readAll { _, _ -> }
        assertArrayEquals(radio.mem, img.mem)
        assertTrue(radio.reopens >= 1)
    }

    @Test fun writeChangedBlocksOnly() = runTest {
        val s = Rt950Session(radio)
        val before = s.readAll { _, _ -> }.mem
        val after = before.copyOf().also { simRecord(147.0, 147.6, 0, 0, 0x06, "NEW").copyInto(it, 5 * 32) }
        s.writeChannels("RT-950", before, after) { _, _ -> }
        assertEquals(listOf(0x80), radio.writes.map { (it[1].toInt() and 0xFF) shl 8 or (it[2].toInt() and 0xFF) })
        assertArrayEquals(after.copyOf(RT_WRITABLE), radio.mem.copyOf(RT_WRITABLE))
        assertTrue(s.verify(after, listOf(0x80)).isEmpty())
    }

    @Test fun staleMemoryRefused() = runTest {
        val s = Rt950Session(radio)
        val before = s.readAll { _, _ -> }.mem
        radio.mem[0x81] = 0x12 // edited on the keypad since the read
        val after = before.copyOf().also { it[0x85] = 0x34 }
        try { s.writeChannels("RT-950", before, after) { _, _ -> }; fail() } catch (e: RadioError) { assertTrue(e.message!!, e.message!!.contains("changed since")) }
        assertTrue(radio.writes.isEmpty())
    }

    @Test fun wrongModelRefused() = runTest {
        val s = Rt950Session(radio)
        val before = s.readAll { _, _ -> }.mem
        try { s.writeChannels("OTHER", before, before.copyOf().also { it[5] = 1 }) { _, _ -> }; fail() } catch (_: RadioError) {}
        assertTrue(radio.writes.isEmpty())
    }

    @Test fun droppedAckAfterWriteSendsNothingMore() = runTest {
        val s = Rt950Session(radio)
        val before = s.readAll { _, _ -> }.mem
        radio.noAckAt = 0
        val after = before.copyOf().also { it[5] = 1 }
        try { s.writeChannels("RT-950", before, after) { _, _ -> }; org.junit.Assert.fail("writeChannels should throw (radio never ACKed)") } catch (e: AssertionError) { throw e } catch (_: Throwable) {}
        // debug: last sent should be the 132-byte write, not E
        assertEquals(132, radio.sent.last().size)
    }

    @Test fun nakStopsWithoutEnd() = runTest {
        val s = Rt950Session(radio)
        val before = s.readAll { _, _ -> }.mem
        radio.nakAt = 0
        val after = before.copyOf().also { it[5] = 1; it[0x100] = 1 }
        try { s.writeChannels("RT-950", before, after) { _, _ -> }; fail() } catch (_: RadioError) {}
        assertEquals(132, radio.sent.last().size) // nothing after the refused block, not even E
    }

    @Test fun verifyCountsWrongBlocks() = runTest {
        val s = Rt950Session(radio)
        val want = s.readAll { _, _ -> }.mem.also { it[0x10] = 9; it[0x200] = 9 }
        assertEquals(setOf(0x0, 0x200), s.verify(want, listOf(0x0)))
    }

    @Test fun refusesWritesAbove7800() {
        try { requireAllowed(byteArrayOf(0x57, 0x78, 0, 0x80.toByte()) + ByteArray(128)); fail() } catch (_: RadioError) {}
    }

    @Test fun refusesUnknownCommand() {
        try { requireAllowed(byteArrayOf(0x41)); fail() } catch (_: RadioError) {}
        requireAllowed("PROGRAMBT9000U".toByteArray()); requireAllowed(byteArrayOf(0x52, 0x12, 0x00, 0x80.toByte()))
    }

    @Test fun overwriteRewritesWholeSectionFromItsStart() = runTest {
        val s = Rt950Session(radio)
        val before = s.readAll { _, _ -> }.mem
        val after = before.copyOf().also { simRecord(146.52, 146.52, 0, 0, 0x06, "CALLTEST").copyInto(it, 0) } // renames "2M CALL"
        s.writeChannels("RT-950", before, after) { _, _ -> }
        assertEquals((0 until RT_SECTOR step RT_BLOCK).toList(), radio.writes.map { (it[1].toInt() and 0xFF) shl 8 or (it[2].toInt() and 0xFF) })
        assertArrayEquals(after.copyOf(RT_WRITABLE), radio.mem.copyOf(RT_WRITABLE))
    }

    @Test fun overwriteInsideSectionStillStartsAtSectionStart() = runTest {
        val s = Rt950Session(radio)
        val before = s.readAll { _, _ -> }.mem
        val after = before.copyOf().also { simRecord(146.52, 146.52, 0, 0, 0x06, "X").copyInto(it, 0x0280) }
        simRecord(147.0, 147.6, 0, 0, 0x06, "OLD").copyInto(radio.mem, 0x0280); simRecord(147.0, 147.6, 0, 0, 0x06, "OLD").copyInto(before, 0x0280)
        s.writeChannels("RT-950", before, after) { _, _ -> }
        assertEquals(0, (radio.writes.first()[1].toInt() and 0xFF) shl 8 or (radio.writes.first()[2].toInt() and 0xFF))
        assertArrayEquals(after.copyOf(RT_WRITABLE), radio.mem.copyOf(RT_WRITABLE))
    }

    @Test fun fillingEmptySlotWritesOneBlock() = runTest {
        val s = Rt950Session(radio)
        val before = s.readAll { _, _ -> }.mem
        val after = before.copyOf().also { simRecord(147.0, 147.6, 0, 0, 0x06, "NEW").copyInto(it, 0x1100) }
        s.writeChannels("RT-950", before, after) { _, _ -> }
        assertEquals(1, radio.writes.size)
        assertArrayEquals(after.copyOf(RT_WRITABLE), radio.mem.copyOf(RT_WRITABLE))
    }

    @Test fun emptySlotAtSectionStartStillRewritesSection() = runTest {
        val s = Rt950Session(radio)
        val before = s.readAll { _, _ -> }.mem
        val after = before.copyOf().also { simRecord(147.0, 147.6, 0, 0, 0x06, "NEW").copyInto(it, 0x1000) }
        s.writeChannels("RT-950", before, after) { _, _ -> }
        assertEquals(RT_SECTOR / RT_BLOCK, radio.writes.size)
        assertArrayEquals(after.copyOf(RT_WRITABLE), radio.mem.copyOf(RT_WRITABLE))
    }

    @Test fun overwriteInLastSectionRefusedWithNothingSent() = runTest {
        val s = Rt950Session(radio)
        simRecord(147.0, 147.6, 0, 0, 0x06, "OLD").copyInto(radio.mem, 0x7100)
        val before = s.readAll { _, _ -> }.mem
        val after = before.copyOf().also { simRecord(146.52, 146.52, 0, 0, 0x06, "NEW").copyInto(it, 0x7100) }
        try { s.writeChannels("RT-950", before, after) { _, _ -> }; fail() } catch (e: RadioError) {
            assertTrue(e.message!!, e.message!!.contains("897"))
        }
        assertTrue(radio.writes.isEmpty())
    }
}
