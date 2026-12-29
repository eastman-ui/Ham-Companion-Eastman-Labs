package com.eastmanlabs.hamcompanion.radio.uv5rmini

import com.eastmanlabs.hamcompanion.export.Channel
import com.eastmanlabs.hamcompanion.radio.RadioFiles
import com.eastmanlabs.hamcompanion.staging.ChannelPlan
import com.eastmanlabs.hamcompanion.station.Tone
import com.eastmanlabs.hamcompanion.station.rpt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

class MiniSessionTest {
    @Test fun handshakeAndReadAll() = runTest {
        val radio = FakeMini()
        val (model, image) = MiniSession(radio).readAll { _, _ -> }
        assertEquals("5RMINI  +L00000", model)
        assertArrayEquals(radio.image, image)
    }

    @Test fun refusesAnotherModel() = runTest {
        val radio = FakeMini().also { it.modelReply = "UV17PRO        " }
        try { MiniSession(radio).readAll { _, _ -> }; fail() } catch (e: Exception) {
            assertTrue(e.message!!.contains("UV-5R Mini"))
        }
        assertTrue(radio.writes.isEmpty())
    }

    @Test fun fullUploadSavesOnlyAtTheLastBlock() = runTest {
        val radio = FakeMini()
        val session = MiniSession(radio)
        val before = session.readAll { _, _ -> }.second
        val after = before.copyOf().also { FakeMini.record(147.0, 147.0, 0, "NEWNAME12345").copyInto(it, 5 * 32) }
        session.writeChannels(before, after) { _, _ -> }
        assertEquals(MINI_UPLOAD_END, radio.writes.last().let { (it[1].toInt() and 0xFF) shl 8 or (it[2].toInt() and 0xFF) })
        assertTrue(radio.sent.any { it.contentEquals(byteArrayOf(0x45)) })
        assertArrayEquals(after, radio.image)
        assertTrue(radio.committed)
        assertTrue(session.verify(after, listOf(0x80)).isEmpty())
        // Settings read back unchanged, including the bytes beside the channels.
        assertArrayEquals(before.copyOfRange(0x8000, before.size), radio.image.copyOfRange(0x8000, radio.image.size))
    }

    @Test fun unfinishedUploadLeavesTheRadioAlone() = runTest {
        val radio = FakeMini(nakAt = 0x0100)
        val session = MiniSession(radio)
        val before = session.readAll { _, _ -> }.second
        val after = before.copyOf().also { FakeMini.record(147.0, 147.0, 0, "NEW").copyInto(it, 5 * 32) }
        try { session.writeChannels(before, after) { _, _ -> }; fail() } catch (_: Exception) { }
        assertArrayEquals(before, radio.image)
        assertTrue(!radio.committed)
    }

    @Test fun staleMemoryRefused() = runTest {
        val radio = FakeMini()
        val session = MiniSession(radio)
        val before = session.readAll { _, _ -> }.second
        radio.image[0x81] = 0x12
        val after = before.copyOf().also { it[0x85] = 0x34 }
        try { session.writeChannels(before, after) { _, _ -> }; fail() } catch (e: Exception) {
            assertTrue(e.message!!.contains("changed"))
        }
        assertTrue(radio.writes.isEmpty())
    }

    @Test fun nakStopsWithoutFurtherWrites() = runTest {
        val radio = FakeMini(nakAt = 0)
        val session = MiniSession(radio)
        val before = session.readAll { _, _ -> }.second
        val after = before.copyOf().also { FakeMini.record(147.0, null, 0, "RXONLY").copyInto(it, 0) }
        try { session.writeChannels(before, after) { _, _ -> }; fail() } catch (e: Exception) {
            assertTrue(radio.writes.size <= 1)
        }
    }
}

@RunWith(RobolectricTestRunner::class)
class MiniProgrammerTest {
    @get:Rule val tmp = TemporaryFolder()
    private val radio = FakeMini()
    private val prog = MiniProgrammer(radio, "AA:BB", MutableStateFlow(null))

    @Test fun placeAndWriteOneChannel() = runTest {
        val s = prog.readAll {}
        val plan = ChannelPlan(s)
        val ni = Channel("NI6BB2", rpt("NI6BB", 146.88, input = 146.28, tone = Tone.Ctcss(103.5)))
        assertTrue(plan.place(0, ni, 0, 5, null).isSuccess)
        val r = prog.write(s, plan.changes, RadioFiles(tmp.root)) {}
        assertTrue(r.error ?: "", r.allOk)
        assertEquals("NI6BB2", miniChannel(radio.image, 5).nameText)
        assertEquals(146_880_000L, miniChannel(radio.image, 5).rxHz)
        // Neighbour stays as it was.
        assertEquals("N6RPT", miniChannel(radio.image, 1).nameText)
    }
}
