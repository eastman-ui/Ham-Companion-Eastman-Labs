package com.eastmanlabs.hamcompanion.sdr

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Tones measured a second. */
internal const val SSTV_RATE = 16_000
private const val MS = SSTV_RATE / 1000
private const val BLACK = 1500f
private const val WHITE = 2300f
private const val SYNC = 1200f

internal enum class SstvColors { Gbr, Robot36, Robot72, Pd }

/**
 * How a kind of picture is sent, in milliseconds. Timings are from "Proposal for SSTV Mode Specifications" by JL Barber, N7CXI (Dayton, 2000).
 * [parts] is where each color begins in a line, and how long it lasts. [syncAt] is where the line's sync is, and [lead] what comes before the first line.
 */
internal enum class SstvMode(val label: String, val code: Int, val width: Int, val height: Int, val lineMs: Double, val syncMs: Double, val colors: SstvColors, val parts: List<Pair<Double, Double>>, val syncAt: Double = 0.0, val lead: Double = 0.0) {
    Robot36("Robot 36", 8, 320, 240, 150.0, 9.0, SstvColors.Robot36, listOf(12.0 to 88.0, 106.0 to 44.0)),
    Robot72("Robot 72", 12, 320, 240, 300.0, 9.0, SstvColors.Robot72, listOf(12.0 to 138.0, 156.0 to 69.0, 231.0 to 69.0)),
    Martin1("Martin 1", 44, 146.432), Martin2("Martin 2", 40, 73.216),
    Scottie1("Scottie 1", 60, 138.24, 9.0), Scottie2("Scottie 2", 56, 88.064, 9.0), ScottieDx("Scottie DX", 76, 345.6, 9.0),
    Pd50("PD 50", 93, 320, 256, 91.52), Pd90("PD 90", 99, 320, 256, 170.24), Pd120("PD 120", 95, 640, 496, 121.6), Pd160("PD 160", 98, 512, 400, 195.584),
    Pd180("PD 180", 96, 640, 496, 183.04), Pd240("PD 240", 97, 640, 496, 244.48), Pd290("PD 290", 94, 800, 616, 228.8);

    /** Martin: sync, then green, blue and red with a gap after each. */
    constructor(label: String, code: Int, scan: Double) : this(label, code, 320, 256, 4.862 + 4 * 0.572 + 3 * scan, 4.862, SstvColors.Gbr, List(3) { 4.862 + 0.572 + it * (scan + 0.572) to scan })
    /** Scottie: green and blue with a gap before each, then the sync, a gap and red. One more sync comes before the first line. */
    constructor(label: String, code: Int, scan: Double, sync: Double) : this(label, code, 320, 256, 3 * scan + 4.5 + sync, sync, SstvColors.Gbr,
        listOf(1.5 to scan, 3.0 + scan to scan, 4.5 + sync + 2 * scan to scan), syncAt = 3.0 + 2 * scan, lead = sync)
    /** PD: two rows at a time. Brightness of the first, both colors for the two together, brightness of the second. */
    constructor(label: String, code: Int, width: Int, height: Int, scan: Double) : this(label, code, width, height, 22.08 + 4 * scan, 20.0, SstvColors.Pd, List(4) { 22.08 + it * scan to scan })

    val rowsPerLine get() = if (colors == SstvColors.Pd) 2 else 1
    val lines get() = height / rowsPerLine
}

/** A picture as far as it has come in: [rows] of [height] so far, with colors for Android's Bitmap in [pixels]. */
class SstvPicture internal constructor(internal val mode: SstvMode) {
    val label get() = mode.label
    val width get() = mode.width
    val height get() = mode.height
    val pixels = IntArray(width * height) { 0xFF000000.toInt() }
    @Volatile var rows = 0; internal set
}

/**
 * Finds SSTV pictures in sound at [AUDIO_RATE] and draws them. [progress] is called after every line, and [done] once with the finished picture,
 * straightened with everything known by then. Used from one thread, except [reset].
 */
class SstvReceiver(private val progress: (SstvPicture) -> Unit, private val done: (SstvPicture) -> Unit) {
    // Lets the picture's tones through, 900 to 2,500 Hz, as a signal whose turning gives the tone. The minus is because Decimator runs its taps backward.
    private val low = lowPass(97, 800.0 / AUDIO_RATE)
    private val across = Decimator(FloatArray(97) { (low[it] * cos(2 * PI * 1700 * (it - 48) / AUDIO_RATE)).toFloat() }, 2)
    private val up = Decimator(FloatArray(97) { (-low[it] * sin(2 * PI * 1700 * (it - 48) / AUDIO_RATE)).toFloat() }, 2)
    private var x = FloatArray(0); private var y = FloatArray(0); private var lastX = 0f; private var lastY = 0f

