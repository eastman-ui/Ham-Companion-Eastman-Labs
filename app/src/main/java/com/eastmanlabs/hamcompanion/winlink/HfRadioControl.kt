// The CP210x setup follows usb-serial-for-android's Cp21xxSerialDriver (https://github.com/mik3y/usb-serial-for-android),
// MIT License, copyright (c) 2011-2013 Google Inc. and (c) 2013 Mike Wakerly. See THIRD-PARTY-NOTICES.md.
package com.eastmanlabs.hamcompanion.winlink

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import com.eastmanlabs.hamcompanion.radio.dm32.isFtdi
import com.eastmanlabs.hamcompanion.radio.dm32.openFtdi
import java.io.IOException
import java.util.Locale
import kotlin.math.abs

private const val SILABS = 0x10c4
private const val CP2105 = 0xea70
private val SILABS_CHIPS = setOf(0xea60, CP2105, 0xea71)

/** An HF radio the app can read and set over a serial port. It has no command that transmits. [speeds] are tried in order. */
enum class HfRig(val label: String, val speeds: List<Int>, internal val talk: (RadioCable) -> RigTalk, val noAnswer: String) {
    Ft891("FT-891", listOf(4800, 9600, 19200, 38400), ::YaesuTalk,
        "The FT-891 didn't answer. Check that it's on and that menu 05-08 CAT RTS is set to DISABLE."),
    G90("G90", listOf(19200), ::XieguTalk, "The G90 didn't answer. Check that it's on and that its control cable is in the COM socket."),
}

/** What a radio reports. [upper]: in a mode for data above the dial frequency. */
data class RigState(val hz: Long, val mode: String, val upper: Boolean) {
    val text get() = "${rigMhz(hz)} MHz · $mode"
}

internal fun rigMhz(hz: Long): String = String.format(Locale.US, "%.6f", hz / 1e6).let { s -> s.trimEnd('0').let { it.padEnd(s.indexOf('.') + 4, '0') } }

internal interface RigTalk {
    /** Whether this is the radio it's meant for. Throws when another model answers. */
    fun present(): Boolean
    fun read(): RigState?
    /** Asks for [hz] and upper sideband data. Whether it worked is up to [read]. */
    fun set(hz: Long)
}

/** Opens the cable at each speed until [rig] answers, and closes it again after [use]. */
internal fun <T> withRig(rig: HfRig, open: (Int) -> RadioCable, use: (RigTalk) -> T): T {
    if (!CABLE_IN_USE.compareAndSet(false, true)) throw IOException("Something else in the app is using the USB cable. Stop it first.")
    try {
        for (speed in rig.speeds) open(speed).use { c -> val t = rig.talk(c); if (t.present()) return use(t) }
        throw IOException(rig.noAnswer)
    } finally { CABLE_IN_USE.set(false) }
}

internal fun readRig(rig: HfRig, open: (Int) -> RadioCable): RigState = withRig(rig, open) { it.read() ?: throw IOException(rig.noAnswer) }

/** Sets [hz] and upper sideband data, and returns only once the radio reports both. */
internal fun tuneRig(rig: HfRig, hz: Long, open: (Int) -> RadioCable): RigState = withRig(rig, open) { t ->
    t.set(hz)
    var now: RigState? = null
    repeat(4) {
        now = t.read() ?: now
        now?.let { if (abs(it.hz - hz) < 10 && it.upper) return@withRig it } // a radio may round to 10 Hz
        Thread.sleep(100)
    }
    throw IOException(now?.let { "The ${rig.label} didn't change as asked. It's on ${it.text}." } ?: rig.noAnswer)
}

/** Collects what comes back until [found] gives something, for up to [ms]. */
private fun <T> RadioCable.await(ms: Long, heard: ArrayList<Byte>, found: () -> T?): T? {
    val until = System.nanoTime() + ms * 1_000_000; val buf = ByteArray(4_096)
    while (true) {
        found()?.let { return it }
        if (System.nanoTime() > until) return null
        val n = read(buf); for (i in 0 until n) heard += buf[i]
    }
}

/** Yaesu's text commands, each ending in a semicolon. */
internal class YaesuTalk(private val cable: RadioCable) : RigTalk {
    private val heard = ArrayList<Byte>()
    private fun say(command: String) = cable.write("$command;".toByteArray(Charsets.ISO_8859_1))

    /** The value after [what]. An echo of the question has none, and "?" answers something else. */
    private fun ask(what: String): String? {
        heard.clear(); say(what)
        return cable.await(700, heard) {
            var got: String? = null
            while (got == null) {
                val end = heard.indexOf(';'.code.toByte()); if (end < 0) break
                val line = String(ByteArray(end) { heard[it] }, Charsets.ISO_8859_1); heard.subList(0, end + 1).clear()
                if (line.length > what.length && line.startsWith(what)) got = line.drop(what.length)
            }
            got
        }
    }

    override fun present(): Boolean {
        say("") // ends anything half said at another speed
        val id = ask("ID") ?: return false
        if (id != "0135") throw IOException("This radio answered, but it isn't an FT-891.")
        return true
    }

    override fun read(): RigState? {
        val hz = ask("FA")?.toLongOrNull() ?: return null
        val mode = ask("MD0") ?: return null
        return RigState(hz, MODES[mode] ?: "mode $mode", mode == DATA_U)
    }

