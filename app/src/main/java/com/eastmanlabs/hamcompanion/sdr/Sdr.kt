package com.eastmanlabs.hamcompanion.sdr

import android.app.Application
import com.eastmanlabs.hamcompanion.js8.Js8Listener
import com.eastmanlabs.hamcompanion.js8.Js8WordList
import com.eastmanlabs.hamcompanion.js8.isJs8
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.net.Uri
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.eastmanlabs.hamcompanion.aprs.AprsRepository
import com.eastmanlabs.hamcompanion.aprs.Aprs
import com.eastmanlabs.hamcompanion.aprs.aprsWords
import com.eastmanlabs.hamcompanion.aprs.decodeAx25
import com.eastmanlabs.hamcompanion.aprs.parseAprs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.Channel
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.ArrayBlockingQueue
import kotlin.concurrent.thread
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToLong

const val WATERFALL_WIDTH = SPAN_BINS / 2
const val WATERFALL_ROWS = 220
private const val DRIVER_PORT = 14423
const val DRIVER_PACKAGE = "marto.rtl_tcp_andro"
private val DRIVER_ADDRESS = SdrAddress("127.0.0.1", DRIVER_PORT)

/** Asks the SDR driver app to start the receiver plugged into this phone. */
internal fun driverUri(hz: Long) = "iqsrc://-a ${DRIVER_ADDRESS.host} -p $DRIVER_PORT -s $SDR_RATE -f $hz"
internal fun driverIntent(hz: Long): Intent = Intent(Intent.ACTION_VIEW, Uri.parse(driverUri(hz)))

/** A part of the radio spectrum with its own button. */
enum class SdrBand(val label: String, val sub: String, val range: LongRange, val start: Long) {
    Weather("Weather", "162.4–162.55", 162_390_000L..162_560_000L, 162_550_000),
    Air("Air", "118–137", 118_000_000L..136_999_999L, 122_800_000),
    Fm("FM radio", "88–108", 87_500_000L..108_000_000L, 100_100_000),
    Aprs("APRS", "144.39", APRS_HZ - 5_000..APRS_HZ + 5_000, APRS_HZ),
    Ft8("FT8", "28.074", 28_074_000L..28_074_000L, 28_074_000),
    Pictures("Pictures", "28.680", 28_680_000L..28_680_000L, 28_680_000),
    TenMeters("10 m", "28–29.7", 28_000_000L..29_700_000L, 28_400_000),
    SixMeters("6 m", "50–54", 50_000_000L..54_000_000L, 50_125_000),
    TwoMeters("2 m", "144–148", 144_000_000L..148_000_000L, 146_520_000),
    Marine("Marine", "156–162", 156_000_000L..162_025_000L, 156_800_000),
    OneTwentyFive("1.25 m", "222–225", 222_000_000L..225_000_000L, 223_500_000),
    SeventyCm("70 cm", "420–450", 420_000_000L..450_000_000L, 446_000_000),
    Gmrs("GMRS/FRS", "462–467", 462_550_000L..467_725_000L, 462_562_500);
    companion object { fun at(hz: Long) = if (FT8_DIALS.any { it.second == hz }) Ft8 else entries.firstOrNull { hz in it.range } }
}

/** A frequency worth coming back to. */
data class SdrSpot(val hz: Long, val mode: SdrMode, val name: String)

internal fun spotsText(l: List<SdrSpot>) = l.joinToString("\n") { "${it.hz}|${it.mode.name}|${it.name.replace('\n', ' ')}" }
/** Lines that make no sense are left out. */
internal fun spotsFrom(text: String): List<SdrSpot> = text.lines().mapNotNull { l ->
    val f = l.split('|', limit = 3).takeIf { it.size == 3 } ?: return@mapNotNull null
    val hz = f[0].toLongOrNull()?.takeIf { it in 100_000L..2_200_000_000L } ?: return@mapNotNull null
    SdrSpot(hz, SdrMode.entries.firstOrNull { it.name == f[1] } ?: return@mapNotNull null, f[2].take(60))
}.distinctBy { it.hz }.take(100)

