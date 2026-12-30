/*
 * FT8 decoding, rewritten in Kotlin with changes from ft8_lib (https://github.com/kgoba/ft8_lib).
 * MIT License, Copyright (c) 2018 Kārlis Goba. See docs/third-party/ft8_lib-MIT.txt.
 */
package com.eastmanlabs.hamcompanion.sdr

/** Sound samples a second the decoder works with: one FT8 symbol is then 1,024 samples. */
const val FT8_RATE = 6_400
const val FT8_SLOT_MS = 15_000L
/** Samples in one 15-second turn. */
const val FT8_SLOT = FT8_RATE * 15

/** One message: [from] is null when nobody is named, [grid] only when the sender gave theirs. */
data class Ft8Message(val text: String, val from: String? = null, val grid: String? = null)
/** A decoded message, [hz] above the dial frequency, [db] against the noise in 2,500 Hz as other FT8 programs count it, sent [late] seconds after its turn began. */
class Ft8Decode(val message: Ft8Message, val hz: Float, val db: Int, val late: Float)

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
private val FT8 = ToneMode(1_024, FT8_SLOT, 0.5f, 200, List(3) { COSTAS }, GRAY, CHECKS, ::crcOk)

/** Finds the messages in a 15-second turn of sound. Remembers callsigns between turns, since FT8 shortens some. Used from one thread. */
class Ft8Decoder {
    private val calls = Ft8Calls()
    private val tones = ToneDecoder(FT8)

    fun decode(sound: FloatArray): List<Ft8Decode> =
        tones.decode(sound).mapNotNull { h -> calls.read(h.word)?.let { Ft8Decode(it, h.hz, h.db, h.late) } }.distinctBy { it.message.text }
}

internal fun bits(w: BooleanArray, from: Int, n: Int): Long { var v = 0L; for (i in from until from + n) v = v shl 1 or if (w[i]) 1 else 0; return v }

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
