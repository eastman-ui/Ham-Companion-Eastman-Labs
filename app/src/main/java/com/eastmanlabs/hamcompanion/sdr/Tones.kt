/*
 * Finding and decoding eight-tone signals (FT8, JS8), rewritten in Kotlin with changes from ft8_lib (https://github.com/kgoba/ft8_lib).
 * MIT License, Copyright (c) 2018 Kārlis Goba. See docs/third-party/ft8_lib-MIT.txt.
 */
package com.eastmanlabs.hamcompanion.sdr

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal const val BITS = 174
private const val LEAST_DB = 3f
private const val CANDIDATES = 300
private const val SPREAD = 24.0
private const val ROUNDS = 25
/** The highest frequency listened to, in Hz, and the lowest. */
private const val TOP = 3_100
private const val BOTTOM = 100

/**
 * How a mode sends its 79 symbols: [symbol] samples each at [FT8_RATE], in turns of [turn] samples, starting [delay] seconds in.
 * [marks] are the tones of the three markers, [order] the tone for each three bits, [checks] the bits that must add up to an even number,
 * [good] the checksum. One signal is cut out at [narrow] samples a second.
 */
internal class ToneMode(val symbol: Int, val turn: Int, val delay: Float, val narrow: Int, val marks: List<IntArray>, val order: IntArray,
    val checks: Array<IntArray>, val good: (BooleanArray) -> Boolean) {
    /** The three checks each bit takes part in, and its place in each. */
    val inCheck = Array(BITS) { b -> checks.indices.filter { b in checks[it] }.toIntArray() }
    val place = Array(BITS) { b -> IntArray(3) { checks[inCheck[b][it]].indexOf(b) } }
}

/** A signal whose bits passed every check, [hz] above the dial, [db] against the noise in 2,500 Hz, sent [late] seconds after it should have been. */
internal class ToneHit(val word: BooleanArray, val hz: Float, val db: Int, val late: Float)

private fun powerOfTwo(n: Int): Int { var p = 1; while (p < n) p *= 2; return p }

/** Finds the signals of one [mode] in a turn of sound. Used from one thread. */
internal class ToneDecoder(private val mode: ToneMode) {
    private val symbol = mode.symbol; private val window = 2 * symbol; private val hop = symbol / 2; private val cols = mode.turn / hop
    /** Finer steps when the tones don't fall on whole ones. */
    private val size = powerOfTwo(window).let { if (it == window) it else 2 * it }
    private val step = FT8_RATE / size.toFloat(); private val bins = (TOP / step).toInt(); private val low = (BOTTOM / step).toInt()
    /** Steps between tones, and from the first tone to each. */
    private val spacing = size / symbol.toFloat(); private val toneAt = IntArray(8) { (it * spacing).roundToInt() }
    private val near = (spacing / 2).toInt(); private val last = bins - toneAt[7] - 1
    /** The earliest and latest start looked for, in columns. */
    private val first = -(FT8_RATE * 96 / 100 / hop); private val latest = (mode.turn - 79 * symbol + FT8_RATE * 84 / 100) / hop
    /** One signal cut out of the turn: samples a symbol, and in the whole turn. */
    private val narrow = mode.narrow; private val part = symbol * narrow / FT8_RATE; private val whole = mode.turn / (FT8_RATE / narrow)
    private val thinSize = powerOfTwo(whole); private val wideSize = thinSize * (FT8_RATE / narrow)
    private val toneCos = FloatArray(part) { cos(2 * PI * it / part).toFloat() }
    private val toneSin = FloatArray(part) { sin(2 * PI * it / part).toFloat() }
    private val fft = Fft(size)
    private val shape = FloatArray(window) { (0.5 - 0.5 * cos(2 * PI * it / window)).toFloat() }
    private val re = FloatArray(size); private val im = FloatArray(size)
    /** Strength in dB of each step, every half symbol. */
    private val db = FloatArray(cols * bins)

    private class Start(val col: Int, val bin: Int, val score: Float)

    fun decode(sound: FloatArray): List<ToneHit> {
        spectrum(sound); whole(sound)
        val times = latest - first + 1; val scores = FloatArray(times * bins)
        for (c in 0 until times) for (bin in low until last) scores[c * bins + bin] = sync(first + c, bin)
        val starts = ArrayList<Start>()
        for (c in 0 until times) for (bin in low until last) {
            val s = scores[c * bins + bin]
            if (s < LEAST_DB) continue
            // Only the best of its neighbors: the next stage looks between the steps.
            if ((maxOf(0, c - 1)..minOf(times - 1, c + 1)).all { k -> (bin - near..bin + near).all { scores[k * bins + it] <= s } }) starts += Start(first + c, bin, s)
        }
        starts.sortByDescending { it.score }
        val found = LinkedHashMap<List<Boolean>, ToneHit>()
        for (s in starts.take(CANDIDATES)) {
            tune(s)
            val word = (0..3).firstNotNullOfOrNull { n -> correct(if (n == 0) roughly(s) else likely(n))?.takeIf(mode.good) } ?: continue
            if (word.asList() !in found) found[word.asList()] = ToneHit(word, s.bin * step + drift, strength(s.bin, word), (s.col * hop / (FT8_RATE / narrow) + shift) / narrow.toFloat() - mode.delay)
        }
        return found.values.toList()
    }

