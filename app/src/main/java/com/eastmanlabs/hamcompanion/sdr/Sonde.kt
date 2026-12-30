package com.eastmanlabs.hamcompanion.sdr

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

// Weather balloons carry a transmitter (a radiosonde) that sends its position on 400 to 406 MHz.
// Written from published descriptions of two kinds that are common in the US, the Vaisala RS41 and the GRAW DFM.

/** Where a balloon says it is. Heights in meters, speeds in meters a second. */
data class BalloonFix(val model: String, val serial: String?, val lat: Double, val lon: Double, val meters: Double, val climb: Double?, val speed: Double?, val course: Double?)

/**
 * Finds frames in a signal that switches between two tones, from how fast it turns at each sample. Frames start with [header].
 * [take] gets, for each of [bits] bits from the start of a header, how far it is on the side of a 1, and gives 0 when done, or how many it needs in all.
 */
internal class ToneReader(baud: Double, rate: Int, private val header: String, private val bits: Int, most: Int, private val take: (FloatArray) -> Int) {
    private val long = rate / baud
    private val room = ((most + 2) * long).toInt()
    /** Running total of the turning, so that a whole bit is one subtraction. Holds [room] samples from before; [first] is the number of the first. */
    private var sum = DoubleArray(room); private var first = -room.toLong(); private var total = 0.0
    private val want = FloatArray(header.length) { if (header[it] == '1') 1f else -1f }; private val wantMean = want.average()
    private val wantSpread = want.sumOf { (it - wantMean) * (it - wantMean) }
    private val got = DoubleArray(header.length)
    private var before = 0.0; private var last: Found? = null
    private class Found(val at: Long, val like: Double, val middle: Double, val up: Boolean, var bits: Int)
    private val open = ArrayList<Found>()

    private fun at(x: Double): Double { val i = floor(x).toInt(); return sum[i] + (sum[i + 1] - sum[i]) * (x - i) }

    fun process(x: FloatArray, n: Int) {
        if (sum.size < room + n) sum = sum.copyOf(room + n)
        for (i in 0 until n) { total += x[i]; sum[room + i] = total }
        val head = (header.length * long).toInt() + 2
        for (i in room - head until room + n - head) look(i)
        open.removeAll { f ->
            var done = false; val from = (f.at - first).toInt()
            while (!done && from + (f.bits + 1) * long < room + n) {
                val need = if (from < 0) 0 else take(FloatArray(f.bits) { ((at(from + (it + 1) * long) - at(from + it * long) - f.middle * long) * if (f.up) 1 else -1).toFloat() })
                if (need <= f.bits) done = true else f.bits = need
            }
            done
        }
        System.arraycopy(sum, n, sum, 0, room); first += n
        if (abs(total) > 1e6) { for (i in 0 until room) sum[i] -= total; total = 0.0 }
    }

    /** Does a header start at sample [i]? Strength and a small error in frequency don't matter. */
    private fun look(i: Int) {
        var mean = 0.0; var from = at(i.toDouble())
        for (k in got.indices) { val to = at(i + (k + 1) * long); got[k] = to - from; mean += got[k]; from = to }
        mean /= got.size; var both = 0.0; var spread = 0.0
        for (k in got.indices) { val d = got[k] - mean; both += d * want[k]; spread += d * d }
        val like = if (spread > 0) both / sqrt(spread * wantSpread) else 0.0; val now = abs(like)
        // The best of the samples around it is the start.
        last?.let { if (now <= it.like) { open += it; last = null } }
        if (now > LIKE && now > before) last = Found(first + i, now, (mean - both / wantSpread * wantMean) / long, like > 0, bits)
        before = now
    }

    private companion object { const val LIKE = 0.72 }
}

/** Checks and repairs data with 24 check bytes in each 255 (Reed-Solomon). */
internal class ByteRepair(poly: Int, private val first: Int, private val checks: Int) {
    private val exp = IntArray(512); private val log = IntArray(256)
    init { var v = 1; for (i in 0 until 255) { exp[i] = v; exp[i + 255] = v; log[v] = i; v = v shl 1; if (v > 255) v = v xor poly } }
    private fun mul(a: Int, b: Int) = if (a == 0 || b == 0) 0 else exp[log[a] + log[b]]
    private fun div(a: Int, b: Int) = if (a == 0) 0 else exp[log[a] + 255 - log[b]]
    private fun value(p: IntArray, x: Int): Int { var v = 0; for (i in p.indices.reversed()) v = mul(v, x) xor p[i]; return v }

