package com.eastmanlabs.hamcompanion.radio.dm32

import com.eastmanlabs.hamcompanion.radio.ChannelSound
import com.eastmanlabs.hamcompanion.radio.RadioError
import com.eastmanlabs.hamcompanion.radio.RadioFiles
import com.eastmanlabs.hamcompanion.radio.RadioModel
import com.eastmanlabs.hamcompanion.radio.RadioSnapshot
import com.eastmanlabs.hamcompanion.staging.channelsToSave
import com.eastmanlabs.hamcompanion.radio.ferrite.FE_NO_ZONE
import com.eastmanlabs.hamcompanion.staging.offsetTone
import com.eastmanlabs.hamcompanion.winlink.CABLE_IN_USE
import com.eastmanlabs.hamcompanion.winlink.RadioCable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException

private fun ByteArray.put(at: Int, vararg b: Int) = apply { b.forEachIndexed { i, x -> this[at + i] = x.toByte() } }
private fun ByteArray.put(at: Int, s: String) = apply { s.toByteArray().copyInto(this, at) }
private fun ff(n: Int) = ByteArray(n) { -1 }

/** A radio on the end of a cable. [answer] gets each request whole. Its clock runs only while the app waits. */
private class FakeRadio(private val step: Int = 200, val answer: (ByteArray) -> ByteArray) : RadioCable {
    val asked = mutableListOf<ByteArray>()
    var clock = 0L
    var closed = false
    private var out = ByteArray(0)
    override fun write(bytes: ByteArray, n: Int) { bytes.copyOf(n).let { asked += it; out += answer(it) } }
    override fun read(buf: ByteArray): Int {
        if (out.isEmpty()) { clock += 100; return 0 }
        val n = minOf(step, out.size); clock += n / 11; out.copyInto(buf, 0, 0, n); out = out.copyOfRange(n, out.size); return n
    }
    override fun close() { closed = true }
}

/** Baofeng's firmware over [flash], which starts at 0. */
private class Factory(val flash: ByteArray, val status: ByteArray = byteArrayOf(0x50, 0, 0)) : (ByteArray) -> ByteArray {
    var inside = false
    /** Reads answered with a byte missing before they come out right. */
    var short = 0
    /** Reads answered whole, but for another address. */
    var astray = 0
    override fun invoke(q: ByteArray): ByteArray {
        val word = String(q, Charsets.ISO_8859_1)
        return when {
            inside && q[0] == 'R'.code.toByte() && q.size == 6 -> {
                val a = u(q[1]) or (u(q[2]) shl 8) or (u(q[3]) shl 16); val n = u(q[4]) or (u(q[5]) shl 8)
                (byteArrayOf('W'.code.toByte()) + q.copyOfRange(1, 6) + flash.copyOfRange(a, a + n)).let { if (short-- > 0) it.copyOf(it.size - 1) else if (n > 1 && astray-- > 0) it.put(1, 1) else it }
            }
            word == "PSEARCH" -> byteArrayOf(6) + "DP570UV".toByteArray()
            word == "PASSSTA" -> status
            word == "SYSINFO" -> byteArrayOf(6)
            q.contentEquals(byteArrayOf(0x56, 0, 0, 0, 1)) -> byteArrayOf(0x56, 0, 14) + "DM32.01.01.049".toByteArray()
            q.contentEquals(byteArrayOf(0x56, 0, 0, 0, 10)) -> byteArrayOf(0x56, 0, 8) + ByteArray(8).put(0, 0, 0x10, 0, 0, 0xFF, 0x8F, 0x0C, 0)
            word.endsWith("PROGRAM") && q.size == 12 -> byteArrayOf(6)
            q.contentEquals(byteArrayOf(2)) -> ff(8)
            q.contentEquals(byteArrayOf(6)) -> { inside = true; byteArrayOf(6) }
            else -> ByteArray(0)
        }
    }
}

/** RadioFoundry, which keeps its own [flash] from 0x700000 and leaves what Baofeng's firmware had ([before]) at the bottom. */
private class Foundry(val flash: ByteArray, val before: ByteArray = ff(0xC9000)) : (ByteArray) -> ByteArray {
    override fun invoke(q: ByteArray): ByteArray {
        if (q.size != 8 || q[0] != 'R'.code.toByte()) return ByteArray(0)
        val a = (2..5).fold(0) { v, i -> (v shl 8) or u(q[i]) }; val n = (u(q[6]) shl 8) or u(q[7])
        val b = when (u(q[1])) {
            9 -> ByteArray(46).put(0, 3, 0, 0, 0, 4).put(8, "0.9.2").put(24, "20261220120000")
            1 -> minOf(n, 2_045).let { if (a >= 0x700000) flash.copyOfRange(a - 0x700000, a - 0x700000 + it) else before.copyOfRange(a, a + it) }
            else -> return "-".toByteArray()
        }
        return byteArrayOf('R'.code.toByte(), (b.size shr 8).toByte(), b.size.toByte()) + b
    }
}

