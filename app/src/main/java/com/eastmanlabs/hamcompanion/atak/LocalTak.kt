// Local TAK server, ported to Kotlin with changes from APRS2TAK 539724204b3e (MIT, Copyright (c) 2026 BubsGarage,
// https://github.com/BubsGarage/APRS2TAK). See THIRD-PARTY-NOTICES.md.
package com.eastmanlabs.hamcompanion.atak

import kotlinx.coroutines.flow.MutableStateFlow
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * A TAK server that listens only on this phone. ATAK connects to 127.0.0.1, so stations
 * still appear with Wi-Fi and mobile data off. Same port APRS2TAK uses, so an ATAK server
 * entry already pointed at 127.0.0.1:18087 keeps working. Only one of the two apps can listen.
 */
class LocalTak(private val port: Int = PORT, private val retryMs: Long = 5_000) {
    private val lock = Any()
    private val clients = ArrayList<Client>()
    private val kept = LinkedHashMap<String, Kept>()
    private var server: ServerSocket? = null
    private var generation = 0
    private var running = false

    val linked = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)
    val boundPort: Int get() = synchronized(lock) { server?.localPort ?: -1 }

    fun start() {
        val gen: Int
        synchronized(lock) {
            if (running) return
            running = true
            gen = ++generation
            error.value = null
        }
        Thread({ run(gen) }, "ham-atak-tak").apply { isDaemon = true }.start()
    }

    fun stop() {
        val old: List<Client>
        synchronized(lock) {
            running = false
            generation++
            runCatching { server?.close() }
            server = null
            old = ArrayList(clients)
            clients.clear()
        }
        old.forEach { it.close() }
        linked.value = false
    }

    /** Streams one event to every connected ATAK and keeps it for the next connect. */
    fun publish(xml: String) {
        val body = stripDeclaration(xml)
        keep(body)
        val now = synchronized(lock) { ArrayList(clients) }
        now.forEach { it.offer(body) }
    }

    private fun run(gen: Int) {
        var sock: ServerSocket? = null
        var tries = 0
        // Keeps trying: sharing starts by itself once the other app lets go of the port.
        while (sock == null && current(gen)) {
            try {
                val t = ServerSocket()
                t.reuseAddress = true
                t.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port))
                sock = t
            } catch (e: IOException) {
                if (++tries >= 8 && current(gen)) error.value = if (e is java.net.BindException) PORT_TAKEN else e.message ?: "could not open port $port"
                Thread.sleep(if (tries < 8) 250 else retryMs)
            }
        }
        val opened = sock ?: return
        synchronized(lock) {
            if (gen != generation) { opened.close(); return }
            server = opened
            error.value = null
        }
        Thread({ keepAlive(gen) }, "ham-atak-ping").apply { isDaemon = true }.start()
        while (current(gen)) {
            try {
                val accepted = opened.accept()
                accepted.tcpNoDelay = true
                val client = Client(accepted)
                synchronized(lock) {
                    if (gen != generation) { client.close(); return }
                    clients += client
                }
                linked.value = true
                replay().forEach { client.offer(it) }
                client.start()
            } catch (_: IOException) {
                if (!current(gen) || opened.isClosed) return
                Thread.sleep(500)
            }
        }
    }

    private fun keepAlive(gen: Int) {
        while (current(gen)) {
            Thread.sleep(20_000)
            val now = synchronized(lock) { if (gen != generation) return; ArrayList(clients) }
            val t = System.currentTimeMillis()
            for (c in now) {
                if (c.stuckSince(t) > 60_000) drop(c) else c.offer(pong())
            }
        }
    }

    private fun drop(c: Client) {
        synchronized(lock) { clients.remove(c) }
        c.close()
        linked.value = synchronized(lock) { clients.isNotEmpty() }
    }

    private fun keep(body: String) {
        val uid = UID.find(body)?.groupValues?.get(1) ?: return
        val stale = STALE.find(body)?.groupValues?.get(1)?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
            ?: (System.currentTimeMillis() + 30 * 60_000L)
        synchronized(kept) {
            kept.remove(uid)
            kept[uid] = Kept(body, stale)
            while (kept.size > 300) kept.remove(kept.keys.first())
        }
    }

    private fun replay(): List<String> {
        val now = System.currentTimeMillis()
        synchronized(kept) {
            kept.entries.removeAll { it.value.stale <= now }
            return kept.values.map { it.xml }
        }
    }

    private fun current(gen: Int) = synchronized(lock) { gen == generation }

    private inner class Client(private val sock: Socket) {
        private val out = sock.getOutputStream()
        private val input = sock.getInputStream()
        private val queue = ArrayBlockingQueue<String>(400)
        @Volatile private var closed = false
        @Volatile private var waitingSince = 0L

        fun start() {
            Thread({ readLoop() }, "ham-atak-read").apply { isDaemon = true }.start()
            Thread({ writeLoop() }, "ham-atak-write").apply { isDaemon = true }.start()
        }

        fun offer(xml: String): Boolean {
            if (closed) return false
            synchronized(queue) {
                if (waitingSince == 0L) waitingSince = System.currentTimeMillis()
                while (!queue.offer(xml)) queue.poll()
            }
            return true
        }

        fun stuckSince(now: Long) = if (waitingSince == 0L) 0 else now - waitingSince

        private fun writeLoop() {
            try {
                while (!closed) {
                    val xml = queue.poll(1, TimeUnit.SECONDS) ?: continue
                    out.write(xml.toByteArray(StandardCharsets.UTF_8))
                    out.flush()
                    synchronized(queue) { waitingSince = if (queue.isEmpty()) 0 else System.currentTimeMillis() }
                }
            } catch (_: Exception) { }
            drop(this)
        }

        private fun readLoop() {
            val buf = ByteArray(4096)
            val pending = StringBuilder()
            try {
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    pending.append(String(buf, 0, n, StandardCharsets.UTF_8))
                    var i: Int
                    while (pending.indexOf("\"t-x-c-t\"").also { i = it } >= 0) {
                        offer(pong())
                        pending.delete(0, i + 9)
                    }
                    if (pending.length > 64) pending.delete(0, pending.length - 64)
                }
            } catch (_: IOException) { }
            drop(this)
        }

        fun close() {
            closed = true
            queue.clear()
            runCatching { sock.close() }
        }
    }

    private data class Kept(val xml: String, val stale: Long)

    companion object {
        const val PORT = 18087
        const val PORT_TAKEN = "another app is using the ATAK port, most likely APRS2TAK. Stop that app and sharing starts by itself"
        private val UID = Regex("""<event[^>]*?\suid="([^"]*)"""")
        private val STALE = Regex("""<event[^>]*?\sstale="([^"]*)"""")

        fun stripDeclaration(xml: String): String {
            val s = xml.trim()
            if (!s.startsWith("<?xml")) return s
            val end = s.indexOf("?>")
            return if (end < 0) s else s.substring(end + 2).trim()
        }

        fun pong(now: Long = System.currentTimeMillis()): String {
            val t = cotTime(now)
            return """<event version="2.0" uid="takPong" type="t-x-c-t-r" how="h-g-i-g-o" time="$t" start="$t" stale="${cotTime(now + 20_000)}"><point lat="0.0" lon="0.0" hae="0.0" ce="9999999.0" le="9999999.0"/><detail/></event>"""
        }
    }
}