    /** The last tones heard, in Hz, newest at the end, for finding a start. */
    private val recent = ShortArray(8 * SSTV_RATE); private var have = 0; private var over = 0
    /** The same averaged over each millisecond. */
    private val each = FloatArray(8_000)
    /** Milliseconds since the reset, and when the current sync-like tone began. */
    private var now = 0L; private var since = -1L
    private val syncs = ArrayList<Pair<Long, Int>>()
    private var best: Start? = null; private var quiet = 0L
    private var drawing: Drawing? = null
    @Volatile private var round = 0
    private var mine = 0

    private class Start(val mode: SstvMode, val at: Long, val off: Float, val error: Float)

    /** Forgets everything, for a new frequency. Can be called from any thread. */
    fun reset() { round++ }

    /** Takes [n] samples of sound; [n] must be even. */
    fun process(sound: FloatArray, n: Int) {
        if (mine != round) { mine = round; drawing = null; forget() }
        if (x.size < n) { x = FloatArray(n); y = FloatArray(n) }
        val k = across.run(sound, n, x); up.run(sound, n, y)
        for (i in 0 until k) {
            val turn = atan2(y[i] * lastX - x[i] * lastY, x[i] * lastX + y[i] * lastY); lastX = x[i]; lastY = y[i]
            tone((turn * (SSTV_RATE / (2 * PI)).toFloat()).coerceIn(-8_000f, 8_000f).toInt().toShort())
        }
    }

    private fun forget() { have = 0; over = 0; now = 0; since = -1; syncs.clear(); best = null; quiet = 0 }

    private fun tone(hz: Short) {
        drawing?.let { if (it.add(hz)) finish() }
        if (have == recent.size) { have -= SSTV_RATE; System.arraycopy(recent, SSTV_RATE, recent, 0, have) }
        recent[have++] = hz
        if (++over == MS) { over = 0; millisecond() }
    }

    private fun finish() { val d = drawing ?: return; drawing = null; d.straighten()?.let(done) }

    private fun millisecond() {
        var sum = 0f; for (i in have - MS until have) sum += recent[i]
        each[(now++ % each.size).toInt()] = sum / MS
        // The best match in a row of them is the real start.
        // Just after a header, its tones slid halfway along can look like one again.
        val s = if (now < quiet) null else header(); val b = best
        if (s != null && (b == null || s.error < b.error)) best = s
        else if (b != null && now - b.at > 12) { best = null; quiet = now + 300; begin(b) }
        else if (drawing == null && b == null) missedStart()?.let(::begin)
    }

    private fun begin(s: Start) {
        finish(); syncs.clear(); since = -1
        val back = ((now - s.at) * MS).toInt() - (s.mode.lead * MS).toInt()
        val d = Drawing(s.mode, s.off); drawing = d
        // Starts a little early, so the first line's sync can be looked for on both sides.
        val from = maxOf(0, have - back - BEFORE); d.at0(have - back - from)
        for (i in from until have) d.add(recent[i])
    }

    private fun mean(from: Long, to: Long): Float { var s = 0f; for (t in from until to) s += each[(t % each.size).toInt()]; return s / (to - from) }

    /** Whether a picture's header ends now: a long 1900 Hz tone, then ten 30 ms tones that say how it is sent. */
    private fun header(): Start? {
        if (now < 600) return null
        val first = now - 300
        fun bit(i: Int) = mean(first + 30 * i + 5, first + 30 * i + 25)
        // A receiver a little off frequency in sideband moves every tone by the same amount.
        val off = mean(first - 250, first - 10) - 1900; if (abs(off) > 150) return null
        val start = abs(bit(0) - off - SYNC); if (start > 60) return null
        val stop = abs(bit(9) - off - SYNC); if (stop > 60) return null
        var code = 0; var ones = 0; var error = start + stop
        for (i in 0 until 8) {
            val v = bit(i + 1) - off - SYNC; if (abs(v) !in 40f..170f) return null
            if (v < 0) { ones++; if (i < 7) code = code or (1 shl i) }
            error += abs(abs(v) - 100)
        }
        if (ones % 2 != 0) return null
        // A steady tone, not noise that happens to average out.
        for (t in 1..5) if (abs(mean(first - 40L * t - 40, first - 40L * t) - off - 1900) > 90) return null
        return SstvMode.entries.firstOrNull { it.code == code }?.let { Start(it, now, off, error) }
    }