    /** Repairs [c], check bytes first. Gives how many bytes were wrong, or -1 when there were too many (more than half the check bytes). */
    fun fix(c: IntArray): Int {
        val s = IntArray(checks) { value(c, exp[(first + it) % 255]) }
        if (s.all { it == 0 }) return 0
        // Berlekamp-Massey: the shortest rule that makes the checks follow from each other.
        var rule = intArrayOf(1); var old = intArrayOf(1); var size = 0; var gap = 1; var was = 1
        for (n in 0 until checks) {
            var d = s[n]; for (i in 1..size) d = d xor mul(rule.getOrElse(i) { 0 }, s[n - i])
            if (d == 0) { gap++; continue }
            val by = div(d, was); val next = IntArray(maxOf(rule.size, old.size + gap)) { rule.getOrElse(it) { 0 } xor mul(by, old.getOrElse(it - gap) { 0 }) }
            if (2 * size <= n) { size = n + 1 - size; old = rule; was = d; gap = 1 } else gap++
            rule = next
        }
        if (size > checks / 2) return -1
        val sizes = IntArray(checks) { n -> var v = 0; for (i in 0..n) v = v xor mul(rule.getOrElse(i) { 0 }, s[n - i]); v }
        val slope = IntArray(rule.size) { if (it % 2 == 0) rule.getOrElse(it + 1) { 0 } else 0 }
        val wrong = c.indices.filter { value(rule, exp[(255 - it) % 255]) == 0 }
        if (wrong.size != size) return -1
        for (at in wrong) { val x = exp[(255 - at) % 255]; val under = value(slope, x); if (under == 0) return -1; c[at] = c[at] xor mul(exp[Math.floorMod((1 - first) * at, 255)], div(value(sizes, x), under)) }
        return size
    }
}
/** As the RS41 uses it. */
internal val SONDE_REPAIR = ByteRepair(0x11d, 0, 24)

/** The Vaisala RS41: 4800 bits a second, one frame of 320 bytes each second, or 518 with other instruments attached. */
internal object Rs41 {
    const val HEADER = "0000100001101101010100111000100001000100011010010100100000011111"
    const val SHORT = 320; const val LONG = 518
    /** Every byte is mixed with these, over and over. */
    internal val MIX = ("96833e51b14908983205590ef944c6262160c2ea795d6da15469470cdce85cf1" + "f776827f0799a22c937c3063f5102e61d0bcb4b606aaf423786e3baebf7b4cc1").chunked(2).map { it.toInt(16) }

    /** [bits] from the start of the header. Gives how many bits it needs when that isn't all, and 0 when done. */
    fun read(bits: BooleanArray, found: (BalloonFix) -> Unit): Int {
        val f = IntArray(bits.size / 8) { i -> var v = 0; for (k in 0..7) if (bits[8 * i + k]) v = v or (1 shl k); v xor MIX[i and 63] }
        if (f.size < LONG && Integer.bitCount(f[56] xor 0xf0) < 4) return LONG * 8
        val each = (f.size - 56) / 2
        for (k in 0..1) {
            val c = IntArray(24 + each) { if (it < 24) f[8 + 24 * k + it] else f[56 + 2 * (it - 24) + k] }
            if (SONDE_REPAIR.fix(c) > 0) for (i in 0 until each) f[56 + 2 * i + k] = c[24 + i]
        }
        fix(f)?.let(found)
        return 0
    }

    internal fun check(f: IntArray, from: Int, n: Int): Int { var c = 0xffff; for (i in from until from + n) { c = c xor (f[i] shl 8); repeat(8) { c = if (c and 0x8000 != 0) ((c shl 1) xor 0x1021) and 0xffff else c shl 1 } }; return c }

