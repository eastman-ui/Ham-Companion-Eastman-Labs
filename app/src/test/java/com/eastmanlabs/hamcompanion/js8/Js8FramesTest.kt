package com.eastmanlabs.hamcompanion.js8

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A small stand-in for JS8's word list: single letters and a few words, spread over all lengths of number. */
internal object FewWords : Js8Words {
    private val list = HashMap<Int, String>().apply {
        "ETAOINSHRDLCUMWFGYPBVKJXQZ0123456789 .?/-+:,".forEachIndexed { i, c -> put(i, "$c") }
        put(69, "HELLO"); put(70, "THERE"); put(636, "ANTENNA"); put(5_739, "TESTING"); put(262_143, "LAST")
    }
    override fun word(number: Int) = list[number]
    override fun longest(text: String) = list.entries.filter { text.startsWith(it.value) }.maxByOrNull { it.value.length }?.key
}

class Js8FramesTest {
    private fun parts(frames: List<BooleanArray>, words: Js8Words? = FewWords) = frames.map { js8Part(it, words)!! }
    /** The 72 bits as JS8 programs write them, six to a character. */
    private fun written(f: BooleanArray) = (0 until 12).joinToString("") { k -> "${"0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz-+"[(0..5).fold(0) { v, i -> 2 * v + if (f[6 * k + i]) 1 else 0 }]}" }
    private fun heard(f: BooleanArray, s: Js8Speed, hz: Float = 1_500f) = Js8Heard(f, s, hz, -5, 0f)

    @Test fun callsEveryoneWithAGrid() {
        assertEquals(Js8Part("K1ABC", "@ALLCALL", "CQ DX", "FN42", first = true, last = true), parts(js8Message("K1ABC", "FN42", null, "CQ DX", "", Js8Speed.Normal, null)).single())
        assertEquals(Js8Part("EA8/K1ABC", "@HB", "HEARTBEAT", null, first = true, last = true), parts(js8Message("EA8/K1ABC", null, null, "HEARTBEAT", "", Js8Speed.Slow, null)).single())
        for (g in listOf("AA00", "RR99", "IO91", "QF56", "JJ00")) assertEquals(g, parts(js8Message("K1ABC", g, null, "CQ", "", Js8Speed.Normal, null)).single().grid)
    }

    @Test fun sendsCommandsToAStation() {
        assertEquals(Js8Part("K1ABC", "W9XYZ", "SNR", text = "-08", first = true, last = true), parts(js8Message("K1ABC", null, "W9XYZ", "SNR", "-8", Js8Speed.Normal, null)).single())
        for (c in listOf("K1ABC", "2E0ABC", "W1A", "3DA0XY", "3XA1B", "KA1ABC/P", "@POTA", "@ALLCALL")) assertEquals(c, parts(js8Message("K1ABC/P", null, c, "QSL?", "", Js8Speed.Normal, null)).single().to)
        val long = parts(js8Message("K1ABC", "FN42", "VE3/W9XYZ", "HEARTBEAT SNR", "+12", Js8Speed.Fast, null))
        assertEquals(listOf(Js8Part("K1ABC", grid = "FN42", first = true), Js8Part(to = "VE3/W9XYZ", command = "HEARTBEAT SNR", text = "+12", last = true)), long)
    }

    /** Worked out by hand from the published layout: 011, two 28-bit calls, 5 bits of command, two flags and 6 bits of number. */
    @Test fun matchesThePublishedLayout() {
        val f = js8Message("K1ABC", null, "@ALLCALL", "GRID?", "", Js8Speed.Normal, null).single()
        // " K1ABC" is 36, 20, 1, 0, 1, 2 in the bases 37, 36, 10, 27, 27, 27.
        val k = ((((36L * 36 + 20) * 10 + 1) * 27 + 0) * 27 + 1) * 27 + 2; val all = 37L * 36 * 10 * 27 * 27 * 27 + 2
        val want = "011" + k.toString(2).padStart(28, '0') + all.toString(2).padStart(28, '0') + "00100" + "00000000"
        assertEquals(want, f.take(72).joinToString("") { if (it) "1" else "0" }); assertEquals(12, written(f).length)
        assertEquals(listOf(false, true, true), f.drop(72))
    }

    @Test fun packsTextBothWays() {
        for (s in Js8Speed.entries) {
            val f = js8Message("K1ABC", null, "W9XYZ", null, "HELLO THERE TESTING ANTENNA LAST 73", s, FewWords)
            val p = parts(f); assertEquals("W9XYZ", p[0].to); assertNull(p[0].command); assertEquals("$s", "HELLO THERE TESTING ANTENNA LAST 73", p.drop(1).joinToString("") { it.text!! })
            assertEquals(s != Js8Speed.Normal, f[1][72]); assertTrue(p.last().last); assertTrue(p.count { it.first } == 1)
        }
        // Without the word list Normal can still spell text out, and says so when it can't read the rest.
        val p = parts(js8Message("K1ABC", null, null, null, "NICE DAY", Js8Speed.Normal, null), null)
        assertTrue(p.isEmpty() || p.all { it.text != null })
        assertNull(js8Part(js8Message("K1ABC", null, "W9XYZ", null, "HELLO", Js8Speed.Fast, FewWords)[1], null)!!.text)
        assertEquals(0, js8Message("K1ABC", null, "W9XYZ", null, "é", Js8Speed.Normal, FewWords).size)
    }

    @Test fun putsMessagesTogether() {
        assertEquals("the published check value 2189 hex, in base 41", "54G", js8Check("123456789"))
        val a = js8Message("K1ABC", null, "W9XYZ", "MSG", "HELLO THERE TESTING ANTENNA", Js8Speed.Normal, FewWords); val b = js8Message("W1AW", "FN31", null, "CQ", "", Js8Speed.Normal, null)
        val t = Js8Talk(FewWords)
        a.forEachIndexed { i, f -> t.add(listOf(heard(f, Js8Speed.Normal, 1_500f + i)) + if (i == 1) listOf(heard(b[0], Js8Speed.Normal, 700f)) else emptyList(), 15_000L * i) }
        val m = t.messages.single { it.from == "K1ABC" }
        assertEquals("W9XYZ", m.to); assertEquals("MSG", m.command); assertEquals("HELLO THERE TESTING ANTENNA", m.text); assertTrue(m.whole); assertEquals(true, m.checked)
        assertEquals("FN31", t.messages.single { it.from == "W1AW" }.grid); assertEquals(2, t.messages.size)
        // A gap too long starts a new message.
        t.add(listOf(heard(a[0], Js8Speed.Normal)), 1_000_000); t.add(listOf(heard(a[1], Js8Speed.Normal)), 1_060_000); assertEquals(4, t.messages.size)
        val free = Js8Talk(FewWords); js8Message("K1ABC", null, null, null, "HELLO", Js8Speed.Turbo, FewWords).forEachIndexed { i, f -> free.add(listOf(heard(f, Js8Speed.Turbo)), 6_000L * i) }
        assertEquals("K1ABC", free.messages.single().from); assertEquals("HELLO", free.messages.single().text)
    }
}
