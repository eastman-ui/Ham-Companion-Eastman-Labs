package com.eastmanlabs.hamcompanion.sdr

import com.eastmanlabs.hamcompanion.geo.distanceMiles
import com.eastmanlabs.hamcompanion.map.Aircraft
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sqrt

// Aircraft positions sent on 1090 MHz (ADS-B). Written from the public message format.
const val ADSB_HZ = 1_090_000_000L
/** Two samples for each microsecond-long bit. */
const val ADSB_RATE = 2_000_000
/** Samples in a message: 8 microseconds of preamble, 112 bits, and one for a pulse that runs over. */
private const val MESSAGE = 16 + 224 + 1

private val CRC = IntArray(256) { b -> var c = b shl 16; repeat(8) { c = if (c and 0x800000 != 0) (c shl 1) xor 0xfff409 else c shl 1 }; c and 0xffffff }
/** 0 for a message without errors. */
internal fun adsbCheck(m: ByteArray): Int {
    var c = 0
    for (i in 0 until 11) c = ((c shl 8) and 0xffffff) xor CRC[((c shr 16) xor m[i].toInt()) and 255]
    return c xor (((m[11].toInt() and 255) shl 16) or ((m[12].toInt() and 255) shl 8) or (m[13].toInt() and 255))
}
/** Which bit is wrong, from what the check gives when only that one is. */
private val WRONG_BIT = (5 until 112).associateBy { bit -> adsbCheck(ByteArray(14).also { it[bit / 8] = (0x80 shr (bit % 8)).toByte() }) }

internal fun address(m: ByteArray) = ((m[1].toInt() and 255) shl 16) or ((m[2].toInt() and 255) shl 8) or (m[3].toInt() and 255)

/** Finds ADS-B messages in the receiver's samples. [known] says whether a plane was heard before; only then is a wrong bit repaired. Used from one thread. */
class AdsbReceiver(private val known: (Int) -> Boolean = { false }, private val found: (ByteArray) -> Unit) {
    private val strength = FloatArray(65_536) { hypot((it shr 8) - 127.4f, (it and 255) - 127.4f) }
    private var m = FloatArray(0)
    private var kept = 0
    private val msg = ByteArray(14)

    /** [iq] holds pairs of unsigned bytes, following on from the last call. */
    fun process(iq: ByteArray) {
        val n = iq.size / 2
        if (m.size < kept + n) m = m.copyOf(kept + n)
        for (i in 0 until n) m[kept + i] = strength[((iq[2 * i].toInt() and 255) shl 8) or (iq[2 * i + 1].toInt() and 255)]
        val end = kept + n - MESSAGE; var j = 0
        while (j <= end) j += if (startsAt(j) && read(j)) MESSAGE - 1 else 1
        kept = kept + n - j
        System.arraycopy(m, j, m, 0, kept)
    }

    /** The preamble has pulses at 0, 1, 3.5 and 4.5 microseconds, each half a microsecond long. */
    private fun startsAt(j: Int): Boolean {
        val gap = m[j + 4] + m[j + 5]; val a = m[j] + m[j + 1]
        if (a <= gap) return false
        val b = m[j + 7] + m[j + 8]
        if (b <= gap) return false
        val low = minOf(minOf(a, b), minOf(m[j + 2] + m[j + 3], m[j + 9] + m[j + 10]))
        return low > 0.4f * (gap + m[j + 6] + m[j + 11] + m[j + 12] + m[j + 13] + m[j + 14] + m[j + 15])
    }

    private fun read(j: Int): Boolean {
        val noise = (m[j + 4] + m[j + 5] + m[j + 6] + m[j + 11] + m[j + 12] + m[j + 13] + m[j + 14] + m[j + 15]) / 8
        val first = without((m[j] + m[j + 2] + m[j + 7] + m[j + 9]) / 4, noise); val second = without((m[j + 1] + m[j + 3] + m[j + 8] + m[j + 10]) / 4, noise)
        val pulse = first + second
        if (pulse <= 0) return false
        // Pulses seldom line up with the samples: this much of each falls in the sample after.
        val late = (second / pulse).coerceIn(0f, 0.85f)
        return bits(j, late, pulse, noise) || bits(j, maxOf(0f, late - 0.15f), pulse, noise) || bits(j, late + 0.15f, pulse, noise)
    }

    // For each bit and value, which value of the bit before led to it best.
    private val from = Array(2) { ByteArray(112) }

    /** What a pulse of strength [s] measures with noise on top. */
    private fun with(s: Float, noise: Float) = sqrt(s * s + noise * noise)

    private fun without(v: Float, noise: Float) = sqrt(maxOf(0f, v * v - noise * noise))

