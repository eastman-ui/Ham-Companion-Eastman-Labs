package com.eastmanlabs.hamcompanion.winlink.core

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.eastmanlabs.hamcompanion.winlink.BuiltInHfTransport
import com.eastmanlabs.hamcompanion.winlink.HfModem
import com.eastmanlabs.hamcompanion.winlink.RadioCable
import com.eastmanlabs.hamcompanion.winlink.SessionLog
import com.eastmanlabs.hamcompanion.winlink.SessionState
import com.eastmanlabs.hamcompanion.winlink.WinlinkDb
import com.eastmanlabs.hamcompanion.winlink.WinlinkSession
import com.eastmanlabs.hamcompanion.winlink.composeOutbox
import com.eastmanlabs.hamcompanion.winlink.xaraOptions
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.net.Socket
import java.util.ArrayDeque
import java.util.Random
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Two real modems, each with a simulated (tr)uSDX, pass mail over simulated air with noise. Runs in real time and only
 * when HF_MODEM_BRIDGE names the program tools/hf-modem/build-bridge.sh builds. Skipped otherwise.
 */
@RunWith(RobolectricTestRunner::class)
class RealModemTest {
    /** The modem library in its own process: it allows one modem per process. */
    private class BridgeModem(private val name: String) : HfModem {
        private var process: Process? = null
        private lateinit var input: DataOutputStream
        private val radio = LinkedBlockingQueue<ByteArray>(); private val tuned = LinkedBlockingQueue<Int>(); private var rest = ByteArray(0)
        val lines = CopyOnWriteArrayList<String>(); private val unread = LinkedBlockingQueue<String>()

        override fun start(myCall: String, bandwidth: Int, port: Int): Boolean {
            val p = ProcessBuilder(listOf(System.getenv("HF_MODEM_BRIDGE")) + xaraOptions(myCall, bandwidth, port)).redirectError(ProcessBuilder.Redirect.to(File.createTempFile("modem", ".txt"))).start()
            process = p; input = DataOutputStream(p.outputStream)
            thread(isDaemon = true) { runCatching {
                val d = DataInputStream(p.inputStream.buffered())
                while (true) {
                    val kind = d.readByte().toInt().toChar(); val b = ByteArray(d.readUnsignedShort()); d.readFully(b)
                    when (kind) { 'W' -> radio += b; 'T' -> tuned += b[0].toInt(); 'L' -> { lines += "$name ${String(b)}"; unread += String(b) } }
                }
            } }
            return true
        }
        @Synchronized private fun send(kind: Char, b: ByteArray, n: Int = b.size) { runCatching { input.writeByte(kind.code); input.writeShort(n); input.write(b, 0, n); input.flush() } }
        override fun running() = process?.isAlive == true
        override fun stop() { send('S', ByteArray(0)); process?.let { if (!it.waitFor(5, TimeUnit.SECONDS)) it.destroyForcibly() } }
        override fun fromRadio(bytes: ByteArray, n: Int) = send('R', bytes, n)
        override fun toRadio(buf: ByteArray, waitMs: Int): Int {
            if (rest.isEmpty()) rest = radio.poll(waitMs.toLong(), TimeUnit.MILLISECONDS) ?: return 0
            val n = minOf(rest.size, buf.size); rest.copyInto(buf, 0, 0, n); rest = rest.copyOfRange(n, rest.size); return n
        }
        override fun radioLost(why: String) = send('F', why.toByteArray())
        override fun tune(hz: Long): HfModem.Tuned {
            send('T', "$hz".toByteArray())
            return when (tuned.poll(4, TimeUnit.SECONDS)) { 0 -> HfModem.Tuned.Yes; 1 -> HfModem.Tuned.NotOpen; 3 -> HfModem.Tuned.Elsewhere; else -> HfModem.Tuned.NoReply }
        }
        override fun nextLog(): String? = unread.poll()
    }

