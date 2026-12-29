package com.eastmanlabs.hamcompanion.aprs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream

class RawPacketTest {
    /** Hand-built AX.25 address field, independent of encodeAx25. */
    private fun addr(call: String, ssid: Int, last: Boolean, h: Boolean = false): ByteArray {
        val b = ByteArray(7)
        call.padEnd(6).forEachIndexed { i, c -> b[i] = (c.code shl 1).toByte() }
        b[6] = ((if (h) 0x80 else 0) or 0x60 or (ssid shl 1) or (if (last) 1 else 0)).toByte()
        return b
    }
    private fun frame(vararg parts: ByteArray, control: Int = 0x03, info: String) = ByteArrayOutputStream().apply {
        parts.forEach { write(it) }; write(control); write(0xF0); write(info.toByteArray(Charsets.ISO_8859_1))
    }.toByteArray()

    @Test fun decodesKnownFrame() {
        val f = frame(addr("APRS", 0, false), addr("N0CALL", 9, false), addr("WIDE1", 1, true, h = true), info = "!3345.00N/11817.00W>")
        val p = decodeAx25(f)!!
        assertEquals("N0CALL-9", p.source); assertEquals("APRS", p.dest)
        assertEquals(listOf(Hop("WIDE1-1", true)), p.path)
        assertEquals("!3345.00N/11817.00W>", p.info); assertEquals(Via.RF, p.via)
        assertEquals("N0CALL-9>APRS,WIDE1-1*:!3345.00N/11817.00W>", p.tnc2())
    }

    @Test fun roundTrip() {
        listOf(
            RawPacket("N0CALL", "APRS", emptyList(), ">hi", Via.RF),
            RawPacket("W6ABC-9", "S32U6T", listOf(Hop("WIDE1-1", false)), "`abc", Via.RF),
            RawPacket("N6PV-10", "APN000", listOf(Hop("W6XYZ-2", true), Hop("WIDE2-1", false)), "!x", Via.RF),
        ).forEach { assertEquals(it, decodeAx25(encodeAx25(it))) }
    }

    @Test fun parsesTnc2WithQConstruct() {
        val p = parseTnc2("W6ABC-9>APDR16,WIDE1-1*,qAR,N6PV-10:=3345.00N/11817.00W>")!!
        assertEquals("W6ABC-9", p.source); assertEquals("APDR16", p.dest)
        assertEquals("N6PV-10", p.gatedBy); assertEquals(listOf(Hop("WIDE1-1", true)), p.path)
        assertEquals("=3345.00N/11817.00W>", p.info); assertEquals(Via.IS, p.via)
    }

    @Test fun tcpipHopsDropped() =
        assertEquals(emptyList<Hop>(), parseTnc2("KJ6XYZ>APRS,TCPIP*,qAC,T2SOCAL:>status")!!.path)

    @Test fun ignoresServerComment() = assertNull(parseTnc2("# aprsc 2.1.19"))
    @Test fun malformedLineIgnored() = assertNull(parseTnc2("garbage without separators"))

    @Test fun nonUiFrameRejected() =
        assertNull(decodeAx25(frame(addr("APRS", 0, false), addr("N0CALL", 0, true), control = 0x13, info = "x")))
}