/** Goes round [spots], staying where something is heard until it has been quiet for a while. */
internal class SdrScan(val spots: List<SdrSpot>) {
    private var at = -1; private var waited = 0; private var quiet = 0
    var heard = false; private set
    /** Called for every block; gives the next place to go, or null to stay. */
    fun next(signalDb: Float, neededDb: Float): SdrSpot? {
        if (at >= 0) {
            // Samples from before the change are still coming in.
            if (++waited <= SETTLE) return null
            if (signalDb >= neededDb) { heard = true; quiet = 0; return null }
            if (heard && ++quiet < HOLD) return null
        }
        at = (at + 1) % spots.size; waited = 0; quiet = 0; heard = false
        return spots[at]
    }
    companion object { const val SETTLE = 12; const val HOLD = 75 }
}

/**
 * Sweeps [range] channel by channel from [start], up or down and round again, and stays where something is heard until it has been quiet for a while.
 * The receiver hears [SPAN_HZ] to each side at once, so it checks every channel in view and only then moves on, while [dial] runs through them.
 */
internal class SdrSweep(private val range: LongRange, private val up: Boolean, start: Long, private val modeOf: (Long) -> SdrMode) {
    private var at = channel(start, sweepStep(start, modeOf(start))); private var before = at
    private var waited = 0; private var looked = 0; private var quiet = 0
    /** Leaving the signal it started on or stayed at; came here for a signal. */
    private var leaving = true; private var came = false
    private val power = DoubleArray(SPAN_BINS)
    var heard = false; private set
    /** The channel to show. */
    var dial = at; private set

    /** Takes the picture line of every block; gives the next place to go, or null to stay. */
    fun next(line: FloatArray, neededDb: Float): SdrSpot? {
        val m = modeOf(at)
        // Samples from before the change are still coming in.
        if (++waited <= SdrScan.SETTLE) { dial = channel(before + (at - before) * waited / SdrScan.SETTLE, sweepStep(at, m)); return null }
        if (!heard || looked == 0) for (i in power.indices) power[i] = (if (looked == 0) 0.0 else power[i]) + 10.0.pow(line[i] / 10.0)
        if (heard) {
            if (level(0, m) >= neededDb + ABOVE_FLOOR) { quiet = 0; return null }
            if (++quiet < SdrScan.HOLD) return null
            heard = false; leaving = true; came = false
        }
        if (++looked < LOOKS) return null
        looked = 0
        if (came && !isClock(at, sweepStep(at, m)) && level(0, m) >= neededDb + ABOVE_FLOOR && !besideStronger(m)) { heard = true; quiet = 0; return null }
        val found = find(neededDb + ABOVE_FLOOR, m); val step = sweepStep(at, m).toLong()
        var to = found ?: (at + (if (up) 1 else -1) * reach(m, step) * step); came = found != null; before = at
        if (to !in range) { to = if (up) range.first else channel(range.last, step.toInt()); before = to; came = true }
        at = to; leaving = false; waited = 0
        return SdrSpot(at, modeOf(at), "")
    }

    private fun channel(hz: Long, step: Int): Long = (range.first + ((hz - range.first).toDouble() / step).roundToLong() * step).coerceIn(range)
    /** How many channels away the picture still shows a whole channel and its neighbor. */
    private fun reach(m: SdrMode, step: Long) = maxOf(1, (SPAN_HZ - m.widthHz / 2 - m.middleHz) / step - 1)

