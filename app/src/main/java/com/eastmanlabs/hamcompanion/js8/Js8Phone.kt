package com.eastmanlabs.hamcompanion.js8

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import com.eastmanlabs.hamcompanion.sdr.AUDIO_RATE
import com.eastmanlabs.hamcompanion.sdr.SdrMode
import com.eastmanlabs.hamcompanion.sdr.TurnCutter
import java.io.IOException
import kotlin.concurrent.thread
import kotlin.math.abs

/** Where people use JS8: what to set the radio to, on upper sideband. */
val JS8_DIALS = listOf("80 m" to 3_578_000L, "40 m" to 7_078_000L, "30 m" to 10_130_000L, "20 m" to 14_078_000L, "17 m" to 18_104_000L, "15 m" to 21_078_000L,
    "12 m" to 24_922_000L, "10 m" to 28_078_000L, "6 m" to 50_318_000L, "2 m" to 144_178_000L)
/** Those an SDR receiver without a converter can tune. */
val JS8_SDR = JS8_DIALS.filter { it.second > 24_000_000 }
fun isJs8(hz: Long, mode: SdrMode) = mode == SdrMode.Ssb && JS8_SDR.any { it.second == hz }

/** Turns sound into JS8 messages, at all four speeds at once. */
@Stable
class Js8Listener(words: () -> Js8Words?, clock: () -> Long = System::currentTimeMillis,
    run: (() -> Unit) -> Unit = { thread(name = "js8", priority = Thread.NORM_PRIORITY - 1) { it() } }) {
    /** Newest first. */
    var messages by mutableStateOf(emptyList<Js8Text>()); private set
    /** Turns listened to at the normal speed. */
    var turns by mutableIntStateOf(0); private set
    private val talk by lazy { Js8Talk(words()) }
    private val cutters = Js8Speed.entries.map { s ->
        val decoder by lazy { Js8Decoder(s) }
        TurnCutter(s.seconds, clock, run, { decoder.decode(it) }) { l: List<Js8Heard>, at ->
            if (l.isNotEmpty()) change { add(l, at) }
            if (s == Js8Speed.Normal) turns++
        }
    }
    private fun change(what: Js8Talk.() -> Unit) = synchronized(this) { talk.what(); messages = talk.messages }

    /** Takes [n] samples of sound at [AUDIO_RATE]. */
    fun process(x: FloatArray, n: Int) = cutters.forEach { it.process(x, n) }
    /** Starts over, for another frequency. */
    fun clear() { cutters.forEach { it.reset() }; synchronized(this) { if (messages.isNotEmpty()) change { clear() }; turns = 0 } }
    /** Forgets half-heard sound, but keeps the messages. */
    internal fun pause() = cutters.forEach { it.reset() }
    internal fun sent(m: Js8Text) = change { sent(m) }
}

/** The sound to and from the radio. */
interface Js8Sound {
    /** What is plugged in that can carry sound, or null. */
    fun usbName(): String?
    /** Gives sound at [AUDIO_RATE] until [stop]. */
    fun listen(usb: Boolean, stop: () -> Boolean, got: (FloatArray, Int) -> Unit)
    /** Plays [sound] to the end, or until [stop]. */
    fun play(usb: Boolean, sound: FloatArray, stop: () -> Boolean)
}

/** The phone's microphone and speaker, or a radio with a sound card in it. */
class PhoneJs8Sound(ctx: Context) : Js8Sound {
    private val audio = ctx.getSystemService(AudioManager::class.java)
    private fun usb(way: Int) = audio.getDevices(way).firstOrNull { it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_HEADSET }
    override fun usbName() = usb(AudioManager.GET_DEVICES_INPUTS)?.let { it.productName?.toString()?.trim()?.ifEmpty { null } ?: "USB sound" }

    @SuppressLint("MissingPermission") // The page asks before it calls this.
    override fun listen(usb: Boolean, stop: () -> Boolean, got: (FloatArray, Int) -> Unit) {
        val format = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(AUDIO_RATE).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build()
        // Noise reduction made for voices would remove the tones.
        val plain = audio.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        val r = try { AudioRecord.Builder().setAudioSource(if (plain) MediaRecorder.AudioSource.UNPROCESSED else MediaRecorder.AudioSource.VOICE_RECOGNITION).setAudioFormat(format).setBufferSizeInBytes(4 * AUDIO_RATE).build() }
        catch (e: UnsupportedOperationException) { throw IOException("The microphone isn't available. Another app may be using it.", e) }
        try {
            r.preferredDevice = if (usb) usb(AudioManager.GET_DEVICES_INPUTS) ?: throw IOException("The USB sound is gone. Plug it in again.")
                else audio.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
            r.startRecording()
            if (r.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw IOException("The microphone isn't available. Another app may be using it.")
            val b = FloatArray(1_024)
            while (!stop()) {
                val n = r.read(b, 0, b.size, AudioRecord.READ_BLOCKING)
                if (n < 0) throw IOException(if (usb) "The USB sound stopped." else "The microphone stopped.")
                got(b, n)
            }
        } finally { r.release() }
    }

    override fun play(usb: Boolean, sound: FloatArray, stop: () -> Boolean) {
        val format = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(AUDIO_RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        val t = AudioTrack.Builder().setAudioFormat(format).setBufferSizeInBytes(AUDIO_RATE) // a quarter of a second
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()).build()
        try {
            t.preferredDevice = if (usb) usb(AudioManager.GET_DEVICES_OUTPUTS) ?: throw IOException("The USB sound is gone. Plug it in again.")
                else audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            t.play(); var at = 0
            while (at < sound.size && !stop()) {
                val n = t.write(sound, at, minOf(2_048, sound.size - at), AudioTrack.WRITE_BLOCKING)
                if (n < 0) throw IOException("The phone couldn't play the sound."); at += n
            }
            if (stop()) { t.pause(); t.flush() } else { t.stop(); while (t.playbackHeadPosition < sound.size && !stop() && t.playState == AudioTrack.PLAYSTATE_STOPPED) { val p = t.playbackHeadPosition; Thread.sleep(60); if (t.playbackHeadPosition == p) break } }
        } finally { t.release() }
    }
}

/** JS8 through the phone's own sound. It sends only when told to, and only while listening. */
@Stable
class Js8Phone(private val words: () -> Js8Words?, private val sound: Js8Sound, private val clock: () -> Long = System::currentTimeMillis,
    private val sleep: (Long) -> Unit = Thread::sleep, val listener: Js8Listener = Js8Listener(words, clock)) {
    var listening by mutableStateOf(false); private set
    var usb by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null)
    /** Loudness of what comes in: 0 is silence, 1 is as loud as it can be. */
    var level by mutableFloatStateOf(0f); private set
    /** What is being sent, and where that is up to. */
    var sending by mutableStateOf<String?>(null); private set
    var progress by mutableStateOf(""); private set
    @Volatile private var run = 0
    @Volatile private var halt = 0
    /** Our own sound shouldn't come back as a message. */
    @Volatile private var playing = false

