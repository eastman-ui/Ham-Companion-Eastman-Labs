package com.eastmanlabs.hamcompanion.js8

import android.content.Context

/**
 * JS8's word list, from JS8Core (https://github.com/JS8Call-improved/JS8Core, MIT License: docs/third-party/JS8Core-MIT.txt).
 * [data] is the words in order, each followed by a 0.
 */
class Js8WordList(private val data: ByteArray) : Js8Words {
    private val start = IntArray(data.count { it == 0.toByte() } + 1).also { s -> var n = 0; for (i in data.indices) if (data[i] == 0.toByte()) s[++n] = i + 1 }
    val size get() = start.size - 1
    private var most = 0
    /** Finds words by their letters: numbers plus one, 0 where there is none. Only sending needs it. */
    private val table by lazy {
        IntArray(SLOTS).also { t ->
            for (n in 0 until size) {
                val from = start[n]; val length = start[n + 1] - 1 - from; most = maxOf(most, length)
                var h = hash(data, from, length)
                while (t[h] != 0 && !same(t[h] - 1, data, from, length)) h = (h + 1) % SLOTS
                if (t[h] == 0) t[h] = n + 1
            }
        }
    }

    override fun word(number: Int): String? = if (number !in 0 until size) null else String(data, start[number], start[number + 1] - 1 - start[number], Charsets.ISO_8859_1)

    override fun longest(text: String): Int? {
        val t = table; val b = text.take(most).toByteArray(Charsets.ISO_8859_1).let { b -> b.copyOf(text.take(most).indexOfFirst { it.code > 255 }.takeIf { it >= 0 } ?: b.size) }
        for (length in b.size downTo 1) {
            var h = hash(b, 0, length)
            while (t[h] != 0) { if (same(t[h] - 1, b, 0, length)) return t[h] - 1; h = (h + 1) % SLOTS }
        }
        return null
    }

    private fun hash(b: ByteArray, from: Int, n: Int): Int { var h = 0; for (i in from until from + n) h = 31 * h + b[i]; return (h xor (h ushr 15)) and SLOTS - 1 }
    private fun same(number: Int, b: ByteArray, from: Int, n: Int): Boolean {
        if (start[number + 1] - 1 - start[number] != n) return false
        for (i in 0 until n) if (data[start[number] + i] != b[from + i]) return false
        return true
    }

    companion object {
        private const val SLOTS = 1 shl 19
        @Volatile private var loaded: Js8WordList? = null
        /** Reads the list once. Slow the first time, so not for the main thread. */
        fun of(ctx: Context): Js8WordList = loaded ?: synchronized(this) { loaded ?: Js8WordList(ctx.assets.open("js8-words.bin").use { it.readBytes() }).also { loaded = it } }
    }
}
