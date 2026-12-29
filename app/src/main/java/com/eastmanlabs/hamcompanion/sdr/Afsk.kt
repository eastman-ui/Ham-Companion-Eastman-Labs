package com.eastmanlabs.hamcompanion.sdr

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

private const val BAUD = 1200
private const val MARK = 1200
private const val SPACE = 2200
/** The two tones seldom arrive equally loud: radios boost high tones when sending, or don't. Each of these is tried at once. */
private val BALANCE = floatArrayOf(0.35f, 0.5f, 0.7f, 1f, 1.4f, 2f, 2.8f)
/** The longest AX.25 frame: ten addresses, control, 256 bytes and its check. */
private const val LONGEST = 70 + 2 + 256 + 2
/** The shortest: two addresses, control and its check. */
private const val SHORTEST = 14 + 1 + 2

private val CRC = IntArray(256) { b -> var c = b; repeat(8) { c = if (c and 1 != 0) (c ushr 1) xor 0x8408 else c ushr 1 }; c }
/** The check at the end of an AX.25 frame, for the first [n] bytes. Sent low byte first. */
internal fun frameCheck(b: ByteArray, n: Int): Int { var c = 0xffff; for (i in 0 until n) c = (c ushr 8) xor CRC[(c xor b[i].toInt()) and 255]; return c xor 0xffff }

/** Hears 1200 baud packets (AFSK, as used for APRS) in the sound of an FM channel at [AUDIO_RATE]. [found] gets each frame without its check. Used from one thread. */
class PacketReceiver(private val found: (ByteArray) -> Unit) {
    // Keeps the tones, drops hum and hiss.
    private val band = Decimator(FloatArray(97) { i -> val x = lowPass(97, 2700.0 / AUDIO_RATE)[i] - lowPass(97, 700.0 / AUDIO_RATE)[i]; x }, 1)
    private val taps = FloatArray(33) { (0.54 - 0.46 * cos(2 * PI * it / 32)).toFloat() } // a little over one bit
    private val tones = listOf(MARK, SPACE).flatMap { hz -> listOf<(Double) -> Double>(::cos, ::sin).map { f -> FloatArray(taps.size) { (taps[it] * f(2 * PI * hz * it / AUDIO_RATE)).toFloat() } } }.map { Decimator(it, 1) }
    private var parts = Array(4) { FloatArray(0) }
    private var clean = FloatArray(0)
    private val slicers = BALANCE.map(::Slicer)
    private var at = 0L
    private val recent = ArrayList<Pair<Long, ByteArray>>()

    /** [n] samples of [x], following on from the last call. */
    fun process(x: FloatArray, n: Int) {
        if (clean.size < n) { clean = FloatArray(n); parts = Array(4) { FloatArray(n) } }
        band.run(x, n, clean)
        for (i in 0 until 4) tones[i].run(clean, n, parts[i])
        val (a, b, c, d) = parts
        for (i in 0 until n) {
            val mark = sqrt(a[i] * a[i] + b[i] * b[i]); val space = sqrt(c[i] * c[i] + d[i] * d[i]); at++
            for (s in slicers) s.sample(mark, space)
        }
    }

    private fun heard(f: ByteArray) {
        // Several slicers hear the same packet, all within a few bits.
        recent.removeAll { at - it.first > AUDIO_RATE / 10 }
        if (recent.any { it.second.contentEquals(f) }) return
        recent += at to f; found(f)
    }

    /** Turns tone strengths into bits and bits into frames, for one balance between the tones. */
    private inner class Slicer(private val balance: Float) {
        private var last = false; private var sent = false
        /** Where in the bit we are; a bit is read halfway between changes. */
        private var clock = 0f
        private val frame = ByteArray(LONGEST); private var bits = -1; private var ones = 0

        fun sample(mark: Float, space: Float) {
            val now = mark > space * balance
            clock += BAUD.toFloat() / AUDIO_RATE
            // A change belongs halfway between readings: move gently towards that.
            if (now != last) { last = now; clock += (0.5f - clock) * 0.25f }
            if (clock >= 1f) { clock -= 1f; bit(now == sent); sent = now }
        }

        /** No change of tone is a 1. Six ones in a row mark the ends of a frame; inside, a 0 is slipped in after five. */
        private fun bit(one: Boolean) {
            if (one) {
                if (++ones > 6) bits = -1 // no signal, or given up
                else if (bits >= 0) put(true)
                return
            }
            val run = ones; ones = 0
            when {
                run == 6 -> { end(); bits = 0 }
                run > 6 || run == 5 -> {}
                bits >= 0 -> put(false)
            }
        }

        private fun put(one: Boolean) {
            if (bits >= LONGEST * 8) { bits = -1; return }
            val i = bits ushr 3; val m = 1 shl (bits and 7)
            frame[i] = (if (one) frame[i].toInt() or m else frame[i].toInt() and m.inv()).toByte(); bits++
        }

        private fun end() {
            // The flag's first seven bits were put in before it was known to be one.
            val n = bits - 7
            if (n < SHORTEST * 8 || n and 7 != 0) return
            val size = n / 8 - 2
            if (frameCheck(frame, size) == ((frame[size].toInt() and 255) or ((frame[size + 1].toInt() and 255) shl 8))) heard(frame.copyOf(size))
        }
    }
}