    private val wide = Fft(wideSize); private val slotRe = FloatArray(wideSize); private val slotIm = FloatArray(wideSize)
    private val thin = Fft(thinSize); private val zr = FloatArray(thinSize); private val zi = FloatArray(thinSize)
    /** What [tune] found: samples and Hz to add to the rough start, and the strength and phase of each tone in each of the 79 symbols. */
    private var shift = 0; private var drift = 0f
    private val tr = FloatArray(79 * 8); private val ti = FloatArray(79 * 8)

    private fun whole(x: FloatArray) { slotRe.fill(0f); slotIm.fill(0f); x.copyInto(slotRe, 0, 0, minOf(x.size, mode.turn)); wide.run(slotRe, slotIm) }

    /** Cuts one signal out of the turn, finds its exact time and frequency, and measures its tones. */
    private fun tune(s: Start) {
        val first = (s.bin * step * wideSize / FT8_RATE).toInt()
        // Swapping the two parts going in and coming out turns the FFT around.
        for (i in 0 until thinSize) { val at = first + if (i < thinSize * 5 / 8) i else i - thinSize; zi[i] = if (at in 0 until wideSize / 2) slotRe[at] else 0f; zr[i] = if (at in 0 until wideSize / 2) slotIm[at] else 0f }
        thin.run(zr, zi)
        for (i in 0 until thinSize) { val t = zr[i]; zr[i] = zi[i]; zi[i] = t }
        val start = s.col * hop / (FT8_RATE / narrow); val reach = part * 10 / 32; val tone = FT8_RATE / symbol.toFloat()
        var best = -1f; shift = 0; drift = 0f
        for (d in -2..2) {
            val hz = d * 0.12f * tone; val c = cos(2 * PI * hz / narrow).toFloat(); val n = -sin(2 * PI * hz / narrow).toFloat()
            for (o in -reach..reach) {
                var sum = 0f
                for (m in 0..2) for (k in 0..6) {
                    tone(start + o + part * (36 * m + k), mode.marks[m][k], c, n); sum += outRe * outRe + outIm * outIm
                }
                if (sum > best) { best = sum; shift = o; drift = hz }
            }
        }
        for (i in 0 until thinSize) {
            val w = -2 * PI * drift * i / narrow; val c = cos(w).toFloat(); val n = sin(w).toFloat()
            val r = zr[i]; zr[i] = r * c - zi[i] * n; zi[i] = r * n + zi[i] * c
        }
        for (k in 0 until 79) for (j in 0..7) { tone(start + shift + part * k, j, 1f, 0f); tr[8 * k + j] = outRe; ti[8 * k + j] = outIm }
    }

    private var outRe = 0f; private var outIm = 0f
    /** Measures tone [j] in the symbol starting at [at], turning back a small frequency error of ([c], [n]) a sample. */
    private fun tone(at: Int, j: Int, c: Float, n: Float) {
        var a = 0f; var b = 0f; var wr = 1f; var wi = 0f
        if (at >= 0 && at + part <= whole) for (i in 0 until part) {
            val k = j * i % part; val ur = wr * toneCos[k] + wi * toneSin[k]; val ui = wi * toneCos[k] - wr * toneSin[k]
            a += zr[at + i] * ur - zi[at + i] * ui; b += zr[at + i] * ui + zi[at + i] * ur
            val t = wr * c - wi * n; wi = wr * n + wi * c; wr = t
        }
        outRe = a; outIm = b
    }

    /** Column c shows the symbol that starts at sample c * [hop]. */
    private fun spectrum(x: FloatArray) {
        for (c in 0 until cols) {
            val at = c * hop - hop
            re.fill(0f); im.fill(0f)
            for (i in 0 until window) if (at + i in x.indices) re[i] = x[at + i] * shape[i]
            fft.run(re, im)
            for (b in 0 until bins) db[c * bins + b] = 10 * log10(1e-12f + re[b] * re[b] + im[b] * im[b])
        }
    }

    /** How far the start, middle and end markers stand out from what is next to them, in dB. */
    private fun sync(col: Int, bin: Int): Float {
        var sum = 0f; var n = 0
        for (m in 0..2) for (k in 0..6) {
            val c = col + 2 * (36 * m + k)
            if (c !in 0 until cols) continue
            val t = mode.marks[m][k]; val row = c * bins + bin; val at = row + toneAt[t]; val here = db[at]
            if (t > 0) { sum += here - db[row + toneAt[t - 1]]; n++ }
            if (t < 7) { sum += here - db[row + toneAt[t + 1]]; n++ }
            if (k > 0 && c >= 2) { sum += here - db[at - 2 * bins]; n++ }
            if (k < 6 && c + 2 < cols) { sum += here - db[at + 2 * bins]; n++ }
        }
        return if (n == 0) 0f else sum / n
    }

    /** Column of data symbol [k], after the markers. */
    private fun data(col: Int, k: Int) = col + 2 * (k + if (k < 29) 7 else 14)

