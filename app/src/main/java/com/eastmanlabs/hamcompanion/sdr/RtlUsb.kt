// Copyright 2024 Jacobo Tarrio Barreiro. All rights reserved.
// Copyright 2013 Google Inc. All rights reserved.
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//     http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.
//
// Changed for Ham Companion: rewritten in Kotlin for Android from Web RTL-SDR (https://github.com/jtarrio/webrtlsdr),
// with direct sampling and the bias tee left out and gain given in steps.

package com.eastmanlabs.hamcompanion.sdr

import java.io.IOException
import kotlin.math.floor
import kotlin.math.ln

/** The USB messages a receiver understands. */
interface UsbPipe : AutoCloseable {
    val maker: String?
    val model: String?
    /** False when the receiver refuses. */
    fun write(value: Int, index: Int, data: ByteArray): Boolean
    /** At least [length] bytes, or null when the receiver refuses. */
    fun read(value: Int, index: Int, length: Int): ByteArray?
    /** Fills [block] with the next samples, waiting for them. */
    fun samples(block: ByteArray)
}

/** Messages to the RTL2832U chip. */
private class RtlCom(val pipe: UsbPipe) {
    private fun put(value: Int, index: Int, data: ByteArray) {
        for (i in 0..5) { if (i > 0) Thread.sleep(i * 5L); if (pipe.write(value, index or 0x10, data)) return }
        throw IOException("The receiver stopped answering. Unplug it, plug it back in and try again.")
    }
    private fun get(value: Int, index: Int, length: Int): ByteArray {
        for (i in 0..5) { if (i > 0) Thread.sleep(i * 5L); pipe.read(value, index, maxOf(8, length))?.let { if (it.size >= length) return it.copyOf(length) } }
        throw IOException("The receiver stopped answering. Unplug it, plug it back in and try again.")
    }
    private fun byte(v: Int) = byteArrayOf(v.toByte())

    fun usb(address: Int, value: Int, length: Int) = put(address, 0x100, if (length == 1) byte(value) else byteArrayOf(value.toByte(), (value shr 8).toByte()))
    fun sys(address: Int, value: Int) = put(address, 0x200, byte(value))
    fun sys(address: Int): Int = get(address, 0x200, 1)[0].toInt() and 255
    fun demod(page: Int, address: Int, value: Int, length: Int = 1) {
        put((address shl 8) or 0x20, page, if (length == 1) byte(value) else byteArrayOf((value shr 8).toByte(), value.toByte()))
        get(0x0120, 0x0a, 1)
    }
    fun i2c(chip: Int, register: Int, value: Int) = put(chip, 0x600, byteArrayOf(register.toByte(), value.toByte()))
    fun i2c(chip: Int, register: Int, values: ByteArray) {
        for (i in values.indices step 7) put(chip, 0x600, byte(register + i) + values.copyOfRange(i, minOf(i + 7, values.size)))
    }
    fun i2cRead(chip: Int, register: Int, length: Int): ByteArray { put(chip, 0x600, byte(register)); return get(chip, 0x600, length) }
    fun gpio(pin: Int, on: Boolean) {
        val bit = 1 shl pin
        sys(0x3004, sys(0x3004) and bit.inv()); sys(0x3003, sys(0x3003) or bit)
        val r = sys(0x3001); sys(0x3001, if (on) r or bit else r and bit.inv())
    }
    /** The tuner only listens while this is open, which keeps chatter out of the signal. */
    fun <T> tuner(block: () -> T): T { demod(1, 1, 0x18); val r = block(); demod(1, 1, 0x10); return r }
}

/** Filter settings from a frequency in MHz up: open drain, tracking filter, and low-pass filters. */
private class Mux(val mhz: Double, val drain: Int, val rf: Int, val low: Int)
private val MUX = listOf(
    Mux(0.0, 8, 0x02, 0xdf), Mux(50.0, 8, 0x02, 0xbe), Mux(55.0, 8, 0x02, 0x8b), Mux(60.0, 8, 0x02, 0x7b), Mux(65.0, 8, 0x02, 0x69), Mux(70.0, 8, 0x02, 0x58),
    Mux(75.0, 0, 0x02, 0x44), Mux(90.0, 0, 0x02, 0x34), Mux(110.0, 0, 0x02, 0x24), Mux(140.0, 0, 0x02, 0x14), Mux(180.0, 0, 0x02, 0x13), Mux(250.0, 0, 0x02, 0x11),
    Mux(280.0, 0, 0x02, 0x00), Mux(310.0, 0, 0x41, 0x00), Mux(588.0, 0, 0x40, 0x00))
