package com.eastmanlabs.hamcompanion.sdr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/** Adds the repair bytes the way a plane does: what is left after dividing by the product of (x - root). */
internal fun uatSent(m: ByteArray): ByteArray {
    fun mul(a: Int, b: Int): Int { var r = 0; var x = a; var y = b; while (y > 0) { if (y and 1 == 1) r = r xor x; x = x shl 1; if (x > 255) x = x xor 0x187; y = y shr 1 }; return r }
    val checks = if (m.size == UAT_LONG_DATA) UAT_LONG - UAT_LONG_DATA else UAT_SHORT - UAT_SHORT_DATA
    var root = 1; repeat(120) { root = mul(root, 2) }
    var g = intArrayOf(1); repeat(checks) { val n = IntArray(g.size + 1); for (i in g.indices) { n[i] = n[i] xor g[i]; n[i + 1] = n[i + 1] xor mul(g[i], root) }; g = n; root = mul(root, 2) }
    val r = IntArray(m.size + checks) { if (it < m.size) m[it].toInt() and 255 else 0 }
    for (i in m.indices) { val q = r[i]; for (k in g.indices) r[i + k] = r[i + k] xor mul(q, g[k]) }
    return m + ByteArray(checks) { r[m.size + it].toByte() }
}

/** A made-up plane's long message. */
internal fun uatPlane(icao: Int, name: String, lat: Double, lon: Double, feet: Int, north: Int, east: Int, climb: Int = 0): ByteArray {
    val m = ByteArray(UAT_LONG_DATA); var at = 0
    fun put(v: Long, n: Int) { for (i in n - 1 downTo 0) { if ((v shr i) and 1L == 1L) m[at shr 3] = (m[at shr 3].toInt() or (0x80 shr (at and 7))).toByte(); at++ } }
    fun signed(v: Int, n: Int) = put((if (v < 0) 1L shl (n - 1) else 0L) or (abs(v) + 1).toLong(), n)
    val turn = (1 shl 24) / 360.0
    put(1, 5); put(0, 3); put(icao.toLong(), 24); put(Math.floorMod(Math.round(lat * turn), 1L shl 23), 23); put(Math.floorMod(Math.round(lon * turn), 1L shl 24), 24)
    put(0, 1); put(((feet + 1000) / 25 + 1).toLong(), 12); put(8, 4); put(0, 3); signed(north, 11); signed(east, 11); put(1, 1); signed(climb / 64, 10); put(8, 4)
    val c = name.padEnd(8).map { "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ ".indexOf(it).toLong() }
    put((1 * 40 + c[0]) * 40 + c[1], 16); put((c[2] * 40 + c[3]) * 40 + c[4], 16); put((c[5] * 40 + c[6]) * 40 + c[7], 16); at = 26 * 8; put(2, 8)
    return m
}

/** [n] samples of noise with messages in them: start (in samples), message, strength. The wave turns smoothly, as filtering makes it. */
internal fun uatSamples(n: Int, noise: Double, msgs: List<Triple<Double, ByteArray, Double>>, off: Double = 0.0, rnd: Random = Random(1)): ByteArray {
    val re = DoubleArray(n) { rnd.nextGaussian() * noise }; val im = DoubleArray(n) { rnd.nextGaussian() * noise }; val fine = 16
    for ((start, m, level) in msgs) {
        val bits = (0 until 36).map { (UAT_SYNC shr (35 - it)) and 1L == 1L } + uatSent(m).flatMap { b -> (7 downTo 0).map { (b.toInt() shr it) and 1 == 1 } }
        val soft = DoubleArray(41) { exp(-(it - 20.0) * (it - 20.0) / (2 * 4.0 * 4.0)) }.let { w -> val s = w.sum(); DoubleArray(41) { w[it] / s } }
        val size = (bits.size + 4) * 2 * fine; var phase = rnd.nextDouble() * 2 * PI; var i = Math.ceil(start).toInt()
        for (t in 0 until size) {
            while (i < n && (i - start) * fine <= t) { if (i >= 0) { re[i] += level * cos(phase); im[i] += level * sin(phase) }; i++ }
            var f = 0.0; for (k in 0..40) { val at = t + k - 20 - 2 * 2 * fine; f += soft[k] * if (at < 0 || at >= bits.size * 2 * fine) 0.0 else if (bits[at / (2 * fine)]) 1.0 else -1.0 }
            phase += 2 * PI * (f * 0.15 + off / UAT_RATE) / fine
        }
    }
    return ByteArray(2 * n) { val v = if (it % 2 == 0) re[it / 2] else im[it / 2]; (127.4 + 128 * v + 0.5).toInt().coerceIn(0, 255).toByte() }
}

class UatTest {
    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun text(m: ByteArray) = m.joinToString("") { "%02X".format(it) }
    // Test messages from the standard, DO-282B table 2-105, as sent.
    private val short = "007E6987D2D74238C1453855F89980C7524F5970940ED83AD89CE7A9BEF8"
    private val long = "0C646844862595EAA54DAD2F2DA5D1481D0DE3828C22F4E2A4D9D15D795D570AE9320018B985B188C1192A60300F0A37"