private class WaveX(val zones: List<Pair<ByteArray, List<ByteArray>>>, val old: Boolean = false) : (ByteArray) -> ByteArray {
    override fun invoke(q: ByteArray): ByteArray {
        if (q.size < 6 || u(q[0]) != 0xAB || u(q[1]) != 0xCD || q.drop(2).dropLast(1).sum().toByte() != q.last()) return ByteArray(0)
        val p = q.copyOfRange(5, q.size - 1)
        val a = when (q[2].toInt().toChar()) {
            'I' -> ByteArray(40).put(0, "WAVEX DM-32 1.8")
            'k' -> if (old) ByteArray(1) else zones.drop(u(p[0])).take(2).let { some -> byteArrayOf(zones.size.toByte(), p[0], some.size.toByte()) + some.map { it.first }.fold(ByteArray(0), ByteArray::plus) }
            'c' -> (u(p[1]) or (u(p[2]) shl 8)).let { i -> zones[u(p[0])].second.drop(i).take(25).let { some -> p + byteArrayOf(some.size.toByte()) + some.fold(ByteArray(0), ByteArray::plus) } }
            else -> ByteArray(1)
        }
        val body = byteArrayOf((q[2].toInt() or 0x80).toByte(), a.size.toByte(), (a.size shr 8).toByte()) + a
        return byteArrayOf(0xAB.toByte(), 0xCD.toByte()) + body + body.sum().toByte()
    }
}

@RunWith(RobolectricTestRunner::class)
class Dm32Test {
    @get:Rule val tmp = TemporaryFolder()
    private val notes = mutableListOf<String>()

    private fun read(r: FakeRadio): RadioSnapshot = runBlocking {
        val (firmware, image) = Dm32Session(Dm32Line(r, { d, b -> notes += "$d ${b.size}" }, { r.clock }), { notes += it }, { r.clock += it }).read {}
        dm32Snapshot(DM32_ADDRESS, firmware, image, 1_000)
    }
    private fun problem(r: FakeRadio) = runCatching { read(r) }.exceptionOrNull().let { it as RadioError }.message!!
    private fun RadioSnapshot.ch(zone: Int, i: Int) = groups[zone].channels[i] as Dm32Channel

    private fun factoryRecord(name: String, rx: IntArray, tx: IntArray, mode: Int, wide: Int, rest: ByteArray.() -> Unit = {}) =
        ByteArray(48).put(0, name + "\u0000left over").also { it[16] = 0 }.put(0x10, *rx).put(0x14, *tx).put(0x18, mode, wide).apply(rest)

    /** Block [n] kept at page [page]. */
    private fun ByteArray.block(page: Int, n: Int, fill: ByteArray.() -> Unit) = ff(0x1000).apply { fill(); this[0xFFF] = n.toByte() }.copyInto(this, page * 0x1000)

    private fun factoryFlash() = ff(0xC9000).apply {
        for (p in 1..0xC8) this[p * 0x1000 + 0xFFF] = 0
        block(3, 2) { fill(0x11) } // factory calibration
        block(9, 0x12) {
            put(0, 86, 0)
            factoryRecord("REPEATER", intArrayOf(0x00, 0x40, 0x69, 0x14), intArrayOf(0x00, 0x40, 0x63, 0x14), 0x04, 0x80) { put(0x21, 0xFF, 0xFF, 0x35, 0x10) }.copyInto(this, 0x10)
            factoryRecord("TALK", intArrayOf(0x00, 0x00, 0x10, 0x44), intArrayOf(0x00, 0x00, 0x60, 0x44), 0x14, 0) { put(0x1D, 0x13) }.copyInto(this, 0x40)
            for (i in 2 until 84) ff(48).copyInto(this, 0x10 + i * 48)
        }
        block(7, 0x13) {
            factoryRecord("WEATHER", intArrayOf(0x00, 0x50, 0x25, 0x16), intArrayOf(0xFF, 0xFF, 0xFF, 0xFF), 0, 0) { put(0x21, 0x23, 0x80, 0, 0) }.copyInto(this, 0)
            factoryRecord("LOOSE", intArrayOf(0x00, 0x00, 0x52, 0x14), intArrayOf(0x00, 0x00, 0x52, 0x14), 0, 0x80).copyInto(this, 48)
        }
        block(20, 0x42) { put(2, 0x0F, 2) }
        block(21, 0x44) { put(24, ByteArray(24).put(2, "Colorado").let { String(it, Charsets.ISO_8859_1) }) }
        block(30, 0x5C) {
            put(0, 1); ByteArray(145).put(0, "Denver").put(0x10, 3).put(0x11, 85, 0, 1, 0, 2, 0).copyInto(this, 0x10)
        }
    }

