package com.eastmanlabs.hamcompanion.winlink

import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
class HfModemTransportTest {
    /** Stands in for the modem: command port, mail port one above, commands and replies ending in CR. */
    private class Modem(private val answers: (String, Modem) -> String?) {
        val heard = CopyOnWriteArrayList<String>()
        private val home = InetAddress.getByName("127.0.0.1")
        private val servers: List<ServerSocket> = generateSequence {
            val a = ServerSocket(0, 5, home)
            try { listOf(a, ServerSocket(a.localPort + 1, 5, home)) } catch (e: IOException) { a.close(); emptyList() }
        }.take(50).first { it.isNotEmpty() }
        val port = servers[0].localPort
        @Volatile private var commands: Socket? = null
        @Volatile var mail: Socket? = null
        init {
            thread(isDaemon = true) { runCatching {
                val s = servers[0].accept().also { commands = it }
                say("BUSY ON")
                val r = s.getInputStream().bufferedReader(Charsets.ISO_8859_1); val b = StringBuilder()
                while (true) {
                    val c = r.read(); if (c < 0) break
                    if (c == 13) { val l = b.toString(); b.setLength(0); heard += l; answers(l, this)?.let(::say) } else b.append(c.toChar())
                }
            } }
            thread(isDaemon = true) { runCatching { mail = servers[1].accept() } }
        }
        fun say(line: String) = commands!!.getOutputStream().run { write("$line\r".toByteArray()); flush() }
        fun close() { runCatching { commands?.close() }; runCatching { mail?.close() }; servers.forEach { it.close() } }
    }

    private var modem: Modem? = null
    @After fun stop() { modem?.close() }
    private val log = SessionLog(File.createTempFile("log", ".json"))
    private fun modem(answers: (String, Modem) -> String?) = Modem(answers).also { modem = it }
    private fun link(port: Int, callMs: Long = 5_000) = HfModemTransport(500, log, port = port, callMs = callMs, hangUpMs = 1_000)
    private fun failure(block: suspend () -> Unit) = runBlocking { runCatching { withTimeout(10_000) { block() } }.exceptionOrNull()?.message.orEmpty() }

    @Test fun setsUpTheModemThenPassesMailBothWaysAndHangsUp() = runBlocking {
        val m = modem { l, m -> when {
            l.startsWith("CONNECT ") -> { m.say("OK"); m.say("PTT ON"); m.say("CONNECTED N0CALL W1AW 500"); m.mail!!.getOutputStream().run { write("[WL2K]\r".toByteArray()); flush() }; null }
            l == "DISCONNECT" -> { m.say("OK"); "DISCONNECTED" }
            else -> "OK"
        } }
        val t = link(m.port)
        val stream = t.connect("N0CALL", "W1AW")
        assertEquals(listOf("MYCALL N0CALL", "BW500", "LISTEN OFF", "COMPRESSION OFF", "WINLINK SESSION", "CONNECT N0CALL W1AW"), m.heard.toList())
        assertEquals("[WL2K]\r", buildString { repeat(7) { append(stream.read(5_000).toChar()) } })
        t.write("FQ\r".toByteArray())
        t.close(); t.close()
        assertEquals("FQ\r", String(m.mail!!.getInputStream().readNBytes(3)))
        assertEquals(1, m.heard.count { it == "DISCONNECT" }); assertFalse("ABORT" in m.heard)
        assertTrue(stream.isClosed)
    }

