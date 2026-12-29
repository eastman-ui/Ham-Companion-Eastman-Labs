/*
 * FT8 decoding, rewritten in Kotlin with changes from ft8_lib (https://github.com/kgoba/ft8_lib).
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

/** Sound samples a second the decoder works with: one FT8 symbol is then 1,024 samples. */
const val FT8_RATE = 6_400
const val FT8_SLOT_MS = 15_000L
/** Samples in one 15-second turn. */
const val FT8_SLOT = FT8_RATE * 15

/** One message: [from] is null when nobody is named, [grid] only when the sender gave theirs. */
data class Ft8Message(val text: String, val from: String? = null, val grid: String? = null)
/** A decoded message, [hz] above the dial frequency, [db] against the noise in 2,500 Hz as other FT8 programs count it, sent [late] seconds after its turn began. */
class Ft8Decode(val message: Ft8Message, val hz: Float, val db: Int, val late: Float)

private const val WINDOW = 2_048
private const val HOP = 512
private const val COLS = FT8_SLOT / HOP
private const val BINS = 992
private const val BIN = FT8_RATE / WINDOW.toFloat()
private const val LOW = 32
/** The earliest and latest start looked for, in steps of 80 ms. */
private const val FIRST = -12
private const val LAST = 40
private const val CANDIDATES = 300
private const val LEAST_DB = 3f
private const val BITS = 174
/** One signal cut out of the turn: samples a second, samples a symbol, and in the whole turn. */
private const val NARROW = 200
private const val SYMBOL = 32
private const val TURN = NARROW * 15
private const val THIN = 4_096
private const val WHOLE = THIN * (FT8_RATE / NARROW)
private val TONE_COS = FloatArray(SYMBOL) { cos(2 * PI * it / SYMBOL).toFloat() }
private val TONE_SIN = FloatArray(SYMBOL) { sin(2 * PI * it / SYMBOL).toFloat() }
private const val SPREAD = 24.0
private const val ROUNDS = 25
private val COSTAS = intArrayOf(3, 1, 4, 0, 6, 5, 2)
private val GRAY = intArrayOf(0, 1, 3, 2, 5, 6, 4, 7)

/** The code's parity checks: the bits named in each, counted from 1, must add up to an even number. */
private val CHECKS: Array<IntArray> = (
    "4 31 59 91 92 96 153,5 32 60 93 115 146,6 24 61 94 122 151,7 33 62 95 96 143,8 25 63 83 93 96 148,6 32 64 97 126 138,5 34 65 78 98 107 154," +
    "9 35 66 99 139 146,10 36 67 100 107 126,11 37 67 87 101 139 158,12 38 68 102 105 155,13 39 69 103 149 162,8 40 70 82 104 114 145," +
    "14 41 71 88 102 123 156,15 42 59 106 123 159,1 33 72 106 107 157,16 43 73 108 141 160,17 37 74 81 109 131 154,11 44 75 110 121 166," +
    "45 55 64 111 130 161 173,8 46 71 112 119 166,18 36 76 89 113 114 143,19 38 77 104 116 163,20 47 70 92 138 165,2 48 74 113 128 160," +
    "21 45 78 83 117 121 151,22 47 58 118 127 164,16 39 62 112 134 158,23 43 79 120 131 145,19 35 59 73 110 125 161,20 36 63 94 136 161,14 31 79 98 132 164," +
    "3 44 80 124 127 169,19 46 81 117 135 167,7 49 58 90 100 105 168,12 50 61 118 119 144,13 51 64 114 118 157,24 52 76 129 148 149,25 53 69 90 101 130 156," +
    "20 46 65 80 120 140 170,21 54 77 100 140 171,35 82 133 142 171 174,14 30 83 113 125 170,4 29 68 120 134 173,1 4 52 57 86 136 152," +
    "26 51 56 91 122 137 168,52 84 110 115 145 168,7 50 81 99 132 173,23 55 67 95 172 174,26 41 77 109 141 148,2 27 41 61 62 115 133,27 40 56 124 125 126," +
    "18 49 55 124 141 167,6 33 85 108 116 156,28 48 70 85 105 129 158,9 54 63 131 147 155,22 53 68 109 121 174,3 13 48 78 95 123,31 69 133 150 155 169," +
    "12 43 66 89 97 135 159,5 39 75 102 136 167,2 54 86 101 135 164,15 56 87 108 119 171,10 44 82 91 111 144 149,23 34 71 94 127 153,11 49 88 92 142 157," +
    "29 34 87 97 147 162,30 50 60 86 137 142 162,10 53 66 84 112 128 165,22 57 85 93 140 159,28 32 72 103 132 166,28 29 84 88 117 143 150," +
    "1 26 45 80 128 147,17 27 89 103 116 153,51 57 98 163 165 172,21 37 73 138 152 169,16 47 76 130 137 154,3 24 30 72 104 139,9 40 90 106 134 151," +
    "15 58 60 74 111 150 163,18 42 79 144 146 152,25 38 65 99 122 160,17 42 75 129 170 172"
    ).split(',').map { r -> r.split(' ').map { it.toInt() - 1 }.toIntArray() }.toTypedArray()
