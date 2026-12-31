package com.eastmanlabs.hamcompanion.winlink

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
class BuiltInHfTransportTest {
    /** Records what the radio is sent and answers nothing. */
    private class Cable : RadioCable {
        val sent = ByteArrayOutputStream(); val watch = KeyWatch()
        @Volatile var unplugged = false; @Volatile var closed = false
        @Volatile var reading = false; @Volatile var closedWhileReading = false
        override fun read(buf: ByteArray): Int { reading = true; Thread.sleep(80); reading = false; if (unplugged) throw IOException("the USB cable came unplugged"); return 0 }
        @Synchronized override fun write(bytes: ByteArray, n: Int) {
            if (unplugged) throw IOException("the USB cable came unplugged")
            check(!closed); sent.write(bytes, 0, n); watch.sent(bytes, n)
        }
        override fun close() { closedWhileReading = reading; closed = true }
        val text get() = synchronized(this) { sent.toString("ISO-8859-1") }
    }

    /** Stands in for the native modem: the same two ports, and it keys the radio while it calls or answers. */
    private class Modem(val answer: Boolean = true, val tuned: HfModem.Tuned = HfModem.Tuned.Yes, val hangs: Boolean = false, val silent: Int = 0) : HfModem {
        val heard = CopyOnWriteArrayList<String>(); val tunes = CopyOnWriteArrayList<Long>()
        val out = LinkedBlockingQueue<ByteArray>()
        @Volatile var on = false; @Volatile var lost: String? = null; @Volatile var keying = false
        private var servers = emptyList<ServerSocket>(); private val clients = CopyOnWriteArrayList<Socket>()
        @Volatile private var commands: Socket? = null; @Volatile private var mail: Socket? = null

        override fun start(myCall: String, bandwidth: Int, port: Int): Boolean {
            on = true
            val home = InetAddress.getByName("127.0.0.1")
            servers = listOf(ServerSocket(port, 5, home), ServerSocket(port + 1, 5, home))
            thread(isDaemon = true) { runCatching { mail = servers[1].accept().also(clients::add) } }
            thread(isDaemon = true) { runCatching {
                val s = servers[0].accept().also(clients::add); commands = s
                val r = s.getInputStream().bufferedReader(Charsets.ISO_8859_1); val b = StringBuilder()
                while (true) { val c = r.read(); if (c < 0) break; if (c == 13) { val l = b.toString(); b.setLength(0); heard += l; command(l) } else b.append(c.toChar()) }
            } }
            return true
        }
        private fun say(l: String) = commands!!.getOutputStream().run { write("$l\r".toByteArray()); flush() }
        private fun command(l: String) {
            say("OK")
            when {
                l.startsWith("CONNECT ") -> { key(true); if (answer) { key(false); say("CONNECTED N1CALL W1AW 500"); mail!!.getOutputStream().run { write("[WL2K]\r".toByteArray()); flush() } } }
                l == "DISCONNECT" || l == "ABORT" -> { key(false); say("DISCONNECTED") }
            }
        }
        fun key(down: Boolean) {
            if (down) { keying = true; out += "TX0;".toByteArray(); thread(isDaemon = true) { while (keying && on) { out += ByteArray(100) { 0x80.toByte() }; Thread.sleep(10) } } }
            else if (keying) { keying = false; Thread.sleep(30); out += ";RX;;RX;;RX;".toByteArray() }
        }
        override fun running() = on
        override fun stop() { if (hangs) Thread.sleep(60_000); on = false; clients.forEach { it.close() }; servers.forEach { it.close() } }
        override fun fromRadio(bytes: ByteArray, n: Int) = Unit
        override fun toRadio(buf: ByteArray, waitMs: Int): Int { val b = out.poll(waitMs.toLong(), TimeUnit.MILLISECONDS) ?: return 0; b.copyInto(buf); return b.size }
        override fun radioLost(why: String) { lost = why }
        /** Whether the app already held both of the modem's connections when it first set the frequency. */
        @Volatile var heldFirst: Boolean? = null
        override fun tune(hz: Long): HfModem.Tuned {
            if (heldFirst == null) { val until = System.nanoTime() + 500_000_000; while (clients.size < 2 && System.nanoTime() < until) Thread.sleep(5); heldFirst = clients.size == 2 }
            tunes += hz; return if (tunes.size <= silent) HfModem.Tuned.NoReply else tuned
        }
        override fun nextLog(): String? = null
    }

