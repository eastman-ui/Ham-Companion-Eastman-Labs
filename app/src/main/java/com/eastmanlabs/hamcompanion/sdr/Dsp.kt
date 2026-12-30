package com.eastmanlabs.hamcompanion.sdr

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.sin

/** Samples a second asked of the receiver. */
const val SDR_RATE = 1_024_000
/** The receiver is tuned this far below the wanted frequency, which keeps its own center spike out of the picture and the sound. */
const val SDR_OFFSET = SDR_RATE / 4
const val AUDIO_RATE = 32_000
/** Samples handled at a time: 32 ms. */
const val SDR_BLOCK = 32_768
private const val FFT = 2048
private const val BIN_HZ = SDR_RATE / FFT
/** The picture reaches this far to each side of the tuned frequency. */
const val SPAN_HZ = 240_000
/** Bins in one line of the picture. */
const val SPAN_BINS = 2 * SPAN_HZ / BIN_HZ

/** [middleHz] is how far above the tuned frequency the signal's middle is: single sideband (the upper one) lies wholly above it. */
enum class SdrMode(val label: String, val widthHz: Int, val stepHz: Int, val middleHz: Int = 0) {
    Fm("FM", 16_000, 5_000), Am("AM", 10_000, 25_000), Ssb("SSB", 3_000, 500, 1_500), Broadcast("Broadcast", 180_000, 100_000);
    /** Squelch suits steady signals; weak sideband voices would be chopped up. */
    val squelched get() = this == Fm || this == Am
}

/** Where hams use sideband, FT8 included. */
internal val SIDEBAND = listOf(24_890_000L..24_990_000L, 28_000_000L..29_000_000L, 50_000_000L..50_500_000L, 144_000_000L..144_300_000L, 222_000_000L..222_150_000L, 432_000_000L..432_400_000L)

/** What most people want to hear at a frequency: broadcast FM, aircraft AM, ham sideband, or two-way FM. */
fun modeFor(hz: Long): SdrMode = when (hz) {
    in 87_500_000L..108_000_000L -> SdrMode.Broadcast
    in 108_000_001L..136_999_999L -> SdrMode.Am
    else -> if (SIDEBAND.any { hz in it }) SdrMode.Ssb else SdrMode.Fm
}

/** How far apart channels usually are at [hz]. */
fun stepAt(hz: Long, mode: SdrMode): Int = if (mode == SdrMode.Fm && hz in 462_550_000L..467_725_000L) 12_500 else mode.stepHz

/** Low-pass filter taps (Hamming window), adding up to 1. [cut] is a fraction of the sample rate. */
internal fun lowPass(taps: Int, cut: Double): FloatArray {
    val h = DoubleArray(taps) { i ->
        val x = i - (taps - 1) / 2.0
        (if (abs(x) < 1e-9) 2 * cut else sin(2 * PI * cut * x) / (PI * x)) * (0.54 - 0.46 * cos(2 * PI * i / (taps - 1)))
    }
    val sum = h.sum()
    return FloatArray(taps) { (h[it] / sum).toFloat() }
}

/** Filters a stream and keeps one sample in [by]. Block lengths must divide by [by]. */
internal class Decimator(private val taps: FloatArray, private val by: Int) {
    private val keep = taps.size - 1
    private var buf = FloatArray(0)

    fun run(x: FloatArray, n: Int, out: FloatArray): Int {
        if (buf.size < keep + n) buf = buf.copyOf(keep + n)
        System.arraycopy(x, 0, buf, keep, n)
        var k = 0; var i = 0
        while (i < n) {
            var sum = 0f
            for (t in taps.indices) sum += buf[i + t] * taps[t]
            out[k++] = sum; i += by
        }
        System.arraycopy(buf, n, buf, 0, keep)
        return k
    }
}

/** In-place FFT, for sizes that are powers of two. */
internal class Fft(private val n: Int) {
    private val c = FloatArray(n / 2) { cos(2 * PI * it / n).toFloat() }
    private val s = FloatArray(n / 2) { -sin(2 * PI * it / n).toFloat() }