    /** Reads the parts that passed their own check, so a frame that couldn't be repaired whole may still tell the position. */
    private fun fix(f: IntArray): BalloonFix? {
        fun two(i: Int) = f[i] or (f[i + 1] shl 8)
        fun four(i: Int) = two(i) or (two(i + 2) shl 16)
        var serial: String? = null; var pos = -1; var at = 57
        while (at + 4 <= f.size) {
            val n = f[at + 1]; if (at + 4 + n > f.size) break
            if (check(f, at + 2, n) == two(at + 2 + n)) when (f[at]) {
                0x79 -> if (n >= 10) serial = (0 until 8).map { f[at + 4 + it].toChar() }.joinToString("").takeIf { s -> s.all { it in 'A'..'Z' || it in '0'..'9' } }
                0x7b -> if (n >= 21) pos = at + 2
            }
            at += 4 + n
        }
        if (serial == null || pos < 0 || f[pos + 18] < 4) return null
        fun speed(i: Int) = two(pos + i).toShort() / 100.0
        return fromEarth(four(pos) / 100.0, four(pos + 4) / 100.0, four(pos + 8) / 100.0, speed(12), speed(14), speed(16))?.copy(serial = serial)
    }

    /** From meters along the axes of the earth to a place on it. */
    internal fun fromEarth(x: Double, y: Double, z: Double, vx: Double, vy: Double, vz: Double): BalloonFix? {
        val a = 6378137.0; val e = 0.00669437999014; val b = a * sqrt(1 - e); val p = hypot(x, y)
        if (p < 1000 || abs(hypot(p, z) - 6_371_000) > 100_000) return null
        val t = atan2(z * a, p * b); val lat = atan2(z + e / (1 - e) * b * sin(t).let { it * it * it }, p - e * a * cos(t).let { it * it * it }); val lon = atan2(y, x)
        val height = p * cos(lat) + z * sin(lat) - a * sqrt(1 - e * sin(lat) * sin(lat))
        val east = -vx * sin(lon) + vy * cos(lon); val out = vx * cos(lon) + vy * sin(lon); val north = -out * sin(lat) + vz * cos(lat)
        return BalloonFix("Vaisala RS41", null, lat * 180 / PI, lon * 180 / PI, height, out * cos(lat) + vz * sin(lat), hypot(east, north), (atan2(east, north) * 180 / PI + 360) % 360)
    }
}

/**
 * The GRAW DFM-09 and DFM-17: 2500 half bits a second, each bit sent as a change up or down. A frame of 280 bits brings two of nine packets,
 * so a position comes from two or three frames. There is no check over all of it, only one that repairs one wrong bit in eight.
 */
internal class Dfm(private val found: (BalloonFix) -> Unit) {
    private class Kept(val value: Int, val second: Int, val at: Int)
    private val packets = arrayOfNulls<Kept>(5); private var count = 0
    private val halves = arrayOfNulls<Int>(2); private val sure = arrayOfNulls<Int>(2); private var model = "GRAW DFM"
    /** 3 and up lay out their packets in another way, which isn't read. */
    private var layout = 2

    fun read(half: FloatArray): Int {
        val b = BooleanArray(BITS) { half[2 * it + 1] > half[2 * it] }
        nibbles(b, 16, 7)?.let(::about)
        for (from in intArrayOf(72, 176)) { count++; nibbles(b, from, 13)?.let(::packet) }
        return 0
    }

    private fun about(n: IntArray) {
        if (n[0] !in 0xa..0xd || n[1] != 0xc || n[6] > 1) return
        val v = (n[2] shl 12) or (n[3] shl 8) or (n[4] shl 4) or n[5]; val i = n[6]
        if (halves[i] == v) { sure[i] = v; model = if (n[0] == 0xa) "GRAW DFM-09" else if (n[0] == 0xb) "GRAW DFM-17" else "GRAW DFM" }
        halves[i] = v
    }

