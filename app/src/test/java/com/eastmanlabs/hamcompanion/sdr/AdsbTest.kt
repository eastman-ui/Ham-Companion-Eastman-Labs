package com.eastmanlabs.hamcompanion.sdr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Turns messages into what a receiver at 1090 MHz would send. */
class FakeSkyAir(seed: Long = 1) {
    private val rnd = Random(seed)
    /** [n] samples of noise with [msgs] in them: start (in samples, may be between two), message, strength. [off] is how far off frequency the plane sends. */
    fun samples(n: Int, noise: Double, msgs: List<Triple<Double, ByteArray, Double>>, off: Double = 0.0): ByteArray {
        val re = DoubleArray(n) { rnd.nextGaussian() * noise }; val im = DoubleArray(n) { rnd.nextGaussian() * noise }
        for ((start, m, level) in msgs) {
            val halves = listOf(0, 2, 7, 9) + (0 until 112).map { i -> 16 + 2 * i + if ((m[i / 8].toInt() shr (7 - i % 8)) and 1 == 1) 0 else 1 }
            val phase = rnd.nextDouble() * 2 * PI
            for (h in halves) {
                val a = start + h; val i = a.toInt(); val f = a - i // the part that falls in the next sample
                for ((k, part) in listOf(i to 1 - f, i + 1 to f)) if (k < n) { val p = phase + 2 * PI * off * k / ADSB_RATE; re[k] += level * part * cos(p); im[k] += level * part * sin(p) }
            }
        }
        return ByteArray(2 * n) { val v = if (it % 2 == 0) re[it / 2] else im[it / 2]; (127.4 + 128 * v + 0.5).toInt().coerceIn(0, 255).toByte() }
    }
}

class AdsbTest {
    // Published examples, from "The 1090 Megahertz Riddle" by Junzi Sun.
    private val name = hex("8D4840D6202CC371C32CE0576098")
    private val even = hex("8D40621D58C382D690C8AC2863A7"); private val odd = hex("8D40621D58C386435CC412692AD6")
    private val speed = hex("8D485020994409940838175B284F")
    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun text(m: ByteArray) = m.joinToString("") { "%02X".format(it) }

    @Test fun publishedExamplesDecode() {
        for (m in listOf(name, even, odd, speed)) assertEquals(text(m), 0, adsbCheck(m))
        val p = Planes(); p.add(name, 1000); p.add(odd, 1000); assertTrue("no position from one half", p.list(1000).isEmpty())
        p.add(even, 2000)
        val a = p.list(2000).single()
        assertEquals("40621d", a.hex); assertEquals(38_000, a.altitudeFt); assertEquals(52.2572, a.lat, 1e-4); assertEquals(3.91937, a.lon, 1e-4)
        // The others have no position, so give them this plane's.
        fun on(m: ByteArray) = m.copyOf().also { it[1] = even[1]; it[2] = even[2]; it[3] = even[3] }
        p.add(on(name), 2100); p.add(on(speed), 2100)
        val b = p.list(2100).single(); assertEquals("KLM1023", b.flight); assertEquals(159.2, b.knots!!, 0.1); assertEquals(182.88, b.track!!, 0.01); assertEquals(-832, b.climbFpm)
        assertEquals(2000, b.heardAt); assertTrue("gone after a minute", p.list(62_001).isEmpty())
    }

    /** Builds a position message the way a plane does. */
    private fun send(icao: Int, lat: Double, lon: Double, feet: Int, isOdd: Boolean): ByteArray {
        fun mod(a: Double, b: Double) = a - b * Math.floor(a / b)
        val i = if (isOdd) 1 else 0; val dLat = 360.0 / (60 - i)
        val yz = Math.floor(131072 * mod(lat, dLat) / dLat + 0.5); val rlat = dLat * (yz / 131072 + Math.floor(lat / dLat)); val dLon = 360.0 / maxOf(1, zones(rlat) - i)
        val y = yz.toInt() and 0x1ffff; val x = Math.floor(131072 * mod(lon, dLon) / dLon + 0.5).toInt() and 0x1ffff
        val n = (feet + 1000) / 25; val alt = ((n shr 4) shl 5) or 16 or (n and 15)
        val me = (11L shl 51) or (alt.toLong() shl 36) or (i.toLong() shl 34) or (y.toLong() shl 17) or x.toLong()
        val m = ByteArray(14); m[0] = 0x8d.toByte(); for (k in 0..2) m[1 + k] = (icao shr (16 - 8 * k)).toByte(); for (k in 0..6) m[4 + k] = (me shr (48 - 8 * k)).toByte()
        val c = adsbCheck(m); for (k in 0..2) m[11 + k] = (c shr (16 - 8 * k)).toByte()
        return m
    }

