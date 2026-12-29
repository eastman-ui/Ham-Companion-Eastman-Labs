package com.eastmanlabs.hamcompanion.atak

import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.Socket

class LocalTakTest {
    @Test fun streamsAMarkerAndAnswersAPing() {
        val tak = LocalTak(18089)
        tak.start()
        try {
            val sock = connect(tak)
            sock.soTimeout = 3_000
            val xml = cotEvent("HAMCOMPANION.APRS.N0CALL", "a-u-G", "N0CALL", 33.7, -118.3, "test", 1_700_000_000_000, 60_000)
            tak.publish(xml)
            val first = readSome(sock)
            assertTrue(first, first.contains("uid=\"HAMCOMPANION.APRS.N0CALL\""))
            assertTrue(first, !first.contains("<?xml"))
            sock.getOutputStream().write("""<event version="2.0" uid="self" type="t-x-c-t" how="m-g" time="2026-01-01T00:00:00.000Z" start="2026-01-01T00:00:00.000Z" stale="2026-01-01T00:01:00.000Z"><point lat="0" lon="0" hae="0" ce="9999999" le="9999999"/><detail/></event>""".toByteArray())
            sock.getOutputStream().flush()
            val pong = readSome(sock)
            assertTrue(pong, pong.contains("t-x-c-t-r"))
            sock.close()
        } finally {
            tak.stop()
        }
    }

    /** APRS2TAK holds the same port: say so, and start once it lets go. */
    @Test fun startsWhenTheOtherAppLetsGo() {
        val other = java.net.ServerSocket().apply { bind(InetSocketAddress("127.0.0.1", 0)) }
        val tak = LocalTak(other.localPort, retryMs = 100)
        tak.start()
        try {
            val end = System.currentTimeMillis() + 6_000
            while (tak.error.value == null && System.currentTimeMillis() < end) Thread.sleep(50)
            assertTrue("${tak.error.value}", tak.error.value!!.contains("APRS2TAK"))
            other.close()
            connect(tak).close()
            org.junit.Assert.assertNull(tak.error.value)
        } finally { tak.stop(); other.close() }
    }

    private fun connect(tak: LocalTak): Socket {
        val end = System.currentTimeMillis() + 4_000
        var last: Exception? = null
        while (System.currentTimeMillis() < end) {
            val port = tak.boundPort
            if (port > 0) {
                try {
                    return Socket().apply { connect(InetSocketAddress("127.0.0.1", port), 500) }
                } catch (e: Exception) { last = e }
            }
            Thread.sleep(50)
        }
        throw AssertionError("TAK server did not start: ${tak.error.value} ${last?.message}")
    }

    private fun readSome(sock: Socket): String {
        val buf = ByteArray(4096)
        val n = sock.getInputStream().read(buf)
        return if (n <= 0) "" else String(buf, 0, n)
    }
}