    /** A (tr)uSDX as its documents describe it: 8-bit sound at 7825 Hz out and 11520 Hz in, with commands between. */
    private class Radio : RadioCable {
        val out = LinkedBlockingQueue<ByteArray>()
        var hz = 0L; var mode = 0; var streaming = false; var keyed = false; var spoke = false
        /** Sound waiting to go on the air; [END] marks the end of a transmission. */
        val air = ArrayDeque<Double>(); private val command = StringBuilder(); private var sound = false
        @Volatile var closed = false

        override fun read(buf: ByteArray): Int { val b = out.poll(50, TimeUnit.MILLISECONDS) ?: return 0; b.copyInto(buf); return b.size }
        @Synchronized override fun write(bytes: ByteArray, n: Int) {
            for (i in 0 until n) {
                val b = bytes[i].toInt() and 255
                if (b == ';'.code) { if (sound) { sound = false } else { heard(command.toString()); command.setLength(0) } }
                else if (sound) air += (b - 128) / 128.0 else command.append(b.toChar())
            }
        }
        private fun reply(s: String) { out += (if (streaming) ";$s" else s).toByteArray(); spoke = false }
        private fun heard(c: String) { when {
            c == "TX0" -> { sound = true; keyed = true }
            c == "RX" -> if (keyed) air += END
            c == "UA2" -> streaming = true
            c == "UA0" -> streaming = false
            c == "MD2" -> mode = 2
            c == "FA" -> reply("FA%011d;".format(hz))
            c.startsWith("FA") -> hz = c.drop(2).toLong()
        } }
        override fun close() { closed = true }
    }

    /** Carries what each radio sends to the other one, with white noise at [snrDb] in 3 kHz against [signal], the level a modem sends at. */
    private class Air(private val radios: List<Radio>, snrDb: Double, seed: Long) {
        private val random = Random(seed); private val gain = 2.0; private val signal = 0.1
        private val noise = signal * gain / 10.0.pow(snrDb / 20) * sqrt(7825.0 / 2 / 3000)
        var both = 0; val sum = DoubleArray(2); val count = LongArray(2)
        @Volatile private var on = true
        private val past = List(2) { DoubleArray(TAPS) }; private val at = DoubleArray(2)
        private val runner = thread(isDaemon = true, name = "air") {
            val start = System.nanoTime(); var done = 0L
            while (on) {
                Thread.sleep(10)
                val due = (System.nanoTime() - start) * 7825 / 1_000_000_000
                val n = (due - done).toInt(); done = due
                val sent = radios.mapIndexed { i, r -> synchronized(r) { DoubleArray(n) { next(i, r) } } }
                if (radios.all { it.keyed }) both += n
                radios.forEachIndexed { i, r -> synchronized(r) {
                    if (r.keyed) { if (r.spoke) { r.out += ";".toByteArray(); r.spoke = false } }
                    else if (r.streaming) {
                        val other = radios[1 - i]; val same = other.hz == r.hz && other.mode == r.mode && r.mode == 2
                        val b = ByteArray(n) { k ->
                            val v = (if (same) sent[1 - i][k] * gain else 0.0) + noise * random.nextGaussian()
                            ((v * 128).roundToInt().coerceIn(-128, 127) + 128).let { if (it == ';'.code) it + 1 else it }.toByte()
                        }
                        r.out += if (r.spoke) b else "US".toByteArray() + b
                        r.spoke = true
                    }
                } }
            }
        }
        /** The next sample radio [i] puts on the air, brought from 11520 to 7825 Hz. */
        private fun next(i: Int, r: Radio): Double {
            at[i] += 11520.0 / 7825
            while (at[i] >= 1) {
                at[i] -= 1.0; val p = past[i]; p.copyInto(p, 0, 1)
                val s = if (r.air.isEmpty()) 0.0 else r.air.poll()!!.let { if (it.isNaN()) { r.keyed = false; 0.0 } else it }
                p[TAPS - 1] = s; if (r.keyed) { sum[i] += s * s; count[i]++ }
            }
            var v = 0.0
            for (k in 0 until TAPS) { val x = k - TAPS / 2 + 1 - at[i]; val f = 0.64; v += past[i][k] * (if (x == 0.0) f else sin(PI * f * x) / (PI * x)) * (0.5 + 0.5 * cos(2 * PI * x / TAPS)) }
            return v
        }
        fun level(i: Int) = sqrt(sum[i] / maxOf(1, count[i]))
        fun snr(i: Int) = 20 * log10(level(i) * gain / noise * sqrt(7825.0 / 2 / 3000))
        fun stop() { on = false; runner.join() }
        private companion object { const val TAPS = 32 }
    }