/** The three checks each bit takes part in, and its place in each. */
private val IN_CHECK = Array(BITS) { b -> CHECKS.indices.filter { b in CHECKS[it] }.toIntArray() }
private val PLACE = Array(BITS) { b -> IntArray(3) { CHECKS[IN_CHECK[b][it]].indexOf(b) } }

/** Finds the messages in a 15-second turn of sound. Remembers callsigns between turns, since FT8 shortens some. Used from one thread. */
class Ft8Decoder {
    private val calls = Ft8Calls()
    private val fft = Fft(WINDOW)
    private val window = FloatArray(WINDOW) { (0.5 - 0.5 * cos(2 * PI * it / WINDOW)).toFloat() }
    private val re = FloatArray(WINDOW); private val im = FloatArray(WINDOW)
    /** Strength in dB of each 3.125 Hz step, every 80 ms. */
    private val db = FloatArray(COLS * BINS)

    private class Start(val col: Int, val bin: Int, val score: Float)

    fun decode(sound: FloatArray): List<Ft8Decode> {
        spectrum(sound); whole(sound)
        val cols = LAST - FIRST + 1; val scores = FloatArray(cols * BINS)
        for (c in 0 until cols) for (bin in LOW until BINS - 15) scores[c * BINS + bin] = sync(FIRST + c, bin)
        val starts = ArrayList<Start>()
        for (c in 0 until cols) for (bin in LOW until BINS - 15) {
            val s = scores[c * BINS + bin]
            if (s < LEAST_DB) continue
            // Only the best of its neighbors: the next stage looks between the steps.
            if ((maxOf(0, c - 1)..minOf(cols - 1, c + 1)).all { k -> (bin - 1..bin + 1).all { scores[k * BINS + it] <= s } }) starts += Start(FIRST + c, bin, s)
        }
        starts.sortByDescending { it.score }
        val found = LinkedHashMap<String, Ft8Decode>()
        for (s in starts.take(CANDIDATES)) {
            tune(s)
            val word = (0..3).firstNotNullOfOrNull { n -> correct(if (n == 0) roughly(s) else likely(n))?.takeIf(::crcOk) } ?: continue
            val m = calls.read(word) ?: continue
            if (m.text !in found) found[m.text] = Ft8Decode(m, s.bin * BIN + drift, strength(s.bin, word), (s.col * HOP / (FT8_RATE / NARROW) + shift) / NARROW.toFloat() - 0.5f)
        }
        return found.values.toList()
    }

    private val wide = Fft(WHOLE); private val slotRe = FloatArray(WHOLE); private val slotIm = FloatArray(WHOLE)
    private val thin = Fft(THIN); private val zr = FloatArray(THIN); private val zi = FloatArray(THIN)
    /** What [tune] found: samples and Hz to add to the rough start, and the strength and phase of each tone in each of the 79 symbols. */
    private var shift = 0; private var drift = 0f
    private val tr = FloatArray(79 * 8); private val ti = FloatArray(79 * 8)

    private fun whole(x: FloatArray) { slotRe.fill(0f); slotIm.fill(0f); x.copyInto(slotRe, 0, 0, minOf(x.size, FT8_SLOT)); wide.run(slotRe, slotIm) }