    private val cable = Cable(); private val links = CopyOnWriteArrayList<BuiltInHfTransport>()
    private val log = SessionLog(File.createTempFile("log", ".json"))
    private fun link(m: Modem, c: Cable = cable, callMs: Long = 30_000, txLimitMs: Long = 35_000) =
        BuiltInHfTransport(7_101_000, 500, log, m, { c }, txLimitMs = txLimitMs, callMs = callMs, hangUpMs = 1_000, answerMs = 500).also(links::add)
    @After fun end() = runBlocking { links.forEach { it.abort() } }
    private suspend fun until(what: () -> Boolean) = withTimeout(5_000) { while (!what()) delay(10) }
    private fun reason(e: Result<*>) = e.exceptionOrNull()?.message.orEmpty()

    /** However it ended, the radio isn't transmitting, was told so last, and is free for the next session. */
    private fun released(c: Cable = cable) { assertFalse(c.watch.keyed); assertTrue(c.text.endsWith(";RX;;RX;;RX;UA0;")); assertTrue(c.closed); assertFalse(c.closedWhileReading) }

    @Test fun tunesThenCallsPassesMailAndLetsTheRadioGo() = runBlocking {
        val m = Modem(); val t = link(m)
        assertTrue(cable.text.isEmpty())
        val stream = t.connect("N1CALL", "W1AW")
        assertEquals(listOf(7_101_000L), m.tunes.toList())
        assertEquals("CONNECT N1CALL W1AW", m.heard.last())
        assertEquals("[WL2K]\r", buildString { repeat(7) { append(stream.read(5_000).toChar()) } })
        t.close()
        assertTrue("DISCONNECT" in m.heard); assertFalse(m.on); released()
    }

    /** The modem takes one program at a time, so no other app can get in while the radio is being set up. */
    @Test fun holdsTheModemBeforeTheRadioIsTuned() = runBlocking {
        val m = Modem(); val t = link(m); t.connect("N1CALL", "W1AW")
        assertEquals(true, m.heldFirst)
        t.close(); released()
    }

    @Test fun waitsForARadioThatRestartsWhenThePortOpens() = runBlocking {
        val m = Modem(silent = 3); val t = link(m)
        t.connect("N1CALL", "W1AW")
        assertEquals(4, m.tunes.size); assertEquals("CONNECT N1CALL W1AW", m.heard.last())
        t.close(); released()
    }

    @Test fun neverCallsUntilTheRadioConfirmsItsFrequency() = runBlocking {
        for ((tuned, says) in listOf(HfModem.Tuned.NoReply to "didn't answer", HfModem.Tuned.Elsewhere to "didn't change frequency")) {
            val m = Modem(tuned = tuned); val c = Cable(); val t = link(m, c)
            assertTrue(says in reason(runCatching { t.connect("N1CALL", "W1AW") }))
            t.close()
            assertTrue(m.heard.none { it.startsWith("CONNECT ") }); assertFalse("TX0;" in c.text); released(c)
        }
    }

    @Test fun anUnansweredCallSaysSoAndUnkeys() = runBlocking {
        val t = link(Modem(answer = false), callMs = 500)
        assertEquals("no answer from W1AW", reason(runCatching { t.connect("N1CALL", "W1AW") }))
        t.close(); released()
    }

    @Test fun stopWhileTransmittingUnkeysAtOnce() = runBlocking {
        val m = Modem(answer = false); val t = link(m)
        val call = async(Dispatchers.IO) { runCatching { t.connect("N1CALL", "W1AW") } }
        until { cable.watch.keyed }
        withTimeout(3_000) { t.abort() }
        released(); assertEquals("Stopped", reason(withTimeout(5_000) { call.await() })); assertFalse(m.on)
    }

