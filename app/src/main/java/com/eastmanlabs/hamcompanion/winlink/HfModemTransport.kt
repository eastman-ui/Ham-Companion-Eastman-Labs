package com.eastmanlabs.hamcompanion.winlink

import com.eastmanlabs.hamcompanion.winlink.core.ByteStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

const val XARA_PACKAGE = "io.github.x0rro.xara"
const val XARA_URL = "https://github.com/NR5P/xara/releases"

/**
 * Winlink on HF through a VARA-compatible modem: the separate XARA app, which runs a (tr)uSDX's sound and keying
 * over its USB cable. Talks to it on this phone the way mail programs talk to VARA: commands on one port, mail on
 * the next one up. Nothing is transmitted until [connect] sends its CONNECT.
 */
class HfModemTransport(
    private val bandwidth: Int,
    private val log: SessionLog,
    private val host: String = "127.0.0.1",
    private val port: Int = 8300,
    private val callMs: Long = 180_000,
    private val hangUpMs: Long = 90_000,
    /** How long to wait for a modem that is still starting. */
    private val openMs: Long = 0,
) : Transport {
    /** A slow HF link can take many minutes to pass one message. The modem says when the link is lost. */
    override val replyTimeoutMs: Long get() = 1_200_000

    private val inbound = ByteStream()
    private val replies = LinkedBlockingQueue<String>()
    private val up = CompletableDeferred<Unit>()
    private val ended = CompletableDeferred<Unit>()
    private val closing = Mutex()
    @Volatile private var commands: Socket? = null
    @Volatile private var mail: Socket? = null
    @Volatile private var calling = false
    @Volatile private var stopped = false
    private var speed = ""

    /** Takes the modem's two connections, which it gives to one program at a time. Sends nothing. */
    internal fun attach() { if (commands == null) commands = open(port); if (mail == null) mail = open(port + 1) }

    override suspend fun connect(myCall: String, gateway: String): ByteStream = withContext(Dispatchers.IO) {
        try { attach() } catch (e: IOException) {
            throw IOException("the modem isn't running. Open XARA, pick your radio and press Start. If another mail app is using XARA, close it")
        }
        thread(name = "hf-modem-commands", isDaemon = true) { readCommands(commands!!, gateway) }
        thread(name = "hf-modem-mail", isDaemon = true) { readMail(mail!!) }
        if (!ask("MYCALL $myCall")) throw IOException("the modem didn't accept the callsign $myCall")
        if (!ask("BW$bandwidth")) throw IOException("the modem didn't accept $bandwidth Hz. In XARA, choose an HF mode")
        // Optional settings: a modem that doesn't know one can still connect.
        ask("LISTEN OFF"); ask("COMPRESSION OFF"); ask("WINLINK SESSION")
        if (stopped) throw IOException("Stopped")
        log.add('*', "Calling $gateway")
        calling = true
        if (!ask("CONNECT $myCall $gateway")) throw IOException("the modem wouldn't call. It may already be sending or connected")
        withTimeoutOrNull(callMs) { up.await() } ?: throw IOException("no answer from $gateway")
        inbound
    }

    private fun open(p: Int): Socket {
        val until = System.nanoTime() + openMs * 1_000_000
        while (true) {
            val s = Socket()
            try { s.connect(InetSocketAddress(host, p), 3_000); s.tcpNoDelay = true; return s } catch (e: IOException) {
                s.close()
                if (stopped || ended.isCompleted || System.nanoTime() >= until) throw e
                Thread.sleep(50)
            }
        }
    }

    /** Ends the link from outside, when the radio is gone or Stop was pressed. */
    internal fun fail(why: String) { stopped = true; end(why); replies.offer("") }

    private fun send(line: String) {
        val s = commands ?: throw IOException("Stopped")
        log.add('>', line)
        synchronized(s) { s.getOutputStream().apply { write("$line\r".toByteArray(Charsets.ISO_8859_1)); flush() } }
    }

    private fun ask(line: String): Boolean {
        if (stopped) throw IOException("Stopped")
        replies.clear()
        send(line)
        return when (replies.poll(5, TimeUnit.SECONDS)) {
            "OK" -> true
            "WRONG" -> false
            null -> throw IOException("the modem didn't answer")
            else -> throw IOException(if (stopped) "Stopped" else "the modem stopped")
        }
    }

    private fun readCommands(s: Socket, gateway: String) {
        val line = StringBuilder()
        try {
            val input = s.getInputStream().buffered()
            while (true) {
                val c = input.read()
                if (c < 0) break
                if (c == '\r'.code) { heard(line.toString().trim(), gateway); line.setLength(0) } else if (line.length < 1024) line.append(c.toChar())
            }
        } catch (_: IOException) {}
        replies.offer("")
        end("the modem stopped")
    }

    private fun heard(line: String, gateway: String) {
        when {
            line == "OK" || line == "WRONG" -> { log.add('<', line); replies.offer(line) }
            line.startsWith("CONNECTED ") -> if (calling) { log.add('<', line); log.add('*', "Connected to $gateway"); up.complete(Unit) }
            line == "DISCONNECTED" -> if (calling) {
                log.add('<', line)
                if (!up.isCompleted) end("no answer from $gateway")
                else { Thread.sleep(300); end("the link to $gateway ended") } // mail that came just before is on the other port
            }
            line.startsWith("BITRATE ") -> if (line != speed) { speed = line; log.add('<', line) }
        }
    }

    private fun readMail(s: Socket) {
        val b = ByteArray(4096)
        try {
            val input = s.getInputStream()
            while (true) { val n = input.read(b); if (n <= 0) break; if (up.isCompleted || calling) inbound.feed(b, 0, n) }
        } catch (_: IOException) {}
    }

    private fun end(why: String) {
        up.completeExceptionally(IOException(why))
        inbound.close(why)
        ended.complete(Unit)
    }

    override fun write(bytes: ByteArray) {
        if (ended.isCompleted) throw IOException("the link ended")
        (mail ?: throw IOException("not connected")).getOutputStream().apply { write(bytes); flush() }
    }

    /** Hangs up in order when connected (mail still in the modem goes out first), or stops calling at once. */
    override suspend fun close() {
        stopped = true
        closing.withLock {
            withContext(Dispatchers.IO) {
                val linked = up.isCompleted && !ended.isCompleted
                if (commands != null) runCatching {
                    if (linked) {
                        delay(500) // the last mail bytes travel on the other port: let the modem take them first
                        send("DISCONNECT")
                        if (withTimeoutOrNull(hangUpMs) { ended.await() } == null) { log.add('*', "The gateway didn't confirm the hang-up"); send("ABORT") }
                    } else if (calling && !ended.isCompleted) send("ABORT")
                    delay(200)
                }
                end("Stopped")
                runCatching { mail?.close() }; runCatching { commands?.close() }
                mail = null; commands = null
            }
        }
    }
}