    override fun set(hz: Long) {
        say("ST0") // in split it would transmit on the other VFO
        if (ask("ST") != "0") throw IOException("The FT-891 didn't turn split off, so its frequency was left alone.")
        say("FA%09d".format(Locale.US, hz)); say("MD0$DATA_U")
    }

    private companion object {
        const val DATA_U = "C"
        val MODES = mapOf("1" to "LSB", "2" to "USB", "3" to "CW", "4" to "FM", "5" to "AM", "6" to "RTTY-LSB", "7" to "CW-R", "8" to "DATA-LSB",
            "9" to "RTTY-USB", "B" to "FM-N", DATA_U to "DATA-USB", "D" to "AM-N")
    }
}

/** Icom's CI-V frames, as the G90 speaks them: FE FE to from command data FD. */
internal class XieguTalk(private val cable: RadioCable) : RigTalk {
    private val heard = ArrayList<Byte>()
    private var address = 0

    private fun say(vararg command: Int) = cable.write(ByteArray(command.size + 5) { i ->
        when (i) { 0, 1 -> 0xfe; 2 -> address; 3 -> ME; command.size + 4 -> 0xfd; else -> command[i - 4] }.toByte()
    })

    /** What follows [command] in the radio's answer, at least [size] bytes. Echoes of our own frames are skipped. */
    private fun ask(command: Int, size: Int, ms: Long = 700): List<Int>? {
        heard.clear(); say(command)
        return cable.await(ms, heard) {
            var got: List<Int>? = null
            while (got == null) {
                val end = heard.indexOf(0xfd.toByte()); if (end < 0) break
                val frame = List(end) { heard[it].toInt() and 255 }; heard.subList(0, end + 1).clear()
                val at = frame.lastIndexOf(0xfe) + 1
                if (at >= 2 && frame.size >= at + 3 + size && frame[at] == ME && frame[at + 1] == address && frame[at + 2] == command) got = frame.drop(at + 3)
            }
            got
        }
    }

    /** G90s don't all use the same address. */
    override fun present() = listOf(0x70, 0x88, 0xa4).any { address = it; ask(3, 5, 400) != null }

    override fun read(): RigState? {
        val hz = ask(3, 5)?.let(::civHz) ?: return null
        val mode = ask(4, 1)?.first() ?: return null
        return RigState(hz, MODES[mode] ?: "mode $mode", mode == USB)
    }

    override fun set(hz: Long) {
        say(5, *civDigits(hz))
        // U-D may be reported as USB. It's left alone, since setting USB could take the radio out of it.
        if (ask(4, 1)?.first() != USB) say(6, USB)
    }

    private companion object {
        const val ME = 0xe0; const val USB = 1
        val MODES = mapOf(0 to "LSB", USB to "USB", 2 to "AM", 3 to "CW", 5 to "FM", 7 to "CW-R")
    }
}

/** Two digits to a byte, the last two first. */
internal fun civDigits(hz: Long): IntArray { var left = hz; return IntArray(5) { val two = (left % 100).toInt(); left /= 100; (two / 10 shl 4) or two % 10 } }

/** Null when a digit isn't one. */
internal fun civHz(b: List<Int>): Long? {
    var hz = 0L
    for (v in b.take(5).reversed()) { if (v shr 4 > 9 || v and 15 > 9) return null; hz = hz * 100 + (v shr 4) * 10 + (v and 15) }
    return hz
}

/** The USB serial port [rig] is likely on. The FT-891 has one of its own; the G90's is in its cable or sound interface. */
fun pluggedRig(ctx: Context, rig: HfRig): UsbDevice? {
    val known = ctx.getSystemService(UsbManager::class.java)?.deviceList?.values.orEmpty().filter { isSilabs(it) || isFtdi(it) || isCh340(it) }
    return if (rig == HfRig.Ft891) known.firstOrNull { it.productId == CP2105 } ?: known.firstOrNull() else known.firstOrNull { it.productId != CP2105 }
}

private fun isSilabs(d: UsbDevice) = d.vendorId == SILABS && d.productId in SILABS_CHIPS

/** Opens [device] with DTR and RTS off: through many cables and interfaces either one would make the radio transmit. */
fun openRigCable(ctx: Context, device: UsbDevice, speed: Int): RadioCable = when {
    isFtdi(device) -> openFtdi(ctx, device, speed, rts = false)
    isCh340(device) -> Ch340Cable(ctx, device, dtr = false, rts = false, speed = speed)
    else -> device.getInterface(0).let { face -> // the first port of a CP2105 is its "Enhanced" one, which takes commands
        UsbSerialCable(ctx, device, face, { line -> setUpCp210x(speed) { r, v, data -> line.controlTransfer(0x41, r, v, face.id, data, data.size, 1_000) == data.size } })
    }
}

/** Sets a CP210x to [speed] 8N1 with DTR and RTS off and no flow control. [out] sends a request, value and data, and is false when refused. */
internal fun setUpCp210x(speed: Int, out: (Int, Int, ByteArray) -> Boolean) {
    val none = ByteArray(0)
    val ok = out(0x00, 1, none) && out(0x07, 0x300, none) && out(0x13, 0, ByteArray(16)) &&
        out(0x1e, 0, ByteArray(4) { (speed shr (8 * it)).toByte() }) && out(0x03, 0x0800, none)
    if (!ok) throw IOException("The radio's USB port didn't answer. Unplug it, plug it back in and try again.")
}