/** The same for the RTL-SDR Blog V4. */
private val MUX_V4 = listOf(
    Mux(0.0, 0, 0x02, 0xdf), Mux(2.2, 8, 0x02, 0xdf), Mux(50.0, 8, 0x02, 0xbe), Mux(55.0, 8, 0x02, 0x8b), Mux(60.0, 8, 0x02, 0x7b), Mux(65.0, 8, 0x02, 0x69),
    Mux(70.0, 8, 0x02, 0x58), Mux(75.0, 8, 0x02, 0x44), Mux(85.0, 0, 0x02, 0x44), Mux(90.0, 0, 0x02, 0x34), Mux(110.0, 0, 0x02, 0x24), Mux(112.0, 8, 0x02, 0x24),
    Mux(140.0, 8, 0x02, 0x14), Mux(172.0, 0, 0x02, 0x14), Mux(180.0, 0, 0x02, 0x13), Mux(242.0, 8, 0x02, 0x13), Mux(250.0, 8, 0x02, 0x11), Mux(280.0, 8, 0x02, 0x00),
    Mux(310.0, 8, 0x41, 0x00), Mux(588.0, 8, 0x40, 0x00))

private const val XTAL = 28_800_000L
private const val IF_HZ = 3_570_000L

/** Starting values for the tuner's registers 0x05 to 0x1f. */
private val TUNER_START = intArrayOf(
    0x83, 0x32, 0x75, 0xc0, 0x40, 0xd6, 0x6c, 0xf5, 0x63, 0x75, 0x68, 0x64, 0x83, 0x80, 0x00, 0x0f, 0x00, 0xc0, 0x30, 0x48, 0xcc, 0x60, 0x00, 0x54, 0xae, 0x4a, 0xc0)

/** The R820T, R860 and R828D tuner chips. */
private class R8xx(private val com: RtlCom, private val chip: Int, private val v4: Boolean) {
    private val r828d = chip == R828D
    private val mux = if (v4) MUX_V4 else MUX
    private val vcoRef = if (r828d) 1 else 2
    private val regs = IntArray(TUNER_START.size)
    private var locked = false
    private var input = -1
    var xtal = XTAL

    private fun mask(at: Int, value: Int, mask: Int) { regs[at - 5] = (regs[at - 5] and mask.inv()) or (value and mask) }
    private fun write(at: Int, value: Int, mask: Int) { mask(at, value, mask); com.i2c(chip, at, regs[at - 5]) }
    /** The chip sends its bits in reverse. */
    private fun read(length: Int) = com.i2cRead(chip, 0, length).map { Integer.reverse(it.toInt()) ushr 24 }

    fun open() {
        com.demod(1, 0xb1, 0x1a); com.demod(0, 0x08, 0x4d); com.demod(1, 0x15, 0x01)
        com.tuner {
            TUNER_START.copyInto(regs); com.i2c(chip, 5, ByteArray(regs.size) { regs[it].toByte() })
            Thread.sleep(5)
            setUp()
        }
        input = -1
    }

    fun close() = com.tuner {
        for ((at, v) in listOf(0x06 to 0xb1, 0x05 to 0xb3, 0x07 to 0x3a, 0x08 to 0x40, 0x09 to 0xc0, 0x0a to 0x3a, 0x0c to 0x35, 0x0f to 0x68, 0x11 to 0x03, 0x17 to 0xf4, 0x19 to 0x0c)) write(at, v, 0xff)
    }

    fun gain(step: Int?) {
        write(0x05, if (step == null) 0 else 0x10, 0x10); write(0x07, if (step == null) 0x10 else 0, 0x10); write(0x0c, if (step == null) 0x0b else 0x08, 0x9f)
        if (step != null) { write(0x05, (step + 1) / 2, 0x0f); write(0x07, step / 2, 0x0f) }
    }

    /** The last stage, 0 to 15. [gain] puts it back to its usual 8. */
    fun lastStage(level: Int) = write(0x0c, level, 0x0f)

