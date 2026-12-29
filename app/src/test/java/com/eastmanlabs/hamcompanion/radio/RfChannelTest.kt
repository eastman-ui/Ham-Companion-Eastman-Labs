package com.eastmanlabs.hamcompanion.radio

import com.eastmanlabs.hamcompanion.station.Tone
import com.eastmanlabs.hamcompanion.station.rpt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Independent MSB-first packer so tests don't trust the code under test. */
internal class Pack {
    private val bits = ArrayList<Int>()
    fun put(v: Long, n: Int) = apply { for (i in n - 1 downTo 0) bits += ((v shr i) and 1).toInt() }
    fun bytes(b: ByteArray) = apply { b.forEach { put((it.toInt() and 0xFF).toLong(), 8) } }
    fun build() = ByteArray(bits.size / 8) { i -> (0 until 8).fold(0) { a, j -> (a shl 1) or bits[i * 8 + j] }.toByte() }
}

internal const val F_SCAN = 1 shl 11
internal const val F_MAXPOWER = 1 shl 10

internal fun record(id: Int = 5, txHz: Long = 146_280_000, rxHz: Long = 146_880_000, txSub: Int = 10350, rxSub: Int = 0,
                    flags: Int = F_SCAN or (1 shl 8), pad: Int = 0, name: String = "NI6BB2", nameLast: Int = 0, dmr: ByteArray? = null): ByteArray {
    val n = name.toByteArray().copyOf(10).also { if (nameLast != 0) it[9] = nameLast.toByte() }
    val p = Pack().put(id.toLong(), 8).put(0, 2).put(txHz, 30).put(0, 2).put(rxHz, 30)
        .put(txSub.toLong(), 16).put(rxSub.toLong(), 16).put(flags.toLong(), 12).put(pad.toLong(), 4).bytes(n)
    dmr?.let { p.bytes(it) }
    return p.build()
}

class RfChannelTest {
    @Test fun roundTrips() {
        val b = record()
        assertEquals(25, b.size)
        val c = decodeRfChannel(b)!!
        assertArrayEquals(b, c.encode())
        assertEquals(146_880_000L, c.rxHz); assertEquals(146_280_000L, c.txHz); assertEquals(10350, c.txSub)
        assertEquals("NI6BB2", c.nameText); assertFalse(c.isEmpty); assertFalse(c.txDisabled)
    }

    @Test fun padBitsSurvive() {
        val b = record(pad = 0b1010, nameLast = 0x7F)
        assertArrayEquals(b, decodeRfChannel(b)!!.encode())
    }

    @Test fun dmrLength() {
        val b = record(dmr = byteArrayOf(0x53, 0x80.toByte()))
        assertEquals(27, b.size)
        val c = decodeRfChannel(b)!!
        assertArrayEquals(b, c.encode()); assertArrayEquals(byteArrayOf(0x53, 0x80.toByte()), c.dmrTail)
        assertNull(decodeRfChannel(b.copyOf(26)))
    }

    @Test fun emptySlot() = assertTrue(decodeRfChannel(record(txHz = 0, rxHz = 0, txSub = 0, name = ""))!!.isEmpty)

    @Test fun withStationKeepsUnknownFlags() {
        val slot = decodeRfChannel(record(id = 7, flags = F_SCAN or F_MAXPOWER, name = "OLD"))!!
        val c = slot.withStation(rpt("NI6BB", 146.88, input = 146.28, tone = Tone.Ctcss(103.5)), "NI6BB2", txDisable = false)
        assertEquals(7, c.id); assertEquals(146_880_000L, c.rxHz); assertEquals(146_280_000L, c.txHz)
        assertEquals(10350, c.txSub); assertEquals(0, c.rxSub); assertEquals(0, c.txMod); assertEquals(0, c.rxMod)
        assertTrue(c.flags and FLAG_WIDE != 0); assertFalse(c.txDisabled)
        assertTrue(c.flags and F_MAXPOWER != 0); assertTrue(c.flags and F_SCAN != 0)
        assertArrayEquals("NI6BB2".toByteArray().copyOf(10), c.name)
    }

    @Test fun talkaroundCleared() {
        val slot = decodeRfChannel(record(flags = F_SCAN or (1 shl 9)))!!
        val c = slot.withStation(rpt("NI6BB", 146.88, input = 146.28), "NI6BB2", txDisable = false)
        assertTrue(c.flags and (1 shl 9) == 0); assertTrue(c.flags and F_SCAN != 0)
    }

    @Test fun dcsAndRxOnly() {
        val slot = decodeRfChannel(record())!!
        val c = slot.withStation(rpt("W6X", 446.0, tone = Tone.Dcs(23)), "W6X70", txDisable = true)
        assertEquals(23, c.txSub); assertTrue(c.txDisabled)
    }

    @Test fun nameTruncatedTo10() =
        assertEquals("ABCDEFGHIJ", decodeRfChannel(record())!!.withStation(rpt("X", 146.0), "ABCDEFGHIJKL", false).nameText)

    @Test fun toneTextMatchesOldOffsetTone() {
        val c = ch(0)
        assertEquals("118.8", c.copy(txSub = 11880).toneText)
        assertEquals("D023", c.copy(txSub = 23).toneText)
        assertEquals("", c.copy(txSub = 0).toneText)
    }
}