    @Test fun readsBaofengsFirmware() {
        val radio = FakeRadio(answer = Factory(factoryFlash()))
        val s = read(radio)
        assertEquals("Baofeng DM32.01.01.049", s.firmware); assertEquals(RadioModel.Dm32, s.model); assertFalse(s.writable)
        assertEquals(listOf("Denver", "No zone"), s.groups.map { it.name }); assertEquals(FE_NO_ZONE, s.groups[1].index)
        // In the zone's order, not the radio's list order.
        assertEquals(listOf("WEATHER", "REPEATER", "TALK"), s.groups[0].channels.map { it.nameText })
        assertEquals(listOf("LOOSE"), s.groups[1].channels.map { it.nameText })
        with(s.ch(0, 1)) { assertEquals(146_940_000L, rxHz); assertEquals(146_340_000L, txHz); assertEquals("103.5", toneText); assertEquals("", rxToneText); assertEquals(ChannelSound.Fm, sound); assertEquals("−0.6 · 103.5", offsetTone(this)) }
        with(s.ch(0, 2)) { assertEquals(441_000_000L, rxHz); assertEquals("DMR · CC 3 · TS 2 · Colorado", digitalText); assertEquals(ChannelSound.Other, sound) }
        with(s.ch(0, 0)) { assertEquals(162_550_000L, rxHz); assertTrue(txDisabled); assertEquals("D023", rxToneText); assertEquals(ChannelSound.NarrowFm, sound) }
        // It asks and reads, and nothing else: no write, and the calibration page is only looked at for its number.
        val words = radio.asked.filter { it.size == 7 }.map { String(it) }.toSet()
        assertEquals(setOf("PSEARCH", "PASSSTA", "SYSINFO"), words)
        assertTrue(radio.asked.none { it[0] == 'W'.code.toByte() })
        assertEquals(1, radio.asked.count { it.size == 6 && it[0] == 'R'.code.toByte() && u(it[2]) shr 4 == 3 && it[3] == 0.toByte() })
        assertTrue("the log keeps room for the start: ${notes.size}", notes.size < 40)
    }

    @Test fun asksAgainAfterACutShortReadAndGivesUpAfterThree() {
        val f = Factory(factoryFlash()); f.short = 2
        assertEquals(3, read(FakeRadio(answer = f)).groups[0].channels.size)
        assertTrue("stopped answering" in problem(FakeRadio(answer = Factory(factoryFlash()).also { it.short = 99 })))
    }

    @Test fun anAnswerForAnotherAddressIsThrownAwayWhole() {
        val f = Factory(factoryFlash()); f.astray = 2
        assertEquals(3, read(FakeRadio(answer = f)).groups[0].channels.size)
    }

    @Test fun passwordsAndStrangeMemoryStopIt() {
        assertTrue("password" in problem(FakeRadio(answer = Factory(factoryFlash(), byteArrayOf(0x50, 1, 0)))))
        read(FakeRadio(answer = Factory(factoryFlash(), byteArrayOf(0x50, -1, -1)))) // never set
        assertTrue("block 12" in problem(FakeRadio(answer = Factory(factoryFlash().also { it.block(50, 0x12) {} }))))
        assertTrue("no channel list" in problem(FakeRadio(answer = Factory(factoryFlash().also { it[0x9FFF] = 0 }))))
        assertTrue("doesn't look like channels" in problem(FakeRadio(answer = Factory(factoryFlash().also { it.fill(0x3B, 0x9010, 0x9FF0); it.fill(-1, 0x7000, 0x7FFF) }))))
        assertTrue("calls itself DP999XX" in problem(FakeRadio { byteArrayOf(6) + "DP999XX".toByteArray() }))
    }