    private fun bits(j: Int, late: Float, pulse: Float, noise: Float): Boolean {
        // A 1 is a pulse in the first half of the bit, a 0 in the second. The end of a 0 falls into the next bit, so this finds
        // the whole message that fits the samples best (Viterbi), not one bit at a time.
        val none = with(0f, noise); val over = with(late * pulse, noise); val on = with((1 - late) * pulse, noise); val both = with(pulse, noise)
        var cost0 = Float.MAX_VALUE; var cost1 = 0f // the preamble ends without a pulse, like a 1
        for (i in 0 until 112) {
            val x = m[j + 16 + 2 * i]; val y = m[j + 17 + 2 * i]
            fun off(v: Float, want: Float) = (v - want) * (v - want)
            val zeroAfter0 = cost0 + off(x, over); val zeroAfter1 = cost1 + off(x, none); val oneAfter0 = cost0 + off(x, both); val oneAfter1 = cost1 + off(x, on)
            from[0][i] = if (zeroAfter0 < zeroAfter1) 0 else 1; from[1][i] = if (oneAfter0 < oneAfter1) 0 else 1
            cost0 = minOf(zeroAfter0, zeroAfter1) + off(y, on); cost1 = minOf(oneAfter0, oneAfter1) + off(y, over)
            // Only types 17 and 18 (10001 and 10010) are of use; most false starts end here.
            if (i == 7) { val type = trace(7, if (cost0 < cost1) 0 else 1); if (type != 17 && type != 18) return false }
        }
        trace(111, if (cost0 < cost1) 0 else 1)
        val wrong = adsbCheck(msg)
        if (wrong != 0) {
            val bit = WRONG_BIT[wrong] ?: return false
            msg[bit / 8] = (msg[bit / 8].toInt() xor (0x80 shr (bit % 8))).toByte()
            if (!known(address(msg))) return false
        }
        if (address(msg) == 0) return false
        found(msg.copyOf())
        return true
    }

    /** Walks back from bit [last] being [value], leaving the bits in [msg]. Gives the message's type. */
    private fun trace(last: Int, value: Int): Int {
        msg.fill(0); var v = value
        for (i in last downTo 0) { if (v == 1) msg[i shr 3] = (msg[i shr 3].toInt() or (0x80 shr (i and 7))).toByte(); v = from[v][i].toInt() }
        return (msg[0].toInt() and 255) shr 3
    }
}

private const val LETTERS = "?ABCDEFGHIJKLMNOPQRSTUVWXYZ????? ???????????????0123456789??????"

private const val UAT_LETTERS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ  ??"

/** How many longitude zones there are at a latitude. */
internal fun zones(lat: Double): Int {
    val a = abs(lat)
    if (a < 1e-9) return 59
    if (a > 87) return 1
    val x = 1 - (1 - cos(PI / 30)) / cos(PI / 180 * a).let { it * it }
    return if (x <= -1) 1 else floor(2 * PI / acos(x)).toInt()
}
private fun mod(a: Double, b: Double) = a - b * floor(a / b)

/** Half of a position: planes send even and odd ones in turn. */
internal class HalfPosition(val lat: Double, val lon: Double, val at: Long)

/** The position from an even and an odd half; [oddLast] says which is newer. Null when they don't belong together. */
internal fun position(even: HalfPosition, odd: HalfPosition, oddLast: Boolean): Pair<Double, Double>? {
    val j = floor(59 * even.lat - 60 * odd.lat + 0.5)
    var latE = 6.0 * (mod(j, 60.0) + even.lat); var latO = 360.0 / 59 * (mod(j, 59.0) + odd.lat)
    if (latE >= 270) latE -= 360; if (latO >= 270) latO -= 360
    if (abs(latE) > 90 || abs(latO) > 90 || zones(latE) != zones(latO)) return null
    val lat = if (oddLast) latO else latE; val nl = zones(lat); val n = maxOf(1, if (oddLast) nl - 1 else nl)
    val k = floor(even.lon * (nl - 1) - odd.lon * nl + 0.5)
    val lon = 360.0 / n * (mod(k, n.toDouble()) + if (oddLast) odd.lon else even.lon)
    return lat to if (lon >= 180) lon - 360 else lon
}

/** The position from one half, near where the plane was a moment ago. */
internal fun positionNear(h: HalfPosition, odd: Boolean, lat: Double, lon: Double): Pair<Double, Double> {
    val dLat = 360.0 / if (odd) 59 else 60
    val la = dLat * (floor(lat / dLat) + floor(0.5 + mod(lat, dLat) / dLat - h.lat) + h.lat)
    val dLon = 360.0 / maxOf(1, zones(la) - if (odd) 1 else 0)
    val lo = dLon * (floor(lon / dLon) + floor(0.5 + mod(lon, dLon) / dLon - h.lon) + h.lon)
    return la to if (lo >= 180) lo - 360 else if (lo < -180) lo + 360 else lo
}

