package com.eastmanlabs.hamcompanion.sdr

import com.eastmanlabs.hamcompanion.geo.distanceMiles
import com.eastmanlabs.hamcompanion.map.Ship
import com.eastmanlabs.hamcompanion.map.ShipKind
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

// Ship positions sent on two marine channels (AIS). Written from the public format, ITU-R M.1371.
/** Channels A and B, 161.975 and 162.025 MHz. */
private val AIS_CHANNELS = longArrayOf(161_975_000, 162_025_000)
/** The receiver is tuned to one side of both, so that neither falls on its center spike or on the other's mirror image. */
const val AIS_TUNED = 161_950_000L

/** Samples a second in one channel: 6 2/3 for each bit. */
private const val RATE = SDR_RATE / 16
private const val BIT = RATE / 9600.0
/** Every message starts with alternating bits and a flag. The last 16 of the alternating ones and the flag are looked for. */
private const val START = 24
/** The longest message fills five time slots. */
private const val LONGEST = 1280

/** The frequency pulse of one bit [t] bits from its middle: a square one evened out by the sender's filter (BT 0.4). They add up to 1. */
private fun pulse(t: Double): Double {
    val s = sqrt(kotlin.math.ln(2.0)) / (2 * PI * 0.4)
    fun edge(x: Double): Double { val z = 1 / (1 + 0.2316419 * abs(x)); val d = 0.3989423 * exp(-x * x / 2) * z * (0.3193815 + z * (-0.3565638 + z * (1.781478 + z * (-1.821256 + z * 1.330274)))); return if (x > 0) 1 - d else d }
    return edge((t + 0.5) / s) - edge((t - 0.5) / s)
}

/** Tone for each bit as sent: a 0 changes it, a 1 doesn't. */
internal fun aisTones(bits: List<Boolean>): IntArray { var now = 1; return IntArray(bits.size) { if (!bits[it]) now = -now; now } }

/** Turn of the signal, in quarter turns a bit, [t] bits after the start of [tones]. */
internal fun aisTurn(tones: IntArray, t: Double): Double { var v = 0.0; for (i in maxOf(0, floor(t).toInt() - 2)..minOf(tones.size - 1, floor(t).toInt() + 2)) v += tones[i] * pulse(t - i - 0.5); return v }

/** The start pattern: how fast the signal turns, and the signal itself, at each sample. */
private object Start {
    val n = (START * BIT).roundToInt()
    val turn = FloatArray(n); val re = FloatArray(n); val im = FloatArray(n)
    /** How far the pattern turns in all, its average turn for each sample, and its last tone. */
    val total: Double; val mean: Double; val lastTone: Int
    init {
        // Four bits more in front, because a bit reaches into the ones beside it.
        val tones = aisTones(List(START + 4) { i -> if (i < 20) i % 2 == 1 else i != 20 && i != 27 }); var p = 0.0
        for (i in 0 until n + 20) {
            val v = aisTurn(tones, 4 + i / BIT) * PI / 2 / BIT; p += v / 2
            if (i < n) { turn[i] = v.toFloat(); re[i] = cos(p).toFloat(); im[i] = sin(p).toFloat() }
            p += v / 2
        }
        total = p; mean = turn.average(); lastTone = tones.last()
        for (i in 0 until n) turn[i] -= mean.toFloat()
        val scale = 1 / sqrt(turn.fold(0f) { t, v -> t + v * v }); for (i in 0 until n) turn[i] *= scale
    }
}

/** Finds ship messages in the receiver's samples, taken at [SDR_RATE] around [AIS_TUNED]. [found] gets each one that passed its check. Used from one thread. */
class AisReceiver(private val found: (ByteArray) -> Unit) {
    private val taps = lowPass(64, 128.0 / 1024)
    private val wideRe = Decimator(taps, 4); private val wideIm = Decimator(taps, 4)
    private var re = FloatArray(0); private var im = FloatArray(0); private var a = FloatArray(0); private var b = FloatArray(0)
    private val channels = AIS_CHANNELS.map { Channel((it - AIS_TUNED).toInt()) }

    /** [iq] holds pairs of unsigned bytes, following on from the last call. Their number must divide by 16. */
    fun process(iq: ByteArray) {
        val n = iq.size / 2
        if (re.size < n) { re = FloatArray(n); im = FloatArray(n); a = FloatArray(n / 4); b = FloatArray(n / 4) }
        for (i in 0 until n) { re[i] = ((iq[2 * i].toInt() and 255) - 127.4f) / 128f; im[i] = ((iq[2 * i + 1].toInt() and 255) - 127.4f) / 128f }
        val m = wideRe.run(re, n, a); wideIm.run(im, n, b)
        for (c in channels) c.process(a, b, m)
    }