    private fun foundryFlash() = ff(0xB0000).apply {
        fun rec(at: Int, name: String, vararg rx: Int, rest: ByteArray.() -> Unit) = ff(56).put(0, name).put(0x10, *rx).put(0x14, *rx).put(0x18, 0, 0).put(0x20, 0xFF, 0xFF, 0xFF, 0xFF).put(0x33, 0).apply(rest).copyInto(this, at)
        put(0x3780, 0b101).fill(0, 0x3781, 0x3790)
        rec(0x3790, "SIMPLEX", 0, 0, 0x52, 0x14) { put(0x22, 0x85, 0x08).put(0x33, 2) }
        rec(0x3790 + 56, "DELETED", 0, 0, 0x53, 0x14) {}
        rec(0x3790 + 112, "WX", 0, 0x50, 0x25, 0x16) { put(0x20, 0x23, 0xC0).put(0x33, 4) }
        for (b in 0..6) fill(0, 0x9B1B0 + b * 0x1C10, 0x9B1C0 + b * 0x1C10)
        put(0x9B1B0 + 0x1C10, 2) // bank 2: channel 258
        rec(0x9B1C0 + 0x1C10 + 56, "HOTSPOT", 0, 0, 0x30, 0x43) { put(0x18, 1).put(0x2C, 7).put(0x2E, 3, 0).put(0x31, 0x40) }
        ff(24).put(0, "Parrot").put(16, 0, 0, 0x99, 0x90).copyInto(this, 0xA7620 + 48)
        fill(0, 0x8010, 0x8030); put(0x8010, 0b10)
        ff(0xB0).put(0, "Mine").put(16, 2, 1, 1, 0, 0, 0).copyInto(this, 0x8030 + 0xB0)
        put(0x806F, 0)
    }

    @Test fun readsRadioFoundry() {
        val radio = FakeRadio(answer = Foundry(foundryFlash()))
        val s = read(radio)
        assertEquals("RadioFoundry 0.9.2", s.firmware)
        assertEquals(listOf("Mine", "No zone"), s.groups.map { it.name })
        assertEquals(listOf("HOTSPOT", "SIMPLEX"), s.groups[0].channels.map { it.nameText }); assertEquals(listOf("WX"), s.groups[1].channels.map { it.nameText })
        with(s.ch(0, 0)) { assertEquals(258, number); assertEquals(433_000_000L, rxHz); assertEquals("DMR · CC 7 · TS 2 · Parrot", digitalText) }
        with(s.ch(0, 1)) { assertEquals("88.5", toneText); assertEquals(ChannelSound.Fm, sound); assertEquals(145_200_000L, rxHz) }
        with(s.ch(1, 0)) { assertTrue(txDisabled); assertEquals("D023I", rxToneText); assertEquals(ChannelSound.NarrowFm, sound) }
        // Only reads after the two questions it ignored: no control request, which can change the radio, and no write.
        assertTrue(radio.asked.drop(2).all { it.size == 8 && it[0] == 'R'.code.toByte() && u(it[1]) in setOf(1, 9) })
    }

    @Test fun aNewRadioFoundryShowsWhatBaofengsFirmwareLeft() {
        // Its own place is erased, or still full of something else.
        for (own in listOf(ff(0xB0000), ByteArray(0xB0000) { (it * 7 + it / 256).toByte() })) {
            val s = read(FakeRadio(answer = Foundry(own, factoryFlash())))
            assertEquals("RadioFoundry 0.9.2, with the channels Baofeng's firmware left", s.firmware)
            assertEquals(listOf("WEATHER", "REPEATER", "TALK"), s.groups[0].channels.map { it.nameText })
            assertEquals("DMR · CC 3 · TS 2 · Colorado", s.ch(0, 2).digitalText)
        }
        assertTrue("no channel list" in problem(FakeRadio(answer = Foundry(ff(0xB0000)))))
    }

    private fun zone(kind: Int, flags: Int, count: Int, name: String) = ByteArray(22).put(0, kind, flags, count, 0).put(4, name)
    private fun wavexRecord(name: String, rx: Int, tx: Int, rest: ByteArray.() -> Unit = {}) = ByteArray(40).put(0, name.take(14)).apply {
        for (i in 0..3) { this[14 + i] = (rx shr 8 * i).toByte(); this[18 + i] = (tx shr 8 * i).toByte() }; put(26, 1); rest()
    }

