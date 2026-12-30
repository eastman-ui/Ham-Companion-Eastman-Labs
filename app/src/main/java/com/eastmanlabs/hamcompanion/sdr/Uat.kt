package com.eastmanlabs.hamcompanion.sdr

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

// Aircraft positions sent on 978 MHz (UAT), used by many small planes in the US. Written from the public message format.
const val UAT_HZ = 978_000_000L
/** Two samples for each bit; there are 1,041,667 of them a second. */
const val UAT_RATE = 2_083_334

/** The 36 bits every plane's message starts with. */
internal const val UAT_SYNC = 0xEACDDA4E2L
private const val SYNC_BITS = 36
/** Bytes in a message, and how many of them are the message itself; the others are for repairs. */
internal const val UAT_LONG = 48; internal const val UAT_LONG_DATA = 34
internal const val UAT_SHORT = 30; internal const val UAT_SHORT_DATA = 18
private val LONG_REPAIR = ByteRepair(0x187, 120, UAT_LONG - UAT_LONG_DATA)
private val SHORT_REPAIR = ByteRepair(0x187, 120, UAT_SHORT - UAT_SHORT_DATA)

/** The message in [sent], repaired, and how many bytes were wrong; null when it can't be one. A long message is 34 bytes, a short one 18. */
internal fun uatMessage(sent: ByteArray): Pair<ByteArray, Int>? {
    for (long in listOf(true, false)) {
        val size = if (long) UAT_LONG else UAT_SHORT
        if (sent.size < size) continue
        // The first byte sent is the last one of the sum.
        val c = IntArray(size) { sent[size - 1 - it].toInt() and 255 }; val wrong = (if (long) LONG_REPAIR else SHORT_REPAIR).fix(c)
        if (wrong < 0 || (c[size - 1] shr 3 != 0) != long) continue
        return ByteArray(if (long) UAT_LONG_DATA else UAT_SHORT_DATA) { c[size - 1 - it].toByte() } to wrong
    }
    return null
}

/** The address in [m], with one more bit set when it isn't the plane's official one. */
internal fun uatAddress(m: ByteArray): Int = address(m) or if (m[0].toInt() and 7 in intArrayOf(0, 2)) 0 else UNOFFICIAL
internal const val UNOFFICIAL = 1 shl 24

/** Samples kept from before a message's first bit after the sync, and needed after it. */
private const val BEFORE = 2 * SYNC_BITS + 4
private const val AFTER = 2 * UAT_LONG * 8 + 4

/** How far a 1 or a 0 turns the wave from one sample to the next, in turns. */
private const val TURN = 0.15
/** Where a message may start between two samples. */
private val STARTS = doubleArrayOf(-0.5, -0.25, 0.0, 0.25, 0.5)

/**
 * Finds planes' messages in the receiver's samples. A 1 is sent a little above the frequency, a 0 below it.
 * [known] says whether a plane was heard before; only then is a badly damaged message believed. Used from one thread.
 */
class UatReceiver(private val known: (Int) -> Boolean = { false }, private val found: (ByteArray) -> Unit) {
    /** Which way each sample points; 65536 is a full turn, so differences wrap by themselves. */
    private val angles = ShortArray(65_536) { (atan2((it and 255) - 127.4, (it shr 8) - 127.4) / (2 * PI) * 65_536).toInt().toShort() }
    private var angle = ShortArray(0)
    private var iq = ByteArray(0)
    private var kept = 0
    private var next = 0
    /** The last 36 bits, for the two ways bits can line up with the samples. */
    private val last = LongArray(2)

