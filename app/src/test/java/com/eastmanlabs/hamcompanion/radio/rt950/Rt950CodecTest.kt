package com.eastmanlabs.hamcompanion.radio.rt950

import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.Tone
import com.eastmanlabs.hamcompanion.station.rpt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Record like Blue950's sim.js record(): BCD freq in 10 Hz, tones lo/hi, byte 15 = flags, name at 20. */
internal fun simRecord(mhz: Double, txMhz: Double?, rxTone: Int, txTone: Int, flags: Int, name: String): ByteArray {
    val b = ByteArray(32) { 0xFF.toByte() }
    fun bcd(f: Double): ByteArray { var v = Math.round(f * 1e5); return ByteArray(4) { val d = (v % 100).toInt(); v /= 100; ((d / 10) shl 4 or d % 10).toByte() } }
    bcd(mhz).copyInto(b, 0)
    txMhz?.let { bcd(it).copyInto(b, 4) }
    byteArrayOf(rxTone.toByte(), (rxTone shr 8).toByte(), txTone.toByte(), (txTone shr 8).toByte(), 0, 0, 0, flags.toByte()).copyInto(b, 8)
    name.toByteArray().copyInto(b, 20)
    return b
}

class Rt950CodecTest {
    @Test fun xorIsItsOwnInverse() {
        val data = Random(1).nextBytes(128)
        RT_KEYS.forEach { k -> assertArrayEquals(data, rtXor(rtXor(data, k), k)) }
    }

    @Test fun xorSkipsZeroFfKeyAndSpace() {
        val k = RT_KEYS[0] // "BHT "
        // index 0 key 'B': k xor FF unchanged · 1 'H': 00 unchanged · 2 'T': same as key unchanged · 3 ' ': anything unchanged · 4 'B': xored
        val data = byteArrayOf((k[0].toInt() xor 0xFF).toByte(), 0, k[2], 0x55, 0x55)
        assertArrayEquals(byteArrayOf(data[0], 0, k[2], 0x55, (0x55 xor k[0].toInt()).toByte()), rtXor(data, k))
        assertEquals(0xFF.toByte(), rtXor(byteArrayOf(0xFF.toByte()), k)[0])
    }

    @Test fun keyFromFrame() {
        val frame = "SEND".toByteArray() + byteArrayOf(0x12) + ByteArray(19) { it.toByte() } + byteArrayOf(0)
        assertArrayEquals(RT_KEYS[frame[9].toInt()], rtKeyFromFrame(frame))
    }

    @Test fun decodesSimRecord() {
        val c = Rt950Channel(1, simRecord(443.3, 448.3, 1230, 885, 0x06, "N2NSA"))
        assertEquals(443_300_000L, c.rxHz); assertEquals(448_300_000L, c.txHz)
        assertEquals("88.5", c.toneText); assertEquals("N2NSA", c.nameText); assertFalse(c.txDisabled); assertFalse(c.isEmpty)
        assertEquals("D023", Rt950Channel(0, simRecord(146.865, 146.265, 0, 1, 0x02, "DCS")).toneText)
    }

    @Test fun withStationRules() {
        val empty = Rt950Channel(4, ByteArray(32) { 0xFF.toByte() })
        val r = empty.withStation(rpt("NI6BB", 146.88, input = 146.28, tone = Tone.Ctcss(103.5)), "NI6BB2", false, 4) as Rt950Channel
        assertEquals(146_880_000L, r.rxHz); assertEquals(146_280_000L, r.txHz); assertEquals("103.5", r.toneText)
        assertEquals(0, r.bytes[14].toInt() and 15); assertEquals(0x06, r.bytes[15].toInt() and 0xFF)
        val g = empty.withStation(rpt("WSPQ", 462.6, input = 467.6, kind = StationKind.Gmrs), "WSPQG", true, 4) as Rt950Channel
        assertTrue(g.txDisabled); assertTrue(g.bytes.copyOfRange(4, 8).all { it == 0xFF.toByte() }); assertEquals(0, g.bytes[15].toInt() and 0x02)
        val n = empty.withStation(rpt("X", 146.52, notes = "Narrow FM"), "X", false, 4) as Rt950Channel
        assertEquals(0x40, n.bytes[15].toInt() and 0x40)
        assertEquals("W8ABCDEFGHIJ", empty.withStation(rpt("X", 146.52), "w8abcdefghijk", false, 4).nameText)
    }

    @Test fun withStationKeepsOldUneditedBytes() {
        val old = simRecord(146.52, 146.52, 0, 0, 0x06, "OLD").also { it[16] = 0x5A }
        val r = Rt950Channel(0, old).withStation(rpt("X", 147.0), "NEW", false, 0) as Rt950Channel
        assertEquals(0x5A.toByte(), r.bytes[16])
    }

    @Test fun clearedIsEmpty() = assertTrue(Rt950Channel(0, simRecord(146.52, 146.52, 0, 0, 6, "A")).cleared(0).isEmpty)

    @Test fun lockedFrom960() { assertFalse(Rt950Channel(959, ByteArray(32)).locked); assertTrue(Rt950Channel(960, ByteArray(32)).locked) }

    @Test fun changedBlocksOnlyBelow7800() {
        val a = ByteArray(RT_MEMORY); val b = a.copyOf()
        b[0x85] = 1; b[0x7800] = 1
        assertEquals(listOf(0x80), changedBlocks(a, b))
    }
}
