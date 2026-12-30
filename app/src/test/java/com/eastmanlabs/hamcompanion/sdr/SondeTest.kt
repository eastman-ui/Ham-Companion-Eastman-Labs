package com.eastmanlabs.hamcompanion.sdr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** The 24 check bytes for [m], by long division; written apart from the decoder. */
private fun checks(m: IntArray): IntArray {
    fun mul(a: Int, b: Int): Int { var x = a; var y = b; var r = 0; while (y > 0) { if (y and 1 == 1) r = r xor x; x = x shl 1; if (x > 255) x = x xor 0x11d; y = y shr 1 }; return r }
    var g = intArrayOf(1); var root = 1; repeat(24) { val o = g; g = IntArray(o.size + 1) { (if (it > 0) o[it - 1] else 0) xor (if (it < o.size) mul(o[it], root) else 0) }; root = mul(root, 2) }
    val r = IntArray(24)
    for (v in m.reversed()) { val top = r[23] xor v; for (i in 23 downTo 1) r[i] = r[i - 1] xor mul(top, g[i]); r[0] = mul(top, g[0]) }
    return r
}

/** An RS41 frame at a made-up place, as sent. */
fun rs41Frame(number: Int, serial: String = "X1234567", lat: Double = 39.75, lon: Double = -104.9, meters: Double = 12_000.0, long: Boolean = false): List<Boolean> {
    val f = IntArray(if (long) Rs41.LONG else Rs41.SHORT); intArrayOf(0x86, 0x35, 0xf4, 0x40, 0x93, 0xdf, 0x1a, 0x60).copyInto(f); f[56] = if (long) 0xf0 else 0x0f; var at = 57
    fun part(id: Int, n: Int, fill: (Int) -> Unit) { f[at] = id; f[at + 1] = n; fill(at + 2); val c = Rs41.check(f, at + 2, n); f[at + 2 + n] = c and 255; f[at + 3 + n] = c shr 8; at += 4 + n }
    fun put(i: Int, v: Int, n: Int) { for (k in 0 until n) f[i + k] = (v shr (8 * k)) and 255 }
    val la = lat * PI / 180; val lo = lon * PI / 180; val e = 0.00669437999014; val n = 6378137 / sqrt(1 - e * sin(la) * sin(la))
    part(0x79, 40) { put(it, number, 2); serial.forEachIndexed { k, c -> f[it + 2 + k] = c.code } }; part(0x7a, 42) { put(it, 0x123456, 3) }; part(0x7c, 30) { put(it, 2022, 2) }; part(0x7d, 89) { put(it, 77, 2) }
    part(0x7b, 21) {
        put(it, ((n + meters) * cos(la) * cos(lo) * 100).toInt(), 4); put(it + 4, ((n + meters) * cos(la) * sin(lo) * 100).toInt(), 4); put(it + 8, ((n * (1 - e) + meters) * sin(la) * 100).toInt(), 4)
        // 5 m/s up and 20 m/s to the east
        put(it + 12, (100 * (5 * cos(la) * cos(lo) - 20 * sin(lo))).toInt(), 2); put(it + 14, (100 * (5 * cos(la) * sin(lo) + 20 * cos(lo))).toInt(), 2); put(it + 16, (100 * 5 * sin(la)).toInt(), 2); f[it + 18] = 9
    }
    if (long) part(0x7e, 176) {}; part(0x76, f.size - at - 4) {}
    val each = (f.size - 56) / 2; for (k in 0..1) checks(IntArray(231) { if (it < each) f[56 + 2 * it + k] else 0 }).copyInto(f, 8 + 24 * k)
    return f.withIndex().flatMap { (i, v) -> (0..7).map { ((v xor Rs41.MIX[i and 63]) shr it) and 1 == 1 } }
}

/** DFM frames that bring all nine packets and the serial number, as half bits. */
fun dfmFrames(serial: Int = 23_012_345, lat: Double = 39.75, lon: Double = -104.9, meters: Double = 12_000.0): List<Boolean> {
    fun hex(v: Long, n: Int) = (n - 1 downTo 0).map { ((v shr (4 * it)) and 15).toInt() }
    fun packet(id: Int) = when (id) { 0 -> hex(0x0000_0207, 8); 2 -> hex(Math.round(lat * 1e7) and 0xffffffffL, 8) + hex(2000, 4); 3 -> hex(Math.round(lon * 1e7) and 0xffffffffL, 8) + hex(9000, 4); 4 -> hex((meters * 100).toLong(), 8) + hex(500, 4); else -> hex(0x1234567L, 8) }.let { it + List(12 - it.size) { 0 } + id }
    fun coded(n: List<Int>): List<Boolean> { val c = n.map { v -> val d = (3 downTo 0).map { (v shr it) and 1 }; d + listOf(d[1] xor d[2] xor d[3], d[0] xor d[2] xor d[3], d[0] xor d[1] xor d[3], d[0] xor d[1] xor d[2]) }; return (0..7).flatMap { k -> c.map { it[k] == 1 } } }
    return (0 until 18).flatMap { i -> // two at a time out of nine
        val half = if (i % 2 == 0) serial shr 16 else serial and 0xffff; val conf = if (i % 3 == 0) listOf(3, 1, 2, 3, 4, 5, 6) else listOf(0xb, 0xc) + hex(half.toLong(), 4) + (i % 2)
        "0100010111001111".map { it == '1' } + coded(conf) + coded(packet(2 * i % 9)) + coded(packet((2 * i + 1) % 9))
    }.flatMap { listOf(!it, it) }
}

