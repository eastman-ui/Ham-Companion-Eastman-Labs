package com.eastmanlabs.hamcompanion.winlink.core

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.eastmanlabs.hamcompanion.winlink.SessionLog
import com.eastmanlabs.hamcompanion.winlink.SessionState
import com.eastmanlabs.hamcompanion.winlink.Transport
import com.eastmanlabs.hamcompanion.winlink.WinlinkDb
import com.eastmanlabs.hamcompanion.winlink.WinlinkSession
import com.eastmanlabs.hamcompanion.winlink.composeOutbox
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException
import java.util.Random

/** Runs WinlinkSession against PocketPacket's scripted CMS (WinlinkTest.FakeCms) over an in-memory pipe. */
@RunWith(RobolectricTestRunner::class)
class WinlinkSessionTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), WinlinkDb::class.java)
        .allowMainThreadQueries().build()
    private val dao = db.mail()
    private val log = SessionLog(File.createTempFile("log", ".json"))
    private val busy = MutableStateFlow<String?>(null)
    @After fun close() = db.close()

    private class PipeTransport(val p: WinlinkTest.Pipe, val dropOnProposal: Boolean = false) : Transport {
        override suspend fun connect(myCall: String, gateway: String) = p.toClient
        override fun write(bytes: ByteArray) {
            if (dropOnProposal && String(bytes, Charsets.ISO_8859_1).contains("FC ")) { p.toClient.close("link lost"); throw IOException("link lost") }
            p.deliver(p.toServer, bytes)
        }
        override suspend fun close() = p.toServer.close(null)
    }

    private fun run(password: String?, cms: WinlinkTest.FakeCms?, transport: Transport, usesRadio: Boolean = true): SessionState.Done = runBlocking {
        val s = WinlinkSession(dao, { password }, log, busy)
        val t = cms?.start()
        s.start(transport, "N0CALL", "N0CALL-10", "EN81cq", this, usesRadio)
        val done = s.state.first { it is SessionState.Done } as SessionState.Done
        t?.join(5_000)
        done
    }

    private fun folder(f: String) = runBlocking { dao.folder(f).first() }

    @Test fun exchangesMail() {
        val out = composeOutbox("N0CALL", "N0TEST", "Field report", "All good here.", at = 1_000L).also { runBlocking { dao.insert(it) } }
        val p = WinlinkTest.Pipe(Random(21), 60, 1)
        val incoming = WinlinkTest.sample("N0TEST", "N0CALL", "Hello back", 400, false)
        val done = run("pw", WinlinkTest.FakeCms(p, "pw", '+', listOf(incoming)), PipeTransport(p))
        assertTrue(done.summary, done.ok)
        assertEquals("Done: 1 sent, 1 received", done.summary)
        assertEquals(listOf(out.mid), folder("sent").map { it.mid })
        assertEquals(listOf("Hello back"), folder("inbox").map { it.subject })
        assertEquals(null, busy.value)
    }

    @Test fun receiveOnlyFetchesMailWithoutSendingOutbox() = runBlocking {
        val out = composeOutbox("N0CALL", "INQUIRY", "REQUEST", "LIST", at = 1L)
        dao.insert(out)
        val p = WinlinkTest.Pipe(Random(30), 60, 1)
        val incoming = WinlinkTest.sample("N0TEST", "N0CALL", "Reply", 400, false)
        val cms = WinlinkTest.FakeCms(p, "pw", '+', listOf(incoming)).start()
        val session = WinlinkSession(dao, { "pw" }, log, busy)
        session.start(PipeTransport(p), "N0CALL", "WL2K", "", this, usesRadio = false, receiveOnly = true)!!.join()
        cms.join(5_000)
        val done = session.state.value as SessionState.Done
        assertTrue(done.summary, done.ok)
        assertEquals(listOf(out.mid), folder("outbox").map { it.mid })
        assertEquals(listOf("Reply"), folder("inbox").map { it.subject })
    }

    @Test fun nothingConnectsWithoutACallsign() = runBlocking {
        var connected = false
        val never = object : Transport {
            override suspend fun connect(myCall: String, gateway: String): Nothing { connected = true; throw IOException("no") }
            override fun write(bytes: ByteArray) {}
            override suspend fun close() {}
        }
        val session = WinlinkSession(dao, { "pw" }, log, busy)
        session.start(never, "", "WL2K", "", this, usesRadio = true, prepare = { connected = true })!!.join()
        val done = session.state.value as SessionState.Done
        assertEquals(com.eastmanlabs.hamcompanion.aprs.NO_CALLSIGN, done.summary); assertEquals(false, done.ok)
        assertEquals(false, connected); assertEquals(null, busy.value)
    }

    @Test fun wrongPasswordSaysLoginFailed() {
        runBlocking { dao.insert(composeOutbox("N0CALL", "N0TEST", "x", "y", at = 1L)) }
        val p = WinlinkTest.Pipe(Random(22), 60, 1)
        val done = run("wrong", WinlinkTest.FakeCms(p, "right", '+', emptyList()), PipeTransport(p))
        assertTrue(done.summary, !done.ok && done.summary.startsWith("Login failed"))
        assertEquals(1, folder("outbox").size); assertEquals(null, busy.value)
    }

    @Test fun refusesWhenBusy() {
        busy.value = "reading channels"
        val done = run("pw", null, PipeTransport(WinlinkTest.Pipe(Random(23), 60, 1)))
        assertEquals(SessionState.Done("The radio is busy (reading channels). Try again in a moment.", false), done)
        assertEquals("reading channels", busy.value)
    }

    @Test fun noPasswordNeverConnects() {
        val done = run(null, null, object : Transport {
            override suspend fun connect(myCall: String, gateway: String): ByteStream = error("must not connect")
            override fun write(bytes: ByteArray) = error("must not write")
            override suspend fun close() {}
        })
        assertEquals(SessionState.Done("Set your Winlink password in Settings first.", false), done)
    }

    @Test fun dropMidSessionKeepsOutbox() {
        val out = composeOutbox("N0CALL", "N0TEST", "Long one", "x".repeat(500), at = 1L).also { runBlocking { dao.insert(it) } }
        val p = WinlinkTest.Pipe(Random(24), 60, 1)
        val done = run("pw", WinlinkTest.FakeCms(p, "pw", '+', emptyList()), PipeTransport(p, dropOnProposal = true))
        assertTrue(done.summary, !done.ok && done.summary.startsWith("Stopped early"))
        assertEquals(listOf(out.mid), folder("outbox").map { it.mid }); assertEquals(null, busy.value)
    }

    @Test fun internetSessionLeavesRadioAlone() {
        busy.value = "reading channels"
        val p = WinlinkTest.Pipe(Random(25), 60, 1)
        val done = run("pw", WinlinkTest.FakeCms(p, "pw", '+', emptyList()), PipeTransport(p), usesRadio = false)
        assertTrue(done.summary, done.ok)
        assertEquals("reading channels", busy.value)
    }

    /** Transport whose connect waits until close() (then fails like a stopped link) or forever. */
    private class HangingTransport(val failure: Exception? = null) : Transport {
        val closed = kotlinx.coroutines.CompletableDeferred<Unit>()
        override suspend fun connect(myCall: String, gateway: String): ByteStream {
            failure?.let { throw it }
            closed.await(); throw IOException("Stopped")
        }
        override fun write(bytes: ByteArray) {}
        override suspend fun close() { closed.complete(Unit) }
    }

    @Test fun secondStartRefusedWhileFirstRuns() = runBlocking {
        val s = WinlinkSession(dao, { "pw" }, log, busy)
        val t = HangingTransport()
        val first = s.start(t, "N0CALL", "N0CALL-10", "", this, usesRadio = true)
        kotlinx.coroutines.yield()
        log.add('*', "calling")
        assertEquals(null, s.start(HangingTransport(), "N0CALL", "WL2K", "", this, usesRadio = false))
        assertTrue(log.lines.value.any { it.text == "calling" })
        assertTrue(s.state.value is SessionState.Running)
        s.stop(); first!!.join()
    }

    @Test fun stopWhileConnectingSaysStopped() = runBlocking {
        val s = WinlinkSession(dao, { "pw" }, log, busy)
        val job = s.start(HangingTransport(), "N0CALL", "N0CALL-10", "", this, usesRadio = true)!!
        kotlinx.coroutines.yield()
        s.stop(); job.join()
        assertEquals(SessionState.Done("Stopped", false), s.state.value)
        assertEquals(null, busy.value)
    }

    @Test fun unexpectedErrorEndsInDone() = runBlocking {
        val s = WinlinkSession(dao, { "pw" }, log, busy)
        s.start(HangingTransport(IllegalStateException("boom")), "N0CALL", "N0CALL-10", "", this, usesRadio = true)!!.join()
        val d = s.state.value as SessionState.Done
        assertTrue(d.summary, !d.ok && d.summary.contains("boom"))
        assertEquals(null, busy.value)
    }

    @Test fun radioIsPutBackBeforeItIsLetGo() = runBlocking {
        val s = WinlinkSession(dao, { "pw" }, log, busy)
        for (fails in listOf(false, true)) {
            var seen: String? = "unset"
            s.start(HangingTransport(IOException("NO ANSWER")), "N0CALL", "N0CALL-10", "", this, usesRadio = true,
                prepare = { if (fails) throw IOException("not tuned") }, restore = { seen = busy.value })!!.join()
            assertEquals("winlink", seen); assertEquals(null, busy.value)
        }
    }

    /** Stop pressed while the radio is still being tuned: nothing may go on the air. */
    @Test fun stopWhilePreparingNeverCalls() = runBlocking {
        val s = WinlinkSession(dao, { "pw" }, log, busy)
        var called = false
        val t = object : Transport {
            override suspend fun connect(myCall: String, gateway: String): ByteStream { called = true; throw IOException("x") }
            override fun write(bytes: ByteArray) {}
            override suspend fun close() {}
        }
        s.start(t, "N0CALL", "N0CALL-10", "", this, usesRadio = true, prepare = { s.stop() })!!.join()
        assertEquals(false, called); assertEquals("Stopped", (s.state.value as SessionState.Done).summary)
    }

    @Test fun prepareRunsAfterBusyIsClaimed() = runBlocking {
        val s = WinlinkSession(dao, { "pw" }, log, busy)
        var seen: String? = "unset"
        s.start(HangingTransport(IOException("NO ANSWER")), "N0CALL", "N0CALL-10", "", this, usesRadio = true, prepare = { seen = busy.value })!!.join()
        assertEquals("winlink", seen)
    }

    @Test fun deferredMessageEndsSession() {
        runBlocking { dao.insert(composeOutbox("N0CALL", "N0TEST", "x", "y", at = 1L)) }
        val p = WinlinkTest.Pipe(Random(26), 60, 1)
        val done = runBlocking { kotlinx.coroutines.withTimeout(20_000) { run("pw", WinlinkTest.FakeCms(p, "pw", '=', emptyList()), PipeTransport(p)) } }
        assertTrue(done.summary, done.ok)
        assertEquals(1, folder("outbox").size)
    }

    @Test fun identifiesAsPatToTheCms() {
        // CMS rejects unregistered client names; the app chose to identify as Pat, as PocketPacket does.
        val p = WinlinkTest.Pipe(Random(27), 60, 1)
        run("pw", WinlinkTest.FakeCms(p, "pw", '+', emptyList()), PipeTransport(p))
        val sid = log.past().first().second.first { it.kind == '>' && it.text.startsWith("[") }.text
        assertTrue(sid, sid.startsWith("[Pat-"))
    }

    private fun logText() = log.past().first().second.joinToString("\n") { it.text }

    @Test fun logSaysServerAcceptedEachMessage() {
        runBlocking { dao.insert(composeOutbox("N0CALL", "INQUIRY", "REQUEST", "SESTATE.JPG", at = 1L)) }
        val p = WinlinkTest.Pipe(Random(28), 60, 1)
        run("pw", WinlinkTest.FakeCms(p, "pw", '+', emptyList()), PipeTransport(p))
        assertTrue(logText(), logText().contains("Server accepted \"REQUEST\" to INQUIRY"))
    }

    @Test fun logSaysServerAlreadyHadIt() {
        runBlocking { dao.insert(composeOutbox("N0CALL", "INQUIRY", "REQUEST", "LIST", at = 1L)) }
        val p = WinlinkTest.Pipe(Random(29), 60, 1)
        run("pw", WinlinkTest.FakeCms(p, "pw", '-', emptyList()), PipeTransport(p))
        assertTrue(logText(), logText().contains("Server already had \"REQUEST\""))
    }
}