    @Test fun standardTestMessagesAreReadAndRepaired() {
        val rnd = Random(4)
        for ((s, data, most) in listOf(Triple(short, 18, 6), Triple(long, 34, 7))) {
            val sent = hex(s); val (m, wrong) = uatMessage(sent)!!; assertEquals(s.take(2 * data), text(m)); assertEquals(0, wrong); assertEquals("the test makes the same repair bytes", s, text(uatSent(m)))
            repeat(200) { val n = 1 + rnd.nextInt(most); val bad = sent.copyOf(); sent.indices.shuffled(rnd).take(n).forEach { bad[it] = (bad[it].toInt() xor (1 + rnd.nextInt(255))).toByte() }; val r = uatMessage(bad)!!; assertEquals(s.take(2 * data), text(r.first)); assertEquals(n, r.second) }
        }
        val made = (0 until 20_000).count { uatMessage(ByteArray(UAT_LONG).also(rnd::nextBytes)) != null }; println("UAT: $made of 20000 random messages pass"); assertTrue("$made", made < 40)
    }

    @Test fun planesAreUnderstood() {
        val p = Planes(); p.addUat(uatPlane(0xa00001, "N123AB", 39.74, -104.99, 8500, 80, -60, -640), 1000)
        val a = p.list(1000).single(); assertEquals("a00001", a.hex); assertEquals("N123AB", a.flight); assertEquals(39.74, a.lat, 1e-4); assertEquals(-104.99, a.lon, 1e-4); assertEquals(8500, a.altitudeFt)
        assertEquals(100.0, a.knots!!, 0.01); assertEquals(323.13, a.track!!, 0.01); assertEquals(-640, a.climbFpm); assertEquals(1, p.messages)
        for ((lat, lon) in listOf(-33.9 to 151.2, -54.8 to -68.3, 71.3 to -156.8, 0.01 to 179.99)) { val q = Planes(); q.addUat(uatPlane(1, "", lat, lon, 1000, 0, 0), 1); val b = q.list(1).single(); assertEquals(lat, b.lat, 1e-4); assertEquals(lon, b.lon, 1e-4); assertNull(b.flight) }
        val code = uatPlane(2, "7700", 39.0, -105.0, 3000, 50, 0).also { it[26] = 0 }; p.addUat(code, 1000); assertEquals("7700", p.list(1000).first().squawk)
        val ground = uatPlane(3, "N3", 39.0, -105.0, 3000, 0, 0).also { it[12] = 0x80.toByte() }; p.addUat(ground, 1000); assertEquals(2, p.list(1000).size)
        val car = uatPlane(4, "TRUCK", 39.0, -105.0, 3000, 0, 0).also { it[0] = 0x0c }; p.addUat(car, 1000); assertEquals(2, p.list(1000).size)
        val own = uatPlane(1, "", 39.1, -105.0, 3000, 0, 0).also { it[0] = 0x09 }; p.addUat(own, 1000); assertEquals("~000001", p.list(1000).last().hex)
        p.me = 39.7 to -105.0; p.addUat(uatPlane(9, "FAR", 10.0, 10.0, 3000, 0, 0), 1000); assertEquals("too far to hear", 3, p.list(1000).size)
    }

    private fun heard(db: Double, off: Double = 0.0, level: Double = 0.2, count: Int = 100): Int {
        val rnd = Random(5); val noise = level / sqrt(2.0) / Math.pow(10.0, db / 20); val sent = HashSet<String>(); val got = ArrayList<String>()
        val r = UatReceiver { got += text(it) }
        repeat(count / 20) { b ->
            val msgs = (0 until 20).map { k ->
                val m = uatPlane(0xa00000 + 20 * b + k, "N${20 * b + k}", 39.0 + k * .01, -105.0, 3000 + 25 * k, k - 10, 90).let { if (k % 4 == 3) it.copyOf(UAT_SHORT_DATA).also { s -> s[0] = 0 } else it }
                Triple(200 + k * 1100 + rnd.nextDouble() * 200, m.also { sent += text(it) }, level) }
            val iq = uatSamples(24_000, noise, msgs, off, rnd); var at = 0
            while (at < iq.size) { val n = minOf(iq.size - at, 2 * (1 + rnd.nextInt(5000))); r.process(iq.copyOfRange(at, at + n)); at += n }
        }
        assertTrue("nothing made up", got.all { it in sent }); assertEquals("each once", got.size, got.toSet().size)
        return got.size
    }

    @Test fun findsMessagesInNoise() {
        val seen = listOf(6.0, 8.0, 9.0, 10.0, 12.0, 20.0).associateWith { heard(it) }; val off = heard(14.0, 60_000.0); val clipped = heard(30.0, level = 3.0)
        println("UAT heard of 100: " + seen.entries.joinToString { "${it.key} dB ${it.value}" } + ", 60 kHz off $off, overloaded $clipped")
        assertEquals(100, seen[20.0]); assertTrue("$seen", seen[12.0]!! >= 95); assertTrue("$off", off >= 95); assertTrue("$clipped", clipped >= 95)
    }

    @Test fun noiseMakesNoPlanesAndItKeepsUp() {
        val iq = uatSamples(UAT_RATE, 0.05, emptyList()); var n = 0; val r = UatReceiver { n++ }; r.process(iq)
        val t = System.nanoTime(); repeat(4) { r.process(iq) }; val ms = (System.nanoTime() - t) / 4_000_000
        println("UAT: one second of noise takes $ms ms, $n made up"); assertEquals(0, n); assertTrue("$ms ms", ms < 600)
    }
}
