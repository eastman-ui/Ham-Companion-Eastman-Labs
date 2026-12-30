package com.eastmanlabs.hamcompanion.js8

import com.eastmanlabs.hamcompanion.sdr.FT8_RATE
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class Js8ModemTest {
    private fun frame(seed: Long) = Random(seed).let { r -> BooleanArray(FRAME) { r.nextBoolean() } }
    private fun turn(s: Js8Speed, noise: Double, seed: Long) = Random(seed).let { r -> FloatArray(FT8_RATE * s.seconds) { (r.nextGaussian() * noise).toFloat() } }
    private fun FloatArray.add(f: BooleanArray, s: Js8Speed, hz: Float, level: Double, late: Double = 0.0) {
        val x = js8Sound(js8Tones(f, s), s, hz, FT8_RATE); val at = ((s.delay + late) * FT8_RATE).toInt()
        for (i in x.indices) if (at + i in indices) this[at + i] += (x[i] * level).toFloat()
    }
    /** Level that puts a signal [db] above noise of size 1 in 2,500 Hz. */
    private fun level(db: Int) = Math.sqrt(2 * Math.pow(10.0, db / 10.0) * 2_500 / (FT8_RATE / 2))

    /** The two code tables come from different places, so agreeing shows neither was copied wrong. */
    @Test fun sendsFramesThatPassEveryCheck() {
        repeat(50) { i ->
            val f = frame(i.toLong()); val t = js8Tones(f, Js8Speed.Normal)
            val word = (7 until 36).plus(43 until 72).flatMap { k -> (2 downTo 0).map { t[k] shr it and 1 == 1 } }.toBooleanArray()
            assertTrue(Js8Speed.Normal.mode.checks.all { c -> c.count { word[it] } % 2 == 0 }); assertTrue(Js8Speed.Normal.mode.good(word))
            word[100] = !word[100]; assertTrue(!Js8Speed.Normal.mode.good(word))
        }
    }

    @Test fun hearsEverySpeed() {
        for (s in Js8Speed.entries) {
            val x = turn(s, 0.1, 5); val sent = List(4) { frame(20L + it) }
            sent.forEachIndexed { i, f -> x.add(f, s, 400f + 601.3f * i, 0.1, -0.3 + 0.2 * i) }
            val got = Js8Decoder(s).decode(x).sortedBy { it.hz }
            assertEquals("$s", 4, got.size)
            got.forEachIndexed { i, h ->
                assertArrayEquals(sent[i], h.frame); assertEquals("$s", 400f + 601.3f * i, h.hz, 0.2f * s.spacing); assertEquals("$s", -0.3f + 0.2f * i, h.late, 0.06f)
            }
        }
    }

    @Test fun hearsWeakSignals() {
        for ((s, db) in listOf(Js8Speed.Slow to -20, Js8Speed.Normal to -17, Js8Speed.Fast to -15, Js8Speed.Turbo to -12)) {
            var heard = 0; val d = Js8Decoder(s)
            repeat(10) { i ->
                val x = turn(s, 1.0, 40L + i); x.add(frame(i.toLong()), s, 1_203.7f, level(db), 0.1)
                val got = d.decode(x); assertTrue(got.all { it.frame.contentEquals(frame(i.toLong())) }); got.forEach { assertEquals("$s", db.toDouble(), it.db.toDouble(), 2.0) }
                heard += got.size
            }
            assertTrue("$s heard $heard of 10", heard >= 8)
        }
    }

    @Test fun findsNothingInNoise() { for (s in Js8Speed.entries) { val d = Js8Decoder(s); repeat(10) { assertEquals("$s", 0, d.decode(turn(s, 1.0, 100L + it)).size) } } }
}
