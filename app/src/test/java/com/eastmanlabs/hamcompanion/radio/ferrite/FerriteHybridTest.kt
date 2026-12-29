package com.eastmanlabs.hamcompanion.radio.ferrite

import com.eastmanlabs.hamcompanion.radio.RadioError
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class FerriteHybridTest {
    private val radio = FakeFerrite()
    private val s = FerriteSession(radio, { null }, quietMs = 300)
    private fun frame(n: Int) = ByteArray(n) { (it * 7 + 3).toByte() }

    @Test fun sendsLongFrameInParts() = runBlocking {
        s.hello(); s.holdFrames()
        val f = frame(500)
        s.sendFrame(f)
        assertEquals(1, radio.sentFrames.size); assertArrayEquals(f, radio.sentFrames[0])
        assertEquals(3, radio.types.count { it == 0x3B })
    }

    @Test fun busyRetriesSamePart() = runBlocking {
        s.hello(); s.holdFrames()
        radio.busyNextFrame = 3
        s.sendFrame(frame(40))
        assertEquals(1, radio.sentFrames.size)
    }

    @Test fun frameRefusedWithoutHold() = runBlocking {
        s.hello()
        try { s.sendFrame(frame(20)); fail("sent") } catch (e: RadioError) { }
        assertTrue(radio.types.none { it == 0x3B })
    }

    @Test fun subscribeMasksLimited() {
        for (m in listOf(1, 2, 8, 0x10)) try { s.guard(0x50, byteArrayOf(m.toByte())); fail("mask $m") } catch (e: RadioError) { }
        for (m in listOf(0, 4, 0x80)) s.guard(0x50, byteArrayOf(m.toByte()))
    }

    @Test fun heardFramesJoined() = runBlocking {
        s.hello(); s.holdFrames()
        val got = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { withTimeout(3_000) { s.frames.first() } }
        val f = frame(450)
        radio.hear(f)
        while (!got.isCompleted) s.listen(100)
        assertArrayEquals(f, got.await())
    }

    @Test fun cutFrameDroppedNextKept() = runBlocking {
        s.hello(); s.holdFrames()
        val got = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { withTimeout(3_000) { s.frames.take(1).toList() } }
        radio.hear(frame(450), cut = true)
        val g = frame(30)
        radio.hear(g)
        while (!got.isCompleted) s.listen(100)
        assertArrayEquals(g, got.await()[0])
    }

    @Test fun releaseStopsHybrid() = runBlocking {
        s.hello(); s.holdFrames(); s.releaseFrames()
        assertEquals(listOf(0x80, 0), radio.subscribes)
        try { s.sendFrame(frame(20)); fail("sent after release") } catch (e: RadioError) { }
    }
}