    /** Strength of the channel [off] Hz from here, in dB above the quietest part of the picture: strong stations can fill most of it. */
    private fun level(off: Long, m: SdrMode): Float {
        if (floorFor != waited) { floor = power.copyOf().also { it.sort() }[SPAN_BINS / 10]; floorFor = waited }
        val b = bins(off, m); return (10 * log10(b.sumOf { power[it] } / b.count() / maxOf(floor, 1e-12))).toFloat()
    }
    /** A strong broadcast station spills into the channels next to it. */
    private fun besideStronger(m: SdrMode): Boolean { val s = sweepStep(at, m).toLong(); val l = level(0, m); return m == SdrMode.Broadcast && (level(-s, m) > l || level(s, m) > l) }
    private var floor = 0.0; private var floorFor = -1
    private fun bins(off: Long, m: SdrMode): IntRange {
        val mid = SPAN_BINS / 2 + ((off + m.middleHz) * SPAN_BINS / (2 * SPAN_HZ)).toInt(); val half = m.widthHz * SPAN_BINS / (2 * SPAN_HZ) / 2
        return maxOf(0, mid - half)..minOf(SPAN_BINS - 1, mid + half)
    }

    /** The next channel in view with something on it. */
    private fun find(needed: Float, m: SdrMode): Long? {
        val step = sweepStep(at, m).toLong(); val way = if (up) step else -step
        val first = if (leaving) maxOf(1, (m.widthHz + step - 1) / step) else 1
        for (k in first..reach(m, step)) {
            val off = k * way; val l = level(off, m)
            if (at + off !in range) return null
            // The edge of a strong station is weaker than the channel next to it.
            if (l < needed || l < level(off - step, m) || l < level(off + step, m)) continue
            if (m == SdrMode.Ssb) { if (isClock(at + off, step.toInt())) continue; return at + off }
            val b = bins(off, m); var sum = 0.0; var where = 0.0
            for (i in b) { val p = maxOf(0.0, power[i] - 2 * floor); sum += p; where += p * i }
            val middle = if (sum > 0) channel(at + ((where / sum + 0.5 - SPAN_BINS / 2) * 2 * SPAN_HZ / SPAN_BINS).toLong(), step.toInt()) else at + off
            if (m != SdrMode.Broadcast && isClock(middle, step.toInt())) continue
            if (if (up) middle > at else middle < at) return middle
        }
        return null
    }

    /** The receiver's own clock makes a steady tone at every 28.8 MHz, a little off when the clock is. */
    private fun isClock(hz: Long, step: Int) = kotlin.math.abs(hz - (hz.toDouble() / CLOCK_HZ).roundToLong() * CLOCK_HZ) < maxOf(step, 5_000)

    private companion object { const val LOOKS = 4; const val CLOCK_HZ = 28_800_000L
        /** The quietest tenth of the picture is about this far below its average noise. */
        const val ABOVE_FLOOR = 2.5f }
}

/** How far apart a sweep looks: US broadcast stations are on odd tenths only. */
internal fun sweepStep(hz: Long, m: SdrMode) = if (m == SdrMode.Broadcast) 200_000 else stepAt(hz, m)

/**
 * What a sweep from [hz] covers: its band, or 1 MHz to each side outside them. Buttons for a single frequency don't count.
 * Voice channels and the band's sideband part are swept apart, because steady tones in the sideband part would stop it.
 */
internal fun sweepRange(hz: Long): LongRange {
    var r = SdrBand.entries.firstOrNull { it != SdrBand.Ft8 && it != SdrBand.Pictures && it != SdrBand.Aprs && hz in it.range }?.range ?: (hz / 1_000_000 * 1_000_000).let { it - 1_000_000..it + 2_000_000 }
    if (modeFor(hz) == SdrMode.Broadcast) return 87_700_000L..107_900_000L
    for (s in SIDEBAND) r = when { hz in s -> maxOf(r.first, s.first)..minOf(r.last, s.last); s.last in r && s.last < hz -> s.last + 5_000..r.last; s.first in r && s.first > hz -> r.first..s.first - 5_000; else -> r }
    return r
}

/** The picture of what has been received: newest line first, each spot from 0 (noise) to 63 (very strong). */
class Waterfall {
    private val levels = ByteArray(WATERFALL_WIDTH * WATERFALL_ROWS)
    /** The last lines evened out, in dB above the noise. */
    private val trace = FloatArray(WATERFALL_WIDTH)

    @Synchronized fun trace(into: FloatArray) { trace.copyInto(into) }

