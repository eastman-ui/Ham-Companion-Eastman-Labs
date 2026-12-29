package com.eastmanlabs.hamcompanion.sdr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.sin

/** The 58 data tones of messages, worked out by WSJT-X's own ft8code. The calls are the examples in its manual. */
internal val FT8_TONES = mapOf(
    "CQ K1ABC FN42" to "0000000010054767046060215334373601104751700733474545513354",
    "K1ABC W9XYZ EN37" to "0322475235040611470051343253746455756156477030037617546223",
    "W9XYZ K1ABC R-11" to "0203557250054767046274630276740065205552751432234220162301",
    "K1ABC W9XYZ RR73" to "0322475235040611470174263326107130116160034651115122642402",
    "CQ DX G4ABC/P IO91" to "0000010475055150654574054615775736164711025054176430522664",
    "TNX BOB 73 GL" to "2074471470633364017735000177064642730654607244050367013053",
    "CQ KH1/KH7Z" to "1554000003170160426503302144024633254146442554247330021155",
    "K1ABC RR73; W9XYZ <KH1/KH7Z> -08" to "0322475235151332640211343171502740707273004136231012725466",
    "<K1ABC> KH1/KH7Z RR73" to "6552000003170160426503311127045304100444247174234554504120",
)

/** Adds a message's tones to [x] at [rate] samples a second, [hz] above zero, beginning [start] seconds in. */
internal fun addFt8(x: FloatArray, text: String, hz: Double, level: Double, start: Double = 0.5, rate: Int = FT8_RATE) {
    val d = FT8_TONES.getValue(text); val tones = "3140652" + d.take(29) + "3140652" + d.drop(29) + "3140652"
    var p = 0.0; val len = rate * 0.16; val from = (start * rate).toInt()
    for (i in 0 until (79 * len).toInt()) { p += 2 * PI * (hz + 6.25 * (tones[(i / len).toInt()] - '0')) / rate; if (from + i in x.indices) x[from + i] += (level * sin(p)).toFloat() }
}

class Ft8Test {
    private fun noise(size: Double, seed: Long = 1) = Random(seed).let { r -> FloatArray(FT8_SLOT) { (r.nextGaussian() * size).toFloat() } }
    /** Level that puts a signal [db] above noise of size 1 in 2,500 Hz. */
    private fun level(db: Int) = Math.sqrt(2 * Math.pow(10.0, db / 10.0) * 2_500 / (FT8_RATE / 2))

    @Test fun readsEveryKindOfMessage() {
        val x = noise(0.1); FT8_TONES.keys.forEachIndexed { i, m -> addFt8(x, m, 300.0 + 290 * i, 0.1, 0.3 + 0.1 * i) }
        val got = Ft8Decoder().run { decode(x); decode(x) } // the second time all callsigns are known
        assertEquals(FT8_TONES.keys, got.map { it.message.text }.toSet())
        val by = got.associateBy { it.message.text }
        by.getValue("CQ K1ABC FN42").let { assertEquals("K1ABC", it.message.from); assertEquals("FN42", it.message.grid); assertEquals(300f, it.hz, 2f); assertEquals(-0.2f, it.late, 0.05f) }
        assertEquals("K1ABC", by.getValue("W9XYZ K1ABC R-11").message.from); assertNull(by.getValue("K1ABC W9XYZ RR73").message.grid)
        assertEquals("G4ABC/P", by.getValue("CQ DX G4ABC/P IO91").message.from); assertNull(by.getValue("TNX BOB 73 GL").message.from)
        assertEquals("KH1/KH7Z", by.getValue("K1ABC RR73; W9XYZ <KH1/KH7Z> -08").message.from)
    }

    @Test fun hearsWeakSignalsAndSaysHowWeak() {
        var heard = 0
        repeat(10) { i ->
            val x = noise(1.0, 10L + i); addFt8(x, "K1ABC W9XYZ EN37", 1_501.3, level(-16), 0.7)
            Ft8Decoder().decode(x).forEach { assertEquals("K1ABC W9XYZ EN37", it.message.text); assertEquals(-16.0, it.db.toDouble(), 1.6); heard++ }
        }
        assertTrue("heard $heard of 10", heard >= 8)
    }

    @Test fun findsNothingInNoise() { val d = Ft8Decoder(); repeat(20) { assertEquals(0, d.decode(noise(1.0, 100L + it)).size) } }

    @Test fun cutsSoundIntoTurns() {
        var now = 1_000_000_020_000L - 9_000; val got = ArrayList<Pair<List<Ft8Decode>, Long>>()
        val r = Ft8Receiver({ now }, { it() }) { l, at -> got += l to at }
        // Joined 6 s into one turn, then one full turn with a message in it.
        val x = FloatArray(AUDIO_RATE * 25); addFt8(x, "CQ K1ABC FN42", 1_000.0, 0.2, 9.5, AUDIO_RATE)
        val noise = Random(3); for (i in x.indices) x[i] += (noise.nextGaussian() * 0.05).toFloat()
        val b = FloatArray(1_024)
        for (k in 0 until x.size / 1_024) { x.copyInto(b, 0, k * 1_024, (k + 1) * 1_024); now += 32; r.process(b, 1_024) }
        assertEquals(listOf(1_000_000_005_000L, 1_000_000_020_000L).map { it / FT8_SLOT_MS * FT8_SLOT_MS }, got.map { it.second })
        assertEquals(listOf(emptyList(), listOf("CQ K1ABC FN42")), got.map { t -> t.first.map { it.message.text } })
        assertEquals(0f, got[1].first[0].late, 0.2f)
        r.reset(); repeat(100) { now += 32; r.process(b, 1_024) }; now += 15_000; repeat(10) { now += 32; r.process(b, 1_024) }
        assertEquals("too little sound since tuning", 2, got.size)
    }

    @Test fun stationsKeepTheirGrid() {
        fun d(text: String, from: String?, grid: String?, db: Int) = Ft8Decode(Ft8Message(text, from, grid), 1_000f, db, 0f)
        val a = ft8Stations(emptyList(), listOf(d("CQ K1ABC FN42", "K1ABC", "FN42", -5), d("CQ W9XYZ EN37", "W9XYZ", "EN37", 3), d("TNX BOB 73 GL", null, null, 0)), 1)
        assertEquals(listOf("W9XYZ", "K1ABC"), a.map { it.call })
        val b = ft8Stations(a, listOf(d("W9XYZ K1ABC R-11", "K1ABC", null, -7)), 2)
        assertEquals(listOf("K1ABC", "W9XYZ"), b.map { it.call }); assertEquals("FN42", b[0].grid); assertEquals(-7, b[0].db)
        assertTrue(b[0].whereText(39.74 to -104.99)!!.matches(Regex("FN42 · 1,7\\d\\d mi N?E"))); assertEquals("FN42", b[0].whereText(null))
    }

    @Test fun saysWhatIsGoingOn() {
        assertTrue(ft8Status(0, 0, 0).startsWith("Listening")); assertTrue(ft8Status(9, 0, 0).startsWith("Nothing after 9 turns"))
        assertEquals("1 station heard · 0 messages in the last turn", ft8Status(3, 0, 1))
    }
}
