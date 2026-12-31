package com.eastmanlabs.hamcompanion.sdr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** Sends pictures. Its timings are typed in from the paper, apart from the decoder's, so a slip in either shows. */
class SstvSender {
    val tones = ArrayList<Pair<Double, Double>>()
    fun tone(hz: Double, ms: Double) { tones += hz to ms }
    private fun scan(ms: Double, points: Int, v: (Int) -> Double) { for (i in 0 until points) tone(1500 + v(i) * 800 / 255, ms / points) }

    fun header(code: Int) {
        tone(1900.0, 300.0); tone(1200.0, 10.0); tone(1900.0, 300.0); tone(1200.0, 30.0)
        for (i in 0 until 7) tone(if (code shr i and 1 == 1) 1100.0 else 1300.0, 30.0)
        tone(if (Integer.bitCount(code) % 2 == 0) 1300.0 else 1100.0, 30.0); tone(1200.0, 30.0)
    }
    private fun y(c: Int) = 16 + .003906 * (65.738 * r(c) + 129.057 * g(c) + 25.064 * b(c))
    private fun ry(c: Int) = 128 + .003906 * (112.439 * r(c) - 94.154 * g(c) - 18.285 * b(c))
    private fun by(c: Int) = 128 + .003906 * (-37.945 * r(c) - 74.494 * g(c) + 112.439 * b(c))

    fun martin(scan: Double, p: (Int, Int) -> Int) = repeat(256) { l ->
        tone(1200.0, 4.862); tone(1500.0, 0.572)
        for (c in listOf(::g, ::b, ::r)) { scan(scan, 320) { c(p(it, l)).toDouble() }; tone(1500.0, 0.572) }
    }
    fun scottie(scan: Double, p: (Int, Int) -> Int) { tone(1200.0, 9.0); repeat(256) { l ->
        tone(1500.0, 1.5); scan(scan, 320) { g(p(it, l)).toDouble() }; tone(1500.0, 1.5); scan(scan, 320) { b(p(it, l)).toDouble() }
        tone(1200.0, 9.0); tone(1500.0, 1.5); scan(scan, 320) { r(p(it, l)).toDouble() }
    } }
    fun robot36(p: (Int, Int) -> Int) = repeat(240) { l ->
        tone(1200.0, 9.0); tone(1500.0, 3.0); scan(88.0, 320) { y(p(it, l)) }
        tone(if (l % 2 == 0) 1500.0 else 2300.0, 4.5); tone(1900.0, 1.5); scan(44.0, 160) { if (l % 2 == 0) ry(p(2 * it, l)) else by(p(2 * it, l)) }
    }
    fun robot72(p: (Int, Int) -> Int) = repeat(240) { l ->
        tone(1200.0, 9.0); tone(1500.0, 3.0); scan(138.0, 320) { y(p(it, l)) }
        tone(1500.0, 4.5); tone(1900.0, 1.5); scan(69.0, 160) { ry(p(2 * it, l)) }; tone(2300.0, 4.5); tone(1500.0, 1.5); scan(69.0, 160) { by(p(2 * it, l)) }
    }
    fun pd(scan: Double, w: Int, h: Int, p: (Int, Int) -> Int) = repeat(h / 2) { l ->
        tone(1200.0, 20.0); tone(1500.0, 2.08); scan(scan, w) { y(p(it, 2 * l)) }; scan(scan, w) { ry(p(it, 2 * l)) }; scan(scan, w) { by(p(it, 2 * l)) }; scan(scan, w) { y(p(it, 2 * l + 1)) }
    }

    /** The tone at each sample of a clock [ppm] off, [shift] Hz higher. */
    fun frequencies(rate: Int, ppm: Double = 0.0, shift: Double = 0.0): DoubleArray {
        val out = DoubleArray((tones.sumOf { it.second } / 1000 * rate * (1 + ppm / 1e6)).toInt()); var end = 0.0; var i = 0
        for ((hz, ms) in tones) { end += ms / 1000 * rate * (1 + ppm / 1e6); while (i < end && i < out.size) out[i++] = hz + shift }
        return out
    }
    fun sound(ppm: Double = 0.0, shift: Double = 0.0): FloatArray { var p = 0.0; return frequencies(AUDIO_RATE, ppm, shift).let { f -> FloatArray(f.size) { p = (p + 2 * PI * f[it] / AUDIO_RATE) % (2 * PI); sin(p).toFloat() } } }
}
fun r(c: Int) = c shr 16 and 255
fun g(c: Int) = c shr 8 and 255
fun b(c: Int) = c and 255