    /** Five syncs in a row at a mode's own spacing also give it away, when the header was missed. */
    private fun missedStart(): Start? {
        val v = each[((now - 1) % each.size).toInt()]
        if (abs(v - SYNC) < 90) { if (since < 0) since = now - 1; return null }
        val from = since; since = -1; if (from < 0) return null
        val long = (now - 1 - from).toInt(); if (long < 4) return null
        syncs += from to long; syncs.removeAll { now - it.first > 7_000 }
        fun near(t: Double, m: SstvMode) = syncs.any { abs(it.first - t) <= 1.5 && abs(it.second - m.syncMs) <= 2 }
        val m = SstvMode.entries.firstOrNull { m -> now > 4 * m.lineMs + 50 && (0..4).all { near(from - it * m.lineMs, m) } && (0..3).none { near(from - (it + 0.5) * m.lineMs, m) } } ?: return null
        var at = from - 4 * m.lineMs - m.syncAt; if (at < now - have / MS + 10) at += m.lineMs
        // Even and odd lines of Robot 36 carry different colors, and a tone between them says which.
        if (m == SstvMode.Robot36 && mean((at + 101).toLong(), (at + 104).toLong()) > 1900) at += m.lineMs
        return Start(m, (at - m.lead).roundToInt().toLong(), 0f, 0f)
    }