/** How far off [bits] put the frequency at time [t], or null after the last. */
fun toneAt(bits: List<Boolean>, baud: Double, deviation: Double, t: Double): Double? { val i = (t * baud).toInt(); return bits.getOrNull(i)?.let { if (it) deviation else -deviation } }

class SondeTest {
    private val ones = List(400) { it % 2 == 1 }

    @Test fun repairsUpToTwelveBytes() {
        val rnd = Random(1); val m = IntArray(231) { if (it < 132) rnd.nextInt(256) else 0 }; val c = checks(m) + m.copyOf(132)
        assertEquals(0, SONDE_REPAIR.fix(c.copyOf()))
        for (n in listOf(1, 5, 12)) { val d = c.copyOf(); c.indices.shuffled(rnd).take(n).forEach { d[it] = d[it] xor (1 + rnd.nextInt(255)) }; assertEquals(n, SONDE_REPAIR.fix(d)); assertTrue(d.contentEquals(c)) }
        repeat(20) { val d = c.copyOf(); c.indices.shuffled(rnd).take(16).forEach { d[it] = d[it] xor (1 + rnd.nextInt(255)) }; assertEquals(-1, SONDE_REPAIR.fix(d)) }
    }

    @Test fun readsRs41Frames() {
        for (long in listOf(false, true)) {
            var got: BalloonFix? = null; val b = rs41Frame(7, long = long).toBooleanArray()
            if (long) assertEquals(Rs41.LONG * 8, Rs41.read(b.copyOf(Rs41.SHORT * 8)) { got = it }); assertNull(got)
            for (i in 1000 until 1100) b[i] = !b[i] // 13 bytes spoiled, in both halves
            assertEquals(0, Rs41.read(b) { got = it }); val f = got!!
            assertEquals("X1234567", f.serial); assertEquals(39.75, f.lat, 1e-6); assertEquals(-104.9, f.lon, 1e-6); assertEquals(12_000.0, f.meters, 0.1)
            assertEquals(5.0, f.climb!!, 0.03); assertEquals(20.0, f.speed!!, 0.03); assertEquals(90.0, f.course!!, 0.1)
        }
        // From the published description of a real frame.
        assertEquals(listOf(0x10, 0xb6, 0xca, 0x11, 0x22, 0x96, 0x12, 0xf8), Rs41.HEADER.chunked(8).map { it.reversed().toInt(2) })
    }

    @Test fun readsDfmFrames() {
        val l = ArrayList<BalloonFix>(); val d = Dfm { l += it }; dfmFrames().chunked(560).forEach { b -> d.read(FloatArray(560) { if (b[it] != (it / 2 == 100)) 1f else -1f }) }
        assertTrue("${l.size}", l.size >= 2); val f = l.last(); assertEquals(39.75, f.lat, 1e-6); assertEquals(-104.9, f.lon, 1e-6); assertEquals(12_000.0, f.meters, 0.01)
        assertEquals(5.0, f.climb!!, 0.0); assertEquals(20.0, f.speed!!, 0.0); assertEquals(90.0, f.course!!, 0.0); assertEquals("23012345", f.serial); assertEquals("GRAW DFM-17", f.model)
        val rnd = Random(3); var made = 0; val e = Dfm { made++ }; repeat(100_000) { e.read(FloatArray(560) { rnd.nextFloat() }) }; assertEquals("noise is no balloon", 0, made)
    }

