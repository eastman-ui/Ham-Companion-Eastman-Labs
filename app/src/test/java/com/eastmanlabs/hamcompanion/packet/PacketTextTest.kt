package com.eastmanlabs.hamcompanion.packet

import com.eastmanlabs.hamcompanion.radio.KissDecoder
import com.eastmanlabs.hamcompanion.radio.TwoWayFilter
import com.eastmanlabs.hamcompanion.radio.kissFrame
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PacketTextTest {
    private fun LineAssembler.text(s: String) = feed(s.toByteArray(Charsets.ISO_8859_1))

    @Test fun lineSplitOverFrames() {
        val a = LineAssembler()
        assertEquals(emptyList<String>(), a.text("Welcome to KE6"))
        assertEquals("Welcome to KE6", a.partial)
        assertEquals(listOf("Welcome to KE6ONV-2", "Type ?"), a.text("ONV-2\rType ?\rde KE6ONV>"))
        assertEquals("de KE6ONV>", a.flush()); assertNull(a.flush())
    }

    @Test fun lineEndings() {
        val a = LineAssembler()
        assertEquals(listOf("a", "b", "", "c"), a.text("a\r\nb\n\rc\r"))
        assertEquals(listOf("d"), a.text("\nd\r")) // CR and LF in different frames are one line end
    }

    @Test fun controlCodesRemoved() = assertEquals(listOf("red bell    tab"), LineAssembler().text("\u001B[1;31mred\u001B[0m bell\u0007\ttab\r"))

    @Test fun utf8AndOldText() {
        assertEquals(listOf("café"), LineAssembler().feed("café\r".toByteArray()))
        assertEquals(listOf("café"), LineAssembler().text("café\r"))
    }

    @Test fun outgoing() {
        assertEquals("LB\r", String(outgoingLines("LB")))
        assertEquals("a\rb\r", String(outgoingLines("a\r\nb\n")))
        assertEquals("it's \"ok\"\r", String(outgoingLines("it\u2019s \u201Cok\u201D")))
        assertEquals("\r", String(outgoingLines("")))
    }

    @Test fun calls() {
        assertEquals("KE6ONV-2", packetCall(" ke6onv-2 ")); assertEquals("KQ6UP", packetCall("kq6up-0")); assertEquals("TUJBBS", packetCall("tujbbs"))
        listOf("", "K", "KE6ONV-16", "KE6ONV2X", "KE6 ONV", "-2").forEach { assertNull(it, packetCall(it)) }
        assertEquals(listOf("N6BFG-1", "W6XYZ"), packetVia("n6bfg-1, w6xyz")); assertEquals(emptyList<String>(), packetVia(" ")); assertNull(packetVia("N6BFG-99"))
    }

    @Test fun kissDecoding() {
        val frame = byteArrayOf(1, 0xC0.toByte(), 2, 0xDB.toByte(), 3)
        val bytes = kissFrame(frame) + kissFrame(byteArrayOf(9, 9))
        val d = KissDecoder()
        val got = bytes.toList().chunked(3).flatMap { d.feed(it.toByteArray()) }
        assertEquals(2, got.size); assertArrayEquals(frame, got[0]); assertArrayEquals(byteArrayOf(9, 9), got[1])
        assertTrue(d.feed(byteArrayOf(0xC0.toByte(), 6, 1, 2, 0xC0.toByte())).isEmpty()) // not a data frame
    }

    @Test fun sameFrameBothWaysCountsOnce() {
        var t = 0L
        val f = TwoWayFilter { t }; val a = byteArrayOf(1, 2)
        assertTrue(f.isNew(false, a)); assertFalse(f.isNew(true, a.copyOf()))
        assertTrue("a real repeat", f.isNew(false, a)); assertTrue(f.isNew(false, a))
        t = 10_000; assertTrue(f.isNew(true, a))
    }
}
