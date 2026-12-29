package com.eastmanlabs.hamcompanion.sdr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin

/** Makes what a receiver would send: signals at distances from the tuned frequency, over noise. */
class FakeSky(seed: Long = 1) {
    private val rnd = Random(seed); private var n = 0L; private val phases = HashMap<Int, Double>()

    /** [signals]: offset in Hz, level, and the frequency (FM, Hz) or loudness (AM) at a time. */
    fun block(noise: Double, vararg signals: Triple<Int, Double, Any>): ByteArray {
        val out = ByteArray(2 * SDR_BLOCK)
        for (i in 0 until SDR_BLOCK) {
            val t = n++ / SDR_RATE.toDouble()
            var re = rnd.nextGaussian() * noise; var im = rnd.nextGaussian() * noise
            signals.forEachIndexed { k, (off, level, what) ->
                var amp = level; var dev = 0.0
                @Suppress("UNCHECKED_CAST") (what as Pair<String, (Double) -> Double>).let { (kind, f) -> if (kind == "fm") dev = f(t) else amp *= 1 + f(t) }
                val p = (phases[k] ?: 0.0) + 2 * PI * (SDR_OFFSET + off + dev) / SDR_RATE; phases[k] = p % (2 * PI)
                re += amp * cos(p); im += amp * sin(p)
            }
            out[2 * i] = (127.4 + 128 * re).toInt().coerceIn(0, 255).toByte(); out[2 * i + 1] = (127.4 + 128 * im).toInt().coerceIn(0, 255).toByte()
        }
        return out
    }
}

class DspTest {
    private fun fm(f: (Double) -> Double): Any = "fm" to f
    private fun am(f: (Double) -> Double): Any = "am" to f
    private fun tone(hz: Int, size: Double) = { t: Double -> size * sin(2 * PI * hz * t) }

    /** How much of [x] is the tone at [hz], in dB over everything else. */
    private fun toneOver(x: FloatArray, hz: Int): Double {
        var c = 0.0; var s = 0.0; var all = 0.0
        x.forEachIndexed { i, v -> c += v * cos(2 * PI * hz * i / AUDIO_RATE); s += v * sin(2 * PI * hz * i / AUDIO_RATE); all += v * v }
        val p = 2 * (c * c + s * s) / x.size
        return 10 * log10(p / maxOf(all - p, 1e-12))
    }
    private fun SdrReceiver.hear(blocks: Int, next: () -> ByteArray): FloatArray {
        repeat(8) { process(next()) }
        return (1..blocks).flatMap { process(next()).audio.toList() }.toFloatArray()
    }

    @Test fun hearsTwoWayFmAndDropsItsAccessTone() {
        val r = SdrReceiver(); val sky = FakeSky()
        val x = r.hear(10) { sky.block(0.02, Triple(0, 0.2, fm { t -> tone(1000, 2500.0)(t) + tone(100, 600.0)(t) })) }
        assertTrue("clean tone, was ${toneOver(x, 1000)}", toneOver(x, 1000) > 20)
        assertTrue("loud enough", x.maxOf { abs(it) } in 0.15f..0.95f)
    }

    @Test fun hearsAircraftAm() {
        val r = SdrReceiver().apply { mode = SdrMode.Am }; val sky = FakeSky()
        val x = r.hear(10) { sky.block(0.02, Triple(0, 0.1, am(tone(1000, 0.7)))) }
        assertTrue("clean tone, was ${toneOver(x, 1000)}", toneOver(x, 1000) > 20); assertTrue(x.maxOf { abs(it) } in 0.3f..0.95f)
    }