    @Test fun readsWaveX() {
        val many = List(30) { wavexRecord("HOME $it", 146_000_000 + it * 5_000, 146_000_000 + it * 5_000) }
        val s = read(FakeRadio(answer = WaveX(listOf(
            zone(0, 0, 1, "WaveX") to listOf(wavexRecord("BUILT IN", 146_520_000, 146_520_000)),
            zone(3, 1, 30, "Home") to many,
            zone(3, 0, 3, "Digital") to listOf(
                wavexRecord("A long name of ", 441_000_000, 446_000_000) { put(26, 2, 1, 0x15).put(30, 0x1C, 0x0C).put(35, "16") },
                wavexRecord("TOWER", 118_300_000, 0) { put(26, 5) },
                wavexRecord("CODE", 147_000_000, 147_600_000) { put(22, 0xE8, 0x03, 0x13, 0x80) }),
        ))))
        assertEquals("WaveX 1.8", s.firmware)
        assertEquals(listOf("Home", "Digital"), s.groups.map { it.name }) // the hidden built-in one is left out
        assertEquals(30, s.groups[0].channels.size); assertEquals("HOME 29", s.ch(0, 29).nameText)
        with(s.ch(1, 0)) { assertEquals("A long name of16", nameText); assertEquals("DMR · CC 5 · TS 2 · TG 3100", digitalText); assertEquals(ChannelSound.Other, sound) }
        with(s.ch(1, 1)) { assertTrue(txDisabled); assertEquals(ChannelSound.Am, sound) }
        with(s.ch(1, 2)) { assertEquals("100.0", rxToneText); assertEquals("D023", toneText); assertEquals(147_600_000L, txHz) }
        assertTrue("1.4.1" in problem(FakeRadio(answer = WaveX(emptyList(), old = true))))
    }

    @Test fun aSilentRadioSaysWhatToCheck() {
        val r = FakeRadio { ByteArray(0) }
        assertEquals(DM32_NO_ANSWER, problem(r)); assertTrue("${r.clock}", r.clock < 20_000)
    }

    @Test fun backupsHoldEveryFirmware() {
        val files = RadioFiles(tmp.root)
        for (r in listOf(Factory(factoryFlash()), Foundry(foundryFlash()), WaveX(listOf(zone(3, 1, 1, "Z") to listOf(wavexRecord("A", 146_520_000, 146_520_000)))))) {
            val s = read(FakeRadio(answer = r))
            assertEquals(s, files.loadBackup(files.saveBackup(s)))
            files.saveSnapshot(s); assertEquals(s, files.loadSnapshot(RadioModel.Dm32))
        }
        assertTrue(runCatching { Dm32Image.unpack(byteArrayOf(0, 0, 0, 0, 1, 0, 0, 9, 9, 1)) }.exceptionOrNull() is IOException)
        assertTrue(runCatching { Dm32Image.unpack(byteArrayOf(7)) }.exceptionOrNull() is IOException)
    }

    @Test fun presetsTakeTheAnalogChannels() {
        val saved = channelsToSave(read(FakeRadio(answer = Factory(factoryFlash()))).groups[0].channels)
        assertEquals(listOf("WEATHER", "REPEATER"), saved.channels.map { it.name }); assertEquals(listOf("TALK: not an FM or AM channel"), saved.leftOut)
    }

    @Test fun theProgrammerTakesTheCableAndGivesItBack() = runBlocking {
        val cable = FakeRadio(answer = Foundry(foundryFlash())); val busy = MutableStateFlow<String?>(null)
        assertEquals(DM32_ADDRESS, Dm32Programmer({ cable }, busy).readAll().address)
        assertTrue(cable.closed); assertFalse(CABLE_IN_USE.get()); assertNull(busy.value)
        val gone = runCatching { Dm32Programmer({ throw IOException("the USB cable came unplugged") }, busy).readAll() }.exceptionOrNull()
        assertEquals("The USB cable came unplugged.", gone!!.message); assertFalse(CABLE_IN_USE.get()); assertNull(busy.value)
        CABLE_IN_USE.set(true)
        try { assertTrue("Winlink or JS8" in runCatching { Dm32Programmer({ cable }, busy).readAll() }.exceptionOrNull()!!.message!!); assertTrue(CABLE_IN_USE.get()) } finally { CABLE_IN_USE.set(false) }
    }

    @Test fun setsUpAnFtdiCableAndDropsItsStatusBytes() {
        val sent = mutableListOf<Triple<Int, Int, Int>>()
        setUpFtdi(false) { r, v, i -> sent += Triple(r, v, i); true }
        assertTrue(Triple(1, 0x0302, 1) in sent); assertTrue(Triple(3, 26, 0) in sent); assertTrue(Triple(4, 8, 1) in sent)
        assertTrue(runCatching { setUpFtdi(true) { r, _, _ -> r != 3 } }.exceptionOrNull() is IOException)
        val b = ByteArray(8).put(0, 1, 0x60, 10, 11, 1, 0x60, 12, 0)
        assertEquals(3, dropStatus(b, 7, 4)); assertArrayEquals(byteArrayOf(10, 11, 12), b.copyOf(3))
        assertEquals(0, dropStatus(ByteArray(2), 2, 64)); assertEquals(0, dropStatus(ByteArray(0), 0, 64))
    }
}