    fun frequency(hz: Long) {
        val up = if (v4 && hz < XTAL) XTAL else 0
        val lo = hz + up + IF_HZ
        setMux(lo); setPll(lo)
        if (v4) {
            val to = if (hz < XTAL) 2 else if (hz < 250_000_000) 1 else 0
            if (input != to) {
                input = to
                write(0x06, if (to == 2) 0x08 else 0, 0x08); write(0x05, when (to) { 0 -> 0; 1 -> 0x60; else -> 0x20 }, 0x60)
                com.gpio(5, to != 2)
            }
        } else if (r828d) {
            val to = if (hz > 345_000_000) 0 else 1
            if (input != to) { input = to; write(0x05, if (to == 0) 0 else 0x60, 0x60) }
        }
    }

    private fun setMux(hz: Long) {
        val m = mux.last { hz / 1e6 >= it.mhz }
        write(0x17, m.drain, 0x08); write(0x1a, m.rf, 0xc3); write(0x1b, m.low, 0xff); write(0x10, 0, 0x0b); write(0x08, 0, 0x3f); write(0x09, 0, 0x3f)
    }

    private fun setPll(hz: Long) {
        write(0x10, 0, 0x10); write(0x1a, 0, 0x0c); write(0x12, 0x80, 0xe0)
        var div = floor(ln(1_770_000_000.0 / hz) / ln(2.0)).toInt().coerceIn(0, 6)
        val vco = hz * (1L shl (div + 1))
        val tune = (read(5)[4] and 0x30) shr 4
        if (tune > vcoRef) div = maxOf(0, div - 1) else if (tune < vcoRef) div = minOf(6, div + 1)
        val n = (vco / (2 * xtal)).toInt(); val rest = vco % (2 * xtal)
        if (n > 63) { locked = false; return }
        val sdm = minOf(65535L, 32768 * rest / xtal).toInt()
        mask(0x10, div shl 5, 0xe0); mask(0x12, if (rest == 0L) 0x08 else 0, 0x08)
        mask(0x14, (n - 13) / 4 + ((n - 13) % 4 shl 6), 0xff); mask(0x15, sdm and 255, 0xff); mask(0x16, sdm shr 8, 0xff)
        com.i2c(chip, 0x10, ByteArray(7) { regs[0x10 - 5 + it].toByte() })
        waitForLock()
        write(0x1a, 0x08, 0x08)
    }

    private fun waitForLock() {
        for (round in 0..1) {
            for (i in 1..4) { if (read(3)[2] and 0x40 != 0) { locked = true; return }; Thread.sleep(i * 5L) }
            if (round == 0) write(0x12, 0x60, 0xe0)
        }
        locked = false
    }

    private fun calibrate(): Int {
        var cap = 0
        for (round in 0..1) {
            write(0x0b, 0x60, 0x60); write(0x0f, 0x04, 0x04); write(0x10, 0, 0x03)
            setPll(56_000_000)
            if (!locked) throw IOException("The receiver's tuner didn't start. Unplug it, plug it back in and try again.")
            write(0x0b, 0x10, 0x10); write(0x0b, 0, 0x10); write(0x0f, 0, 0x04)
            cap = read(5)[4] and 0x0f
            if (cap == 0x0f) cap = 0
            if (cap == 0) break
        }
        return cap
    }

    private fun setUp() {
        write(0x0c, 0, 0x0f); write(0x13, 0x31, 0x3f); write(0x1d, 0, 0x38)
        val cap = calibrate()
        write(0x0a, 0x10 or cap, 0x1f); write(0x0b, 0x6b, 0xef); write(0x07, 0, 0x80); write(0x06, 0x10, 0x30); write(0x1e, 0x40, 0x60)
        write(0x05, 0, 0x80); write(0x1f, 0, 0x80); write(0x0f, 0, 0x80); write(0x19, 0x60, 0x60); write(0x1d, 0xe5, 0xc7); write(0x1c, 0x24, 0xf8)
        write(0x0d, 0x53, 0xff); write(0x0e, 0x75, 0xff); write(0x05, 0, 0x60); write(0x06, 0, 0x08); write(0x11, 0x38, 0x08); write(0x17, 0x30, 0x30)
        write(0x0a, 0x40, 0x60); write(0x1d, 0, 0x38); write(0x1c, 0, 0x04); write(0x06, 0, 0x40); write(0x1a, 0x30, 0x30); write(0x1d, 0x18, 0x38)
        write(0x1c, 0x24, 0x04); write(0x1e, 0x0d, 0x1f); write(0x1a, 0x20, 0x30)
    }

    companion object {
        const val R820T = 0x34; const val R828D = 0x74
        fun isAt(com: RtlCom, chip: Int): Boolean = com.tuner { runCatching { com.i2cRead(chip, 0, 1)[0].toInt() == 0x69 }.getOrDefault(false) }
    }
}