    /** [more] holds pairs of unsigned bytes, following on from the last call. */
    fun process(more: ByteArray) {
        val n = more.size / 2
        if (angle.size < kept + n) { angle = angle.copyOf(kept + n); iq = iq.copyOf(2 * (kept + n)) }
        System.arraycopy(more, 0, iq, 2 * kept, 2 * n)
        for (i in 0 until n) angle[kept + i] = angles[((more[2 * i].toInt() and 255) shl 8) or (more[2 * i + 1].toInt() and 255)]
        kept += n
        while (next + 2 + AFTER < kept) {
            val i = next++; val k = i and 1
            last[k] = ((last[k] shl 1) or if ((angle[i + 2] - angle[i]).toShort() > 0) 1 else 0) and 0xfffffffffL
            if (i + 2 < BEFORE || java.lang.Long.bitCount(last[k] xor UAT_SYNC) > 4) continue
            val used = read(i + 2)
            if (used > 0) { next = i + 2 + used; last.fill(0) }
        }
        // An even number goes, so the two ways to line up stay in place.
        val gone = maxOf(0, next - BEFORE) and 1.inv()
        System.arraycopy(angle, gone, angle, 0, kept - gone); System.arraycopy(iq, 2 * gone, iq, 0, 2 * (kept - gone))
        kept -= gone; next -= gone
    }

    // How three bits in a row look: for each of the 8 ways, 7 samples.
    private val lookRe = Array(8) { FloatArray(7) }; private val lookIm = Array(8) { FloatArray(7) }

    /** Sets up how three bits look when the wave turns [off] too far each sample and the bits start [late] samples after a sample. */
    private fun look(off: Double, late: Double) {
        for (w in 0 until 8) for (s in 0..6) {
            val t = s - late; var turned = off * s
            for (b in 0..2) turned += (if ((w shr (2 - b)) and 1 == 1) TURN else -TURN) * if (b == 0) minOf(t, 2.0) else if (b == 2) maxOf(t - 4, 0.0) else (t - 2).coerceIn(0.0, 2.0)
            lookRe[w][s] = cos(2 * PI * turned).toFloat(); lookIm[w][s] = sin(2 * PI * turned).toFloat()
        }
    }

    /** How well the 7 samples from [at] fit the three bits [w]. */
    private fun fit(at: Int, w: Int): Float {
        var re = 0f; var im = 0f; val c = lookRe[w]; val d = lookIm[w]
        for (s in 0..6) { val x = (iq[2 * (at + s)].toInt() and 255) - 127.4f; val y = (iq[2 * (at + s) + 1].toInt() and 255) - 127.4f; re += x * c[s] + y * d[s]; im += y * c[s] - x * d[s] }
        return re * re + im * im
    }

    /** Reads the message whose first bit after the sync starts at sample [p]. Gives how many samples it took, or 0. */
    private fun read(p: Int): Int {
        // How far off frequency the plane or the receiver is, from the bits everyone sends.
        var ones = 0; var zeros = 0; var nOnes = 0
        for (k in 0 until SYNC_BITS) {
            val at = p - 2 * (SYNC_BITS - k); val d = (angle[at + 2] - angle[at]).toShort().toInt()
            if ((UAT_SYNC shr (SYNC_BITS - 1 - k)) and 1L == 1L) { ones += d; nOnes++ } else zeros += d
        }
        val off = (ones.toDouble() / nOnes + zeros.toDouble() / (SYNC_BITS - nOnes)) / 2 / 2 / 65_536
        var best = 0.0; var most = 0f
        for (late in STARTS) {
            look(off, late); var sum = 0f
            for (k in 1 until SYNC_BITS - 1) sum += fit(p - 2 * (SYNC_BITS - k + 1), ((UAT_SYNC shr (SYNC_BITS - 2 - k)) and 7).toInt())
            if (sum > most) { most = sum; best = late }
        }
        look(off, best)
        val sent = ByteArray(UAT_LONG); val fits = FloatArray(8)
        for (k in 0 until 8 * UAT_LONG) {
            for (w in 0 until 8) fits[w] = fit(p + 2 * (k - 1), w)
            if (maxOf(fits[2], fits[3], maxOf(fits[6], fits[7])) > maxOf(fits[0], fits[1], maxOf(fits[4], fits[5]))) sent[k shr 3] = (sent[k shr 3].toInt() or (0x80 shr (k and 7))).toByte()
        }
        val (m, wrong) = uatMessage(sent) ?: return 0
        // Noise can look like a message that needed many repairs.
        if (address(m) == 0 || wrong > 3 && !known(uatAddress(m))) return 0
        found(m)
        return 16 * if (m.size == UAT_LONG_DATA) UAT_LONG else UAT_SHORT
    }
}