    fun run(re: FloatArray, im: FloatArray) {
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j or bit
            if (i < j) { val a = re[i]; re[i] = re[j]; re[j] = a; val b = im[i]; im[i] = im[j]; im[j] = b }
        }
        var len = 2
        while (len <= n) {
            val half = len / 2; val step = n / len
            for (start in 0 until n step len) for (k in 0 until half) {
                val a = start + k; val b = a + half; val wr = c[k * step]; val wi = s[k * step]
                val tr = re[b] * wr - im[b] * wi; val ti = re[b] * wi + im[b] * wr
                re[b] = re[a] - tr; im[b] = im[a] - ti; re[a] += tr; im[a] += ti
            }
            len *= 2
        }
    }
}

/** One block worked out: sound, the picture line in dB above the noise, and how strong the tuned signal is. */
class SdrBlock(val audio: FloatArray, val line: FloatArray, val signalDb: Float, val open: Boolean)

/** Turns the receiver's raw samples into sound and a picture. Used from one thread. */
class SdrReceiver {
    @Volatile var mode = SdrMode.Fm
    /** How far above the noise a signal must be to be heard; 0 lets everything through. */
    @Volatile var squelchDb = 0f
    /** Off saves work when nobody is looking; the signal strength is then 0. */
    var picture = true
    /** Gets the plain sound of an FM channel whatever the squelch, and how many samples there are. */
    var plain: ((FloatArray, Int) -> Unit)? = null
    /** Gets the sound of a sideband channel before its loudness is evened out. */
    var sideband: ((FloatArray, Int) -> Unit)? = null

    private val re = FloatArray(SDR_BLOCK); private val im = FloatArray(SDR_BLOCK)
    private val wideTaps = lowPass(64, 128.0 / 1024)
    private val wideRe = Decimator(wideTaps, 4); private val wideIm = Decimator(wideTaps, 4)
    private val narrowTaps = lowPass(56, 14.0 / 256)
    private val narrowRe = Decimator(narrowTaps, 8); private val narrowIm = Decimator(narrowTaps, 8)
    private var channelFor: SdrMode? = null
    private lateinit var channelRe: Decimator; private lateinit var channelIm: Decimator
    private val music = Decimator(lowPass(64, 14.0 / 256), 8)
    private val a = FloatArray(SDR_BLOCK / 4); private val b = FloatArray(SDR_BLOCK / 4)
    private val c = FloatArray(SDR_BLOCK / 32); private val d = FloatArray(SDR_BLOCK / 32)
    private var lastRe = 0f; private var lastIm = 0f
    private var soft = 0f; private var hpIn = 0f; private var hpOut = 0f; private var hp2In = 0f; private var hp2Out = 0f; private var carrier = 0f
    private var peak = 0f; private var gate = 0f; private var hang = 0

    private val fft = Fft(FFT)
    private val window = FloatArray(FFT) { (0.5 - 0.5 * cos(2 * PI * it / FFT)).toFloat() }
    private val fr = FloatArray(FFT); private val fi = FloatArray(FFT)
    private val power = FloatArray(SPAN_BINS)

