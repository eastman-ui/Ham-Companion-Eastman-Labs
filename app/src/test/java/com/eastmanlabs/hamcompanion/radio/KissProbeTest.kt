package com.eastmanlabs.hamcompanion.radio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test

class KissProbeTest {
    @Test fun gaiaWrapMatchesBenlink() {
        // ff 01 flags=0 len=(msg - 4 command bytes), then the message
        assertArrayEquals(byteArrayOf(0xFF.toByte(), 1, 0, 1, 0, 2, 0, 4, 3), gaiaWrap(encodeGetDevInfo()))
    }

    @Test fun gaiaUnwrapFindsFrames() {
        val reply = byteArrayOf(0, 2, 0x80.toByte(), 4, 0, 9, 9)
        val stream = byteArrayOf(0x11) + gaiaWrap(reply) + gaiaWrap(byteArrayOf(0, 2, 0, 9))
        assertEquals(listOf(reply.toList(), listOf<Byte>(0, 2, 0, 9)), gaiaUnwrap(stream).map { it.toList() })
    }

    @Test fun probeNeverSendsKissFrameBytes() {
        try { requireNoKissFrame(byteArrayOf(0xFF.toByte(), 0xC0.toByte())); fail() } catch (_: IllegalArgumentException) {}
        requireNoKissFrame(gaiaWrap(encodeGetDevInfo()))
    }

    @Test fun classifiesStreams() {
        assertEquals("KISS frames", classifyStream(byteArrayOf(0xC0.toByte(), 0, 1, 2, 0xC0.toByte())))
        assertEquals("command frames", classifyStream(gaiaWrap(byteArrayOf(0, 2, 0, 9))))
        assertNull(classifyStream(ByteArray(0)))
    }
}
