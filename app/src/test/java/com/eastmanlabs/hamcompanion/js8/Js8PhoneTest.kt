package com.eastmanlabs.hamcompanion.js8

import com.eastmanlabs.hamcompanion.sdr.AUDIO_RATE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Random
import java.util.concurrent.atomic.AtomicLong

class Js8PhoneTest {
    companion object { val words by lazy { Js8WordList(File("src/main/assets/js8-words.bin").readBytes()) } }

    /** The published fingerprint of the list: any missing or moved word would turn text into other words. */
    @Test fun wordListIsWhole() {
        assertEquals(262_144, words.size)
        var h = 0x811c9dc5.toInt()
        fun add(b: Int) { h = (h xor (b and 255)) * 0x01000193 }
        for (n in 0 until words.size) { val w = words.word(n)!!; for (i in 0..3) add(w.length shr (8 * i)); w.forEach { add(it.code) } }
        assertEquals(0x2c2236ac, h); assertNull(words.word(262_144)); assertNull(words.word(-1))
    }

    @Test fun findsTheLongestWord() {
        for (n in listOf(0, 500, 10_000, 200_000, 262_142)) { val w = words.word(n)!!; assertEquals(w, words.word(words.longest(w)!!)) }
        assertEquals("ANTENNA", words.word(words.longest("ANTENNA")!!)); assertNull(words.longest("")); assertNull(words.longest("\u4e2d")); assertEquals("E", words.word(words.longest("E\u4e2d")!!))
    }

    @Test fun carriesRealText() {
        for (t in listOf("GOOD MORNING FROM COLORADO, ANTENNA IS A 10M DIPOLE AT 25FT", "TNX FER QSO 73", "WX: -5C / SNOW? 100% YES", "XQZJ 0123456789")) for (s in Js8Speed.entries) {
            val f = js8Message("K1ABC", null, "W9XYZ", null, t, s, words); assertTrue(f.isNotEmpty())
            assertEquals("$s", t, f.drop(1).joinToString("") { js8Part(it, words)!!.text!! })
        }
        assertTrue("words take less time than letters", js8Seconds("K1ABC", "W9XYZ", "GOOD MORNING FROM COLORADO", Js8Speed.Normal, words)!! <= 60)
    }

    /** Time that moves only when somebody waits or plays. */
    private class Room : Js8Sound {
        val now = AtomicLong(1_000_000_003_000); val played = ArrayList<Pair<Long, FloatArray>>(); @Volatile var open = false
        override fun usbName(): String? = null
        override fun listen(source: Js8Source, hz: Long, stop: () -> Boolean, got: (FloatArray, Int) -> Unit) { open = true; while (!stop()) Thread.sleep(2); open = false }
        override fun play(source: Js8Source, sound: FloatArray, stop: () -> Boolean) { played += now.get() to sound; now.addAndGet(sound.size * 1_000L / AUDIO_RATE) }
    }
    private fun until(what: String, ok: () -> Boolean) { val end = System.nanoTime() + 20_000_000_000; while (!ok()) { assertTrue(what, System.nanoTime() < end); Thread.sleep(5) } }

    @Test fun whatOnePhoneSendsAnotherReads() {
        for (speed in listOf(Js8Speed.Normal, Js8Speed.Turbo)) {
            val room = Room(); val began = room.now.get()
            val a = Js8Phone({ words }, room, room.now::get, { room.now.addAndGet(it) })
            assertFalse("not while the sound is off", a.send("K1ABC", "FN42", null, "CQ CQ CQ", "", speed))
            a.start(Js8Source.Microphone); assertTrue(a.send("K1ABC", "FN42", "W9XYZ", null, "hello from the park", speed))
            until("sent") { a.sending == null }; assertNull(a.error)
            assertEquals("HELLO FROM THE PARK", a.listener.messages.single().text); a.stop(); assertFalse(a.listening)
            room.played.forEach { assertEquals("starts on time", (speed.delay * 1_000).toLong(), it.first % (speed.seconds * 1_000), ) }

            // The same air, heard by another phone with some noise.
            var now = began; val b = Js8Listener({ words }, { now }, { it() }); val r = Random(1); val x = FloatArray(1_024); val end = room.now.get() + speed.seconds * 1_000L + 2_000
            var at = 0L
            while (now < end) {
                for (i in x.indices) x[i] = (r.nextGaussian() * 0.02).toFloat()
                for ((t, s) in room.played) { val o = (t - began) * AUDIO_RATE / 1_000; for (i in x.indices) { val k = at + i - o; if (k in s.indices) x[i] += 0.05f * s[k.toInt()] } }
                at += x.size; now = began + at * 1_000 / AUDIO_RATE; b.process(x, x.size)
            }
            val m = b.messages.single(); assertEquals("$speed", "K1ABC to W9XYZ: HELLO FROM THE PARK", js8Line(m)); assertTrue(m.whole); assertEquals(speed, m.speed)
            b.clear(); assertTrue(b.messages.isEmpty())
        }
    }

    @Test fun stopEndsSending() {
        val room = Room(); val a = Js8Phone({ words }, room, System::currentTimeMillis); a.start(Js8Source.Microphone)
        assertTrue(a.send("K1ABC", null, null, "CQ CQ CQ", "", Js8Speed.Slow)); assertFalse("one at a time", a.send("K1ABC", null, null, "CQ CQ CQ", "", Js8Speed.Slow))
        assertEquals("K1ABC: CQ CQ CQ", a.sending); a.stopSending(); Thread.sleep(150); assertNull(a.sending); assertTrue(room.played.isEmpty()); assertTrue(a.listener.messages.isEmpty())
        assertFalse(a.send("K1ABC", null, "W9XYZ", null, "\u4e2d", Js8Speed.Normal)); a.stop(); until("closed") { !room.open }
    }

    @Test fun saysTheMessageInOneLine() {
        val m = Js8Text("K1ABC", "@ALLCALL", "CQ CQ CQ", "FN42", "", Js8Speed.Normal, 1_000f, -7, 0, true)
        assertEquals("K1ABC: CQ CQ CQ FN42", js8Line(m)); assertEquals("K1ABC to W9XYZ: SNR -08", js8Line(m.copy(to = "W9XYZ", command = "SNR", grid = null, text = "-08")))
        assertEquals("? to W9XYZ: HI …", js8Line(m.copy(from = null, to = "W9XYZ", command = null, grid = null, text = "HI", whole = false)))
        assertTrue(js8Status(0, 0).startsWith("Listening")); assertEquals("1 message heard", js8Status(3, 1)); assertTrue(js8Loudness(0f).startsWith("No sound"))
    }
}