    private fun packet(n: IntArray) {
        fun bits(from: Int, many: Int): Int { var v = 0; for (i in from until from + many) v = (v shl 4) or n[i]; return v }
        when (val id = n[12]) {
            0 -> layout = bits(4, 2)
            in 2..4 -> {
                packets[id] = Kept(bits(0, 8), bits(8, 4), count)
                val la = packets[2] ?: return; val lo = packets[3] ?: return; val up = packets[4] ?: return
                if (id != 4 || layout != 2 || count - la.at > 5 || count - lo.at > 5) return
                val lat = la.value / 1e7; val lon = lo.value / 1e7; val m = up.value / 100.0; val climb = up.second.toShort() / 100.0
                if (abs(lat) > 90 || abs(lon) > 180 || lat == 0.0 && lon == 0.0 || m !in -500.0..50_000.0 || lo.second > 36_000 || abs(climb) > 150) return
                found(BalloonFix(model, sure[0]?.let { h -> sure[1]?.let { "${(h shl 16) or it}" } }, lat, lon, m, climb, la.second.toShort() / 100.0, lo.second / 100.0))
            }
        }
    }

    companion object {
        const val BITS = 280; const val HEADER = "10011010100110010101101001010101"
        private val SHOWS = intArrayOf(7, 11, 13, 14, 8, 4, 2, 1)
        /** [n] groups of four bits, each sent with four check bits, all mixed so that a short disturbance hits each group once. Null when one can't be repaired, or too many had to be. */
        internal fun nibbles(b: BooleanArray, from: Int, n: Int): IntArray? {
            var wrong = 0
            val r = IntArray(n) { i ->
                var shows = 0; var v = 0
                for (k in 0..7) if (b[from + n * k + i]) { shows = shows xor SHOWS[k]; if (k < 4) v = v or (8 shr k) }
                if (shows != 0) { wrong++; val k = SHOWS.indexOf(shows); if (k < 0) return null; if (k < 4) v = v xor (8 shr k) }
                v
            }
            return r.takeIf { wrong <= n / 3 }
        }
    }
}

/** Listens for both kinds of balloon at [hz] from the receiver's frequency, in samples taken at [SDR_RATE]. */
internal class BalloonChannel(val hz: Int, private val found: (BalloonFix) -> Unit) {
    private val turnRe = cos(2 * PI * hz / SDR_RATE); private val turnIm = -sin(2 * PI * hz / SDR_RATE); private var c = 1.0; private var s = 0.0
    private val x = FloatArray(SDR_BLOCK); private val y = FloatArray(SDR_BLOCK)
    private val aRe = Decimator(WIDE, 8); private val aIm = Decimator(WIDE, 8); private val bRe = Decimator(NARROW, 4); private val bIm = Decimator(NARROW, 4)
    private var lastRe = 0f; private var lastIm = 0f
    private val rs41 = ToneReader(4800.0, SDR_RATE / 32, Rs41.HEADER, Rs41.SHORT * 8, Rs41.LONG * 8) { b -> Rs41.read(BooleanArray(b.size) { b[it] > 0 }, found) }
    private val dfm = Dfm(found).let { d -> ToneReader(2500.0, SDR_RATE / 32, Dfm.HEADER, 2 * Dfm.BITS, 2 * Dfm.BITS, d::read) }

    /** [n] samples, at most [SDR_BLOCK]. */
    fun process(re: FloatArray, im: FloatArray, n: Int) {
        for (i in 0 until n) { x[i] = (re[i] * c - im[i] * s).toFloat(); y[i] = (re[i] * s + im[i] * c).toFloat(); val t = c * turnRe - s * turnIm; s = c * turnIm + s * turnRe; c = t }
        val size = hypot(c, s); c /= size; s /= size
        aRe.run(x, n, x); aIm.run(y, n, y); bRe.run(x, n / 8, x); bIm.run(y, n / 8, y); val m = n / 32
        for (i in 0 until m) { val r = x[i]; val j = y[i]; x[i] = atan2(j * lastRe - r * lastIm, r * lastRe + j * lastIm); lastRe = r; lastIm = j }
        rs41.process(x, m); dfm.process(x, m)
    }

    private companion object { val WIDE = lowPass(40, 60.0 / 1024); val NARROW = lowPass(64, 7.5 / 128) }
}

