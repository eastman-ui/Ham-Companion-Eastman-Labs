// Adapted from PocketPacket WinlinkEngine.java (MIT, Copyright (c) 2026 Bub's Garage,
// https://github.com/BubsGarage/PocketPacket). See THIRD-PARTY-NOTICES.md.
package com.eastmanlabs.hamcompanion.winlink

import com.eastmanlabs.hamcompanion.winlink.core.ByteStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Winlink over the internet: telnet to the CMS, log in with the public telnet key "CMSTelnet" (as PocketPacket
 * and Winlink Express do — not your password; B2F's secure login handles that), then hand over the byte stream.
 */
class TelnetTransport(
    private val host: String = "server.winlink.org",
    private val port: Int = 8772,
    private val log: SessionLog,
) : Transport {
    private var socket: Socket? = null
    private var os: OutputStream? = null

    override suspend fun connect(myCall: String, gateway: String): ByteStream = withContext(Dispatchers.IO) {
        log.add('*', "Connecting to $host over the internet…")
        val s = Socket().also { socket = it }
        s.connect(InetSocketAddress(host, port), 20_000)
        val input = s.getInputStream(); val out = s.getOutputStream().also { os = it }
        val inbound = ByteStream()
        thread(name = "wl-telnet-reader", isDaemon = true) {
            val b = ByteArray(4096)
            try {
                while (true) { val n = input.read(b); if (n <= 0) break; inbound.feed(b, 0, n) }
                inbound.close("the CMS closed the connection")
            } catch (e: IOException) { inbound.close("connection lost (${e.message})") }
        }
        // Telnet login prompts: "Callsign :" then "Password :".
        val line = StringBuilder()
        val end = System.currentTimeMillis() + 30_000
        while (true) {
            val c = inbound.read(maxOf(1, end - System.currentTimeMillis()))
            if (c == '\r'.code || c == '\n'.code) { line.setLength(0); continue }
            line.append(c.toChar())
            val l = line.toString().trim().lowercase()
            if (l.startsWith("callsign") && l.endsWith(":")) { out.write("$myCall\r".toByteArray(Charsets.ISO_8859_1)); out.flush(); line.setLength(0) }
            else if (l.startsWith("password") && l.endsWith(":")) { out.write("CMSTelnet\r".toByteArray(Charsets.ISO_8859_1)); out.flush(); break }
        }
        log.add('*', "Connected to the Winlink CMS")
        inbound
    }

    override fun write(bytes: ByteArray) { os?.apply { write(bytes); flush() } ?: throw IOException("not connected") }

    override suspend fun close() = withContext(Dispatchers.IO) { runCatching { socket?.close() }; socket = null; os = null }
}