    /** Frames out of [count] heard at [db] of energy for each (half) bit above the noise. */
    private fun heard(bits: List<Boolean>, baud: Double, deviation: Double, db: Double, off: Int = 0): List<BalloonFix> {
        val got = ArrayList<BalloonFix>(); val c = BalloonChannel(200_000) { got += it }; val noise = 0.1; val level = sqrt(2 * noise * noise * 10.0.pow(db / 10) * baud / SDR_RATE); val rnd = Random(5)
        val re = FloatArray(SDR_BLOCK); val im = FloatArray(SDR_BLOCK); var n = 0L; var p = 0.0; val all = ((bits.size / baud + 0.1) * SDR_RATE / SDR_BLOCK).toInt() + 1
        repeat(all) {
            for (i in 0 until SDR_BLOCK) { val f = toneAt(bits, baud, deviation, n++.toDouble() / SDR_RATE); if (f != null) p += 2 * PI * (200_000 + off + f) / SDR_RATE; val l = if (f == null) 0.0 else level; re[i] = (l * cos(p) + noise * rnd.nextGaussian()).toFloat(); im[i] = (l * sin(p) + noise * rnd.nextGaussian()).toFloat() }
            c.process(re, im, SDR_BLOCK)
        }
        return got
    }

    @Test fun hearsWeakBalloons() {
        val rs = (0 until 6).flatMap { ones + rs41Frame(it) }; val dfm = dfmFrames()
        val a = listOf(16.0, 12.0, 11.0, 10.0, 9.0).map { it to heard(rs, 4800.0, 2400.0, it).size }; val b = listOf(16.0, 12.0, 11.0, 10.0, 9.0).map { it to heard(dfm, 2500.0, 2400.0, it).size }
        val off = listOf(-1500, 1500).map { heard(rs, 4800.0, 2400.0, 16.0, it).size to heard(dfm, 2500.0, 2400.0, 16.0, it).size }; val upsideDown = heard(dfm.map { !it }, 2500.0, 2400.0, 16.0).size
        println("Balloons: RS41 of 6 $a, DFM of 4 $b, off frequency $off, DFM upside down $upsideDown"); assertEquals(6, a[0].second); assertTrue(b[0].second >= 3); assertTrue("$off", off.all { it.first >= 5 && it.second >= 3 }); assertTrue(upsideDown >= 3)
    }

    /** A sky with two balloons; the receiver hears what is near its frequency. */
    @Test fun findsBalloonsByItself() {
        val rs = (0 until 8).flatMap { ones + rs41Frame(it) }; val dfm = dfmFrames(); var tuned = 0L; val heard = ArrayList<Pair<String?, Long>>(); val hops = ArrayList<Long>()
        val s = BalloonSearch({ tuned = it; hops += it }) { f, hz -> heard += f.serial to hz }; val rnd = Random(8); var n = 0L; val p = DoubleArray(2); val iq = ByteArray(2 * SDR_BLOCK)
        fun run(until: () -> Boolean): Int { var k = 0; while (!until() && k < 1500) { k++
            for (i in 0 until SDR_BLOCK) { val t = n++.toDouble() / SDR_RATE; var x = 0.02 * rnd.nextGaussian(); var y = 0.02 * rnd.nextGaussian()
                for ((b, hz) in listOf(402_700_000L, 404_500_000L).withIndex()) if (kotlin.math.abs(hz - tuned) < 500_000) {
                    val f = if (b == 0) toneAt(rs, 4800.0, 2400.0, t % (rs.size / 4800.0))!! else toneAt(dfm, 2500.0, 2400.0, t % (dfm.size / 2500.0))!!
                    p[b] += 2 * PI * (hz - tuned + f) / SDR_RATE; x += 0.02 * cos(p[b]); y += 0.02 * sin(p[b]) }
                iq[2 * i] = (x * 128 + 127.9).toInt().toByte(); iq[2 * i + 1] = (y * 128 + 127.9).toInt().toByte() }
            s.process(iq) }; return k }
        val first = run { heard.size >= 3 }; assertEquals("X1234567", heard[0].first); assertEquals(402_700_000.0, heard[0].second.toDouble(), 700.0); assertNull(s.searching)
        s.others(); heard.clear(); val second = run { heard.any { it.first == "23012345" } }; assertEquals(404_500_000.0, heard.last().second.toDouble(), 700.0)
        println("Balloon search: first after ${first * 32} ms of signal, second after ${second * 32} ms"); assertTrue(hops.first() == BalloonSearch.FIRST && first < 600 && second < 600)
    }

    @Test fun keepsUp() {
        val rnd = Random(4); val re = FloatArray(SDR_BLOCK) { rnd.nextGaussian().toFloat() }; val im = FloatArray(SDR_BLOCK) { rnd.nextGaussian().toFloat() }; var made = 0; val l = List(6) { BalloonChannel(it * 50_000 + 20_000) { made++ } }
        repeat(20) { l.forEach { it.process(re, im, SDR_BLOCK) } }; val t = System.nanoTime(); repeat(300) { l.forEach { it.process(re, im, SDR_BLOCK) } }
        println("Balloons: 9.6 s on 6 channels took ${(System.nanoTime() - t) / 1_000_000} ms"); assertEquals(0, made)
    }
}
