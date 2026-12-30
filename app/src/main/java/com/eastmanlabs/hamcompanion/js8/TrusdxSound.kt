// The sound stream follows DL2MAN's description of the (tr)uSDX's USB commands and XARA's use of them
// (https://github.com/NR5P/xara, MIT License). See THIRD-PARTY-NOTICES.md.
package com.eastmanlabs.hamcompanion.js8

import com.eastmanlabs.hamcompanion.sdr.AUDIO_RATE
import com.eastmanlabs.hamcompanion.winlink.CABLE_IN_USE
import com.eastmanlabs.hamcompanion.winlink.RadioCable
import com.eastmanlabs.hamcompanion.winlink.TRUSDX_UNKEY
import java.io.IOException
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

internal const val TRUSDX_RX_RATE = 7_825
internal const val TRUSDX_TX_RATE = 11_520
private const val SECOND = 1_000_000_000L
/** How far ahead of the radio sound is sent, which is also about how late Stop can be. */
private const val AHEAD = SECOND / 16
private fun ascii(s: String) = s.toByteArray(Charsets.ISO_8859_1)
/** Said three times, because a radio that misses it keeps transmitting. */
private val RECEIVE = ascii(";RX;;RX;;RX;")

/** The radio may still be transmitting, which has to be said whatever else was going on. */
class RadioStuck : IOException("The USB cable failed while the radio was transmitting. Check the radio, and turn it off if it still is.")

/** Takes apart what a (tr)uSDX sends: sound from "US" to a semicolon, and replies between. */
internal class TrusdxStream(private val reply: (String) -> Unit) {
    private var sound = false
    private val word = StringBuilder()

    /** Puts the sound among the first [n] of [bytes] in [out] and returns how much there was. */
    fun take(bytes: ByteArray, n: Int, out: FloatArray): Int {
        var k = 0
        for (i in 0 until n) {
            val b = bytes[i].toInt() and 255
            if (b == ';'.code) { if (!sound && word.isNotEmpty()) reply(word.toString()); sound = false; word.setLength(0) }
            else if (sound) out[k++] = (b - 128) / 128f
            else { word.append(b.toChar()); if (word.contentEquals("US")) { sound = true; word.setLength(0) } else if (word.length > 64) word.setLength(0) }
        }
        return k
    }
}

/** Changes sound from [from] to [to] samples a second. What goes in must stay well below half of both. */
internal class Resampler(from: Int, to: Int) {
    private val step = from.toDouble() / to
    private val table = Array(PHASES + 1) { p -> FloatArray(TAPS) { i ->
        val x = i - (TAPS / 2 - 1) - p.toDouble() / PHASES
        val w = 0.5 + 0.5 * cos(2 * PI * x / TAPS)
        ((if (x == 0.0) 1.0 else sin(PI * x) / (PI * x)) * w).toFloat()
    }.also { t -> val sum = t.sum(); for (i in t.indices) t[i] /= sum } }
    private val last = FloatArray(TAPS); private var at = 0
    private var due = 0.0

    fun run(x: FloatArray, n: Int, out: (Float) -> Unit) {
        for (i in 0 until n) {
            last[at] = x[i]; at = (at + 1) % TAPS
            while (due < 1) {
                val t = table[(due * PHASES).roundToInt()]; var sum = 0f
                for (k in 0 until TAPS) sum += t[k] * last[(at + k) % TAPS]
                out(sum); due += step
            }
            due -= 1
        }
    }
    private companion object { const val TAPS = 32; const val PHASES = 256 }
}

/**
 * A (tr)uSDX on one USB cable, which carries its sound, keying and frequency. It transmits only in [play], and only once
 * the radio confirmed its frequency. However listening ends, the last thing sent to the radio is an unkey.
 */
internal class TrusdxSound(private val answerMs: Long = 8_000, private val nanos: () -> Long = System::nanoTime, private val openCable: () -> RadioCable) {
    /** Held for every write, so nothing gets in between the sound, and nothing comes after the last unkey. */
    private val lock = Any()
    private var cable: RadioCable? = null
    private var keyed = false
    private var ready = false

    fun listen(hz: Long, stop: () -> Boolean, got: (FloatArray, Int) -> Unit) {
        val wait = nanos() + 3 * SECOND // the last session may still be letting go
        while (!CABLE_IN_USE.compareAndSet(false, true)) {
            if (stop()) return
            if (nanos() > wait) throw IOException("The radio's USB cable is still in use. Try again in a moment.")
            Thread.sleep(50)
        }
        try {
            val c = openCable()
            synchronized(lock) { cable = c; keyed = false; ready = false }
            try { hear(c, hz, stop, got) } finally { letGo(c) }
        } finally { CABLE_IN_USE.set(false) }
    }