class SstvTest {
    /** Color bars across the top half, and below them a white disc on a gradient. */
    private fun card(w: Int, h: Int) = { x: Int, y: Int ->
        if (y < h / 2) listOf(0xFFFFFF, 0xFFFF00, 0x00FFFF, 0x00FF00, 0xFF00FF, 0xFF0000, 0x0000FF, 0x000000)[x * 8 / w]
        else { val dx = x - w / 2; val dy = y - h * 3 / 4; if (dx * dx + dy * dy < h * h / 64) 0xFFFFFF else { val v = 40 + 160 * x / w; (v shl 16) or (v shl 8) or 60 } }
    }
    private val rnd = Random(5)
    private fun noise(seconds: Double, level: Double = 0.5) = FloatArray((seconds * AUDIO_RATE).toInt()) { (rnd.nextGaussian() * level).toFloat() }
    private fun hear(x: FloatArray): List<SstvPicture> {
        val got = ArrayList<SstvPicture>(); val r = SstvReceiver({}, { got += it }); val part = FloatArray(1024)
        for (at in 0..x.size - 1024 step 1024) { x.copyInto(part, 0, at, at + 1024); r.process(part, 1024) }
        return got
    }
    private fun FloatArray.noisy(level: Double) = FloatArray(size) { (this[it] + rnd.nextGaussian() * level).toFloat() }
    /** Average difference from what was sent, 0 to 255, away from the edges between colors. */
    private fun off(p: SstvPicture, card: (Int, Int) -> Int, down: Int = 0, rows: IntRange = 4 until p.rows - 4): Double {
        var sum = 0.0; var n = 0; val e = p.width / 60
        for (y in rows step 3) for (x in 2 * e until p.width - 2 * e step 5) {
            val c = card(x, y + down); if (listOf(-e, e).any { dx -> card(x + dx, y + down).let { abs(r(it) - r(c)) + abs(g(it) - g(c)) + abs(b(it) - b(c)) > 30 } } || card(x, y + down - 3) != c || card(x, y + down + 3) != c) continue
            val g = p.pixels[y * p.width + x]; sum += abs(r(g) - r(c)) + abs(g(g) - g(c)) + abs(b(g) - b(c)); n += 3
        }
        return sum / n
    }

    private fun send(m: SstvMode, p: (Int, Int) -> Int) = SstvSender().apply {
        when (m) {
            SstvMode.Martin1 -> { header(44); martin(146.432, p) }; SstvMode.Martin2 -> { header(40); martin(73.216, p) }
            SstvMode.Scottie1 -> { header(60); scottie(138.240, p) }; SstvMode.Scottie2 -> { header(56); scottie(88.064, p) }; SstvMode.ScottieDx -> { header(76); scottie(345.6, p) }
            SstvMode.Robot36 -> { header(8); robot36(p) }; SstvMode.Robot72 -> { header(12); robot72(p) }
            SstvMode.Pd50 -> { header(93); pd(91.520, 320, 256, p) }; SstvMode.Pd90 -> { header(99); pd(170.240, 320, 256, p) }; SstvMode.Pd120 -> { header(95); pd(121.600, 640, 496, p) }
            SstvMode.Pd160 -> { header(98); pd(195.584, 512, 400, p) }; SstvMode.Pd180 -> { header(96); pd(183.040, 640, 496, p) }; SstvMode.Pd240 -> { header(97); pd(244.480, 640, 496, p) }; SstvMode.Pd290 -> { header(94); pd(228.800, 800, 616, p) }
        }
    }

    @Test fun everyModeComesOutAsSent() {
        // How long each takes, from the paper.
        val seconds = mapOf("Robot 36" to 36.0, "Robot 72" to 72.0, "Martin 1" to 114.3, "Martin 2" to 58.06, "Scottie 1" to 109.6, "Scottie 2" to 71.1, "Scottie DX" to 268.9,
            "PD 50" to 49.7, "PD 90" to 90.0, "PD 120" to 126.1, "PD 160" to 160.9, "PD 180" to 187.1, "PD 240" to 248.0, "PD 290" to 288.7)
        for (m in SstvMode.entries) {
            val card = card(m.width, m.height); val s = send(m, card)
            assertEquals(m.label, seconds.getValue(m.label), (s.tones.sumOf { it.second } - 910) / 1000, 0.1)
            val p = hear(noise(1.0) + s.sound(ppm = 120.0) + noise(1.0)).single()
            assertEquals(m.label, p.label); assertEquals(m.label, m.height, p.rows)
            val e = off(p, card); println("${m.label}: off by $e"); assertTrue("${m.label} is off by $e", e < 6)
        }
    }

    @Test fun theEdgesKeepTheirColor() {
        for (m in listOf(SstvMode.Robot36, SstvMode.Robot72, SstvMode.Martin2, SstvMode.Scottie2, SstvMode.Pd120)) {
            val p = hear(noise(1.0) + send(m) { _, _ -> 0xC08040 }.sound() + noise(1.0)).single()
            for (y in 2 until p.rows - 2 step 7) for (x in listOf(0, 1, 2, p.width - 3, p.width - 2, p.width - 1)) {
                val c = p.pixels[y * p.width + x]; assertTrue("${m.label} at $x, $y: ${Integer.toHexString(c)}", abs(r(c) - 0xC0) + abs(g(c) - 0x80) + abs(b(c) - 0x40) < 45)
            }
        }
    }

