package com.eastmanlabs.hamcompanion.aprs

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.net.ServerSocket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class AprsInternetTest {
    @Test fun validatesCredentialsAndPacket() {
        assertTrue(validAprsPasscode("12345"))
        assertFalse(validAprsPasscode("-1"))
        assertFalse(validAprsPasscode("32768"))
        assertEquals("N0CALL-7>APZHC0,TCPIP*::N0TEST   :hello{1",
            internetPacket("n0call-7", messageInfo("N0TEST", "hello", "1")))
        assertNull(internetPacket("N0CALL-7", "hello\nINJECT"))
        assertNull(internetPacket("N0CALL\r\n", "hello"))
    }

    private fun session(verified: Boolean): Pair<String?, List<String?>> {
        val result = CompletableFuture<List<String?>>()
        ServerSocket(0).use { server ->
            thread(isDaemon = true) {
                try {
                    server.accept().use { socket ->
                        socket.soTimeout = 5000
                        val reader = socket.getInputStream().bufferedReader()
                        val writer = socket.getOutputStream().bufferedWriter()
                        val login = reader.readLine()
                        writer.write("# test server\r\n# logresp N0CALL-7 ${if (verified) "verified" else "unverified"}, server TEST\r\n")
                        writer.flush()
                        result.complete(listOf(login, reader.readLine()))
                    }
                } catch (e: Exception) { result.completeExceptionally(e) }
            }
            val error = runBlocking { AprsInternetSender("127.0.0.1", server.localPort).send("N0CALL-7", "12345", "test") }
            return error to result.get(6, TimeUnit.SECONDS)
        }
    }

    @Test fun sendsOnlyAfterVerifiedLogin() {
        val (error, lines) = session(true)
        assertNull(error)
        assertEquals("user N0CALL-7 pass 12345 vers HamCompanion 0.9", lines[0])
        assertEquals("N0CALL-7>APZHC0,TCPIP*:test", lines[1])
    }

    @Test fun unverifiedLoginNeverSendsPacket() {
        val (error, lines) = session(false)
        assertNotNull(error)
        assertNull(lines[1])
    }
}
