package com.eastmanlabs.hamcompanion.winlink

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.net.ServerSocket
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
class TelnetTransportTest {
    @Test fun logsInWithPublicKey() = runBlocking {
        val server = ServerSocket(0)
        val heard = mutableListOf<String>()
        val cms = thread {
            server.accept().use { s ->
                val r = s.getInputStream().bufferedReader(Charsets.ISO_8859_1); val w = s.getOutputStream()
                fun line() = buildString { while (true) { val c = r.read(); if (c < 0 || c == '\r'.code) break; append(c.toChar()) } }
                w.write("Callsign :\r\n".toByteArray()); w.flush(); heard += line()
                w.write("Password :\r\n".toByteArray()); w.flush(); heard += line()
                w.write("[WL2K-5.0-B2FWIHJM$]\r".toByteArray()); w.flush()
                heard += line() // what the session writes after login
            }
        }
        val prefsPassword = "MyRealWinlinkPassword"
        val t = TelnetTransport("127.0.0.1", server.localPort, SessionLog(File.createTempFile("log", ".json")))
        val stream = t.connect("N0CALL", "WL2K")
        // The line ending after "Password :" may come through first; B2F skips blank lines.
        val banner = buildString { repeat("\r\n[WL2K-5.0-B2FWIHJM$]\r".length) { append(stream.read(5_000).toChar()) } }.trimStart('\r', '\n')
        t.write("hello\r".toByteArray())
        cms.join(5_000); t.close(); server.close()
        assertEquals("[WL2K-5.0-B2FWIHJM$]\r", banner)
        assertEquals(listOf("N0CALL", "CMSTelnet", "hello"), heard)
        assertFalse(heard.any { it.contains(prefsPassword) })
    }
}