/** Farther than anyone hears: such positions are mistakes. */
private const val FARTHEST_MILES = 400.0
private const val FORGET_MS = 300_000L

/** Puts messages together into planes. Safe to use from several threads. */
class Planes {
    private class Plane(val hex: String) {
        var flight: String? = null; var alt: Int? = null; var knots: Double? = null; var track: Double? = null; var climb: Int? = null; var squawk: String? = null
        var even: HalfPosition? = null; var odd: HalfPosition? = null; var lat = 0.0; var lon = 0.0; var placedAt = 0L; var heardAt = 0L; var ground = false
    }
    private val all = HashMap<Int, Plane>()
    /** Where the user is, if known, to throw out impossible positions. */
    @Volatile var me: Pair<Double, Double>? = null
    /** Messages since [countAgain]. */
    @Volatile var messages = 0L; private set

    @Synchronized fun knows(address: Int) = all.containsKey(address)

    /** [m] is a message that passed its check. */
    @Synchronized fun add(m: ByteArray, now: Long) {
        fun b(i: Int) = m[i].toInt() and 255
        val df = b(0) shr 3; val kind = b(0) and 7
        // Type 18 comes from ground stations and vehicles too: 0 and 1 are planes themselves, 2 and 6 planes passed on by the FAA.
        if (df == 18 && kind !in intArrayOf(0, 1, 2, 6)) return
        messages++
        val p = all.getOrPut(address(m)) { Plane((if (df == 18 && kind == 1) "~" else "") + "%06x".format(address(m))) }
        p.heardAt = now
        val type = b(4) shr 3
        when (type) {
            in 1..4 -> {
                var v = 0L; for (i in 5..10) v = (v shl 8) or b(i).toLong()
                (7 downTo 0).map { LETTERS[((v shr (6 * it)) and 63).toInt()] }.joinToString("").trim().takeIf { it.isNotEmpty() && '?' !in it }?.let { p.flight = it }
            }
            in 5..8 -> { p.ground = true; p.even = null; p.odd = null }
            in 9..18, in 20..22 -> {
                p.ground = false
                val a = (b(5) shl 4) or (b(6) shr 4)
                if (a and 16 != 0) p.alt = (((a shr 5) shl 4) or (a and 15)) * 25 - 1000
                val odd = b(6) and 4 != 0
                place(p, HalfPosition((((b(6) and 3) shl 15) or (b(7) shl 7) or (b(8) shr 1)) / 131072.0, (((b(8) and 1) shl 16) or (b(9) shl 8) or b(10)) / 131072.0, now), odd)
            }
            19 -> {
                val sub = b(4) and 7; val x = ((b(5) and 3) shl 8) or b(6); val y = ((b(7) and 127) shl 3) or (b(8) shr 5); val by = if (sub == 2 || sub == 4) 4 else 1
                if (sub in 1..2 && x != 0 && y != 0) {
                    val east = (x - 1) * by * if (b(5) and 4 != 0) -1 else 1; val north = (y - 1) * by * if (b(7) and 128 != 0) -1 else 1
                    p.knots = sqrt((east * east + north * north).toDouble()); p.track = mod(atan2(east.toDouble(), north.toDouble()) * 180 / PI, 360.0)
                }
                val c = ((b(8) and 7) shl 6) or (b(9) shr 2)
                if (sub in 1..4 && c != 0) p.climb = (c - 1) * 64 * if (b(8) and 8 != 0) -1 else 1
            }
            28 -> if (b(4) and 7 == 1) p.squawk = squawk(((b(5) and 31) shl 8) or b(6))
        }
    }

    private fun place(p: Plane, h: HalfPosition, odd: Boolean) {
        if (odd) p.odd = h else p.even = h
        val age = h.at - p.placedAt
        val at = if (p.placedAt > 0 && age < 60_000) positionNear(h, odd, p.lat, p.lon) else {
            val e = p.even; val o = p.odd
            if (e == null || o == null || abs(e.at - o.at) > 10_000) return
            position(e, o, odd) ?: return
        }
        put(p, at, h.at)
    }

    private fun put(p: Plane, at: Pair<Double, Double>, now: Long) {
        val age = now - p.placedAt
        // A third of a mile a second is faster than any airliner.
        val wrong = abs(at.first) > 90 || p.placedAt > 0 && age < 60_000 && distanceMiles(p.lat, p.lon, at.first, at.second) > 1 + age / 3000.0 ||
            me?.let { distanceMiles(it.first, it.second, at.first, at.second) > FARTHEST_MILES } == true
        if (wrong) { p.placedAt = 0; p.even = null; p.odd = null; return }
        p.lat = at.first; p.lon = at.second; p.placedAt = now
    }

