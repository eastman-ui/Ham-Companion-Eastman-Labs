package com.eastmanlabs.hamcompanion.winlink

import com.eastmanlabs.hamcompanion.radio.dm32.setUpFtdi
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException

class HfRadioControlTest {
    /** A cable that answers each finished command, in small pieces as a serial port does. */
    private abstract class Radio(val end: Int) : RadioCable {
        val sent = ByteArrayOutputStream(); private val command = ByteArrayOutputStream(); private val out = ArrayDeque<Byte>()
        var closed = 0; var right = true
        abstract fun answer(c: ByteArray): ByteArray
        override fun write(bytes: ByteArray, n: Int) {
            sent.write(bytes, 0, n)
            for (i in 0 until n) { command.write(bytes[i].toInt()); if (bytes[i].toInt() and 255 == end) { val a = answer(command.toByteArray()); command.reset(); if (right) out.addAll(a.toList()) else out += 0x55 } }
        }
        override fun read(buf: ByteArray): Int { if (out.isEmpty()) { Thread.sleep(5); return 0 }; var n = 0; while (n < 3 && out.isNotEmpty()) buf[n++] = out.removeFirst(); return n }
        override fun close() { closed++ }
    }

    private class Ft891(val id: String = "0135", val echo: Boolean = false, val stuck: Boolean = false, var split: String = "0") : Radio(';'.code) {
        var hz = "014074000"; var mode = "2"
        val text get() = sent.toString("ISO-8859-1")
        override fun answer(c: ByteArray): ByteArray {
            val s = String(c, Charsets.ISO_8859_1).dropLast(1)
            val a = when {
                s == "ID" -> "ID$id;"; s == "FA" -> "FA$hz;"; s == "MD0" -> "MD0$mode;"; s == "ST" -> "ST$split;"
                s == "ST0" -> { if (!stuck) split = "0"; "" }
                s.startsWith("FA") && s.length == 11 -> { if (!stuck) hz = s.drop(2); "" }
                s.startsWith("MD0") && s.length == 4 -> { mode = s.drop(3); "" }
                else -> "?;"
            }
            return ((if (echo) "$s;" else "") + a).toByteArray()
        }
    }

    private class G90(val address: Int = 0x70, val echo: Boolean = false, var mode: Int = 0) : Radio(0xfd) {
        var hz = 14_074_000L; val commands = ArrayList<List<Int>>()
        override fun answer(c: ByteArray): ByteArray {
            val f = c.map { it.toInt() and 255 }
            val own = if (echo) c else ByteArray(0)
            if (f[2] != address) return own
            val say = f.drop(4).dropLast(1); commands += say
            val a = when {
                say == listOf(3) -> listOf(3) + civDigits(hz).toList(); say == listOf(4) -> listOf(4, mode, 1)
                say[0] == 5 -> { hz = civHz(say.drop(1))!!; listOf(0xfb) }; say[0] == 6 -> { mode = say[1]; listOf(0xfb) }
                else -> listOf(0xfa)
            }
            return own + (listOf(0xfe, 0xfe, 0xe0, address) + a + 0xfd).map { it.toByte() }.toByteArray()
        }
    }

    private fun reason(r: Result<*>) = r.exceptionOrNull()?.message.orEmpty()

    @Test fun findsTheFt891sSpeedAndReadsIt() {
        val tried = ArrayList<Int>(); val r = Ft891()
        assertEquals(RigState(14_074_000, "USB", false), readRig(HfRig.Ft891) { tried += it; r.right = it == 9600; r })
        assertEquals(listOf(4800, 9600), tried); assertEquals(2, r.closed); assertFalse(CABLE_IN_USE.get())
    }

    @Test fun setsTheFt891AndChecksIt() {
        for (echo in listOf(false, true)) {
            val r = Ft891(echo = echo, split = "1")
            assertEquals(RigState(7_101_000, "DATA-USB", true), tuneRig(HfRig.Ft891, 7_101_000) { r })
            assertEquals("007101000", r.hz); assertEquals("0", r.split)
        }
    }