    /** Cuts one signal out of the turn, finds its exact time and frequency, and measures its tones. */
    private fun tune(s: Start) {
        val first = (s.bin * BIN * WHOLE / FT8_RATE).toInt()
        // Swapping the two parts going in and coming out turns the FFT around.
        for (i in 0 until THIN) { val at = first + if (i < THIN * 5 / 8) i else i - THIN; zi[i] = if (at in 0 until WHOLE / 2) slotRe[at] else 0f; zr[i] = if (at in 0 until WHOLE / 2) slotIm[at] else 0f }
        thin.run(zr, zi)
        for (i in 0 until THIN) { val t = zr[i]; zr[i] = zi[i]; zi[i] = t }
        val start = s.col * HOP / (FT8_RATE / NARROW)
        var best = -1f; shift = 0; drift = 0f
        for (d in -2..2) {
            val hz = d * 0.75f; val c = cos(2 * PI * hz / NARROW).toFloat(); val n = -sin(2 * PI * hz / NARROW).toFloat()
            for (o in -10..10) {
                var sum = 0f
                for (m in 0..2) for (k in 0..6) {
                    tone(start + o + SYMBOL * (36 * m + k), COSTAS[k], c, n); sum += outRe * outRe + outIm * outIm
                }
                if (sum > best) { best = sum; shift = o; drift = hz }
            }
        }
        for (i in 0 until THIN) {
            val w = -2 * PI * drift * i / NARROW; val c = cos(w).toFloat(); val n = sin(w).toFloat()
            val r = zr[i]; zr[i] = r * c - zi[i] * n; zi[i] = r * n + zi[i] * c
        }
        for (k in 0 until 79) for (j in 0..7) { tone(start + shift + SYMBOL * k, j, 1f, 0f); tr[8 * k + j] = outRe; ti[8 * k + j] = outIm }
    }

    private var outRe = 0f; private var outIm = 0f
    /** Measures tone [j] in the symbol starting at [at], turning back a small frequency error of ([c], [n]) a sample. */
    private fun tone(at: Int, j: Int, c: Float, n: Float) {
        var a = 0f; var b = 0f; var wr = 1f; var wi = 0f
        if (at >= 0 && at + SYMBOL <= TURN) for (i in 0 until SYMBOL) {
            val k = j * i and SYMBOL - 1; val ur = wr * TONE_COS[k] + wi * TONE_SIN[k]; val ui = wi * TONE_COS[k] - wr * TONE_SIN[k]
            a += zr[at + i] * ur - zi[at + i] * ui; b += zr[at + i] * ui + zi[at + i] * ur
            val t = wr * c - wi * n; wi = wr * n + wi * c; wr = t
        }
        outRe = a; outIm = b
    }

    /** Column c shows the symbol that starts at sample c * [HOP]. */
    private fun spectrum(x: FloatArray) {
        for (c in 0 until COLS) {
            val at = c * HOP - HOP
            for (i in 0 until WINDOW) { re[i] = if (at + i in x.indices) x[at + i] * window[i] else 0f; im[i] = 0f }
            fft.run(re, im)
            for (b in 0 until BINS) db[c * BINS + b] = 10 * log10(1e-12f + re[b] * re[b] + im[b] * im[b])
        }
    }

