package com.eastmanlabs.hamcompanion.sdr

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

class RtlTcpTest {
    private fun serve(talk: (Socket) -> Unit): Pair<SdrAddress, Thread> {
        val s = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        return SdrAddress("127.0.0.1", s.localPort) to thread { s.use { it.accept().use(talk) } }
    }
    private val hello = "RTL0".toByteArray() + byteArrayOf(0, 0, 0, 5, 0, 0, 0, 29)

    @Test fun greetsAndSendsCommands() {
        val got = mutableListOf<Pair<Int, Int>>()
        val (at, t) = serve { s ->
            s.getOutputStream().write(hello + byteArrayOf(1, 2, 3, 4))
            val i = DataInputStream(s.getInputStream()); repeat(6) { got += i.readByte().toInt() to i.readInt() }
        }
        RtlTcp.connect(at).use { r ->
            assertEquals(SdrTuner(5, 29), r.tuner); assertEquals("R820T", r.tuner.name)
            val b = ByteArray(4); r.read(b); assertArrayEquals(byteArrayOf(1, 2, 3, 4), b)
            r.sampleRate(SDR_RATE); r.frequency(1_090_000_000); r.gain(null); r.gain(12); r.correction(-3)
            t.join(3_000)
        }
        assertEquals(listOf(2 to 1_024_000, 1 to 1_090_000_000, 3 to 0, 3 to 1, 13 to 12, 5 to -3), got)
    }

    private fun problem(talk: (Socket) -> Unit): String? { val (at, _) = serve(talk); return try { RtlTcp.connect(at, 400).use { it.read(ByteArray(10)) }; null } catch (e: IOException) { e.message } }

    @Test fun saysWhatWentWrong() {
        assertEquals("That address isn't an rtl_tcp receiver.", problem { it.getOutputStream().write("HTTP/1.1 400 Bad".toByteArray()); Thread.sleep(200) })
        assertEquals("It connected but sent nothing. Another app may be using the receiver.", problem { Thread.sleep(900) })
        assertEquals("The receiver stopped sending.", problem { it.getOutputStream().write(hello); Thread.sleep(900) })
    }

    @Test fun readsAddresses() {
        assertEquals(SdrAddress("192.168.1.20", 1234), parseSdrAddress(" 192.168.1.20 ")); assertEquals(SdrAddress("pi.local", 5000), parseSdrAddress("rtl_tcp://pi.local:5000/"))
        assertNull(parseSdrAddress("")); assertNull(parseSdrAddress("a b")); assertNull(parseSdrAddress("pi:99999"))
        assertTrue(1_090_000_000L in SdrTuner(5, 29).range); assertTrue(7_200_000L !in SdrTuner(5, 29).range)
    }
}
