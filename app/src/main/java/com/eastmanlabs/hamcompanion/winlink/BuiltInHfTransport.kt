package com.eastmanlabs.hamcompanion.winlink

import com.eastmanlabs.hamcompanion.winlink.core.ByteStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

private const val TX_LIMIT_MS = 35_000L // the modem's own limit is 30 seconds
private const val STALL_MS = 1_000L

/**
 * Winlink on HF with a (tr)uSDX on this phone's USB cable and the modem inside the app. Nothing opens the radio until
 * [connect], which sets the frequency and calls only once the radio confirms it. However a session ends, the last thing
 * sent to the radio is an unkey.
 */
class BuiltInHfTransport(
    private val dialHz: Long,
    private val bandwidth: Int,
    private val log: SessionLog,
    private val modem: HfModem,
    private val openCable: () -> RadioCable,
    private val stallMs: Long = STALL_MS,
    private val txLimitMs: Long = TX_LIMIT_MS,
    private val openMs: Long = 5_000,
    /** How long the radio has to report its frequency. Opening the port may restart it, which takes a few seconds. */
    private val answerMs: Long = 8_000,
    callMs: Long = 180_000,
    hangUpMs: Long = 90_000,
    private val status: MutableStateFlow<HfRadio?> = MutableStateFlow(null),
) : Transport {
    private val port = freePorts()
    private val link = HfModemTransport(bandwidth, log, port = port, callMs = callMs, hangUpMs = hangUpMs, openMs = openMs)
    override val replyTimeoutMs: Long get() = link.replyTimeoutMs
    override val stopWhenHidden: Boolean get() = true

    private val lock = Any()
    private var cable: RadioCable? = null
    private var threads = emptyList<Thread>()
    private val watch = KeyWatch()
    @Volatile private var stopped = false
    /** Set with the unkey: nothing reaches the radio after it. */
    @Volatile private var muted = false
    @Volatile private var fault: String? = null

    override suspend fun connect(myCall: String, gateway: String): ByteStream = withContext(Dispatchers.IO) {
        synchronized(lock) {
            if (stopped) throw IOException("Stopped")
            if (!CABLE_IN_USE.compareAndSet(false, true)) throw IOException("the radio's USB cable is still in use")
            try {
                cable = openCable()
                if (!modem.start(myCall, bandwidth, port)) throw IOException("the modem is already running")
            } catch (e: Exception) { runCatching { cable?.close() }; cable = null; CABLE_IN_USE.set(false); throw e }
            val c = cable!!
            threads = listOf(thread(name = "hf-radio-in", isDaemon = true) { listen(c) }, thread(name = "hf-radio-out", isDaemon = true) { talk(c) })
        }
        try {
            // Before the radio is set up, which takes seconds: until then any other app on the phone could take the modem.
            try { link.attach() } catch (e: IOException) { throw IOException("the modem didn't start") }
            tune()
            if (stopped) throw IOException("Stopped")
            link.connect(myCall, gateway)
        } catch (e: IOException) { throw IOException(if (stopped) "Stopped" else fault ?: why() ?: e.message) }
    }

    private fun tune() {
        val until = System.nanoTime() + openMs * 1_000_000
        val answerBy = System.nanoTime() + answerMs * 1_000_000
        while (true) when (modem.tune(dialHz)) {
            HfModem.Tuned.Yes -> { log.add('*', "Radio set to ${"%.4f".format(java.util.Locale.US, dialHz / 1e6)} MHz"); return }
            HfModem.Tuned.NotOpen -> {
                if (stopped || fault != null || !modem.running() || System.nanoTime() > until) throw IOException("the modem didn't start")
                Thread.sleep(50)
            }
            HfModem.Tuned.NoReply -> if (!stopped && fault == null && modem.running() && System.nanoTime() < answerBy) Thread.sleep(50) else throw IOException("the radio didn't answer, so nothing was sent. Check that it's on and that this is a (tr)uSDX with USB sound")
            HfModem.Tuned.Elsewhere -> throw IOException("the radio didn't change frequency, so nothing was sent")
        }
    }

    /** What a modem that stopped by itself said last. */
    private fun why(): String? = if (modem.running()) null else
        generateSequence { modem.nextLog() }.lastOrNull { it.startsWith("xara: ") }?.removePrefix("xara: ")?.let { "the modem stopped: $it" }

    private fun listen(c: RadioCable) {
        val buf = ByteArray(4096); val meter = RxMeter()
        try { while (!muted) {
            val n = c.read(buf); if (n <= 0) continue
            modem.fromRadio(buf, n)
            meter.heard(buf, n)?.let { if (!watch.keyed) show(HfRadio(false, it)) }
        } } catch (e: Exception) { fail(c, e.message ?: "the USB cable failed") }
    }

    private fun talk(c: RadioCable) {
        val buf = ByteArray(1024)
        var since = 0L; var last = 0L
        try {
            while (!muted) {
                val n = modem.toRadio(buf, 100)
                if (n > 0) {
                    val before = watch.keyed
                    synchronized(c) { if (muted) return; c.write(buf, n); watch.sent(buf, n) }
                    last = System.nanoTime(); if (watch.keyed && !before) since = last
                    if (watch.keyed != before) show(HfRadio(watch.keyed, null))
                }
                if (watch.keyed) {
                    val now = System.nanoTime()
                    if (now - last > stallMs * 1_000_000) return fail(c, "the modem stalled while transmitting")
                    if (now - since > txLimitMs * 1_000_000) return fail(c, "the radio was transmitting for too long")
                }
            }
        } catch (e: Exception) { fail(c, e.message ?: "the USB cable failed") }
    }

    private fun show(r: HfRadio) = synchronized(status) { if (!muted) status.value = r }

    /** Unkeys the radio without waiting for the modem, and sends it nothing the modem says after that. */
    private fun unkey(c: RadioCable): Boolean = synchronized(c) { muted = true; runCatching { c.write(TRUSDX_UNKEY) }.isSuccess }

    /** Something broke: unkeys straight away and ends the session with [why]. */
    private fun fail(c: RadioCable, why: String) {
        if (muted) return
        fault = why
        unkey(c)
        link.fail(why)
        modem.radioLost(why)
    }

    override fun write(bytes: ByteArray) = link.write(bytes)

    /** Hangs up in order: mail still in the modem goes out first, and so does its last goodbye. */
    override suspend fun close() {
        link.close()
        withContext(Dispatchers.IO) {
            val until = System.nanoTime() + 5_000_000_000
            while (watch.keyed && !muted && System.nanoTime() < until) Thread.sleep(20)
            shutDown()
        }
    }

    /** Stop: unkeys and lets go of the radio now. The gateway isn't told and gives up by itself. */
    override suspend fun abort() {
        stopped = true
        withContext(Dispatchers.IO) { link.fail("Stopped"); shutDown() }
        link.close()
    }

    private fun shutDown(): Unit = synchronized(lock) {
        stopped = true
        val c = cable ?: return
        try {
            if (!unkey(c)) log.add('*', "Couldn't tell the radio to stop transmitting. Check it, and turn it off if it still is")
            thread(name = "hf-modem-stop", isDaemon = true) { runCatching { modem.stop() } }.join(5_000)
            // Closing the port under a read that is still waiting can crash Android's USB code.
            threads.forEach { it.join(2_000) }
        } finally { runCatching { c.close() }; cable = null; synchronized(status) { status.value = null }; CABLE_IN_USE.set(false) }
    }

    private companion object {
        /** Two free ports in a row, away from the ones the XARA app uses. */
        fun freePorts(): Int {
            val home = InetAddress.getByName("127.0.0.1")
            repeat(50) {
                ServerSocket(0, 1, home).use { a -> runCatching { ServerSocket(a.localPort + 1, 1, home).close(); return a.localPort } }
            }
            throw IOException("no free port for the modem")
        }
    }
}