    /** How far the start, middle and end markers stand out from what is next to them, in dB. */
    private fun sync(col: Int, bin: Int): Float {
        var sum = 0f; var n = 0
        for (m in 0..2) for (k in 0..6) {
            val c = col + 2 * (36 * m + k)
            if (c !in 0 until COLS) continue
            val at = c * BINS + bin + 2 * COSTAS[k]; val here = db[at]
            if (COSTAS[k] > 0) { sum += here - db[at - 2]; n++ }
            if (COSTAS[k] < 7) { sum += here - db[at + 2]; n++ }
            if (k > 0 && c >= 2) { sum += here - db[at - 2 * BINS]; n++ }
            if (k < 6 && c + 2 < COLS) { sum += here - db[at + 2 * BINS]; n++ }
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
                for (m in 0 until n) { val at = 8 * (k + m + if (half == 0) 7 else 14) + GRAY[v shr 3 * (n - 1 - m) and 7]; a += tr[at]; b += ti[at] }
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
            if (c !in 0 until COLS) continue
            for (v in 0..7) t[v] = db[c * BINS + s.bin + 2 * GRAY[v]]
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
        val toBit = Array(BITS) { FloatArray(3) }; val toCheck = Array(CHECKS.size) { FloatArray(CHECKS[it].size) }
        val word = BooleanArray(BITS)
        repeat(ROUNDS) {
            for (b in 0 until BITS) word[b] = l[b] + toBit[b][0] + toBit[b][1] + toBit[b][2] > 0
            if (word.none { it }) return null
            if (CHECKS.all { c -> c.count { word[it] } % 2 == 0 }) return word
            for (c in CHECKS.indices) for (i in CHECKS[c].indices) {
                val b = CHECKS[c][i]; var t = l[b]
                for (k in 0..2) if (IN_CHECK[b][k] != c) t += toBit[b][k]
                toCheck[c][i] = tanh(-t / 2)
            }
            for (b in 0 until BITS) for (k in 0..2) {
                val from = toCheck[IN_CHECK[b][k]]; var t = 1f
                for (i in from.indices) if (i != PLACE[b][k]) t *= from[i]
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
            val at = 8 * (k + if (k < 29) 7 else 14) + GRAY[j]; sum += tr[at].toDouble() * tr[at] + ti[at].toDouble() * ti[at]
        }
        val signal = 2 * sum / (BITS / 3) / (SYMBOL.toDouble() * WHOLE).pow(2)
        val around = FloatArray(COLS * 13) { i -> db[i / 13 * BINS + (bin - 41 + i % 13 * 8).coerceIn(LOW, BINS - 1)] }
        around.sort()
        // The middle of noise is a bit (0.693) below its average; the window lets through 3/8 of the power.
        val noise = 10.0.pow(around[around.size / 2] / 10.0) / 0.693 / (WINDOW * 0.375) / (FT8_RATE / 2) // for each Hz
        return (10 * log10(maxOf(signal - noise * FT8_RATE / 1_024, 1e-15) / (noise * 2_500 + 1e-15))).roundToInt().coerceIn(-30, 50)
    }
}

private fun bits(w: BooleanArray, from: Int, n: Int): Long { var v = 0L; for (i in from until from + n) v = v shl 1 or if (w[i]) 1 else 0; return v }

/** The 14-bit checksum after the 77 bits of message. */
private fun crcOk(w: BooleanArray): Boolean {
    var r = 0
    for (i in 0 until 82) {
        r = r xor ((if (i < 77 && w[i]) 1 else 0) shl 13)
        r = if (r and 0x2000 != 0) (r shl 1) xor 0x2757 else r shl 1
        r = r and 0x3FFF
    }
    return r.toLong() == bits(w, 77, 14)
}

private const val LETTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
private const val DIGITS = "0123456789"
private const val SIGNS = " $DIGITS$LETTERS"

/** Turns the 77 bits of a message into words, and remembers full callsigns for messages that only carry a short code for them. */
internal class Ft8Calls {
    /** By 22-bit code; the shorter codes are its first bits. */
    private val known = object : LinkedHashMap<Int, String>(64, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<Int, String>?) = size > 2_000
    }

    fun read(w: BooleanArray): Ft8Message? = when (bits(w, 74, 3).toInt()) {
        0 -> when (bits(w, 71, 3).toInt()) {
            0 -> freeText(w)
            1 -> foxAndHounds(w)
            else -> null
        }
        1, 2 -> standard(w, if (w[74] || w[75]) "/P" else "/R")
        4 -> longCall(w)
        else -> null
    }

    private fun freeText(w: BooleanArray): Ft8Message? {
        var v = java.math.BigInteger(String(CharArray(71) { if (w[it]) '1' else '0' }), 2); val by = 42.toBigInteger()
        val t = CharArray(13)
        for (i in 12 downTo 0) { val (q, r) = v.divideAndRemainder(by); t[i] = "$SIGNS+-./?"[r.toInt()]; v = q }
        return String(t).trim().takeIf { it.isNotEmpty() }?.let { Ft8Message(it) }
    }

    /** A rare station answering two others at once. */
    private fun foxAndHounds(w: BooleanArray): Ft8Message? {
        val a = call(bits(w, 0, 28).toInt()) ?: return null; val b = call(bits(w, 28, 28).toInt()) ?: return null
        val from = known.entries.lastOrNull { it.key shr 12 == bits(w, 56, 10).toInt() }?.value
        return Ft8Message("$a RR73; $b <${from ?: "..."}> ${report(2 * bits(w, 66, 5).toInt() - 30)}", from)
    }

    private fun standard(w: BooleanArray, end: String): Ft8Message? {
        fun at(i: Int): String? {
            val c = call(bits(w, i, 28).toInt()) ?: return null
            return if (!w[i + 28]) c else if (c.startsWith("CQ") || c.startsWith("<")) null else (c + end).also(::remember)
        }
        val to = at(0) ?: return null; val from = at(29) ?: return null
        val r = if (w[58]) "R" else ""; val g = bits(w, 59, 15).toInt()
        val grid = if (g < 32_400) "${LETTERS[g / 1800]}${LETTERS[g / 100 % 18]}${g / 10 % 10}${g % 10}" else null
        val last = when (g) {
            in 0 until 32_400 -> if (r.isEmpty()) grid!! else "R $grid"
            32_400, 32_401 -> ""
            32_402 -> "RRR"
            32_403 -> "RR73"
            32_404 -> "73"
            else -> { val db = g - 32_435; if (db !in -50..50) return null; r + report(db) }
        }
        return Ft8Message("$to $from $last".trim(), from.trim('<', '>').takeIf { it != "..." && it != "DE" && !it.startsWith("CQ") }, grid.takeIf { it != "RR73" })
    }

    /** One long or unusual callsign in full, the other as a code. */
    private fun longCall(w: BooleanArray): Ft8Message? {
        var v = bits(w, 12, 58); val t = CharArray(11)
        for (i in 10 downTo 0) { t[i] = "$SIGNS/"[(v % 38).toInt()]; v /= 38 }
        val full = String(t).trim().takeIf { it.length >= 3 && ' ' !in it } ?: return null
        remember(full)
        if (w[73]) return Ft8Message("CQ $full", full)
        val short = known.entries.lastOrNull { it.key shr 10 == bits(w, 0, 12).toInt() }?.value
        val shown = short?.let { "<$it>" } ?: "<...>"; val last = listOf("", " RRR", " RR73", " 73")[bits(w, 71, 2).toInt()]
        return if (w[70]) Ft8Message("$full $shown$last", short) else Ft8Message("$shown $full$last", full)
    }

    private fun report(db: Int) = (if (db < 0) "-" else "+") + Math.abs(db).toString().padStart(2, '0')

    /** A callsign, or a word like CQ that takes its place; null for what no program sends. */
    private fun call(n: Int): String? {
        if (n < 3) return listOf("DE", "QRZ", "CQ")[n]
        if (n < 1_003) return "CQ " + (n - 3).toString().padStart(3, '0')
        if (n < 532_444) { var v = n - 1_003; val t = CharArray(4); for (i in 3 downTo 0) { t[i] = " $LETTERS"[v % 27]; v /= 27 }; return "CQ " + String(t).trim() }
        if (n < 2_063_592) return null
        val hash = n - 2_063_592
        if (hash < 4_194_304) return known[hash]?.let { "<$it>" } ?: "<...>"
        var v = hash - 4_194_304; val t = CharArray(6)
        for (i in 5 downTo 3) { t[i] = " $LETTERS"[v % 27]; v /= 27 }
        t[2] = DIGITS[v % 10]; v /= 10; t[1] = SIGNS[1 + v % 36]; v /= 36; t[0] = SIGNS.getOrNull(v) ?: return null
        val s = String(t)
        val c = when {
            s.startsWith("3D0") && s[3] != ' ' -> "3DA0" + s.drop(3).trim()
            s[0] == 'Q' && s[1] in LETTERS -> "3X" + s.drop(1).trim()
            else -> s.trim()
        }
        return c.takeIf { it.length >= 3 && ' ' !in it }?.also(::remember)
    }

    private fun remember(call: String) {
        var v = 0L
        for (i in 0 until 11) v = v * 38 + "$SIGNS/".indexOf(call.getOrElse(i) { ' ' })
        known[(47_055_833_459L * v ushr 42).toInt()] = call
    }
}