    /** The strongest signals in view, [width] Hz wide or more: how far each is from the center in Hz, and dB above the noise. */
    @Synchronized fun peaks(width: Int, most: Int = 4): List<Pair<Double, Float>> {
        val hz = 2 * SPAN_HZ / WATERFALL_WIDTH; val apart = maxOf(12_000, width) / hz; val found = ArrayList<Pair<Int, Float>>()
        for (i in trace.indices.sortedByDescending { trace[it] }) {
            if (trace[i] < 10 || found.size == most) break
            if (found.none { kotlin.math.abs(it.first - i) < apart }) found += i to trace[i]
        }
        return found.map { (i, db) ->
            val w = (maxOf(0, i - apart / 2)..minOf(WATERFALL_WIDTH - 1, i + apart / 2)).filter { trace[it] > db / 2 }
            (w.sumOf { it.toDouble() * trace[it] } / w.sumOf { trace[it].toDouble() } + 0.5 - WATERFALL_WIDTH / 2) * hz to db
        }
    }

    @Synchronized fun add(line: FloatArray) {
        System.arraycopy(levels, 0, levels, WATERFALL_WIDTH, levels.size - WATERFALL_WIDTH)
        for (i in 0 until WATERFALL_WIDTH) {
            val db = maxOf(line[2 * i], line[2 * i + 1])
            levels[i] = ((db - 2) * 63 / 33).toInt().coerceIn(0, 63).toByte(); trace[i] += 0.3f * (db - trace[i])
        }
    }

    /** Slides the past along, so signals stay under their frequency after tuning by [hz]. */
    @Synchronized fun shift(hz: Long) {
        val by = (hz.toDouble() * WATERFALL_WIDTH / (2 * SPAN_HZ)).roundToLong().coerceIn(-WATERFALL_WIDTH.toLong(), WATERFALL_WIDTH.toLong()).toInt()
        val old = trace.copyOf(); for (i in trace.indices) trace[i] = if (i + by in old.indices) old[i + by] else 0f
        val row = ByteArray(WATERFALL_WIDTH)
        for (r in 0 until WATERFALL_ROWS) {
            for (i in row.indices) row[i] = if (i + by in row.indices) levels[r * WATERFALL_WIDTH + i + by] else 0
            System.arraycopy(row, 0, levels, r * WATERFALL_WIDTH, WATERFALL_WIDTH)
        }
    }

    /** Middle of the signal nearest [x] (0 to 1 across), [width] Hz wide, in Hz from the center; null when nothing is there. A finger is 10 kHz wide or more. */
    @Synchronized fun signalNear(x: Float, width: Int): Double? {
        val hz = 2 * SPAN_HZ / WATERFALL_WIDTH; val at = (x * WATERFALL_WIDTH).toInt(); val half = width / hz / 2; val reach = maxOf(12, half)
        // The last 8 lines together: speech makes a signal wander.
        fun level(i: Int): Int { var s = 0; for (r in 0 until 8) s += levels[r * WATERFALL_WIDTH + i]; return s / 8 }
        fun window(m: Int) = (m - half..m + half).filter { it in 0 until WATERFALL_WIDTH }
        val best = (at - reach..at + reach).filter { it in 0 until WATERFALL_WIDTH }.maxByOrNull { m -> window(m).sumOf(::level) } ?: return null
        val w = window(best); val sum = w.sumOf(::level)
        if (w.maxOf(::level) < 12) return null
        return (w.sumOf { it.toDouble() * level(it) } / sum + 0.5 - WATERFALL_WIDTH / 2) * hz
    }

    @Synchronized fun clear() { levels.fill(0); trace.fill(0f) }
    @Synchronized fun paint(colors: IntArray, into: IntArray) { for (i in levels.indices) into[i] = colors[levels[i].toInt()] }
}