    @Test fun positionsWorkAllOverTheWorldAndFollowThePlane() {
        for ((lat, lon) in listOf(39.74 to -104.99, 33.94 to -118.4, 0.01 to 179.99, -33.9 to 151.2, -54.8 to -68.3, 64.1 to -21.9, 71.3 to -156.8, 5.0 to -0.001)) {
            val p = Planes(); var la = lat; var lo = lon
            for (k in 0..40) { p.add(send(0xabc123, la, lo, 12_000, k % 2 == 1), 1000L + k * 500); if (k > 0) { val a = p.list(1000L + k * 500).single(); assertEquals("$lat $k", la, a.lat, 2e-4); assertEquals("$lon $k", 0.0, Math.IEEEremainder(lo - a.lon, 360.0), 5e-4) }; la += 0.001; lo += 0.001 }
        }
    }

    @Test fun impossiblePositionsAreDropped() {
        val p = Planes(); p.me = 39.74 to -104.99
        p.add(send(1, 52.0, 4.0, 9000, false), 1000); p.add(send(1, 52.0, 4.0, 9000, true), 1500); assertTrue("too far to hear", p.list(1500).isEmpty())
        p.add(send(2, 39.8, -105.0, 9000, false), 1000); p.add(send(2, 39.8, -105.0, 9000, true), 1500); assertEquals(1, p.list(1500).size)
        p.add(send(2, 41.0, -105.0, 9000, false), 2000); assertTrue("jumped 80 miles in half a second", p.list(2000).isEmpty())
        p.add(send(2, 41.0, -105.0, 9000, true), 2500); p.add(send(2, 41.0, -105.0, 9000, false), 3000); assertEquals(41.0, p.list(3000).single().lat, 1e-3)
    }

    private fun heard(noise: Double, level: Double, off: Double = 0.0, count: Int = 200): Pair<Int, Int> {
        val sky = FakeSkyAir(7); val rnd = Random(3); val sent = HashSet<String>(); val got = ArrayList<String>()
        val r = AdsbReceiver { got += text(it) }
        repeat(count / 20) { b ->
            val msgs = (0 until 20).map { k -> Triple(100 + k * 800 + rnd.nextDouble() * 300, send(0xa00000 + b * 20 + k, 39.0 + k * .1, -105.0, 5000 + 25 * b, k % 2 == 1).also { sent += text(it) }, level) }
            // Uneven pieces, so messages fall across them.
            val iq = sky.samples(17_000, noise, msgs, off); var at = 0
            while (at < iq.size) { val n = minOf(iq.size - at, 2 * (1 + rnd.nextInt(6000))); r.process(iq.copyOfRange(at, at + n)); at += n }
        }
        assertTrue("nothing made up", got.all { it in sent }); assertEquals("each once", got.size, got.toSet().size)
        return got.size to count
    }

    @Test fun findsMessagesWhereverTheyFallBetweenSamples() {
        val strong = heard(0.02, 0.4); val weak = heard(0.02, 0.1); val faint = heard(0.02, 0.06); val off = heard(0.02, 0.2, 50_000.0); val clipped = heard(0.02, 3.0)
        println("ADS-B heard of 200: strong ${strong.first}, weak ${weak.first}, very weak ${faint.first}, 50 kHz off ${off.first}, overloaded ${clipped.first}")
        assertTrue("$strong", strong.first >= 198); assertTrue("$off", off.first >= 185); assertTrue("$weak", weak.first >= 40)
    }

    @Test fun noiseMakesNoPlanesAndItKeepsUp() {
        val sky = FakeSkyAir(5); val iq = sky.samples(ADSB_RATE, 0.05, emptyList()); var n = 0
        val r = AdsbReceiver({ it == 0x40621d }) { n++ }; r.process(iq)
        val t = System.nanoTime(); repeat(3) { r.process(iq) }; val ms = (System.nanoTime() - t) / 3_000_000
        println("one second of noise takes $ms ms, $n made up"); assertTrue("$n made up", n == 0); assertTrue("$ms ms", ms < 600)
    }

    @Test fun oneWrongBitIsRepairedOnlyForKnownPlanes() {
        val bad = even.copyOf().also { it[7] = (it[7].toInt() xor 4).toByte() }; val iq = FakeSkyAir().samples(1000, 0.01, listOf(Triple(100.3, bad, 0.4)))
        val got = ArrayList<String>(); AdsbReceiver { got += text(it) }.process(iq); assertTrue(got.isEmpty())
        AdsbReceiver({ it == 0x40621d }) { got += text(it) }.process(iq); assertEquals(listOf(text(even)), got)
    }

    @Test fun squawkDigits() { // 7700 is A=7 and B=7
        assertEquals("7700", squawk(0b0101010101010)); assertEquals("0000", squawk(0)); assertEquals("7777", squawk(0b1111110111111)); assertNull(Planes().list(0).firstOrNull())
    }
}
