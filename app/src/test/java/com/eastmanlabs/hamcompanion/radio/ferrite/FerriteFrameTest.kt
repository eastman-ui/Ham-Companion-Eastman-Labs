package com.eastmanlabs.hamcompanion.radio.ferrite

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FerriteFrameTest {
    private fun hex(s: String) = s.split(" ").filter { it.isNotEmpty() }.map { it.toInt(16).toByte() }.toByteArray()

    @Test fun crcCheckValue() = assertEquals(0x29B1, crc16("123456789".toByteArray()))

    @Test fun cobsRoundTrip() {
        for (d in listOf(byteArrayOf(), byteArrayOf(0), byteArrayOf(1, 0, 2), ByteArray(300) { (it % 255 + 1).toByte() })) {
            val e = cobsEncode(d)
            assertTrue(e.none { it == 0.toByte() })
            assertArrayEquals(d, cobsDecode(e))
        }
    }

    @Test fun encodedHasNoZeroBeforeEnd() {
        val f = encodeFrame(0x17, 3, byteArrayOf(2, 0, 0, 5, 0))
        assertEquals(0.toByte(), f.last())
        assertTrue(f.dropLast(1).none { it == 0.toByte() })
    }

    @Test fun frameRoundTrip() {
        val f = encodeFrame(0x15, 9, byteArrayOf(2, 0, 0))
        val d = decodeFrame(f.copyOf(f.size - 1))!!
        assertEquals(0x15, d.type); assertEquals(9, d.seq); assertArrayEquals(byteArrayOf(2, 0, 0), d.payload)
    }

    @Test fun badCrcRejected() {
        val f = encodeFrame(0x15, 9, byteArrayOf(2, 0, 0))
        val bad = f.copyOf(f.size - 1).also { it[2] = (it[2] + 1).toByte() }
        assertNull(decodeFrame(bad))
    }

    @Test fun realHelloAnswerDecodes() {
        val d = decodeFrame(hex("03 81 01 16 01 f0 01 07 76 30 2e 39 2e 31 38 01 02 03 03 88 1d 57 84 b1 42"))!!
        assertEquals(0x81, d.type); assertEquals(1, d.seq)
        assertArrayEquals(byteArrayOf(0, 1, 0xF0.toByte(), 1, 7) + "v0.9.18".toByteArray(), d.payload.copyOf(12))
    }
}
