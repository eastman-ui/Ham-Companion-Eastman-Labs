package com.eastmanlabs.hamcompanion.sdr

import com.eastmanlabs.hamcompanion.map.ShipKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** The bytes in the text form of ship messages (AIVDM). [fill] bits at the end don't count. */
fun aisBytes(text: String, fill: Int = 0): ByteArray {
    val b = text.flatMap { c -> val v = (c.code - 48).let { if (it > 40) it - 8 else it }; (5 downTo 0).map { (v shr it) and 1 } }.dropLast(fill)
    return ByteArray(b.size / 8) { i -> (0..7).fold(0) { v, k -> (v shl 1) or b[8 * i + k] }.toByte() }
}

/** The bits of a whole transmission: alternating bits, flag, message with its check, flag. */
fun aisBits(m: ByteArray): List<Boolean> {
    val bits = ArrayList<Boolean>(); fun flag() = (0..7).forEach { bits += (0x7e shr it) and 1 == 1 }
    repeat(24) { bits += it % 2 == 1 }; flag(); val c = frameCheck(m, m.size); var ones = 0
    for (b in m + byteArrayOf(c.toByte(), (c shr 8).toByte())) for (i in 0..7) {
        val one = (b.toInt() shr i) and 1 == 1; bits += one
        if (one) { if (++ones == 5) { bits += false; ones = 0 } } else ones = 0
    }
    flag(); return bits
}

/** One message in the air: [at] is its first sample, [level] its strength, [off] how many Hz it is away from channel B or A. */
class OnAir(val m: ByteArray, val at: Double, val level: Double, val channelB: Boolean = false, val off: Double = 0.0)

/** Samples as the receiver sends them, with noise. */
fun aisSamples(n: Int, noise: Double, sent: List<OnAir>, seed: Long = 5): ByteArray {
    val re = DoubleArray(n); val im = DoubleArray(n); val rnd = Random(seed); val bit = SDR_RATE / 9600.0
    for (s in sent) {
        val tones = aisTones(aisBits(s.m)); val hz = (if (s.channelB) 162_025_000L else 161_975_000L) - AIS_TUNED + s.off; var p = rnd.nextDouble() * 6
        for (i in s.at.toInt() until minOf(n, (s.at + tones.size * bit).toInt())) {
            p += aisTurn(tones, (i - s.at) / bit) * PI / 2 / bit + 2 * PI * hz / SDR_RATE; re[i] += s.level * cos(p); im[i] += s.level * sin(p)
        }
    }
    return ByteArray(2 * n) { i -> ((if (i % 2 == 0) re[i / 2] else im[i / 2]) * 128 + 127.4 + 128 * noise * rnd.nextGaussian()).roundToInt().coerceIn(0, 255).toByte() }
}

class AisTest {
    // Published examples.
    private val moored = aisBytes("177KQJ5000G?tO`K>RA1wUbN0TKH")
    private val voyage = aisBytes("55P5TL01VIaAL@7WKO@mBplU@<PDhh000000001S;AJ::4A80?4i@E531@0000000000000", 2)

    private fun hear(iq: ByteArray): List<ByteArray> { val l = ArrayList<ByteArray>(); val r = AisReceiver { l += it }; for (i in 0..iq.size / 65536 - 1) r.process(iq.copyOfRange(i * 65536, (i + 1) * 65536)); return l }

    @Test fun readsThePublishedExamples() {
        val s = Ships(); s.add(moored, 1000); s.add(voyage, 2000)
        val a = s.list(3000).single(); assertEquals(477553000, a.mmsi); assertEquals(47.582833, a.lat, 1e-5); assertEquals(-122.345832, a.lon, 1e-5)
        assertEquals(0.0, a.knots!!, 0.0); assertEquals(51.0, a.course!!, 0.01); assertEquals(181, a.heading); assertEquals(5, a.status); assertEquals(ShipKind.Ship, a.kind)
        s.add(moored.copyOf().also { // the same position, sent by the ship of the other message
            val id = 369190000; for (i in 0 until 30) { val at = 8 + i; val v = (id shr (29 - i)) and 1; it[at / 8] = ((it[at / 8].toInt() and (0x80 shr (at % 8)).inv()) or (if (v == 1) 0x80 shr (at % 8) else 0)).toByte() } }, 3000)
        val b = s.list(3000).first { it.mmsi == 369190000 }
        assertEquals("MT.MITCHELL", b.name); assertEquals("WDA9674", b.callsign); assertEquals(99, b.type); assertEquals("SEATTLE", b.destination); assertEquals(180, b.meters)
        assertEquals("too far to be true", 1, Ships().apply { me = 30.0 to -80.0; add(moored, 1) }.messages); assertTrue(Ships().apply { me = 30.0 to -80.0; add(moored, 1) }.list(2).isEmpty())
        assertTrue(s.list(3000 + 16 * 60_000).isEmpty()); assertNull(s.list(0).firstOrNull { it.lat == 0.0 })
    }

    @Test fun hearsBothChannels() {
        val rnd = Random(2); val air = List(12) { OnAir(if (it % 3 == 0) voyage else moored, 20_000 + it * 60_000 + rnd.nextDouble(), 0.3, it % 2 == 0, rnd.nextInt(1000) - 500.0) }
        val got = hear(aisSamples(23 * SDR_BLOCK, 0.02, air)); assertEquals(12, got.size); assertEquals(4, got.count { it.contentEquals(voyage) }); assertEquals(8, got.count { it.contentEquals(moored) })
    }

    /** How many of [count] messages are heard at [db] of energy for each bit above the noise. */
    private fun heard(db: Double, off: Double = 0.0, count: Int = 100): Int {
        val noise = 0.1; val level = sqrt(2 * noise * noise * 10.0.pow(db / 10) * 9600 / SDR_RATE); val rnd = Random(7); val n = (count * 32_000 / SDR_BLOCK + 2) * SDR_BLOCK
        val got = hear(aisSamples(n, noise, List(count) { OnAir(moored, 5_000 + it * 32_000 + rnd.nextDouble(), level, it % 2 == 0, off) })); assertTrue("nothing made up", got.all { it.contentEquals(moored) }); return got.size
    }

    @Test fun hearsWeakShips() {
        val l = listOf(14.0, 12.0, 11.0, 10.0, 9.0, 8.0, 7.0).map { it to heard(it) }; val off = listOf(-2000.0, 1000.0, 2000.0).map { it to heard(14.0, it) }
        println("AIS of 100: $l, off frequency $off"); assertTrue("$l", l[0].second >= 99); assertTrue("$off", off.all { it.second >= 95 })
    }

    @Test fun noiseMakesNoShipsAndItKeepsUp() {
        val iq = aisSamples(32 * SDR_BLOCK, 0.1, emptyList(), 3); var n = 0; val r = AisReceiver { n++ }; val blocks = List(32) { iq.copyOfRange(it * 65536, (it + 1) * 65536) }
        blocks.forEach(r::process); val t = System.nanoTime(); repeat(20) { blocks.forEach(r::process) }
        println("AIS: 20 s of noise took ${(System.nanoTime() - t) / 1_000_000} ms, $n made up"); assertEquals(0, n)
    }
}