/** A receiver plugged into this phone. */
class RtlUsb private constructor(private val com: RtlCom, private val chip: R8xx, override val tuner: SdrTuner) : SdrSource {
    private var ppm = 0
    private var center = 0L
    private var rate = 0
    private var gain: Int? = null
    private var started = false
    private var closed = false
    private val xtal get() = floor(XTAL * (1 + ppm / 1_000_000.0)).toLong()

    /** One change at a time, and none after closing. */
    @Synchronized private fun change(block: () -> Unit) { if (!closed) block() }

    override fun sampleRate(hz: Int) = change {
        rate = hz
        val ratio = ((xtal shl 22) / hz).toInt() and 0x0ffffffc
        com.demod(1, 0x9f, (ratio shr 16) and 0xffff, 2); com.demod(1, 0xa1, ratio and 0xffff, 2)
        com.demod(1, 0x01, 0x14); com.demod(1, 0x01, 0x10)
    }

    override fun correction(ppm: Int) = change {
        this.ppm = ppm
        val off = -Math.floorDiv(ppm * (1L shl 24), 1_000_000L).toInt()
        com.demod(1, 0x3e, (off shr 8) and 0x3f); com.demod(1, 0x3f, off and 255)
        chip.xtal = xtal
        val m = -((IF_HZ shl 22) / xtal).toInt()
        com.demod(1, 0x19, (m shr 16) and 0x3f); com.demod(1, 0x1a, (m shr 8) and 255); com.demod(1, 0x1b, m and 255)
        if (center != 0L) frequency(center)
        if (rate != 0) sampleRate(rate)
    }

    override fun frequency(hz: Long) = change { com.tuner { chip.frequency(hz) }; center = hz }
    override fun gain(step: Int?) = change { gain = step; com.tuner { chip.gain(step) } }

    /** At the usual level, the noise at 1090 MHz is less than one step of the samples, and weak signals are lost in rounding. This makes it about 6 steps of 127. */
    override fun mostGain() = change { gain(GAINS - 1); com.tuner { chip.lastStage(13) } }

    override fun read(block: ByteArray) {
        if (!started) { start(); started = true }
        com.pipe.samples(block)
    }
    internal fun start() = change { com.usb(0x2148, 0x0210, 2); com.usb(0x2148, 0, 2) }

    @Synchronized override fun close() {
        if (closed) return
        runCatching { chip.close() }
        closed = true; com.pipe.close()
    }

    companion object {
        /** Gain steps the chip has. */
        const val GAINS = 31

        fun open(pipe: UsbPipe): RtlUsb {
            try {
                val com = RtlCom(pipe)
                com.usb(0x2000, 0x09, 1); com.usb(0x2158, 0x0200, 2); com.usb(0x2148, 0x0210, 2)
                com.sys(0x300b, 0x22); com.sys(0x3000, 0xe8)
                com.demod(1, 0x01, 0x14); com.demod(1, 0x01, 0x10)
                for (a in 0x15..0x1b) com.demod(1, a, 0)
                intArrayOf(0xca, 0xdc, 0xd7, 0xd8, 0xe0, 0xf2, 0x0e, 0x35, 0x06, 0x50, 0x9c, 0x0d, 0x71, 0x11, 0x14, 0x71, 0x74, 0x19, 0x41, 0xa5).forEachIndexed { i, v -> com.demod(1, 0x1c + i, v) }
                com.demod(0, 0x19, 0x05); com.demod(1, 0x93, 0xf0); com.demod(1, 0x94, 0x0f); com.demod(1, 0x11, 0); com.demod(1, 0x04, 0)
                com.demod(0, 0x61, 0x60); com.demod(0, 0x06, 0x80); com.demod(1, 0xb1, 0x1b); com.demod(0, 0x0d, 0x83)
                val at = listOf(R8xx.R820T, R8xx.R828D).firstOrNull { R8xx.isAt(com, it) }
                    ?: throw IOException("This receiver has a tuner chip this app can't run by itself. Try \"Use the SDR driver app\".")
                val chip = R8xx(com, at, at == R8xx.R828D && pipe.maker == "RTLSDRBlog" && pipe.model == "Blog V4")
                chip.open()
                return RtlUsb(com, chip, SdrTuner(if (at == R8xx.R820T) 5 else 6, GAINS)).apply { gain(null); correction(0) }
            } catch (e: Exception) { pipe.close(); throw e }
        }
    }
}