    @Test fun hearsTheUpperSidebandOnly() {
        val r = SdrReceiver().apply { mode = SdrMode.Ssb }; val sky = FakeSky(); val raw = ArrayList<Float>()
        r.sideband = { x, n -> for (i in 0 until n) raw += x[i] }
        val x = r.hear(10) { sky.block(0.001, Triple(1_000, 0.05, am { 0.0 }), Triple(-700, 0.05, am { 0.0 }), Triple(4_000, 0.05, am { 0.0 })) }
        assertTrue("clean tone, was ${toneOver(x, 1000)}", toneOver(x, 1000) > 30); assertTrue("steady loudness", x.maxOf { abs(it) } in 0.4f..0.6f)
        assertTrue("no lower sideband", toneOver(x, 700) < -40); assertEquals(18 * SDR_BLOCK / 32, raw.size)
        val b = r.process(sky.block(0.02, Triple(1_500, 0.05, am { 0.0 }))); assertTrue("was ${b.signalDb}", b.signalDb > 15)
    }

    @Test fun hearsBroadcastFm() {
        val r = SdrReceiver().apply { mode = SdrMode.Broadcast }; val sky = FakeSky()
        val x = r.hear(10) { sky.block(0.02, Triple(0, 0.3, fm(tone(1000, 60_000.0)))) }
        assertTrue("clean tone, was ${toneOver(x, 1000)}", toneOver(x, 1000) > 25)
    }

    @Test fun aStrongerNeighbourStaysOut() {
        val r = SdrReceiver(); val sky = FakeSky()
        val x = r.hear(10) { sky.block(0.01, Triple(0, 0.05, fm(tone(1000, 2500.0))), Triple(25_000, 0.4, fm(tone(700, 2500.0)))) }
        assertTrue("was ${toneOver(x, 1000)}", toneOver(x, 1000) > 15)
    }

    @Test fun squelchOpensForSignalsOnly() {
        val r = SdrReceiver().apply { squelchDb = 8f }; val sky = FakeSky()
        repeat(10) { r.process(sky.block(0.05)) }
        repeat(20) { val b = r.process(sky.block(0.05)); assertFalse(b.open); assertTrue(b.signalDb < 3); assertTrue(b.audio.all { it == 0f }) }
        val b = r.process(sky.block(0.05, Triple(0, 0.05, fm(tone(1000, 2500.0)))))
        assertTrue(b.open); assertTrue("was ${b.signalDb}", b.signalDb > 12)
        repeat(8) { r.process(sky.block(0.05)) }
        assertFalse("closes again", r.process(sky.block(0.05)).open)
    }

    @Test fun pictureShowsSignalsWhereTheyAre() {
        val sky = FakeSky(); val line = SdrReceiver().process(sky.block(0.02, Triple(100_000, 0.1, am { 0.0 }), Triple(-200_000, 0.05, am { 0.0 }))).line
        val top = line.indices.maxBy { line[it] }
        assertEquals(100_000, top * 500 - SPAN_HZ)
        assertEquals(-200_000, line.indices.filter { it < SPAN_BINS / 2 }.maxBy { line[it] } * 500 - SPAN_HZ)
        assertEquals("noise sits at zero", 0.0, line.sorted()[SPAN_BINS / 2].toDouble(), 0.1)
    }

    @Test fun keepsUpWithTheReceiver() {
        val sky = FakeSky(); val b = sky.block(0.05); val r = SdrReceiver()
        repeat(30) { r.process(b) }
        val t = System.nanoTime(); repeat(60) { r.process(b) }
        val ms = (System.nanoTime() - t) / 60e6
        println("SDR block: $ms ms of 32"); assertTrue("$ms ms", ms < 16)
    }

    @Test fun picksTheUsualMode() {
        assertEquals(SdrMode.Broadcast, modeFor(101_100_000)); assertEquals(SdrMode.Am, modeFor(118_300_000)); assertEquals(SdrMode.Fm, modeFor(162_550_000)); assertEquals(SdrMode.Fm, modeFor(146_520_000))
        for (hz in listOf(28_074_000L, 28_400_000L, 50_313_000L, 144_174_000L)) assertEquals(SdrMode.Ssb, modeFor(hz))
        assertEquals(SdrMode.Fm, modeFor(APRS_HZ)); assertEquals(SdrBand.Ft8, SdrBand.at(50_313_000)); assertEquals(SdrBand.SixMeters, SdrBand.at(50_125_000)); assertEquals(SdrBand.Aprs, SdrBand.at(APRS_HZ))
    }
}