    /** The gateway's end: a listening modem with the existing stand-in for a Winlink server behind it. */
    private class Gateway(private val radio: Radio, bandwidth: Int, private val pipe: WinlinkTest.Pipe) {
        val modem = BridgeModem("W1AW"); val heard = CopyOnWriteArrayList<String>(); private val port = java.net.ServerSocket(0).use { it.localPort }
        @Volatile private var on = true
        private val commands: Socket; private val mail: Socket
        init {
            modem.start("W1AW", bandwidth, port)
            thread(isDaemon = true) { val b = ByteArray(8192); while (on) { val n = radio.read(b); if (n > 0) modem.fromRadio(b, n) } }
            thread(isDaemon = true) { val b = ByteArray(1024); while (on) { val n = modem.toRadio(b, 50); if (n > 0) radio.write(b, n) } }
            check(modem.tune(HZ) == HfModem.Tuned.Yes || run { Thread.sleep(500); modem.tune(HZ) == HfModem.Tuned.Yes })
            commands = open(port); mail = open(port + 1)
            thread(isDaemon = true) { runCatching { val r = commands.getInputStream().bufferedReader(); val s = StringBuilder(); while (true) { val c = r.read(); if (c < 0) break; if (c == 13) { heard += s.toString(); s.setLength(0) } else s.append(c.toChar()) } } }
            thread(isDaemon = true) { runCatching { val b = ByteArray(4096); while (true) { val n = mail.getInputStream().read(b); if (n < 0) break; pipe.toServer.feed(b, 0, n) } } }
            thread(isDaemon = true) { runCatching { while (true) mail.getOutputStream().run { write(pipe.toClient.read(3_600_000)); flush() } } }
            for (c in listOf("MYCALL W1AW", "BW$bandwidth", "COMPRESSION OFF", "WINLINK SESSION", "LISTEN ON")) { commands.getOutputStream().run { write("$c\r".toByteArray()); flush() }; Thread.sleep(100) }
        }
        fun hangUp() = runCatching { commands.getOutputStream().run { write("DISCONNECT\r".toByteArray()); flush() } }
        private fun open(p: Int): Socket { repeat(100) { runCatching { return Socket("127.0.0.1", p) }; Thread.sleep(50) }; throw IOException("no modem") }
        fun stop() { modem.stop(); on = false; runCatching { commands.close() }; runCatching { mail.close() } }
    }