    private inner class Channel(hz: Int) {
        // Both channels go round a whole number of times in 256 samples.
        private val c = FloatArray(256) { cos(2 * PI * hz * it / (4.0 * RATE)).toFloat() }; private val s = FloatArray(256) { -sin(2 * PI * hz * it / (4.0 * RATE)).toFloat() }
        private var turned = 0
        private val narrow = lowPass(97, 7.0 / 256)
        private val narrowRe = Decimator(narrow, 4); private val narrowIm = Decimator(narrow, 4)
        private val even = Decimator(lowPass(11, 5.0 / 64), 1)
        private var x = FloatArray(0); private var y = FloatArray(0)
        /** The channel's signal and how fast it turns; the first [KEEP] samples are from before. [first] is the number of the first one. */
        private var r = FloatArray(KEEP); private var j = FloatArray(KEEP); private var speed = FloatArray(KEEP); private var step = FloatArray(0)
        private var first = -KEEP.toLong()
        private val like = FloatArray(3); private var lastRe = 0f; private var lastIm = 0f
        private val readers = ArrayList<Reader>()
        private var lastAt = 0L; private var last = ByteArray(0)

        fun process(a: FloatArray, b: FloatArray, n: Int) {
            val m = n / 4
            if (x.size < n) { x = FloatArray(n); y = FloatArray(n); step = FloatArray(m); r = r.copyOf(KEEP + m); j = j.copyOf(KEEP + m); speed = speed.copyOf(KEEP + m) }
            for (i in 0 until n) { val k = turned; turned = (turned + 1) and 255; x[i] = a[i] * c[k] - b[i] * s[k]; y[i] = a[i] * s[k] + b[i] * c[k] }
            narrowRe.run(x, n, x); narrowIm.run(y, n, y)
            System.arraycopy(x, 0, r, KEEP, m); System.arraycopy(y, 0, j, KEEP, m)
            for (i in 0 until m) { step[i] = atan2(y[i] * lastRe - x[i] * lastIm, x[i] * lastRe + y[i] * lastIm); lastRe = x[i]; lastIm = y[i] }
            even.run(step, m, step); System.arraycopy(step, 0, speed, KEEP, m)
            // The last few samples wait for the next call: a start is looked at from both sides.
            for (i in KEEP - AHEAD until KEEP + m - AHEAD) look(i)
            readers.removeAll { it.read(KEEP + m) }
            System.arraycopy(r, m, r, 0, KEEP); System.arraycopy(j, m, j, 0, KEEP); System.arraycopy(speed, m, speed, 0, KEEP); first += m
        }

        /** Is sample [i] the end of a start pattern? Compares how the signal turns, whatever its strength and small errors in frequency. */
        private fun look(i: Int) {
            val at = i - Start.n + 1; var sum = 0f; var power = 0f; var dot = 0f
            for (k in 0 until Start.n) { val v = speed[at + k + LATE]; sum += v; power += v * v; dot += v * Start.turn[k] }
            val spread = power - sum * sum / Start.n
            like[0] = like[1]; like[1] = like[2]; like[2] = if (spread > 0) dot / sqrt(spread) else 0f
            if (abs(like[1]) > LIKE && abs(like[1]) >= abs(like[0]) && abs(like[1]) > abs(like[2])) begin(i - 1, sum / Start.n)
        }

        /** Works out exact time, frequency and phase of a start pattern ending near sample [i], and reads on from there. */
        private fun begin(i: Int, turning: Float) {
            var best = 0f; var bestAt = 0; var bestTurn = 0.0; var phase = 0.0; val up = if (like[1] > 0) 1 else -1; val near = turning - up * Start.mean
            val scores = HashMap<Int, Float>()
            for (late in -3..3) {
                val at = i - Start.n + 1 + late; var most = 0f
                for (q in -8..8) {
                    val w = near + q * 2 * PI * 60 / RATE; val cw = cos(w).toFloat(); val sw = sin(w).toFloat(); var c = 1f; var s = 0f; var p = 0f; var o = 0f
                    for (k in 0 until Start.n) {
                        val tr = Start.re[k]; val ti = Start.im[k] * up; val hr = tr * c - ti * s; val hi = tr * s + ti * c // what is expected
                        p += r[at + k] * hr + j[at + k] * hi; o += j[at + k] * hr - r[at + k] * hi
                        val t = c * cw - s * sw; s = c * sw + s * cw; c = t
                    }
                    val v = hypot(p, o); if (v > most) most = v
                    if (v > best) { best = v; bestAt = at; bestTurn = w; phase = atan2(o, p).toDouble() }
                }
                scores[at] = most
            }
            var power = 0f; for (k in 0 until Start.n) power += r[bestAt + k] * r[bestAt + k] + j[bestAt + k] * j[bestAt + k]
            if (best < SURE * sqrt(power * Start.n)) return
            // Between samples: the top of a curve through the best three.
            val before = scores[bestAt - 1] ?: best; val after = scores[bestAt + 1] ?: best; val bend = before - 2 * best + after
            val part = if (bend < 0) (0.5 * (before - after) / bend).coerceIn(-0.5, 0.5) else 0.0
            val long = Start.n + part
            readers += Reader(first + bestAt + long, phase + bestTurn * long + up * Start.total, bestTurn * BIT, up * Start.lastTone)
        }

        /**
         * Reads bits from the end of a start pattern. At the end of each bit the signal has turned a quarter one way or the other since the one before,
         * so the two sides of one axis tell the bits apart, and the axis itself turns by a quarter each time.
         */
        private inner class Reader(private val from: Double, private var phase: Double, private var turn: Double, tone: Int) {
            private var n = 1; private var side1 = 1; private var side2 = tone
            private val frame = ByteArray(LONGEST / 8 + 1); private var bits = 0; private var ones = 0
            init { phase += turn }

            /** Reads as far as samples reach, up to [end] in the buffer. True when done. */
            fun read(end: Int): Boolean {
                while (true) {
                    val at = from + n * BIT - first
                    if (at + BIT + 1 >= end) return false
                    var p = 0.0; var q = 0.0
                    for (k in maxOf(0, ceil(at - BIT).toInt())..floor(at + BIT).toInt()) { val h = cos((k - at) * PI / 2 / BIT); p += r[k] * h; q += j[k] * h }
                    val angle = phase + n * PI / 2; val co = cos(angle); val si = sin(angle)
                    val along = p * co + q * si; val across = q * co - p * si
                    val now = if (along >= 0) 1 else -1
                    // Follows small errors in phase and frequency.
                    val off = (across * now / maxOf(hypot(p, q), 1e-9)).coerceIn(-0.7, 0.7)
                    phase += turn + 0.12 * off; turn += 0.004 * off
                    val one = now == side2 // the same tone twice
                    side2 = side1; side1 = now; n++
                    if (bit(one)) return true
                }
            }

            private fun bit(one: Boolean): Boolean {
                if (one) { if (++ones > 6) return true; put(true); return bits > LONGEST }
                val run = ones; ones = 0
                if (run == 6) { end(); return true }
                if (run != 5) put(false)
                return bits > LONGEST
            }

            private fun put(one: Boolean) { if (one && bits <= LONGEST) frame[bits ushr 3] = (frame[bits ushr 3].toInt() or (1 shl (bits and 7))).toByte(); bits++ }

            private fun end() {
                val n = bits - 7 // the flag's first seven bits were put in too
                if (n < 8 * 14 || n and 7 != 0) return
                val size = n / 8 - 2
                if (frameCheck(frame, size) != ((frame[size].toInt() and 255) or ((frame[size + 1].toInt() and 255) shl 8))) return
                val f = frame.copyOf(size)
                if (!aisFits(f) || from - lastAt < 100 && f.contentEquals(last)) return
                last = f; lastAt = from.toLong(); found(f)
            }
        }
    }