    private fun hear(c: RadioCable, hz: Long, stop: () -> Boolean, got: (FloatArray, Int) -> Unit) {
        var tuned: Long? = null
        val stream = TrusdxStream { r -> if (r.length > 2 && r.startsWith("FA")) tuned = r.drop(2).toLongOrNull() ?: tuned }
        val up = Resampler(TRUSDX_RX_RATE, AUDIO_RATE)
        val buf = ByteArray(4_096); val x = FloatArray(4_096); val out = FloatArray(1_024); var n = 0
        fun give(s: FloatArray, k: Int) = up.run(s, k) { out[n++] = it; if (n == out.size) { n = 0; got(out, out.size) } }
        val quiet = FloatArray(512)
        val began = nanos(); var asked = began - 3 * SECOND
        var heard = began; var given = began // when sound last came, and the time up to which sound was passed on
        while (!stop()) {
            val k = c.read(buf); val now = nanos()
            val s = if (k > 0) stream.take(buf, k, x) else 0
            // Silence stands in for sound that didn't come, as while transmitting, so the turns keep their time.
            val missing = now - given - s * SECOND / TRUSDX_RX_RATE
            if (missing > if (s > 0) SECOND / 10 else SECOND * 3 / 10) {
                var left = (missing * TRUSDX_RX_RATE / SECOND).toInt()
                while (left > 0) { val m = minOf(left, quiet.size); give(quiet, m); left -= m }
                given = now
            }
            if (s > 0) { heard = now; given = now; give(x, s) }
            synchronized(lock) {
                if (keyed) { heard = now; return@synchronized } // it sends no sound while it transmits
                if (!ready) {
                    if (tuned == hz) { ready = true; heard = now }
                    else if (now - began > answerMs * 1_000_000) throw IOException(
                        if (tuned == null) "The radio didn't answer. Check that it's on and that it's a (tr)uSDX with sound over USB." else "The radio didn't change frequency.")
                    // Opening the port may restart the radio, so it's asked more than once.
                    else if (now - asked > 2 * SECOND) { asked = now; c.write(ascii(";MD2;UA2;FA%011d;FA;".format(java.util.Locale.US, hz))) }
                } else if (now - heard > 10 * SECOND) throw IOException("The radio stopped sending sound. Check that it's on. Its firmware must support sound over USB.")
                else if (now - heard > 2 * SECOND && now - asked > 2 * SECOND) { asked = now; c.write(ascii(";UA2;")) }
            }
        }
    }

    private fun letGo(c: RadioCable) {
        val told = synchronized(lock) {
            val was = keyed
            cable = null; ready = false; keyed = false
            val ok = runCatching { c.write(TRUSDX_UNKEY) }.isSuccess
            runCatching { c.close() }
            ok || !was
        }
        if (!told) throw RadioStuck()
    }

    /** Transmits [sound], at [AUDIO_RATE], to its end or until [stop]. */
    fun play(sound: FloatArray, stop: () -> Boolean) {
        val bytes = ByteArray((sound.size.toLong() * TRUSDX_TX_RATE / AUDIO_RATE).toInt() + 2); var size = 0
        Resampler(AUDIO_RATE, TRUSDX_TX_RATE).run(sound, sound.size) { if (size < bytes.size) bytes[size++] = trusdxByte(it) }
        val c = synchronized(lock) {
            val c = cable
            if (c == null || !ready) throw IOException("The radio hasn't confirmed its frequency yet, so nothing was sent.")
            if (stop()) return
            keyed = true; c
        }
        var why: Exception? = null
        try {
            fun write(b: ByteArray) = synchronized(lock) { if (cable !== c) throw IOException("The radio's USB cable was closed."); c.write(b) }
            write(ascii("TX0;"))
            val began = nanos(); var at = 0
            while (at < size && !stop()) {
                val early = at * SECOND / TRUSDX_TX_RATE - (nanos() - began) - AHEAD
                if (early > 0) { Thread.sleep(early / 1_000_000 + 1); continue }
                if (early < -2 * SECOND) throw IOException("The USB cable is too slow, so sending was stopped.")
                val n = minOf(256, size - at); write(bytes.copyOfRange(at, at + n)); at += n
            }
        } catch (e: Exception) { why = e }
        val told = synchronized(lock) { if (cable !== c) true else { val ok = runCatching { c.write(RECEIVE) }.isSuccess; keyed = false; ok } } // closing it said so too
        if (!told) throw RadioStuck()
        if (why != null && !stop()) throw why
    }
}

/** One sample for the radio. It must never be a semicolon, which would start a command. */
internal fun trusdxByte(v: Float): Byte { val b = 128 + (v * 127).roundToInt().coerceIn(-127, 127); return (if (b == ';'.code) b - 1 else b).toByte() }