    /** The whole mail session: the gateway takes the waiting message later, has none for us, and we hang up. */
    @Test fun aMailSessionRunsThroughTheModem() = runBlocking {
        val m = modem { l, m -> when {
            l.startsWith("CONNECT ") -> { m.say("OK"); m.say("CONNECTED N0CALL W1AW 500"); thread(isDaemon = true) { runCatching { gateway(m.mail!!) } }; null }
            l == "DISCONNECT" -> { m.say("OK"); "DISCONNECTED" }
            else -> "OK"
        } }
        val db = androidx.room.Room.inMemoryDatabaseBuilder(androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>(), WinlinkDb::class.java).allowMainThreadQueries().build()
        db.mail().insert(composeOutbox("N0CALL", "W1XYZ", "Hello", "Test body"))
        val session = WinlinkSession(db.mail(), { "test-password" }, log)
        withTimeout(20_000) { session.start(link(m.port), "N0CALL", "W1AW", "FN31", this@runBlocking, usesRadio = false)!!.join() }
        assertEquals(SessionState.Done("Done: 0 sent, 0 received", true), session.state.value)
        assertTrue(offered); assertTrue(log.lines.value.any { "stays in the Outbox" in it.text }); assertTrue("DISCONNECT" in m.heard); assertFalse("ABORT" in m.heard)
        assertFalse(log.lines.value.any { "test-password" in it.text })
        db.close()
    }

    @Volatile private var offered = false
    private fun gateway(s: Socket) {
        val out = s.getOutputStream(); fun say(t: String) { out.write(t.toByteArray()); out.flush() }
        say("[WL2K-5.0-B2FWIHJM$]\r;PQ: 12345678\rCMS via W1AW >\r")
        val r = s.getInputStream().bufferedReader(Charsets.ISO_8859_1); val b = StringBuilder()
        while (true) {
            val c = r.read(); if (c < 0) return
            if (c != 13) { b.append(c.toChar()); continue }
            val l = b.toString(); b.setLength(0)
            if (l.startsWith("F>")) { offered = true; say("FS =\rFF\r") } // "=": not now
            if (l == "FF") say("FQ\r")
        }
    }

    @Test fun noAnswerIsSaidPlainly() {
        val m = modem { l, m -> if (l.startsWith("CONNECT ")) { m.say("OK"); "DISCONNECTED" } else "OK" }
        assertEquals("no answer from W1AW", failure { link(m.port).connect("N0CALL", "W1AW") })
    }

    @Test fun aCallThatNeverEndsIsStopped() {
        val m = modem { _, _ -> "OK" }
        val t = link(m.port, callMs = 300)
        assertEquals("no answer from W1AW", failure { t.connect("N0CALL", "W1AW") })
        runBlocking { t.close() }
        assertEquals("ABORT", m.heard.last())
    }

    @Test fun stopWhileCallingStopsTheTransmitter() = runBlocking {
        val m = modem { _, _ -> "OK" }
        val t = link(m.port, callMs = 60_000)
        val call = async(Dispatchers.IO) { runCatching { t.connect("N0CALL", "W1AW") }.exceptionOrNull()?.message }
        withTimeout(5_000) { while (m.heard.none { it.startsWith("CONNECT ") }) delay(20) }
        t.close()
        assertEquals("Stopped", withTimeout(5_000) { call.await() })
        assertEquals("ABORT", m.heard.last())
    }

    @Test fun neverCallsWhenTheModemRefusesTheBandwidth() {
        val m = modem { l, _ -> if (l.startsWith("BW")) "WRONG" else "OK" }
        assertTrue(failure { link(m.port).connect("N0CALL", "W1AW") }.contains("choose an HF mode"))
        assertTrue(m.heard.none { it.startsWith("CONNECT ") })
    }

    @Test fun saysWhenTheModemIsntRunning() {
        val port = ServerSocket(0).use { it.localPort }
        assertTrue(failure { link(port).connect("N0CALL", "W1AW") }.startsWith("the modem isn't running"))
    }

    @Test fun aLostModemEndsTheMailExchange() = runBlocking {
        val m = modem { l, m -> if (l.startsWith("CONNECT ")) { m.say("OK"); "CONNECTED N0CALL W1AW 500" } else "OK" }
        val stream = link(m.port).connect("N0CALL", "W1AW")
        m.close()
        assertEquals("the modem stopped", failure { stream.read(5_000) })
    }
}