    private companion object {
        /** Samples kept from before: enough for a start pattern and the bits around it. */
        const val KEEP = 256
        const val AHEAD = 16
        /** The evened-out turning speed runs this many samples behind the signal. */
        const val LATE = 5
        const val LIKE = 0.6f
        const val SURE = 0.6f
    }
}

private const val ANY = -1
/** Lengths in bits a message of each type can have. Together with the check this keeps noise from passing as a ship. */
internal fun aisFits(m: ByteArray): Boolean = when (bits(m, 0, 6)) {
    1, 2, 3, 4, 9, 11, 18 -> m.size == 21
    5 -> m.size == 53
    19 -> m.size == 39
    21 -> m.size in 34..45
    24 -> m.size in 20..21
    6, 7, 8, 10, 12, 13, 14, 15, 16, 17, 20, 22, 23, 25, 26, 27 -> true
    else -> false
}

private fun bits(m: ByteArray, from: Int, n: Int): Int { var v = 0; for (i in from until from + n) v = (v shl 1) or (if (i shr 3 < m.size) (m[i shr 3].toInt() shr (7 - (i and 7))) and 1 else 0); return v }
private fun signed(m: ByteArray, from: Int, n: Int): Int = bits(m, from, n) shl (32 - n) shr (32 - n)
/** Letters of six bits each; "@" ends the text. Null when there is none. */
private fun text(m: ByteArray, from: Int, letters: Int): String? =
    (0 until letters).map { bits(m, from + 6 * it, 6) }.takeWhile { it != 0 }.map { (if (it < 32) it + 64 else it).toChar() }.joinToString("").trim().ifEmpty { null }