    @Test fun saysWhenTheFt891DoesntDoAsAsked() {
        assertEquals("The FT-891 didn't change as asked. It's on 14.074 MHz · DATA-USB.", reason(runCatching { tuneRig(HfRig.Ft891, 7_101_000) { Ft891(stuck = true) } }))
        val split = Ft891(stuck = true, split = "1")
        assertTrue("split" in reason(runCatching { tuneRig(HfRig.Ft891, 7_101_000) { split } })); assertFalse("FA007" in split.text)
        val other = Ft891(id = "0670")
        assertTrue("isn't an FT-891" in reason(runCatching { tuneRig(HfRig.Ft891, 7_101_000) { other } })); assertFalse("FA" in other.text)
        assertEquals(HfRig.Ft891.noAnswer, reason(runCatching { readRig(HfRig.Ft891) { Ft891().apply { right = false } } }))
    }

    @Test fun setsAG90AtAnyOfItsAddresses() {
        for (address in listOf(0x70, 0x88, 0xa4)) for (echo in listOf(false, true)) {
            val r = G90(address, echo)
            assertEquals(RigState(7_101_000, "USB", true), tuneRig(HfRig.G90, 7_101_000) { assertEquals(19200, it); r })
            assertEquals(7_101_000, r.hz)
        }
    }

    @Test fun leavesAG90sUpperSidebandModeAlone() {
        val r = G90(mode = 1); tuneRig(HfRig.G90, 7_101_000) { r }
        assertTrue(r.commands.none { it[0] == 6 })
    }

    /** Neither radio is ever sent a command that transmits. */
    @Test fun nothingSentCanTransmit() {
        val y = Ft891(); tuneRig(HfRig.Ft891, 7_101_000) { y }; readRig(HfRig.Ft891) { y }
        assertTrue(y.text.split(";").none { it.startsWith("TX") || it.startsWith("MX") || it.startsWith("AC") })
        val g = G90(); tuneRig(HfRig.G90, 7_101_000) { g }
        assertTrue(g.commands.all { it[0] in 3..6 })
    }

    @Test fun waitsItsTurnForTheCable() {
        assertTrue(CABLE_IN_USE.compareAndSet(false, true))
        try { assertTrue("using the USB cable" in reason(runCatching { readRig(HfRig.G90) { G90() } })); assertTrue(CABLE_IN_USE.get()) } finally { CABLE_IN_USE.set(false) }
        assertEquals("gone", reason(runCatching { readRig(HfRig.G90) { throw IOException("gone") } })); assertFalse(CABLE_IN_USE.get())
    }

    @Test fun civFrequencies() {
        assertArrayEquals(intArrayOf(0x00, 0x40, 0x07, 0x14, 0x00), civDigits(14_074_000))
        assertEquals(14_074_000L, civHz(listOf(0x00, 0x40, 0x07, 0x14, 0x00))); assertNull(civHz(listOf(0x0a, 0, 0, 0, 0)))
        assertEquals("7.1012", rigMhz(7_101_200)); assertEquals("14.000", rigMhz(14_000_000))
    }

    @Test fun setsUpEachChipWithTheTransmitLinesOff() {
        val sent = ArrayList<Triple<Int, Int, List<Byte>>>()
        setUpCp210x(19200) { r, v, d -> sent += Triple(r, v, d.toList()); true }
        assertEquals(Triple(0x07, 0x300, emptyList<Byte>()), sent[1]); assertEquals(listOf<Byte>(0, 0x4b, 0, 0), sent.single { it.first == 0x1e }.third)
        assertTrue(runCatching { setUpCp210x(19200) { r, _, _ -> r != 0x1e } }.exceptionOrNull() is IOException)

        val ch = ArrayList<Triple<Int, Int, Int>>()
        setUpCh340(false, false, { r, v, i -> ch += Triple(r, v, i); true }, { _, _ -> true }, 19200)
        assertEquals(Triple(0xa4, 0xffff, 0), ch.last()); assertTrue(Triple(0x9a, 0x1312, 0xd982) in ch); assertTrue(Triple(0x9a, 0x0f2c, 0x06) in ch)

        for ((speed, divisor) in listOf(38400 to (78 or 0xc000), 19200 to (156 or 0x8000), 9600 to (312 or 0x4000), 4800 to 625)) {
            val ft = ArrayList<Triple<Int, Int, Int>>()
            setUpFtdi(false, speed, rts = false) { r, v, i -> ft += Triple(r, v, i); true }
            assertTrue(Triple(1, 0x0300, 1) in ft); assertTrue("$speed $ft", Triple(3, divisor, 0) in ft)
        }
    }
}