    @Test fun staysStraightWithABadClockNoiseAndAWrongTuning() {
        val card = card(320, 256); val s = send(SstvMode.Scottie2, card)
        for ((ppm, shift, level) in listOf(Triple(-700.0, 80.0, 0.0), Triple(400.0, -60.0, 0.7), Triple(0.0, 0.0, 1.0))) {
            val p = hear((noise(1.0, 0.1) + s.sound(ppm, shift) + noise(2.0, 0.1)).noisy(level)).single()
            val e = off(p, card); println("$ppm ppm, $shift Hz, noise $level: off by $e"); assertTrue("$ppm ppm, $shift Hz, noise $level: off by $e", e < if (level == 0.0) 6 else 40)
            assertEquals(256, p.rows)
        }
    }

    @Test fun joinsAPictureAlreadyBeingSent() {
        for (m in listOf(SstvMode.Robot36, SstvMode.Pd120, SstvMode.Scottie1, SstvMode.Martin2)) for (extra in listOf(0.0, 1.0)) {
            val card = card(m.width, m.height); val x = send(m, card).sound(); val skip = ((910 + m.lineMs * (40.4 + extra)) * AUDIO_RATE / 1000).toInt()
            val p = hear(x.copyOfRange(skip, x.size) + noise(15.0)).single()
            assertEquals(m.label, p.label); assertTrue("${m.label}: ${p.rows} rows", p.rows in m.height - 45 * m.rowsPerLine..m.height - 40 * m.rowsPerLine)
            // How far down it joined isn't known, but it is one of the next lines.
            val e = (40 * m.rowsPerLine..45 * m.rowsPerLine).minOf { off(p, card, it, 4 until p.rows - 8) }; assertTrue("${m.label} is off by $e", e < 8)
        }
    }

    @Test fun keepsWhatCameBeforeTheSignalWasLostAndTakesTheNext() {
        val card = card(320, 240); val x = send(SstvMode.Robot36, card).sound()
        val got = hear(noise(1.0) + x.copyOf(AUDIO_RATE * 20) + noise(20.0) + x + x + noise(1.0))
        assertEquals(3, got.size); assertTrue("${got[0].rows} rows", got[0].rows in 120..135)
        assertEquals(listOf(240, 240), got.drop(1).map { it.rows }); got.forEach { assertTrue(off(it, card) < 6) }
    }

    @Test fun findsNothingInNoiseSpeechOrSteadyTones() {
        assertEquals(0, hear(noise(600.0)).size)
        for (hz in listOf(1200, 1900)) assertEquals(0, hear(FloatArray(AUDIO_RATE * 30) { sin(2 * PI * hz * it / AUDIO_RATE).toFloat() }).size)
        // Something like speech: a voice with harmonics that wanders, in bursts.
        var p = 0.0
        assertEquals(0, hear(FloatArray(AUDIO_RATE * 300) { i -> val t = i.toDouble() / AUDIO_RATE; p += 2 * PI * (130 + 40 * sin(2 * PI * 0.7 * t) + 15 * sin(2 * PI * 3.1 * t)) / AUDIO_RATE
            ((1..18).sumOf { k -> sin(k * p) * (1 + sin(2 * PI * (0.9 + 0.13 * k) * t)) / k } * maxOf(0.0, sin(2 * PI * 3.7 * t))).toFloat() }).size)
    }

    @Test fun aNewFrequencyForgetsThePicture() {
        val x = send(SstvMode.Robot36, card(320, 240)).sound() + noise(15.0); val got = ArrayList<SstvPicture>(); var last: SstvPicture? = null
        val r = SstvReceiver({ last = it }, { got += it }); val part = FloatArray(1024)
        for (at in 0..x.size - 1024 step 1024) { if (at / 1024 == 400) { assertNotNull(last); r.reset(); last = null }; if (at / 1024 in 400..700) part.fill(0f) else x.copyInto(part, 0, at, at + 1024); r.process(part, 1024) }
        assertTrue("only the rest of it", got.single().rows < 130)
    }

    /** The space station's kind of picture through the whole receiver: weak FM, a few kHz off. */
    @Test fun comesThroughTheWholeReceiver() {
        val card = card(320, 240); val f = send(SstvMode.Robot36, card).frequencies(SDR_RATE); val got = ArrayList<SstvPicture>()
        val r = SstvReceiver({}, { got += it }); val dsp = SdrReceiver().apply { picture = false; plain = r::process }; val sky = FakeSky()
        var p = 0.0; var i = 0
        val say = "fm" to { _: Double -> val hz = f.getOrElse(i++) { 0.0 }; p = (p + 2 * PI * hz / SDR_RATE) % (2 * PI); if (hz == 0.0) 0.0 else 3000 * sin(p) }
        repeat(f.size / SDR_BLOCK + 20) { dsp.process(sky.block(0.1, Triple(1_500, 0.05, say))) }
        val e = off(got.single(), card); println("Through the receiver: off by $e"); assertEquals(240, got[0].rows); assertTrue("off by $e", e < 15)
    }
}
