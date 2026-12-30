package com.eastmanlabs.hamcompanion.sdr

import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer

const val RTL_TCP_PORT = 1234

/** Where a receiver is. */
data class SdrAddress(val host: String, val port: Int)

/** "192.168.1.20" or "raspberrypi.local:1234"; null when it can't be an address. */
fun parseSdrAddress(text: String): SdrAddress? {
    val t = text.trim().removePrefix("rtl_tcp://").removePrefix("tcp://").trimEnd('/')
    val m = Regex("([A-Za-z0-9._-]+)(?::(\\d{1,5}))?").matchEntire(t) ?: return null
    val port = m.groupValues[2].ifEmpty { "$RTL_TCP_PORT" }.toInt()
    return if (port in 1..65535) SdrAddress(m.groupValues[1], port) else null
}

/** The receiver's chip, from its greeting, and how many gain steps it has. */
data class SdrTuner(val type: Int, val gains: Int) {
    val name: String get() = when (type) { 1 -> "E4000"; 2 -> "FC0012"; 3 -> "FC0013"; 4 -> "FC2580"; 5 -> "R820T"; 6 -> "R828D"; else -> "Unknown tuner" }
    /** What it can tune, in Hz. */
    val range: LongRange get() = if (type == 1) 52_000_000L..2_200_000_000L else 24_000_000L..1_766_000_000L
}

/** A receiver that sends samples. */
interface SdrSource : AutoCloseable {
    val tuner: SdrTuner
    fun frequency(hz: Long)
    fun sampleRate(hz: Int)
    /** Null lets the receiver choose. */
    fun gain(step: Int?)
    /** As sensitive as it goes, for short weak bursts that automatic gain can't follow. */
    fun mostGain() = gain((tuner.gains - 1).takeIf { it > 0 })
    fun correction(ppm: Int)
    /** Fills [block], or throws when the receiver goes quiet. */
    fun read(block: ByteArray)
    /** Ends a [read] that is waiting. Quick, and safe from any thread; [close] still follows. */
    fun cancel() {}
}

/** A connection to an rtl_tcp server: a USB receiver on this phone or on another computer. It can only receive. */
class RtlTcp private constructor(private val socket: Socket, private val input: DataInputStream, override val tuner: SdrTuner) : SdrSource {
    private val out: OutputStream = socket.getOutputStream()

    private fun send(command: Int, value: Int) = synchronized(out) { out.write(ByteBuffer.allocate(5).put(command.toByte()).putInt(value).array()); out.flush() }

    override fun frequency(hz: Long) = send(1, hz.toInt())
    override fun sampleRate(hz: Int) = send(2, hz)
    override fun gain(step: Int?) { send(3, if (step == null) 0 else 1); if (step != null) send(13, step) }
    override fun correction(ppm: Int) = send(5, ppm)

    override fun read(block: ByteArray) = try { input.readFully(block) } catch (e: SocketTimeoutException) { throw IOException("The receiver stopped sending.", e) }

    override fun cancel() = close()
    override fun close() { runCatching { socket.close() } }

    companion object {
        fun connect(at: SdrAddress, timeoutMs: Int = 5_000): RtlTcp {
            val s = Socket()
            try {
                s.receiveBufferSize = 1 shl 20
                s.connect(InetSocketAddress(at.host, at.port), timeoutMs)
                s.soTimeout = timeoutMs; s.tcpNoDelay = true
                val input = DataInputStream(s.getInputStream().buffered(1 shl 16))
                val hello = ByteArray(4)
                try { input.readFully(hello) } catch (e: SocketTimeoutException) { throw IOException("It connected but sent nothing. Another app may be using the receiver.", e) }
                if (!hello.contentEquals("RTL0".toByteArray())) throw IOException("That address isn't an rtl_tcp receiver.")
                return RtlTcp(s, input, SdrTuner(input.readInt(), input.readInt().coerceIn(0, 100)))
            } catch (e: Exception) { runCatching { s.close() }; throw e }
        }
    }
}