    /** How likely each bit is to be 1 (above zero) or 0 (below), judging [n] symbols together: more hears weaker signals, if they are steady. */
    private fun likely(n: Int): FloatArray {
        val out = FloatArray(BITS); val count = 1 shl 3 * n; val s = FloatArray(count)
        for (half in 0..1) for (i in 0 until 29 step n) {
            val k = minOf(i, 29 - n) + 29 * half
            for (v in 0 until count) {
                var a = 0f; var b = 0f
                for (m in 0 until n) { val at = 8 * (k + m + if (half == 0) 7 else 14) + mode.order[v shr 3 * (n - 1 - m) and 7]; a += tr[at]; b += ti[at] }
                s[v] = sqrt(a * a + b * b)
            }
            for (b in 0 until 3 * n) {
                var one = 0f; var zero = 0f
                for (v in 0 until count) if (v shr (3 * n - 1 - b) and 1 == 1) one = maxOf(one, s[v]) else zero = maxOf(zero, s[v])
                out[3 * k + b] = one - zero
            }
        }
        return evened(out)
    }

    /** The same from the first look at the turn, which copes better with strong neighbors. */
    private fun roughly(s: Start): FloatArray {
        val out = FloatArray(BITS); val t = FloatArray(8)
        for (k in 0 until BITS / 3) {
            val c = data(s.col, k)
            if (c !in 0 until cols) continue
            for (v in 0..7) t[v] = db[c * bins + s.bin + toneAt[mode.order[v]]]
            for (b in 0..2) {
                var one = -999f; var zero = -999f
                for (v in 0..7) if (v shr (2 - b) and 1 == 1) one = maxOf(one, t[v]) else zero = maxOf(zero, t[v])
                out[3 * k + b] = one - zero
            }
        }
        return evened(out)
    }

    /** Brings the likelihoods to the size the repair works best with. */
    private fun evened(l: FloatArray): FloatArray {
        val mean = l.average(); val spread = l.sumOf { (it - mean) * (it - mean) } / BITS
        val scale = if (spread > 0) sqrt(SPREAD / spread).toFloat() else 0f
        for (i in l.indices) l[i] *= scale
        return l
    }

    /** Repairs the bits with the code's parity checks (belief propagation); null when they can't be made to agree. */
    private fun correct(l: FloatArray): BooleanArray? {
        val checks = mode.checks; val toBit = Array(BITS) { FloatArray(3) }; val toCheck = Array(checks.size) { FloatArray(checks[it].size) }; val inCheck = mode.inCheck; val place = mode.place
        val word = BooleanArray(BITS)
        repeat(ROUNDS) {
            for (b in 0 until BITS) word[b] = l[b] + toBit[b][0] + toBit[b][1] + toBit[b][2] > 0
            if (word.none { it }) return null
            if (checks.all { c -> c.count { word[it] } % 2 == 0 }) return word
            for (c in checks.indices) for (i in checks[c].indices) {
                val b = checks[c][i]; var t = l[b]
                for (k in 0..2) if (inCheck[b][k] != c) t += toBit[b][k]
                toCheck[c][i] = tanh(-t / 2)
            }
            for (b in 0 until BITS) for (k in 0..2) {
                val from = toCheck[inCheck[b][k]]; var t = 1f
                for (i in from.indices) if (i != place[b][k]) t *= from[i]
                toBit[b][k] = -2 * atanh(t)
            }
        }
        return null
    }

    private fun tanh(x: Float): Float {
        if (x < -4.97f) return -1f
        if (x > 4.97f) return 1f
        val y = x * x
        return x * (945 + y * (105 + y)) / (945 + y * (420 + y * 15))
    }
    private fun atanh(x: Float): Float { val y = x * x; return x * (945 + y * (-735 + y * 64)) / (945 + y * (-1050 + y * 225)) }

    /** The strength of the signal [tune] found, against the usual noise around it, in dB. */
    private fun strength(bin: Int, word: BooleanArray): Int {
        var sum = 0.0
        for (k in 0 until BITS / 3) {
            val j = (if (word[3 * k]) 4 else 0) + (if (word[3 * k + 1]) 2 else 0) + if (word[3 * k + 2]) 1 else 0
            val at = 8 * (k + if (k < 29) 7 else 14) + mode.order[j]; sum += tr[at].toDouble() * tr[at] + ti[at].toDouble() * ti[at]
        }
        val signal = 2 * sum / (BITS / 3) / (part.toDouble() * wideSize).pow(2)
        val around = FloatArray(cols * 13) { i -> db[i / 13 * bins + (bin + ((i % 13 * 8 - 41) * spacing / 2).toInt()).coerceIn(low, bins - 1)] }
        around.sort()
        // The middle of noise is a bit (0.693) below its average; the window lets through 3/8 of the power.
        val noise = 10.0.pow(around[around.size / 2] / 10.0) / 0.693 / (window * 0.375) / (FT8_RATE / 2) // for each Hz
        return (10 * log10(maxOf(signal - noise * FT8_RATE / symbol, 1e-15) / (noise * 2_500 + 1e-15))).roundToInt().coerceIn(-30, 50)
    }
}
