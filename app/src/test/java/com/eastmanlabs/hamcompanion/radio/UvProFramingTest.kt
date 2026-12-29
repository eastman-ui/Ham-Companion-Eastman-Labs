package com.eastmanlabs.hamcompanion.radio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

// Vectors packed from benlink's RfCh layout (src/benlink/protocol/command/rf_ch.py, message.py @ c4b9d22).
class UvProFramingTest {
    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test fun readRequest() = assertEquals("0002000d00", encodeReadRfCh(0).joinToString("") { "%02x".format(it) })
    @Test fun readRequestIndex() = assertEquals("0002000d1d", encodeReadRfCh(29).joinToString("") { "%02x".format(it) })

    @Test fun decodeCtcssChannel() {
        val msg = hex("0002800d000008b8f8a008c22060286e0000d0004e384c50513200000000")
        val c = decodeReadRfCh(msg)!!
        assertEquals(0, c.id); assertEquals("N8LPQ2", c.nameText)
        assertEquals(146_940_000L, c.rxHz); assertEquals(146_340_000L, c.txHz); assertEquals(10350, c.txSub); assertEquals(0, c.rxSub)
        assertArrayEquals(msg.copyOfRange(5, msg.size), c.encode())
    }

    @Test fun decodeDcsChannel() {
        val msg = hex("0002800d00051a8565f01ad1b1300017001702004b423859565937300000")
        val c = decodeReadRfCh(msg)!!
        assertEquals(5, c.id); assertEquals("KB8YVY70", c.nameText)
        assertEquals(449_950_000L, c.rxHz); assertEquals(444_950_000L, c.txHz); assertEquals(23, c.txSub); assertEquals(23, c.rxSub)
        assertArrayEquals(msg.copyOfRange(5, msg.size), c.encode())
    }

    @Test fun errorStatusIsNull() = assertNull(decodeReadRfCh(hex("0002800d05")))
    @Test fun otherMessageIgnored() = assertNull(decodeReadRfCh(hex("0002800a00")))
}
