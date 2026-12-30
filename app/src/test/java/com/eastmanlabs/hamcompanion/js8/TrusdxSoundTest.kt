package com.eastmanlabs.hamcompanion.js8

import com.eastmanlabs.hamcompanion.sdr.AUDIO_RATE
import com.eastmanlabs.hamcompanion.winlink.CABLE_IN_USE
import com.eastmanlabs.hamcompanion.winlink.KeyWatch
import com.eastmanlabs.hamcompanion.winlink.RadioCable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Random
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class TrusdxSoundTest {
    private val words get() = Js8PhoneTest.words

    /** A (tr)uSDX on its cable. It is deaf until [bootsAt], and hears what [air] gives for each sample since the start. */
    private inner class Radio(val now: () -> Long = System::nanoTime, val bootsAt: Double = 0.0, val answers: Boolean = true, val stuckOn: Long? = null,
        val step: () -> Unit = { Thread.sleep(20) }, val air: (Long) -> Float = { 0.3f * sin(2 * PI * 700 * it / TRUSDX_RX_RATE).toFloat() }) : RadioCable {
        val sent = ByteArrayOutputStream(); val watch = KeyWatch(); val overs = CopyOnWriteArrayList<ByteArrayOutputStream>()
        @Volatile var gone = false; @Volatile var closed = false; @Volatile var hz = 7_000_000L; @Volatile var streaming = false; @Volatile var unkeyedAt = 0L
        private val began = now(); private val out = ByteArrayOutputStream(); private val word = StringBuilder(); private var at = 0L
        val seconds get() = (now() - began) / 1e9
        val text get() = synchronized(this) { sent.toString("ISO-8859-1") }
        override fun read(buf: ByteArray): Int {
            step(); if (gone) throw IOException("the USB cable came unplugged")
            synchronized(this) {
                val to = (seconds * TRUSDX_RX_RATE).toLong()
                if (streaming && !watch.keyed) { out.write("US".toByteArray()); while (at < to) out.write(trusdxByte(air(at++)).toInt()); out.write(';'.code) }
                at = to; val b = out.toByteArray(); out.reset(); b.copyInto(buf); return b.size
            }
        }
        @Synchronized override fun write(bytes: ByteArray, n: Int) {
            if (gone) throw IOException("the USB cable came unplugged"); check(!closed)
            sent.write(bytes, 0, n); if (seconds < bootsAt) return
            for (i in 0 until n) {
                val was = watch.keyed; watch.sent(byteArrayOf(bytes[i]), 1); val c = (bytes[i].toInt() and 255).toChar()
                if (watch.keyed && !was) { overs += ByteArrayOutputStream(); word.setLength(0); continue }
                if (watch.keyed) { overs.last().write(bytes[i].toInt()); continue }
                if (was) { unkeyedAt = now(); word.setLength(0) }
                if (c != ';') { word.append(c); continue }
                val w = word.toString(); word.setLength(0)
                when { w == "UA2" -> streaming = true; w == "UA0" -> streaming = false; w.length > 2 && w.startsWith("FA") -> hz = stuckOn ?: w.drop(2).toLong(); w == "FA" && answers -> out.write("FA%011d;".format(hz).toByteArray()) }
            }
        }
        override fun close() { closed = true }
        fun released() { assertFalse(watch.keyed); assertTrue(closed); assertTrue(gone || text.endsWith(";RX;;RX;;RX;UA0;")); assertFalse(CABLE_IN_USE.get()) }
    }
    private fun until(what: String, seconds: Int = 20, ok: () -> Boolean) { val end = System.nanoTime() + seconds * 1_000_000_000L; while (!ok()) { assertTrue(what, System.nanoTime() < end); Thread.sleep(5) } }
    private fun phone(r: Radio, answerMs: Long = 8_000): Js8Phone { val s = TrusdxSound(answerMs) { r }; return Js8Phone({ words }, object : Js8Sound {
        override fun usbName(): String? = null
        override fun listen(source: Js8Source, hz: Long, stop: () -> Boolean, got: (FloatArray, Int) -> Unit) = s.listen(hz, stop, got)
        override fun play(source: Js8Source, sound: FloatArray, stop: () -> Boolean) = s.play(sound, stop)
    }) }
    private fun Js8Phone.end(r: Radio) { stop(); until("closed") { r.closed && !CABLE_IN_USE.get() }; r.released() }

    @Test fun changesTheRateWithoutChangingTheSound() {
        for ((from, to) in listOf(TRUSDX_RX_RATE to AUDIO_RATE, AUDIO_RATE to TRUSDX_TX_RATE)) for (hz in listOf(500, 1_500, 2_700)) {
            val out = ArrayList<Float>(); Resampler(from, to).run(FloatArray(from) { sin(2 * PI * hz * it / from).toFloat() }, from) { out += it }
            assertTrue("${out.size}", abs(out.size - to) <= 1)
            // What is left after taking out the tone itself is distortion.
            var s = 0.0; var c = 0.0; val part = out.subList(200, out.size - to % hz - 200); var all = 0.0
            for ((i, v) in part.withIndex()) { val p = 2 * PI * hz * i / to; s += v * sin(p); c += v * kotlin.math.cos(p); all += v * v }
            val tone = 2 * sqrt(s * s + c * c) / part.size; val rest = sqrt(maxOf(0.0, all / part.size - tone * tone / 2))
            assertEquals("$from to $to at $hz", 1.0, tone, 0.06); assertTrue("$from to $to at $hz: $rest", rest < 0.05)
        }
    }

    @Test fun repliesComeApartFromSound() {
        val said = ArrayList<String>(); val s = TrusdxStream(said::add); val out = FloatArray(64)
        val b = byteArrayOf(0x80.toByte(), 0xC0.toByte())
        val all = "UA2;US".toByteArray() + b + ";ID020;FA00007078000;US".toByteArray() + b
        var n = 0; for (x in all) n += s.take(byteArrayOf(x), 1, out)
        assertEquals(4, n); assertEquals(0.5f, out[0], 0.001f); assertEquals(listOf("UA2", "ID020", "FA00007078000"), said)
        for (v in -200..200) assertTrue(trusdxByte(v / 200f) != ';'.code.toByte())
    }

    /** Heard through the radio, right after a stretch without sound such as our own transmission leaves. */
    @Test fun readsWhatTheRadioHears() {
        val speed = Js8Speed.Normal; val start = 1_000_000_010_000L // ten seconds into a turn
        val frames = js8Message("W9XYZ", null, "K1ABC", null, "GOOD MORNING", speed, words); val waves = frames.map { js8Sound(js8Tones(it, speed), speed, 1_200f, TRUSDX_RX_RATE) }
        val first = (30_000L - start % 15_000 + (speed.delay * 1_000).toLong()); val r = Random(3); var t = 0L
        val air = { i: Long -> var v = (r.nextGaussian() * 0.04).toFloat(); for ((k, w) in waves.withIndex()) { val o = i - (first + k * 15_000L) * TRUSDX_RX_RATE / 1_000; if (o in w.indices) v += 0.05f * w[o.toInt()] }; v }
        val radio = Radio({ t }, step = { t += 20_000_000 }, air = air)
        val heard = Js8Listener({ words }, { start + t / 1_000_000 }, { it() }); val end = (first + frames.size * 15_000 + 3_000) * 1_000_000
        var given = 0L
        TrusdxSound(nanos = { t }) { radio }.listen(7_078_000, { if (t in 2_000_000_000..9_000_000_000) radio.streaming = false else if (t > 9_000_000_000) radio.streaming = true; t > end }) { x, n -> given += n; heard.process(x, n) }
        assertEquals(7_078_000L, radio.hz); assertEquals("no time lost", end / 1e9, given.toDouble() / AUDIO_RATE, 0.15)
        assertEquals("W9XYZ to K1ABC: GOOD MORNING", js8Line(heard.messages.single())); assertTrue(heard.messages.single().whole); radio.released()
    }

    @Test fun whatItTransmitsCanBeRead() {
        val r = Radio(); val a = phone(r); val speed = Js8Speed.Turbo
        a.start(Js8Source.Trusdx, 14_078_000); until("tuned") { r.hz == 14_078_000L && a.level > 0.1f }; assertTrue(r.overs.isEmpty())
        val before = System.currentTimeMillis(); assertTrue(a.send("K1ABC", "FN42", "W9XYZ", null, "HI", speed)); var keyedAt = 0L
        until("sending") { r.watch.keyed }; keyedAt = System.currentTimeMillis()
        assertEquals("on time", speed.delay * 1_000.0, (keyedAt % (speed.seconds * 1_000)).toDouble(), 150.0)
        until("sent", 40) { a.sending == null }; assertNull(a.error); assertFalse(r.watch.keyed); assertTrue(before < keyedAt)
        until("hears again") { a.level > 0.1f }; a.end(r)

        val length = js8Sound(js8Tones(js8Message("K1ABC", "FN42", "W9XYZ", null, "HI", speed, words)[0], speed), speed, 1_500f, TRUSDX_TX_RATE).size
        var now = 1_000_000_002_000L - 1_000_000_002_000L % 6_000; val b = Js8Listener({ words }, { now }, { it() })
        fun feed(x: FloatArray) { for (i in x.indices step 320) { val p = x.copyOfRange(i, minOf(i + 320, x.size)); now += p.size / 32; b.process(p, p.size) } }
        feed(FloatArray(6 * AUDIO_RATE))
        for (over in r.overs) {
            val raw = over.toByteArray().let { it.copyOf(it.size - 4) }; assertTrue("${raw.size} of $length", abs(raw.size - length) < 20) // the rest is ";RX;"
            val turn = FloatArray(6 * AUDIO_RATE); var at = (speed.delay * AUDIO_RATE).toInt()
            Resampler(TRUSDX_TX_RATE, AUDIO_RATE).run(FloatArray(raw.size) { ((raw[it].toInt() and 255) - 128) / 128f }, raw.size) { if (at < turn.size) turn[at++] = it }
            feed(turn)
        }
        feed(FloatArray(AUDIO_RATE)); assertEquals("K1ABC to W9XYZ: HI", js8Line(b.messages.single()))
    }

    @Test fun stopUnkeysAtOnce() {
        val r = Radio(); val a = phone(r); a.start(Js8Source.Trusdx, 7_078_000); until("tuned") { a.level > 0.1f }
        assertTrue(a.send("K1ABC", null, null, "CQ CQ CQ", "", Js8Speed.Turbo)); until("sending") { r.watch.keyed }; Thread.sleep(300)
        var t = System.nanoTime(); a.stopSending(); until("unkeyed") { !r.watch.keyed }
        assertTrue("${(r.unkeyedAt - t) / 1_000_000} ms", r.unkeyedAt - t < 150_000_000); assertTrue(a.listening); assertNull(a.error)
        // Leaving the page while it transmits.
        assertTrue(a.send("K1ABC", null, null, "CQ CQ CQ", "", Js8Speed.Turbo)); until("sending again") { r.watch.keyed }
        t = System.nanoTime(); a.stop(); until("unkeyed") { !r.watch.keyed }; assertTrue(r.unkeyedAt - t < 150_000_000); a.end(r); assertNull(a.error)
    }

    @Test fun waitsForARadioThatRestarts() {
        val r = Radio(bootsAt = 3.0); val a = phone(r); a.start(Js8Source.Trusdx, 21_078_000); until("tuned") { a.level > 0.1f }
        assertEquals(21_078_000L, r.hz); assertNull(a.error); a.end(r)
    }

    @Test fun neverTransmitsWithoutTheRightFrequency() {
        for ((r, says) in listOf(Radio(answers = false) to "didn't answer", Radio(stuckOn = 7_030_000) to "didn't change")) {
            val sound = TrusdxSound(600) { r }; var refused = ""
            val e = runCatching { sound.listen(7_078_000, { if (refused.isEmpty()) refused = runCatching { sound.play(FloatArray(3_200)) { false } }.exceptionOrNull()?.message.orEmpty(); false }) { _, _ -> } }.exceptionOrNull()
            assertTrue("${e?.message}", says in e?.message.orEmpty()); assertTrue(refused, "hasn't confirmed" in refused); assertFalse("TX0;" in r.text); r.released()
        }
    }

    @Test fun saysSoWhenTheCableComesOutWhileTransmitting() {
        val r = Radio(); val a = phone(r); a.start(Js8Source.Trusdx, 7_078_000); until("tuned") { a.level > 0.1f }
        assertTrue(a.send("K1ABC", null, null, "CQ CQ CQ", "", Js8Speed.Turbo)); until("sending") { r.watch.keyed }
        r.gone = true; a.stop(); until("warned") { a.error != null }; assertTrue(a.error!!, "Check the radio" in a.error!!); until("closed") { r.closed && !CABLE_IN_USE.get() }
    }

    @Test fun takesTurnsWithWinlink() {
        assertTrue(CABLE_IN_USE.compareAndSet(false, true)); val r = Radio(); val a = phone(r)
        try { a.start(Js8Source.Trusdx, 7_078_000); until("refused") { a.error != null }; assertTrue("still in use" in a.error!!); assertEquals("", r.text) } finally { CABLE_IN_USE.set(false) }
    }
}