/** A packet in words: who sent it, what, and from where if it says. */
class HeardPacket(val from: String, val text: String, val hz: Long, val at: Pair<Double, Double>? = null) {
    companion object {
        /** Null for something that only looks like a packet. */
        fun of(frame: ByteArray, hz: Long): HeardPacket? {
            decodeAx25(frame)?.takeIf { it.info.isNotBlank() }?.let { p ->
                val a = parseAprs(p)
                return HeardPacket(a.station, aprsWords(p, a), hz, (a as? Aprs.Position)?.let { it.lat to it.lon })
            }
            val f = com.eastmanlabs.hamcompanion.winlink.core.Ax25Frame.parse(frame) ?: return null
            return HeardPacket(f.source, if (f.info.isEmpty()) f.header() else f.infoText().trim(), hz)
        }
    }
}

/** Where the sound goes. */
interface SdrSound : AutoCloseable { fun play(audio: FloatArray) }

private class PhoneSound : SdrSound {
    private val waiting = ArrayBlockingQueue<FloatArray>(12)
    @Volatile private var running = true
    private val writer = thread(name = "sdr-sound") {
        val format = AudioFormat.Builder().setSampleRate(AUDIO_RATE).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        val track = AudioTrack.Builder().setAudioFormat(format).setBufferSizeInBytes(AUDIO_RATE) // a quarter of a second
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()).build()
        try {
            track.play()
            while (running) { val a = waiting.take(); track.write(a, 0, a.size, AudioTrack.WRITE_BLOCKING) }
        } catch (_: InterruptedException) {} finally { track.release() }
    }
    /** Drops sound rather than fall behind. */
    override fun play(audio: FloatArray) { waiting.offer(audio) }
    override fun close() { running = false; writer.interrupt() }
}

enum class SdrLink { Off, Connecting, On }

