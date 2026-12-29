package com.eastmanlabs.hamcompanion.sdr

import android.app.Application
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
import kotlinx.coroutines.channels.Channel
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.ArrayBlockingQueue
import kotlin.concurrent.thread
import kotlin.math.roundToLong

const val WATERFALL_WIDTH = SPAN_BINS / 2
const val WATERFALL_ROWS = 220
private const val DRIVER_PORT = 14423
const val DRIVER_PACKAGE = "marto.rtl_tcp_andro"
private val DRIVER_ADDRESS = SdrAddress("127.0.0.1", DRIVER_PORT)

/** Asks the SDR driver app to start the receiver plugged into this phone. */
internal fun driverUri(hz: Long) = "iqsrc://-a ${DRIVER_ADDRESS.host} -p $DRIVER_PORT -s $SDR_RATE -f $hz"
internal fun driverIntent(hz: Long): Intent = Intent(Intent.ACTION_VIEW, Uri.parse(driverUri(hz)))

/** The picture of what has been received: newest line first, each spot from 0 (noise) to 63 (very strong). */
class Waterfall {
    private val levels = ByteArray(WATERFALL_WIDTH * WATERFALL_ROWS)

    @Synchronized fun add(line: FloatArray) {
        System.arraycopy(levels, 0, levels, WATERFALL_WIDTH, levels.size - WATERFALL_WIDTH)
        for (i in 0 until WATERFALL_WIDTH) levels[i] = ((maxOf(line[2 * i], line[2 * i + 1]) - 2) * 63 / 33).toInt().coerceIn(0, 63).toByte()
    }

    /** Slides the past along, so signals stay under their frequency after tuning by [hz]. */
    @Synchronized fun shift(hz: Long) {
        val by = (hz.toDouble() * WATERFALL_WIDTH / (2 * SPAN_HZ)).roundToLong().coerceIn(-WATERFALL_WIDTH.toLong(), WATERFALL_WIDTH.toLong()).toInt()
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

    @Synchronized fun clear() = levels.fill(0)
    @Synchronized fun paint(colors: IntArray, into: IntArray) { for (i in levels.indices) into[i] = colors[levels[i].toInt()] }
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
class SdrRadio(private val prefs: SharedPreferences, private val sound: () -> SdrSound = ::PhoneSound, private val connect: (SdrAddress) -> RtlTcp = { RtlTcp.connect(it) }) {
    var link by mutableStateOf(SdrLink.Off); private set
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

    private var run = 0
    @Volatile private var radio: RtlTcp? = null
    private var commands = Channel<RtlTcp.() -> Unit>(Channel.UNLIMITED)
    private val dsp = SdrReceiver()

    private fun save(block: SharedPreferences.Editor.() -> Unit) = prefs.edit().apply(block).apply()
    private fun send(c: RtlTcp.() -> Unit) { commands.trySend(c) }

    /** Null when it worked, else what's wrong with the frequency. */
    fun tune(to: Long, m: SdrMode = modeFor(to)): String? {
        val range = tuner?.range ?: SdrTuner(5, 0).range
        if (to !in range) return "This receiver covers ${range.first / 1_000_000} to ${range.last / 1_000_000} MHz."
        waterfall.shift(to - hz)
        hz = to; pickMode(m); save { putLong("hz", to) }
        send { frequency(to - SDR_OFFSET) }
        return null
    }

    fun pickMode(m: SdrMode) { mode = m; dsp.mode = m; dsp.squelchDb = squelchFor(m); save { putString("mode", m.name) } }
    fun pickSquelch(db: Float) { squelch = db; dsp.squelchDb = squelchFor(mode); save { putFloat("squelch", db) } }
    private fun squelchFor(m: SdrMode) = if (m == SdrMode.Broadcast) 0f else squelch
    fun pickGain(step: Int?) { gain = step; save { putInt("gain", step ?: -1) }; send { gain(step) } }
    fun pickPpm(v: Int) { ppm = v; save { putInt("ppm", v) }; send { correction(v) } }

    fun connectDriver() = start(DRIVER_ADDRESS)
    fun connectNetwork(text: String) {
        val at = parseSdrAddress(text) ?: run { error = "Type an address like 192.168.1.20 or 192.168.1.20:1234."; return }
        host = text.trim(); save { putString("host", host) }; start(at)
    }

    private fun start(at: SdrAddress) {
        stop(); error = null; link = SdrLink.Connecting; muted = false
        val me = ++run
        thread(name = "sdr") {
            var out: SdrSound? = null; var sender: Thread? = null
            try {
                connect(at).use { r ->
                    synchronized(this) { if (run != me) return@thread; radio = r; commands = Channel(Channel.UNLIMITED) }
                    tuner = r.tuner
                    if (hz !in r.tuner.range) { hz = 162_550_000; mode = SdrMode.Fm }
                    if ((gain ?: 0) >= maxOf(r.tuner.gains, 1)) gain = null
                    r.sampleRate(SDR_RATE); r.correction(ppm); r.gain(gain); r.frequency(hz - SDR_OFFSET)
                    dsp.mode = mode; dsp.squelchDb = squelchFor(mode); waterfall.clear()
                    val mine = commands
                    sender = thread(name = "sdr-commands") { runCatching { kotlinx.coroutines.runBlocking { for (c in mine) r.c() } } }
                    out = sound(); link = SdrLink.On
                    val block = ByteArray(2 * SDR_BLOCK); var n = 0
                    while (run == me) {
                        r.read(block)
                        val b = dsp.process(block)
                        if (!muted) out!!.play(b.audio)
                        // Every other line is plenty to look at.
                        if (n++ % 2 == 0) { waterfall.add(b.line); signalDb = b.signalDb; hearing = b.open; lines++ }
                    }
                }
            } catch (e: Exception) { if (run == me) error = problem(e, at) }
            finally {
                sender?.interrupt(); out?.close()
                synchronized(this) { if (run == me) { radio = null; link = SdrLink.Off } }
            }
        }
    }

    fun stop() { synchronized(this) { run++; radio?.close(); radio = null; link = SdrLink.Off } }
}

/** A failed connection in plain words. */
internal fun problem(e: Exception, at: SdrAddress): String = when (e) {
    is UnknownHostException -> "Can't find ${at.host}. Check the address and that you're on the same network."
    is ConnectException, is SocketTimeoutException, is NoRouteToHostException ->
        if (at == DRIVER_ADDRESS) "The SDR driver app isn't answering. Unplug the receiver, plug it back in and try again."
        else "Nothing answers at ${at.host}, port ${at.port}. Check that rtl_tcp is running there and allows other computers (-a 0.0.0.0)."
    is java.io.EOFException, is java.net.SocketException -> "The receiver disconnected."
    is IOException -> e.message ?: "The receiver disconnected."
    else -> "Something went wrong: ${e.message}"
}

/** Keeps the receiver going when the screen turns, and gives way when another app needs the sound. */
class SdrViewModel(app: Application) : AndroidViewModel(app) {
    val radio = SdrRadio(app.getSharedPreferences("sdr", Context.MODE_PRIVATE))
    private val audio = app.getSystemService(AudioManager::class.java)
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
        .setOnAudioFocusChangeListener { radio.muted = it < 0 }.build()

    fun takeSound() { radio.muted = audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED }
    fun stop() { radio.stop(); audio.abandonAudioFocusRequest(focus) }
    override fun onCleared() = stop()
}