    fun usbName() = sound.usbName()

    @Synchronized fun start(usb: Boolean) {
        stop(); this.usb = usb; error = null; listening = true; val me = ++run
        thread(name = "js8-sound") {
            val silence = FloatArray(1_024); var top = 0f; var n = 0
            try {
                sound.listen(usb, { run != me }) { x, k ->
                    for (i in 0 until k) top = maxOf(top, abs(x[i]))
                    if (++n % 8 == 0) { level = top; top = 0f }
                    listener.process(if (playing) silence else x, k)
                }
            } catch (e: Exception) { if (run == me) error = e.message ?: "The sound stopped." }
            synchronized(this) { if (run == me) stop() }
        }
    }

    @Synchronized fun stop() { run++; listening = false; level = 0f; stopSending(); listener.pause() }
    @Synchronized fun stopSending() { halt++; sending = null; progress = "" }

    /** Sends in the turns that follow. False when JS8 can't carry it. */
    @Synchronized fun send(me: String, grid: String?, to: String?, command: String?, text: String, speed: Js8Speed, hz: Float = SEND_HZ): Boolean {
        if (!listening || sending != null) return false
        val frames = js8Message(me, grid, to, command, text, speed, words()); if (frames.isEmpty()) return false
        val m = Js8Text(me, to ?: if (command != null) "@ALLCALL" else null, command, grid.takeIf { command != null && to == null }, text.uppercase().trim(), speed, hz, 0, clock(), true)
        sending = js8Line(m); progress = "Waiting for the next turn"; val mine = ++halt; val usb = usb
        thread(name = "js8-send", priority = Thread.MAX_PRIORITY) {
            fun off() = halt != mine
            try {
                val turn = speed.seconds * 1_000L; var next = (clock() / turn + 1) * turn
                for ((i, f) in frames.withIndex()) {
                    val wave = js8Sound(js8Tones(f, speed), speed, hz, AUDIO_RATE).also { for (k in it.indices) it[k] *= 0.8f }
                    val at = next + (speed.delay * 1_000).toLong()
                    while (!off()) { val left = at - clock(); if (left <= 0) break; sleep(minOf(left, 50)) }
                    if (off()) return@thread
                    progress = if (frames.size == 1) "Sending" else "Sending part ${i + 1} of ${frames.size}"
                    playing = true; try { sound.play(usb, wave, ::off) } finally { playing = false }
                    next += turn
                }
                synchronized(this) { if (!off()) { listener.sent(m); stopSending() } }
            } catch (e: Exception) { synchronized(this) { if (!off()) { error = e.message ?: "Sending failed."; stopSending() } } }
        }
        return true
    }

    companion object { const val SEND_HZ = 1_500f }
}

/** How many seconds a message takes, or null when JS8 can't carry it. */
internal fun js8Seconds(me: String, to: String?, text: String, speed: Js8Speed, words: Js8Words?): Int? = js8Message(me, null, to, null, text, speed, words).size.takeIf { it > 0 }?.times(speed.seconds)

/** A message as one line, like "K1ABC to W9XYZ: HELLO". */
internal fun js8Line(m: Js8Text): String {
    val to = m.to?.takeIf { it != "@ALLCALL" && it != "@HB" }
    val said = listOfNotNull(m.command, m.text.trim().ifEmpty { null }, m.grid).joinToString(" ").filter { it >= ' ' }
    val who = listOfNotNull(m.from ?: if (to != null) "?" else null, to?.let { "to $it" }).joinToString(" ")
    return listOf(who, said).filter { it.isNotEmpty() }.joinToString(": ") + if (m.whole) "" else " …"
}

class Js8ViewModel(app: Application) : AndroidViewModel(app) {
    val phone = Js8Phone({ Js8WordList.of(app) }, PhoneJs8Sound(app))
    override fun onCleared() = phone.stop()
}