    /** [m] is a message from 978 MHz, repaired: see [uatMessage]. */
    @Synchronized fun addUat(m: ByteArray, now: Long) {
        fun b(i: Int) = m[i].toInt() and 255
        val type = b(0) shr 3
        // 4 and 5 are vehicles and beacons on the ground. From type 11 on, there is no position in it.
        if (b(0) and 7 in 4..5 || b(0) and 7 == 7 || type > 10) return
        messages++
        val key = uatAddress(m); val p = all.getOrPut(key) { Plane((if (key >= UNOFFICIAL) "~" else "") + "%06x".format(address(m))) }
        p.heardAt = now
        val moving = b(12) shr 6; p.ground = moving == 2
        val north = ((b(12) and 31) shl 6) or (b(13) shr 2); val east = ((b(13) and 3) shl 9) or (b(14) shl 1) or (b(15) shr 7); val climb = ((b(15) and 127) shl 4) or (b(16) shr 4)
        if (moving < 2) {
            // Each has a sign and then a number, 1 too high so that 0 can mean unknown.
            fun speed(v: Int) = ((v and 1023) - 1) * (if (v and 1024 != 0) -1 else 1) * if (moving == 1) 4 else 1
            if (north and 1023 != 0 && east and 1023 != 0) {
                val n = speed(north).toDouble(); val e = speed(east).toDouble()
                p.knots = hypot(e, n); p.track = mod(atan2(e, n) * 180 / PI, 360.0)
            }
            if (climb and 511 != 0) p.climb = ((climb and 511) - 1) * 64 * if (climb and 512 != 0) -1 else 1
        }
        // Height by air pressure is what 1090 MHz gives, so take it when both are sent.
        fun feet(i: Int) = ((b(i) shl 4) or (b(i + 1) shr 4)).takeIf { it != 0 }?.let { (it - 1) * 25 - 1000 }
        val byGps = b(9) and 1 == 1; val other = if (type in intArrayOf(1, 2, 5, 6)) feet(29) else null
        (if (byGps) other ?: feet(10) else feet(10) ?: other)?.let { p.alt = it }
        if (type == 1 || type == 3) {
            val name = (17..21 step 2).flatMap { val w = (b(it) shl 8) or b(it + 1); listOf(w / 1600 % 40, w / 40 % 40, w % 40) }.drop(1)
            val text = name.map { UAT_LETTERS[it] }.joinToString("").trim()
            if (text.isNotEmpty() && '?' !in text) { if (b(26) and 2 != 0) p.flight = text else if (text.length == 4 && text.all { it in '0'..'7' }) p.squawk = text }
        }
        val y = (b(4) shl 15) or (b(5) shl 7) or (b(6) shr 1); val x = ((b(6) and 1) shl 23) or (b(7) shl 15) or (b(8) shl 7) or (b(9) shr 1)
        if (b(11) and 15 == 0 && y == 0 && x == 0) return
        val lat = (y * 360.0 / (1 shl 24)).let { if (it > 90) it - 180 else it }; val lon = (x * 360.0 / (1 shl 24)).let { if (it > 180) it - 360 else it }
        put(p, lat to lon, now)
    }

    /** Planes in the air whose position came in the last minute. */
    @Synchronized fun list(now: Long): List<Aircraft> {
        all.values.removeAll { now - it.heardAt > FORGET_MS }
        return all.values.filter { it.placedAt > 0 && now - it.placedAt <= 60_000 && !it.ground }
            .map { Aircraft(it.hex, it.flight, null, null, it.lat, it.lon, it.alt, it.knots, it.track, it.climb, it.squawk, it.placedAt) }.sortedBy { it.hex }
    }

    /** Counts messages from 0, keeping the planes known. */
    @Synchronized fun countAgain() { messages = 0 }
    @Synchronized fun clear() { all.clear(); messages = 0 }
}

/** The four digits, whose bits are sent as C1 A1 C2 A2 C4 A4 - B1 D1 B2 D2 B4 D4. */
internal fun squawk(v: Int): String {
    fun bit(i: Int) = (v shr (12 - i)) and 1
    fun digit(one: Int, two: Int, four: Int) = bit(one) + 2 * bit(two) + 4 * bit(four)
    return "${digit(1, 3, 5)}${digit(7, 9, 11)}${digit(0, 2, 4)}${digit(8, 10, 12)}"
}