    @Test fun stopUnkeysEvenWhenTheModemHangs() = runBlocking {
        val t = link(Modem(answer = false, hangs = true))
        launch(Dispatchers.IO) { runCatching { t.connect("N1CALL", "W1AW") } }
        until { cable.watch.keyed }
        val stop = launch(Dispatchers.IO) { t.abort() }
        withTimeout(1_000) { while (cable.watch.keyed) delay(10) }
        withTimeout(10_000) { stop.join() }
        released()
    }

    @Test fun aStalledModemIsUnkeyed() = runBlocking {
        val m = Modem(answer = false); val t = link(m)
        val call = async(Dispatchers.IO) { runCatching { t.connect("N1CALL", "W1AW") } }
        until { cable.watch.keyed }
        m.keying = false // sends no more sound, and never unkeys
        assertEquals("the modem stalled while transmitting", reason(withTimeout(5_000) { call.await() }))
        assertFalse(cable.watch.keyed); assertEquals("the modem stalled while transmitting", m.lost)
        t.close(); released()
    }

    @Test fun transmittingTooLongIsCutOff() = runBlocking {
        val t = link(Modem(answer = false), txLimitMs = 300)
        assertEquals("the radio was transmitting for too long", reason(runCatching { withTimeout(5_000) { t.connect("N1CALL", "W1AW") } }))
        assertFalse(cable.watch.keyed); t.close(); released()
    }

    @Test fun anUnpluggedCableEndsTheMailExchangeAndWarns() = runBlocking {
        val m = Modem(); val t = link(m); val stream = t.connect("N1CALL", "W1AW")
        repeat(7) { stream.read(5_000) }
        cable.unplugged = true
        assertEquals("the USB cable came unplugged", reason(runCatching { stream.read(5_000) }))
        t.close()
        assertTrue(cable.closed); assertFalse(m.on)
        assertTrue(log.lines.value.any { "turn it off if it still is" in it.text })
    }

    @Test fun oneSessionAtATime() = runBlocking {
        val first = link(Modem()); first.connect("N1CALL", "W1AW")
        val c = Cable(); val second = link(Modem(), c)
        assertEquals("the radio's USB cable is still in use", reason(runCatching { second.connect("N1CALL", "W1AW") }))
        second.close(); assertTrue(c.text.isEmpty())
        first.close()
        val third = link(Modem(), Cable()); third.connect("N1CALL", "W1AW"); third.close()
    }

    @Test fun stoppedBeforeItStartsNeverOpensTheRadio() = runBlocking {
        val m = Modem(); val t = link(m); t.abort()
        assertEquals("Stopped", reason(runCatching { t.connect("N1CALL", "W1AW") }))
        assertFalse(m.on); assertTrue(cable.text.isEmpty())
    }

    @Test fun hidingThePageStopsOnlyASessionThatOwnsTheRadio() = runBlocking {
        val db = androidx.room.Room.inMemoryDatabaseBuilder(androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>(), WinlinkDb::class.java).allowMainThreadQueries().build()
        val session = WinlinkSession(db.mail(), { "test-password" }, log)
        val job = session.start(link(Modem(answer = false)), "N1CALL", "W1AW", "FN31", this, usesRadio = false)!!
        until { cable.watch.keyed }
        session.hidden(); withTimeout(8_000) { job.join() }
        released(); assertEquals(SessionState.Done("Stopped", false), session.state.value)
        assertFalse(HfModemTransport(500, log).stopWhenHidden)
        db.close()
    }

    @Test fun turningThePhoneKeepsTheSessionWhenThePageComesBack() = runBlocking {
        val db = androidx.room.Room.inMemoryDatabaseBuilder(androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>(), WinlinkDb::class.java).allowMainThreadQueries().build()
        val session = WinlinkSession(db.mail(), { "test-password" }, log)
        session.shown()
        val job = session.start(link(Modem(answer = false)), "N1CALL", "W1AW", "FN31", this, usesRadio = false)!!
        assertTrue(session.needsPage)
        until { cable.watch.keyed }
        session.hidden(turning = true); session.shown()
        delay(3_500); assertTrue(job.isActive); assertFalse(cable.closed)
        session.hidden(turning = true) // and this time it doesn't
        withTimeout(12_000) { job.join() }
        released(); assertFalse(session.needsPage)
        db.close()
    }