/** Goes through the balloon frequencies, listens where there is a signal, and stays where there is a balloon. [tune] sets the receiver. Used from one thread, except [others]. */
class BalloonSearch(private val tune: (Long) -> Unit, private val found: (BalloonFix, Long) -> Unit) {
    private var hop = -1; private var waited = 0; private var quiet = 0; private var limit = 0
    private val power = DoubleArray(FFT); private var channels = emptyList<BalloonChannel>()
    private val re = FloatArray(SDR_BLOCK); private val im = FloatArray(SDR_BLOCK); private val fr = FloatArray(FFT); private val fi = FloatArray(FFT)
    private val fft = Fft(FFT); private val window = FloatArray(FFT) { (0.5 - 0.5 * cos(2 * PI * it / FFT)).toFloat() }
    /** The middle of what is being searched, or null while staying with a balloon. */
    @Volatile var searching: Long? = null; private set
    @Volatile private var leave = false
    init { next() }

    /** Stops following this balloon and looks for others. */
    fun others() { leave = true }

    private fun next() { leave = false; hop = (hop + 1) % HOPS; waited = 0; channels = emptyList(); power.fill(0.0); searching = middle(); tune(middle()) }
    private fun middle() = FIRST + hop * STEP

    /** [iq] holds [SDR_BLOCK] pairs of unsigned bytes. */
    fun process(iq: ByteArray) {
        if (leave) return next()
        // Samples from before the change are still coming in.
        if (++waited <= SdrScan.SETTLE) return
        for (i in 0 until SDR_BLOCK) { re[i] = ((iq[2 * i].toInt() and 255) - 127.4f) / 128f; im[i] = ((iq[2 * i + 1].toInt() and 255) - 127.4f) / 128f }
        if (waited <= SdrScan.SETTLE + LOOKS) {
            for (at in 0 until SDR_BLOCK step FFT) {
                for (i in 0 until FFT) { fr[i] = re[at + i] * window[i]; fi[i] = im[at + i] * window[i] }
                fft.run(fr, fi); for (i in 0 until FFT) { val k = (i + FFT / 2) and (FFT - 1); power[k] += (fr[i] * fr[i] + fi[i] * fi[i]).toDouble() }
            }
            if (waited < SdrScan.SETTLE + LOOKS) return
            val mid = middle(); channels = signals(power).map { hz -> BalloonChannel(hz) { f -> quiet = 0; limit = STAY; searching = null; found(f, mid + hz) } }
            quiet = 0; limit = LISTEN
            if (channels.isEmpty()) next()
            return
        }
        for (c in channels) c.process(re, im, SDR_BLOCK)
        if (++quiet > limit) next()
    }

    companion object {
        private const val FFT = 2048
        /** Sits between the 10 kHz steps balloons use, so none falls on the receiver's own center spike. */
        internal const val FIRST = 400_465_000L; internal const val STEP = 900_000L; internal const val HOPS = 7
        private const val LOOKS = 8
        /** About 3 seconds: a frame comes every second at most. And about 30 seconds after the last one. */
        private const val LISTEN = 95; private const val STAY = 940
        private const val MOST = 6

        /** The strongest signals about as wide as a balloon's, in Hz from the middle. */
        internal fun signals(power: DoubleArray): List<Int> {
            val hz = SDR_RATE / FFT; val half = 8
            val even = DoubleArray(FFT) { i -> var v = 0.0; for (k in maxOf(0, i - half)..minOf(FFT - 1, i + half)) v += power[k]; v }
            val edge = FFT / 2 - 456_000 / hz; val list = ArrayList<Pair<Int, Double>>()
            for (i in edge..FFT - edge) {
                if (abs(i - FFT / 2) < half + 4) continue
                // What is usual around it: the receiver isn't equally sensitive everywhere.
                val around = (-15..15).map { even[(i + it * 10).coerceIn(edge - half, FFT - edge + half)] }.sorted()[15]
                val over = even[i] / around
                if (over > 1.4) list += i to over
            }
            val picked = ArrayList<Int>()
            for ((i, _) in list.sortedByDescending { it.second }) if (picked.size < MOST && picked.none { abs(it - i) < 24 }) picked += i
            return picked.map { i ->
                val r = i - 12..i + 12; val low = r.minOf { power[it] }; val all = r.sumOf { power[it] - low }
                ((r.sumOf { (power[it] - low) * it } / all - FFT / 2) * hz).toInt()
            }
        }
    }
}