    /** Turns tones into rows, line by line, while following the sender's clock. */
    private inner class Drawing(private val mode: SstvMode, private val off: Float) {
        private val nominal = mode.lineMs * MS
        private val kept = ShortArray((BEFORE * 2 + (mode.lines + 1) * nominal * 1.002).toInt()); private var n = 0
        private val picture = SstvPicture(mode)
        private var line = 0
        /** Where line 0 begins, and how long a line really is, in samples. */
        private var start = 0.0; private var length = nominal
        private val seen = ArrayList<Pair<Int, Int>>()
        private val a = FloatArray(mode.width); private val b = FloatArray(mode.width); private val c = FloatArray(mode.width); private val d = FloatArray(mode.width)

        fun at0(i: Int) { start = i.toDouble() }

        /** True when the picture is over. */
        fun add(hz: Short): Boolean {
            if (n == kept.size) return true
            kept[n++] = hz
            if (n < start + (line + 1) * length + REACH) return false
            findSync(line); fit(); draw(line); line++
            picture.rows = line * mode.rowsPerLine; progress(picture)
            // Gone for ten seconds: the sender stopped or can't be heard any more.
            val span = (10_000 / mode.lineMs).toInt().coerceAtLeast(8)
            return line == mode.lines || (line >= span && !present(line - span until line))
        }

        /** Looks for line [l]'s sync around where it should be. */
        private fun findSync(l: Int) {
            val size = (mode.syncMs * MS).roundToInt(); val at = (start + l * length + mode.syncAt * MS).roundToInt()
            val from = maxOf(0, at - REACH); val to = minOf(n - size, at + REACH); if (to <= from) return
            var sum = 0f; for (i in from until from + size) sum += like(i)
            var top = sum; var where = from
            for (i in from + 1..to) { sum += like(i + size - 1) - like(i - 1); if (sum > top) { top = sum; where = i } }
            if (top / size > 0.4f) seen += l to where
        }
        /** Whether [lines] have their syncs where the fit puts them. Taken together, they show through much more noise than one does. */
        private fun present(lines: IntRange): Boolean {
            val size = (mode.syncMs * MS).roundToInt(); var sum = 0f; var k = 0
            for (l in lines) { val at = (start + l * length + mode.syncAt * MS).roundToInt(); for (i in maxOf(0, at) until minOf(n, at + size)) { sum += like(i); k++ } }
            return k > 0 && sum / k > 0.3f
        }
        /** How much a tone is like a sync, 0 to 1. */
        private fun like(i: Int) = maxOf(0f, 1 - abs(kept[i] - off - SYNC) / 200)

        /** The start and line length that most syncs agree on, so noise and fading don't bend the picture. */
        private fun fit() {
            if (seen.size < 4) return
            var top = 0; var from = 0.0; var ppm = 0; val left = DoubleArray(seen.size)
            // Small errors first: with few lines, many fit equally well.
            for (step in 0..100) for (e in if (step == 0) intArrayOf(0) else intArrayOf(step * 10, -step * 10)) {
                val len = nominal * (1 + e / 1e6)
                for (i in left.indices) left[i] = seen[i].second - seen[i].first * len
                left.sort(); var j = 0
                for (i in left.indices) { while (left[i] - left[j] > MS) j++; if (i - j + 1 > top) { top = i - j + 1; from = left[j]; ppm = e } }
            }
            if (top < 4) return
            var len = nominal * (1 + ppm / 1e6)
            val good = seen.filter { val r = it.second - it.first * len; r >= from - 1 && r <= from + MS + 1 }
            val ml = good.sumOf { it.first.toDouble() } / good.size; val mp = good.sumOf { it.second.toDouble() } / good.size
            if (good.size >= 12) len = (good.sumOf { (it.first - ml) * (it.second - mp) } / good.sumOf { (it.first - ml) * (it.first - ml) }).coerceIn(nominal * 0.998, nominal * 1.002)
            length = len; start = mp - ml * len - mode.syncAt * MS
        }

        /** Reads one color of line [l] into [into], 0 to 255. */
        private fun read(l: Int, part: Pair<Double, Double>, into: FloatArray) {
            val scale = length / mode.lineMs; val from = start + l * length + part.first * scale; val each = part.second * scale / into.size
            // At least three samples a point, which keeps the noise down.
            val half = maxOf(each, 3.0) / 2
            for (i in into.indices) {
                // Tones take almost a millisecond to change, so the very ends would show some of what comes before and after.
                val mid = (from + (i + 0.5) * each).coerceIn(from + EDGE, from + part.second * scale - EDGE); var s = 0f; var k = 0
                for (j in (mid - half).roundToInt() until (mid + half).roundToInt()) if (j in 0 until n) { s += (kept[j] - off).coerceIn(BLACK, WHITE); k++ }
                into[i] = if (k == 0) 0f else (s / k - BLACK) * 255 / (WHITE - BLACK)
            }
        }

        private fun draw(l: Int) {
            val p = mode.parts
            when (mode.colors) {
                SstvColors.Gbr -> { read(l, p[0], b); read(l, p[1], c); read(l, p[2], a); row(l) { rgb(a[it], b[it], c[it]) } }
                SstvColors.Robot72 -> { read(l, p[0], a); read(l, p[1], b); read(l, p[2], c); row(l) { yuv(a[it], b[it], c[it]) } }
                // Two lines share their colors: red comes with the even one, blue with the odd one.
                SstvColors.Robot36 -> {
                    read(l, p[0], a); read(l, p[1], if (l % 2 == 0) b else c); if (l == 0) c.fill(128f)
                    if (l % 2 == 1) { read(l - 1, p[0], d); row(l - 1) { yuv(d[it], b[it], c[it]) } }
                    row(l) { yuv(a[it], b[it], c[it]) }
                }
                SstvColors.Pd -> { read(l, p[0], a); read(l, p[1], b); read(l, p[2], c); read(l, p[3], d); row(2 * l) { yuv(a[it], b[it], c[it]) }; row(2 * l + 1) { yuv(d[it], b[it], c[it]) } }
            }
        }
        private inline fun row(r: Int, color: (Int) -> Int) { for (i in 0 until mode.width) picture.pixels[r * mode.width + i] = color(i) }

        /** Draws it all again with the final fit. Null when there was too little to keep. */
        fun straighten(): SstvPicture? {
            if (seen.size < 8) return null
            // What came in after the last syncs is noise.
            val some = maxOf(4, (1_000 / mode.lineMs).toInt())
            fit(); var last = (line - 1 downTo 0).firstOrNull { present(maxOf(0, it - some + 1)..it) } ?: return null
            if (last < mode.lines - 1) while (last > 0 && !present(last..last)) last--
            if (last * 10 < mode.lines) return null
            picture.pixels.fill(0xFF000000.toInt())
            for (l in 0..last) draw(l)
            picture.rows = (last + 1) * mode.rowsPerLine
            return picture
        }
    }
    private companion object {
        /** A sync is looked for this far to each side. */
        const val REACH = 6 * MS
        const val BEFORE = 20 * MS
        const val EDGE = MS
    }
}

private fun byte(v: Float) = v.roundToInt().coerceIn(0, 255)
private fun rgb(r: Float, g: Float, b: Float) = (0xFF shl 24) or (byte(r) shl 16) or (byte(g) shl 8) or byte(b)
/** Brightness and two color differences, as Robot and PD send them. */
private fun yuv(y: Float, ry: Float, by: Float): Int {
    val l = 298.082f * (y - 16); val r = ry - 128; val b = by - 128
    return rgb((l + 408.583f * r) / 256, (l - 100.291f * b - 208.12f * r) / 256, (l + 516.411f * b) / 256)
}
