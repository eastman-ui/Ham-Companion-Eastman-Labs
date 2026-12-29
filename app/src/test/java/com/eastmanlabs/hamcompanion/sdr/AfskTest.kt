package com.eastmanlabs.hamcompanion.sdr

import com.eastmanlabs.hamcompanion.aprs.Hop
import com.eastmanlabs.hamcompanion.aprs.RawPacket
import com.eastmanlabs.hamcompanion.aprs.Via
import com.eastmanlabs.hamcompanion.aprs.decodeAx25
import com.eastmanlabs.hamcompanion.aprs.encodeAx25
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.sin

/** The sound a radio sends for [frames], one after the other. [space] is how loud the high tone is beside the low one; [baud] may be a little off. */
fun packetSound(frames: List<ByteArray>, rate: Int = AUDIO_RATE, space: Double = 1.0, baud: Double = 1200.0, flags: Int = 30): FloatArray {
    val bits = ArrayList<Boolean>()
    fun flag() = (0..7).forEach { bits += (0x7e shr it) and 1 == 1 }
    for (f in frames) {
        repeat(flags) { flag() }
        val c = frameCheck(f, f.size); var ones = 0
        for (b in f + byteArrayOf(c.toByte(), (c shr 8).toByte())) for (i in 0..7) {
            val one = (b.toInt() shr i) and 1 == 1; bits += one
            if (one) { if (++ones == 5) { bits += false; ones = 0 } } else ones = 0
        }
        flag()
    }
    val long = (bits.size * rate / baud).toInt(); val out = FloatArray(long + rate / 50); var low = true; var p = 0.0; var last = -1
    for (i in 0 until long) { // then a moment of silence
        val n = (i * baud / rate).toInt(); if (n != last) { last = n; if (!bits[n]) low = !low }
        p += 2 * PI * (if (low) 1200 else 2200) / rate; out[i] = ((if (low) 1.0 else space) * sin(p)).toFloat()
    }
    return out
}

class AfskTest {
    private fun packet(i: Int) = RawPacket("N0CALL-${i % 15 + 1}", "APRS", listOf(Hop("WIDE1-1", true), Hop("WIDE2-1", false)), "!3944.${10 + i % 80}N/10459.40W>Test ${i * 7919} ~~~\u007f", Via.RF)
    private fun decode(x: FloatArray): List<RawPacket?> { val l = ArrayList<RawPacket?>(); val r = PacketReceiver { l += decodeAx25(it) }; for (at in x.indices step 1024) { val n = minOf(1024, x.size - at); r.process(x.copyOfRange(at, at + n), n) }; return l }

    @Test fun checkMatchesThePublishedExample() = assertEquals(0x906e, frameCheck("123456789".toByteArray(), 9))

    @Test fun decodesWhateverTheToneBalanceAndSpeed() {
        val sent = (1..5).map(::packet); val f = sent.map(::encodeAx25)
        for (space in listOf(0.4, 0.55, 1.0, 1.83, 2.6)) assertEquals("high tone $space", sent, decode(packetSound(f, space = space)))
        for (baud in listOf(1185.0, 1215.0)) assertEquals("$baud baud", sent, decode(packetSound(f, baud = baud)))
        assertEquals("back to back", sent, decode(packetSound(listOf(f[0]) + f, flags = 2)).takeLast(5))
    }

    @Test fun repeatsLaterAreKeptButNotCopiesOfOnePacket() {
        val f = encodeAx25(packet(1)); assertEquals(2, decode(packetSound(listOf(f, f))).size)
    }

    @Test fun noiseMakesNoPacketsAndItKeepsUp() {
        val rnd = Random(4); val x = FloatArray(AUDIO_RATE) { rnd.nextGaussian().toFloat() }; var n = 0; val r = PacketReceiver { n++ }
        r.process(x, x.size); val t = System.nanoTime(); repeat(60) { r.process(FloatArray(AUDIO_RATE) { rnd.nextGaussian().toFloat() }, AUDIO_RATE) }
        println("AFSK: a minute of noise took ${(System.nanoTime() - t) / 1_000_000} ms, $n made up"); assertTrue("$n", n <= 1)
    }

    /** Through the whole receiver: a radio's signal over noise, off frequency, with and without its boost to high tones. */
    private fun heard(level: Double, off: Int = 0, space: Double = 1.83, deviation: Double = 1600.0, count: Int = 12): Int {
        val sent = (1..count).map(::packet); val sound = packetSound(sent.map(::encodeAx25), space = space)
        val got = ArrayList<RawPacket?>(); val rx = SdrReceiver().apply { squelchDb = 20f; picture = false }; val p = PacketReceiver { got += decodeAx25(it) }; rx.plain = p::process
        val sky = FakeSky(9); val at = { t: Double -> deviation * (sound.getOrNull((t * AUDIO_RATE).toInt()) ?: 0f) }
        repeat(sound.size / 1024 + 3) { rx.process(sky.block(0.1, Triple(off, level, "fm" to at))) }
        assertTrue("nothing made up", got.all { it in sent }); return got.size
    }

    @Test fun decodesThroughTheReceiver() {
        val strong = heard(0.2); val flat = heard(0.2, space = 1.0, deviation = 3000.0); val off = heard(0.2, off = 2500); val levels = listOf(0.05, 0.045, 0.04, 0.035).map { it to heard(it) }
        println("AFSK of 12: strong $strong, flat $flat, 2.5 kHz off $off, weaker $levels")
        assertEquals(12, strong); assertEquals(12, flat); assertTrue("$off", off >= 11)
    }
}