    @Test fun showsWhatTheRadioIsDoingAndNothingAfterwards() = runBlocking {
        val status = kotlinx.coroutines.flow.MutableStateFlow<HfRadio?>(null)
        val t = BuiltInHfTransport(7_101_000, 500, log, Modem(answer = false), { cable }, status = status)
        val call = launch { runCatching { t.connect("N1CALL", "W1AW") } }
        until { status.value?.sending == true }
        t.abort(); call.join()
        assertEquals(null, status.value)
    }

    @Test fun measuresTheSoundAndNotTheReplies() {
        val m = RxMeter(); fun hear(b: ByteArray) = m.heard(b, b.size)
        fun sound(n: Int, v: Int) = ByteArray(n) { (128 + if (it % 2 == 0) v else -v).toByte() }
        assertEquals(null, hear(";FA00007101000;US".toByteArray()))
        assertEquals(null, hear(sound(3911, 13)))
        assertEquals(null, hear(";FA00007101000;U".toByteArray())) // a reply in the middle, cut anywhere
        val l = hear("S".toByteArray() + sound(1, 13))!!
        assertEquals(-20, l.db); assertFalse(l.tooLoud || l.tooQuiet)
        assertTrue(hear(sound(3912, 0))!!.tooQuiet); assertTrue(hear(sound(3912, 127))!!.tooLoud)
    }

    @Test fun followsKeyingAcrossPiecesAndThroughSound() {
        val w = KeyWatch(); fun send(s: String) = s.toByteArray(Charsets.ISO_8859_1).let { w.sent(it, it.size) }
        send("MD2;UA2;;FA00007101000;FA;"); assertFalse(w.keyed)
        send("T"); send("X0"); assertFalse(w.keyed); send(";RX"); assertTrue(w.keyed); send("TX0\u0080"); assertTrue(w.keyed)
        send(";R"); assertTrue(w.keyed); send("X;"); assertFalse(w.keyed)
    }

    @Test fun setsTheCableTo115200AndStopsAtARefusal() {
        val sent = mutableListOf<Triple<Int, Int, Int>>()
        setUpCh340(true, false, { r, v, i -> sent += Triple(r, v, i); true }, { _, _ -> true })
        val speed = listOf(Triple(0x9a, 0x1312, 0xcc83), Triple(0x9a, 0x0f2c, 0x08))
        assertEquals(listOf(Triple(0xa1, 0, 0)) + speed + Triple(0x9a, 0x2518, 0xc3) + Triple(0xa1, 0x501f, 0xd90a) + speed + Triple(0xa4, 0xffdf, 0), sent)
        sent.clear(); setUpCh340(false, true, { r, v, i -> sent += Triple(r, v, i); true }, { _, _ -> true })
        assertEquals(Triple(0xa4, 0xffbf, 0), sent.last()) // the DM-32UV: DTR off, RTS on
        assertTrue("didn't answer" in reason(runCatching { setUpCh340(true, false, { _, _, _ -> true }, { _, _ -> false }) }))
    }

    @Test fun asksTheModemForThisPhoneOnlyAndNoLicensedSpeeds() {
        val o = xaraOptions("n1call", 2300, 40000).toList()
        assertEquals("127.0.0.1", o[o.indexOf("--addr") + 1]); assertEquals("off", o[o.indexOf("--kiss-port") + 1])
        assertEquals("N1CALL", o[o.indexOf("--call") + 1]); assertFalse("--registered" in o); assertFalse("--ui-port" in o)
    }

    @Test fun aBuildWithoutTheModemSaysSo() {
        assertFalse(XaraModem.available)
        assertTrue("no built-in modem" in reason(runCatching { XaraModem.start("N1CALL", 500, 40000) }))
    }
}