    private fun session(bandwidth: Int, snrDb: Double, letters: Int) = runBlocking {
        assumeTrue("needs HF_MODEM_BRIDGE", System.getenv("HF_MODEM_BRIDGE") != null)
        WinlinkTest.patienceMs = 600_000
        val mine = Radio(); val theirs = Radio(); val air = Air(listOf(mine, theirs), snrDb, 7)
        val pipe = WinlinkTest.Pipe(Random(1), 200, 0)
        val gateway = Gateway(theirs, bandwidth, pipe)
        val reply = WinlinkTest.sample("N0TEST", "N1CALL", "Re: Net report", letters, false)
        val cms = WinlinkTest.FakeCms(pipe, "test-password", '+', listOf(reply))
        val log = SessionLog(File.createTempFile("log", ".json"))
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), WinlinkDb::class.java).allowMainThreadQueries().build()
        val modem = BridgeModem("N1CALL")
        val began = System.nanoTime()
        try {
            val letter = WinlinkTest.sample("N1CALL", "W1XYZ", "Net report", letters, false)
            db.mail().insert(composeOutbox("N1CALL", "W1XYZ", "Net report", String(letter.body)))
            thread(isDaemon = true) { while (gateway.heard.none { it.startsWith("CONNECTED ") }) Thread.sleep(20); cms.start().join(); gateway.hangUp() }
            val session = WinlinkSession(db.mail(), { "test-password" }, log)
            withTimeout(900_000) { session.start(BuiltInHfTransport(HZ, bandwidth, log, modem, { mine }), "N1CALL", "W1AW", "FN31", this, usesRadio = false)!!.join() }
            println("$bandwidth Hz, asked $snrDb dB: took ${(System.nanoTime() - began) / 1_000_000_000} s, levels %.3f %.3f, SNR in 3 kHz %.1f %.1f dB, both sending %d ms".format(air.level(0), air.level(1), air.snr(0), air.snr(1), air.both * 1000L / 7825))
            assertEquals(SessionState.Done("Done: 1 sent, 1 received", true), session.state.value)
            assertEquals(null, cms.error)
            assertEquals(1, cms.got.size); assertArrayEquals(letter.body, cms.got[0].body)
            assertEquals(String(reply.body).trim().lines(), db.mail().folder("inbox").first().single().body.trim().lines())
            assertFalse(mine.keyed); assertTrue(mine.closed); assertEquals(HZ, mine.hz); assertFalse(mine.streaming)
        } catch (e: Throwable) {
            log.lines.value.takeLast(40).forEach { println("${it.kind} ${it.text}") }; (modem.lines.takeLast(25) + gateway.modem.lines.takeLast(25) + gateway.heard.takeLast(15)).forEach(::println)
            throw e
        } finally { gateway.stop(); air.stop(); db.close(); WinlinkTest.patienceMs = 5_000 }
    }

    /** Calls with nobody there; [stopAfterMs] presses Stop that long after it first transmits. */
    private fun unanswered(stopAfterMs: Long?) = runBlocking {
        assumeTrue("needs HF_MODEM_BRIDGE", System.getenv("HF_MODEM_BRIDGE") != null)
        val mine = Radio(); val air = Air(listOf(mine, Radio()), 20.0, 7); val log = SessionLog(File.createTempFile("log", ".json"))
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), WinlinkDb::class.java).allowMainThreadQueries().build()
        try {
            val session = WinlinkSession(db.mail(), { "test-password" }, log); val began = System.nanoTime()
            val job = session.start(BuiltInHfTransport(HZ, 2300, log, BridgeModem("N1CALL"), { mine }), "N1CALL", "W1AW", "FN31", this, usesRadio = false)!!
            if (stopAfterMs != null) {
                withTimeout(30_000) { while (!mine.keyed) kotlinx.coroutines.delay(5) }
                kotlinx.coroutines.delay(stopAfterMs); assertTrue(mine.keyed)
                val t = System.nanoTime(); session.stop()
                withTimeout(5_000) { while (mine.keyed) kotlinx.coroutines.delay(5) }
                println("Stop unkeyed after ${(System.nanoTime() - t) / 1_000_000} ms")
            }
            withTimeout(240_000) { job.join() }
            println("ended after ${(System.nanoTime() - began) / 1_000_000_000} s, transmitted ${air.count[0] / 11520.0} s")
            assertEquals(SessionState.Done(if (stopAfterMs == null) "Couldn't connect: no answer from W1AW" else "Stopped", false), session.state.value)
            kotlinx.coroutines.delay(2_000); assertFalse(mine.keyed); assertTrue(mine.closed)
        } finally { air.stop(); db.close() }
    }

    @Test fun nobodyAnswers() = unanswered(null)
    @Test fun stopEndsATransmission() = unanswered(500)
    @Test fun mailBothWaysAt500HzInLightNoise() = session(500, 20.0, 400)
    @Test fun mailBothWaysAt2300HzInLightNoise() = session(2300, 20.0, 400)
    @Test fun mailBothWaysAt2300HzInHeavyNoise() = session(2300, 3.0, 400)

    private companion object { const val HZ = 7_101_000L; const val END = Double.NaN }
}