/** The receiver page's state. The connection and all signal work run on their own thread. */
@Stable
class SdrRadio(private val prefs: SharedPreferences, private val sound: () -> SdrSound = ::PhoneSound, private val connect: (SdrAddress) -> SdrSource = { RtlTcp.connect(it) },
    /** Gets each packet heard, and the frequency. */ private val onPacket: (ByteArray, Long) -> Unit = { _, _ -> }) {
    var link by mutableStateOf(SdrLink.Off); internal set
    var error by mutableStateOf<String?>(null)
    var tuner by mutableStateOf<SdrTuner?>(null); private set
    var hz by mutableLongStateOf(prefs.getLong("hz", 162_550_000)); private set
    var mode by mutableStateOf(SdrMode.entries.firstOrNull { it.name == prefs.getString("mode", null) } ?: SdrMode.Fm); private set
    var squelch by mutableFloatStateOf(prefs.getFloat("squelch", 8f)); private set
    /** Gain step; null is automatic. */
    var gain by mutableStateOf(prefs.getInt("gain", -1).takeIf { it >= 0 }); private set
    var ppm by mutableIntStateOf(prefs.getInt("ppm", 0)); private set
    var host by mutableStateOf(prefs.getString("host", "").orEmpty()); private set
    var signalDb by mutableFloatStateOf(0f); private set
    var hearing by mutableStateOf(false); private set
    var muted by mutableStateOf(false)
    /** Counts picture lines, so the drawing knows when to redraw. */
    var lines by mutableIntStateOf(0); private set
    val waterfall = Waterfall()
    /** The strongest signals in view: frequency and dB above the noise. */
    var signals by mutableStateOf(emptyList<Pair<Long, Float>>()); private set
    var saved by mutableStateOf(spotsFrom(prefs.getString("saved", "").orEmpty())); private set
    var scanning by mutableStateOf(false); private set
    /** The last packets heard, newest first. */
    var packets by mutableStateOf(emptyList<HeardPacket>()); private set
    /** FT8 stations heard since tuning here, latest first; how many turns were decoded, and messages in the last one. */
    var ft8 by mutableStateOf(emptyList<Ft8Station>()); private set
    var ft8Turns by mutableIntStateOf(0); private set
    var ft8Last by mutableIntStateOf(0); private set

    /** The satellite it stays tuned to, and how far its speed moves the frequency now. [hz] stays the frequency it sends on. */
    var following by mutableStateOf<com.eastmanlabs.hamcompanion.sat.SatFollow?>(null); private set
    var shift by mutableIntStateOf(0); private set

    /** The picture coming in now, if any, and a count that goes up as it grows. */
    var picture by mutableStateOf<SstvPicture?>(null); private set
    var pictureRows by mutableIntStateOf(0); private set
    /** Keeps the pictures heard. */
    var pictures: SstvStore? = null

    /** Gets the sound where people use JS8. */
    var js8: Js8Listener? = null

    private var run = 0
    @Volatile private var radio: SdrSource? = null
    private var commands = Channel<SdrSource.() -> Unit>(Channel.UNLIMITED)
    private var worker: Thread? = null
    private var scan: SdrScan? = null
    private var sweep: SdrSweep? = null
    /** The frequency to show: a sweep runs through the channels it checks. */
    var dial by mutableLongStateOf(hz); private set
    /** What the receiver was last tuned to, so quick changes skip the ones in between. Used by the command thread. */
    private var sentHz = 0L
    private val dsp = SdrReceiver()
    private val decoder = PacketReceiver { f ->
        val at = hz; HeardPacket.of(f, at)?.let { packets = (listOf(it) + packets).take(20) }; onPacket(f, at)
    }
    private val turns = ft8Receiver { l, at -> ft8 = ft8Stations(ft8, l, at); ft8Last = l.size; ft8Turns++ }
    // Pictures are looked for everywhere, because they can be sent on any voice frequency.
    private val sstv = SstvReceiver({ picture = it; pictureRows = it.rows }, { picture = null; pictures?.add(it, hz) })
    init {
        dsp.plain = { x, n -> decoder.process(x, n); sstv.process(x, n) }
        dsp.sideband = { x, n -> if (isFt8(hz, SdrMode.Ssb)) turns.process(x, n) else if (isJs8(hz, SdrMode.Ssb)) js8?.process(x, n) else sstv.process(x, n) }
    }
    private fun clearHeard() { sstv.reset(); picture = null; turns.reset(); js8?.clear(); ft8 = emptyList(); ft8Turns = 0; ft8Last = 0 }

    private fun save(block: SharedPreferences.Editor.() -> Unit) = prefs.edit().apply(block).apply()
    private fun send(c: SdrSource.() -> Unit) { commands.trySend(c) }

    /** Null when it worked, else what's wrong with the frequency. Takes turns with [keepUp], which would shift the new frequency too. */
    @Synchronized fun tune(to: Long, m: SdrMode = modeFor(to)): String? {
        val range = tuner?.range ?: SdrTuner(5, 0).range
        if (to !in range) return "This receiver covers ${range.first / 1_000_000} to ${range.last / 1_000_000} MHz."
        stopScan(); following = null; shift = 0; go(to, m)
        return null
    }

    /** Tunes to a satellite and keeps up with it until something else is tuned. */
    @Synchronized fun follow(f: com.eastmanlabs.hamcompanion.sat.SatFollow, now: Long = System.currentTimeMillis()): String? {
        tune(f.use.down, SdrMode.Fm)?.let { return it }
        following = f; keepUp(now)
        return null
    }
    fun stopFollowing() { if (following != null) tune(hz, mode) }

    /** Smaller steps make no difference to FM, and every change interrupts the signal for a moment. */
    @Synchronized internal fun keepUp(now: Long) {
        val s = following?.shift(now) ?: return
        if (kotlin.math.abs(s - shift) >= 500) { shift = s; send(retune) }
    }
    private val retune: SdrSource.() -> Unit = { val f = hz + shift - SDR_OFFSET; if (f != sentHz) { sentHz = f; frequency(f) } }

    @Synchronized private fun go(to: Long, m: SdrMode) {
        waterfall.shift(to - hz); if (to != hz) clearHeard()
        hz = to; if (sweep == null) dial = to; pickMode(m); save { putLong("hz", to); SdrBand.at(to)?.let { putLong("at:${it.name}", to) } }
        send(retune)
    }

    /** Goes to where this band was last used. */
    fun pickBand(b: SdrBand) = tune(prefs.getLong("at:${b.name}", b.start).takeIf { it in b.range } ?: b.start)

    /** Saves the tuned frequency under [name], or forgets it. */
    fun toggleSaved(name: String) {
        saved = if (saved.any { it.hz == hz }) saved.filter { it.hz != hz } else (saved + SdrSpot(hz, mode, name)).takeLast(100)
        save { putString("saved", spotsText(saved)) }
    }

    /** Listens to [spots] in turn, stopping where something is heard. */
    @Synchronized fun startScan(spots: List<SdrSpot>) {
        val l = spots.filter { it.hz in (tuner?.range ?: return) }
        if (l.isNotEmpty()) { stopFollowing(); stopScan(); scan = SdrScan(l); scanning = true }
    }
    /** Sweeps the band channel by channel, past what is heard here now. */
    @Synchronized fun startSweep(up: Boolean) {
        stopFollowing()
        val covers = tuner?.range ?: return; val chosen = mode.takeIf { it != modeFor(hz) }; val all = sweepRange(hz)
        scan = null; sweep = SdrSweep(maxOf(all.first, covers.first)..minOf(all.last, covers.last), up, hz) { chosen ?: modeFor(it) }; scanning = true
    }
    @Synchronized fun stopScan() { scan = null; sweep = null; scanning = false; dial = hz }
    @Synchronized private fun scanStep(b: SdrBlock): Boolean {
        val needed = maxOf(squelch, 8f)
        sweep?.let { s -> s.next(b.line, needed)?.let { go(it.hz, it.mode) }; dial = s.dial; return s.heard }
        val s = scan ?: return true
        s.next(b.signalDb, needed)?.let { go(it.hz, it.mode) }
        return s.heard
    }

    fun pickMode(m: SdrMode) { if (m != mode) { sstv.reset(); picture = null }; mode = m; dsp.mode = m; dsp.squelchDb = squelchFor(m); save { putString("mode", m.name) } }
    fun pickSquelch(db: Float) { squelch = db; dsp.squelchDb = squelchFor(mode); save { putFloat("squelch", db) } }
    private fun squelchFor(m: SdrMode) = if (m.squelched) squelch else 0f
    fun pickGain(step: Int?) { gain = step; save { putInt("gain", step ?: -1) }; send { gain(step) } }
    fun pickPpm(v: Int) { ppm = v; save { putInt("ppm", v) }; send { correction(v) } }

    fun connectUsb(open: () -> SdrSource) = start(null, open)
    fun connectDriver() = start(DRIVER_ADDRESS)
    fun connectNetwork(text: String) {
        val at = parseSdrAddress(text) ?: run { error = "Type an address like 192.168.1.20 or 192.168.1.20:1234."; return }
        host = text.trim(); save { putString("host", host) }; start(at)
    }

    private fun start(at: SdrAddress?, open: () -> SdrSource = { connect(at!!) }) {
        stop(); error = null; link = SdrLink.Connecting; muted = false
        val me = ++run; val before = worker
        worker = thread(name = "sdr") {
            var out: SdrSound? = null; var sender: Thread? = null; var failed: Exception? = null
            try {
                // A USB receiver can't be opened again until it has been let go.
                before?.join(5_000)
                SdrTurn.page { open().use { r ->
                    synchronized(this) { if (run != me) return@use; radio = r; commands = Channel(Channel.UNLIMITED) }
                    tuner = r.tuner
                    if (hz !in r.tuner.range) { following = null; shift = 0; hz = 162_550_000; dial = hz; mode = SdrMode.Fm }
                    if ((gain ?: 0) >= maxOf(r.tuner.gains, 1)) gain = null
                    r.sampleRate(SDR_RATE); r.correction(ppm); r.gain(gain); keepUp(System.currentTimeMillis()); sentHz = hz + shift - SDR_OFFSET; r.frequency(sentHz)
                    dsp.mode = mode; dsp.squelchDb = squelchFor(mode); waterfall.clear(); clearHeard()
                    val mine = commands
                    sender = thread(name = "sdr-commands") {
                        try { kotlinx.coroutines.runBlocking { for (c in mine) r.c() } } catch (_: InterruptedException) {} catch (e: Exception) { failed = e; r.cancel() }
                    }
                    out = sound(); link = SdrLink.On
                    val block = ByteArray(2 * SDR_BLOCK); var n = 0
                    while (run == me) {
                        failed?.let { throw it }
                        r.read(block)
                        val b = dsp.process(block)
                        val stay = scanStep(b)
                        if (!muted && stay) out!!.play(b.audio)
                        // Every other line is plenty to look at.
                        if (n++ % 2 == 0) { waterfall.add(b.line); signalDb = b.signalDb; hearing = b.open && stay; lines++ }
                        if (n % 32 == 0) keepUp(System.currentTimeMillis())
                        if (n % 16 == 0) { val step = stepAt(hz, mode); signals = waterfall.peaks(mode.widthHz).map { (o, db) -> ((hz + o - mode.middleHz) / step).roundToLong() * step to db } }
                    }
                } }
            } catch (e: Exception) { if (run == me) error = problem(failed ?: e, at) }
            finally {
                sender?.interrupt(); out?.close()
                synchronized(this) { if (run == me) { radio = null; link = SdrLink.Off; picture = null } }
            }
        }
    }

    fun stop() { synchronized(this) { run++; radio?.cancel(); radio = null; link = SdrLink.Off; stopScan(); signals = emptyList(); picture = null } }
}

