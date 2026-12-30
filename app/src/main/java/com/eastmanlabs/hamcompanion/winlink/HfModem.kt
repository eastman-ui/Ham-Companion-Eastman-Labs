package com.eastmanlabs.hamcompanion.winlink

import android.util.Log
import io.github.x0rro.xara.Native
import java.io.IOException

/**
 * A VARA-compatible modem running inside the app. It makes and hears the sound and decides when to transmit; the bytes
 * for the radio's USB cable pass through [fromRadio] and [toRadio], and mail programs' commands through [start]'s port.
 */
interface HfModem {
    enum class Tuned { Yes, NotOpen, NoReply, Elsewhere }

    /** Starts listening. Commands are taken on 127.0.0.1:[port] and mail one above. False when it is already running. */
    fun start(myCall: String, bandwidth: Int, port: Int): Boolean
    /** False once it stopped by itself. */
    fun running(): Boolean
    /** Stops it and waits. The caller unkeys the radio itself first, in case this never returns. */
    fun stop()
    fun fromRadio(bytes: ByteArray, n: Int)
    /** Fills [buf] with bytes for the radio, waiting up to [waitMs] for some; returns how many. */
    fun toRadio(buf: ByteArray, waitMs: Int): Int
    fun radioLost(why: String)
    /** Sets the radio's frequency and waits up to 2 seconds for the radio to report it. */
    fun tune(hz: Long): Tuned
    /** The next line it logged, or null. */
    fun nextLog(): String?
}

/** The radio's USB serial port, carrying its sound, keying and frequency. */
interface RadioCable : AutoCloseable {
    /** Waits a moment for bytes; 0 when none came. Throws IOException when the cable is gone. */
    fun read(buf: ByteArray): Int
    fun write(bytes: ByteArray, n: Int = bytes.size)
}

/** Ends any transmission, said three times because a radio that misses it keeps transmitting, then stops the sound stream. */
val TRUSDX_UNKEY: ByteArray = ";RX;;RX;;RX;UA0;".toByteArray(Charsets.ISO_8859_1)

/** Follows what is sent to a (tr)uSDX to know whether it is transmitting. Its sound never contains a semicolon, so a command can't be mistaken. */
class KeyWatch {
    @Volatile var keyed = false; private set
    private val last = IntArray(3)

    fun sent(bytes: ByteArray, n: Int) {
        for (i in 0 until n) {
            val b = bytes[i].toInt() and 255
            if (b == ';'.code) {
                if (last[0] == 'T'.code && last[1] == 'X'.code && last[2] == '0'.code) keyed = true
                else if (last[1] == 'R'.code && last[2] == 'X'.code) keyed = false
            }
            last[0] = last[1]; last[1] = last[2]; last[2] = b
        }
    }
}

/** XARA's modem as a native library (MIT, see THIRD-PARTY-NOTICES.md). [available] is false in a build without it. */
object XaraModem : HfModem {
    val available: Boolean by lazy { try { System.loadLibrary("xara_ffi"); true } catch (_: UnsatisfiedLinkError) { false } }
    private var handle = 0L

    @Synchronized override fun start(myCall: String, bandwidth: Int, port: Int): Boolean {
        if (!available) throw IOException("this version of the app has no built-in modem")
        if (handle != 0L) return false
        while (Native.nextLog() != null) Unit // left over from an earlier session
        handle = Native.start(xaraOptions(myCall, bandwidth, port))
        return handle != 0L
    }
    @Synchronized override fun running() = handle != 0L && Native.running(handle)
    override fun stop() {
        val h = synchronized(this) { handle.also { handle = 0L } } // not held while stopping, which could hang
        if (h == 0L) return
        val code = Native.stop(h)
        if (code != 0) Log.w("HfModem", "the modem stopped with status $code")
    }
    override fun fromRadio(bytes: ByteArray, n: Int) = Native.serialIn(bytes, n)
    override fun toRadio(buf: ByteArray, waitMs: Int) = Native.serialOut(buf, waitMs)
    override fun radioLost(why: String) = Native.serialFailed(why)
    override fun tune(hz: Long) = when (Native.trusdxTune(hz)) { 0 -> HfModem.Tuned.Yes; 1 -> HfModem.Tuned.NotOpen; 2 -> HfModem.Tuned.NoReply; else -> HfModem.Tuned.Elsewhere }
    override fun nextLog(): String? = Native.nextLog()
}

/**
 * Drive and delay are what XARA's own Android app starts with. They were chosen with other radios, not a (tr)uSDX.
 * Only this phone can reach the modem, and its web page, KISS port and licensed speeds stay off.
 */
internal fun xaraOptions(myCall: String, bandwidth: Int, port: Int) = arrayOf(
    "--call", myCall.uppercase(), "--hf", "$bandwidth", "--audio", "trusdx", "--capture", "app", "--playback", "app",
    "--radio", "--ptt", "trusdx", "--drive-db", "-15", "--audio-latency-ms", "250", "--ptt-max-s", "30",
    "--addr", "127.0.0.1", "--port", "$port", "--kiss-port", "off")