    /** [iq] holds [SDR_BLOCK] pairs of unsigned bytes, as the receiver sends them. */
    fun process(iq: ByteArray): SdrBlock {
        for (i in 0 until SDR_BLOCK) { re[i] = ((iq[2 * i].toInt() and 255) - 127.4f) / 128f; im[i] = ((iq[2 * i + 1].toInt() and 255) - 127.4f) / 128f }
        val m = mode
        val line = FloatArray(SPAN_BINS)
        val signal = if (picture) picture(m, line) else 0f
        // Move the wanted signal from a quarter of the sample rate to zero.
        for (i in 0 until SDR_BLOCK) when (i and 3) {
            1 -> { val t = re[i]; re[i] = im[i]; im[i] = -t }
            2 -> { re[i] = -re[i]; im[i] = -im[i] }
            3 -> { val t = re[i]; re[i] = -im[i]; im[i] = t }
        }
        val n = wideRe.run(re, SDR_BLOCK, a); wideIm.run(im, SDR_BLOCK, b)
        val audio = FloatArray(SDR_BLOCK / 32)
        if (m == SdrMode.Broadcast) {
            phaseSteps(a, b, n, 1 / 1.84f)
            music.run(a, n, audio)
            val k = 1 - exp(-1.0 / (AUDIO_RATE * 75e-6)).toFloat()
            for (i in audio.indices) { soft += k * (audio[i] - soft); audio[i] = soft * 0.8f }
        } else {
            val q = narrowRe.run(a, n, c); narrowIm.run(b, n, d)
            if (channelFor != m && m == SdrMode.Ssb) {
                // Lets through 100 to 3,100 Hz above the tuned frequency, and nothing below it.
                val t = lowPass(255, 1_500.0 / AUDIO_RATE); fun turn(i: Int) = 2 * PI * 1_600 * (i - 127) / AUDIO_RATE
                channelRe = Decimator(FloatArray(255) { (t[it] * cos(turn(it))).toFloat() }, 1); channelIm = Decimator(FloatArray(255) { (t[it] * sin(turn(it))).toFloat() }, 1); channelFor = m; peak = 0f
            } else if (channelFor != m) {
                val t = lowPass(65, m.widthHz / 2.0 / AUDIO_RATE); channelRe = Decimator(t, 1); channelIm = Decimator(t, 1); channelFor = m; carrier = 0f
            }
            channelRe.run(c, q, c); channelIm.run(d, q, d)
            if (m == SdrMode.Fm) {
                phaseSteps(c, d, q, 1 / 0.98f)
                plain?.invoke(c, q)
                // Two-way radios boost high tones when sending, so cut them back; level kept at 1 kHz.
                val k = 1 - exp(-2 * PI * 300 / AUDIO_RATE).toFloat()
                for (i in 0 until q) { soft += k * (c[i] - soft); audio[i] = rumble(soft * 3.4f) * 0.7f }
            } else if (m == SdrMode.Ssb) {
                for (i in 0 until q) c[i] += d[i]
                sideband?.invoke(c, q)
                val k = exp(-1.0 / (AUDIO_RATE * 0.5)).toFloat()
                for (i in 0 until q) { peak = maxOf(abs(c[i]), peak * k, 1e-6f); audio[i] = c[i] / peak * 0.5f }
            } else for (i in 0 until q) {
                val e = hypot(c[i], d[i])
                carrier += (e - carrier) * if (carrier < 1e-6f) 1f else 0.002f
                audio[i] = rumble(if (carrier < 1e-6f) 0f else (e - carrier) / carrier) * 0.8f
            }
        }
        val strong = squelchDb <= 0f || signal >= squelchDb
        if (strong) hang = 6 else if (hang > 0) hang--
        val open = strong || hang > 0
        val to = if (open) 1f else 0f
        for (i in audio.indices) audio[i] = (audio[i] * (gate + (to - gate) * i / audio.size)).coerceIn(-1f, 1f)
        gate = to
        return SdrBlock(audio, line, signal, open)
    }

    /** Frequency of the signal at each sample, left in [x]. */
    private fun phaseSteps(x: FloatArray, y: FloatArray, n: Int, scale: Float) {
        for (i in 0 until n) {
            val r = x[i]; val j = y[i]
            x[i] = atan2(j * lastRe - r * lastIm, r * lastRe + j * lastIm) * scale
            lastRe = r; lastIm = j
        }
    }

    /** Takes out what is below speech: repeater access tones and the carrier. */
    private fun rumble(v: Float): Float {
        val k = 0.945f // 300 Hz
        hpOut = k * (hpOut + v - hpIn); hpIn = v
        hp2Out = k * (hp2Out + hpOut - hp2In); hp2In = hpOut
        return hp2Out
    }

    /** Fills [line] with dB above the noise, and gives the same for the whole tuned channel. */
    private fun picture(m: SdrMode, line: FloatArray): Float {
        power.fill(0f)
        val first = SDR_OFFSET / BIN_HZ - SPAN_BINS / 2
        for (at in 0 until SDR_BLOCK step 2 * FFT) {
            for (i in 0 until FFT) { fr[i] = re[at + i] * window[i]; fi[i] = im[at + i] * window[i] }
            fft.run(fr, fi)
            for (i in 0 until SPAN_BINS) { val x = fr[first + i]; val y = fi[first + i]; power[i] += x * x + y * y }
        }
        System.arraycopy(power, 0, line, 0, SPAN_BINS); line.sort()
        val noise = maxOf(line[SPAN_BINS / 2], 1e-9f)
        val half = m.widthHz / BIN_HZ / 2; var sum = 0f
        val at = SPAN_BINS / 2 + m.middleHz / BIN_HZ
        for (i in at - half..at + half) sum += power[i]
        for (i in 0 until SPAN_BINS) line[i] = 10 * log10(maxOf(power[i], 1e-12f) / noise)
        return 10 * log10(maxOf(sum, 1e-12f) / (noise * (2 * half + 1)))
    }
}