/** A failed connection in plain words. */
internal fun problem(e: Exception, at: SdrAddress?): String = when (e) {
    is UnknownHostException -> "Can't find ${at?.host}. Check the address and that you're on the same network."
    is ConnectException, is SocketTimeoutException, is NoRouteToHostException ->
        if (at == DRIVER_ADDRESS) "The SDR driver app isn't answering. Unplug the receiver, plug it back in and try again."
        else "Nothing answers at ${at?.host}, port ${at?.port}. Check that rtl_tcp is running there and allows other computers (-a 0.0.0.0)."
    is java.io.EOFException, is java.net.SocketException -> "The receiver disconnected."
    is IOException -> e.message ?: "The receiver disconnected."
    else -> "Something went wrong: ${e.message}"
}

/** Keeps the receiver going when the screen turns, and gives way when another app needs the sound. */
class SdrViewModel(app: Application) : AndroidViewModel(app) {
    // Packets heard where APRS is sent join the other stations on the APRS page.
    val radio = SdrRadio(app.getSharedPreferences("sdr", Context.MODE_PRIVATE), onPacket = { f, hz ->
        if (kotlin.math.abs(hz - APRS_HZ) <= 5_000) decodeAx25(f)?.let { p -> viewModelScope.launch(Dispatchers.IO) { AprsRepository.of(app).ingest(p) } }
    })
    init { radio.js8 = Js8Listener({ Js8WordList.of(app) }); radio.pictures = SstvStore.of(app) }
    private val audio = app.getSystemService(AudioManager::class.java)
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
        .setOnAudioFocusChangeListener { radio.muted = it < 0 }.build()

    private var stopAsking = {}

    fun connectUsb() {
        val app = getApplication<Application>(); val device = pluggedReceiver(app) ?: run { radio.error = "No receiver found. Plug it into the phone with a USB-C adapter."; return }
        stopAsking(); radio.error = null
        stopAsking = askForUsb(app, device) { yes ->
            if (yes) radio.connectUsb { RtlUsb.open(PhoneUsb(app, device)) } else radio.error = "The app can't use the receiver without your OK. Try again and choose OK."
        }
    }

    fun takeSound() { radio.muted = audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED }
    fun stop() { stopAsking(); stopAsking = {}; radio.stop(); audio.abandonAudioFocusRequest(focus) }
    override fun onCleared() = stop()
}