/** Farther than anyone hears: such positions are mistakes. */
private const val FARTHEST_MILES = 400.0
/** Ships at anchor send every three minutes. */
private const val FORGET_MS = 15 * 60_000L

/** Puts messages together into ships. Safe to use from several threads. */
class Ships {
    private val all = HashMap<Int, Ship>()
    /** Where the user is, if known, to throw out impossible positions. */
    @Volatile var me: Pair<Double, Double>? = null
    /** Messages since [countAgain]. */
    @Volatile var messages = 0L; private set

    /** [m] is a message that passed its check. */
    @Synchronized fun add(m: ByteArray, now: Long) {
        messages++
        val id = bits(m, 8, 30); val old = all[id] ?: Ship(id, kindOf(id))
        fun at(lon: Int, lat: Int): Pair<Double, Double>? {
            val la = signed(m, lat, 27) / 600_000.0; val lo = signed(m, lon, 28) / 600_000.0 // 91 and 181 when it isn't known
            return if (abs(la) > 90 || abs(lo) > 180 || me?.let { distanceMiles(it.first, it.second, la, lo) > FARTHEST_MILES } == true) null else la to lo
        }
        fun Ship.placed(lon: Int, lat: Int): Ship = at(lon, lat)?.let { copy(lat = it.first, lon = it.second, heardAt = now) } ?: this
        fun Ship.moving(speed: Int, course: Int, heading: Int) = copy(knots = bits(m, speed, 10).takeIf { it < 1023 }?.let { it / 10.0 },
            course = bits(m, course, 12).takeIf { it < 3600 }?.let { it / 10.0 }, heading = if (heading == ANY) null else bits(m, heading, 9).takeIf { it < 360 })
        fun Ship.sized(from: Int) = copy(meters = (bits(m, from, 9) + bits(m, from + 9, 9)).takeIf { it > 0 } ?: meters)
        fun type(from: Int) = bits(m, from, 8).takeIf { it > 0 }
        all[id] = when (bits(m, 0, 6)) {
            1, 2, 3 -> old.placed(61, 89).moving(50, 116, 128).copy(status = bits(m, 38, 4))
            4 -> old.placed(79, 107).copy(kind = ShipKind.Shore)
            5 -> old.copy(callsign = text(m, 70, 7), name = text(m, 112, 20) ?: old.name, type = type(232) ?: old.type, destination = text(m, 302, 20)).sized(240)
            9 -> old.placed(61, 89).copy(kind = ShipKind.Aircraft, knots = bits(m, 50, 10).takeIf { it < 1023 }?.toDouble(), course = bits(m, 116, 12).takeIf { it < 3600 }?.let { it / 10.0 })
            18 -> old.placed(57, 85).moving(46, 112, 124)
            19 -> old.placed(57, 85).moving(46, 112, 124).copy(name = text(m, 143, 20) ?: old.name, type = type(263) ?: old.type).sized(271)
            21 -> old.placed(164, 192).copy(kind = ShipKind.Mark, name = text(m, 43, 20) ?: old.name)
            24 -> if (bits(m, 38, 2) == 0) old.copy(name = text(m, 40, 20) ?: old.name)
                else old.copy(type = type(40) ?: old.type, callsign = text(m, 90, 7) ?: old.callsign).let { if (id / 10_000_000 == 98) it else it.sized(132) }
            else -> return
        }.let { it.copy(lastAt = now) }
    }

    /** Everything whose position came in the last 15 minutes. */
    @Synchronized fun list(now: Long): List<Ship> {
        all.values.removeAll { now - it.lastAt > FORGET_MS }
        return all.values.filter { it.heardAt > 0 && now - it.heardAt <= FORGET_MS }.sortedBy { it.mmsi }
    }

    /** Counts messages from 0, keeping the ships known. */
    @Synchronized fun countAgain() { messages = 0 }
}

/** What sends, from how its number starts. */
private fun kindOf(mmsi: Int): ShipKind = when {
    mmsi / 10_000_000 == 0 -> ShipKind.Shore
    mmsi / 1_000_000 == 111 -> ShipKind.Aircraft
    mmsi / 10_000_000 == 99 -> ShipKind.Mark
    mmsi / 1_000_000 in intArrayOf(970, 972, 974) -> ShipKind.Distress
    else -> ShipKind.Ship
}
