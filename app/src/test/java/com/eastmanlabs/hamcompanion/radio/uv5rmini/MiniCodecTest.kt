package com.eastmanlabs.hamcompanion.radio.uv5rmini

import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.Tone
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class MiniCodecTest {
    @Test fun xorIsItsOwnInverseAndLeavesFf() {
        val raw = byteArrayOf(0x00, 0x12, 0xFF.toByte(), 0x43, 0x7A)
        assertArrayEquals(raw, miniXor(miniXor(raw)))
        assertEquals(0xFF.toByte(), miniXor(raw)[2])
    }

    @Test fun nameIsTwelveCharacters() {
        val ch = MiniChannel(0, ByteArray(MINI_CH_SIZE) { 0xFF.toByte() })
        val s = Station("n", StationKind.Repeater, "NI6BB", 146.88, 146.28, Tone.Ctcss(103.5), Tone.None, "FM", 0.0, 0.0, null, null, "t", LocalDate.of(2026, 12, 25))
        val written = ch.withStation(s, "ABCDEFGHIJKLMNOP", txDisable = false, slot = 0) as MiniChannel
        assertEquals("ABCDEFGHIJKL", written.nameText)
        assertEquals(146_880_000L, written.rxHz)
        assertEquals(146_280_000L, written.txHz)
        assertEquals("103.5", written.toneText)
        assertFalse(written.txDisabled)
    }

    @Test fun duplexOffIsReceiveOnly() {
        val ch = MiniChannel(2, FakeMini.record(462.5625, 467.5625, 0, "GMRS"))
        val s = Station("g", StationKind.Gmrs, "WRAA", 462.5625, 467.5625, Tone.None, Tone.None, "FM", 0.0, 0.0, null, null, "t", LocalDate.of(2026, 12, 25))
        val written = ch.withStation(s, "GMRS", txDisable = true, slot = 2)
        assertTrue(written.txDisabled)
        assertEquals(0L, written.txHz)
        assertEquals(462_562_500L, written.rxHz)
    }

    @Test fun snapshotSplits999Channels() {
        val image = ByteArray(MINI_IMAGE) { 0xFF.toByte() }
        FakeMini.record(146.52, 146.52, 0, "CALL").copyInto(image, 0)
        val s = miniSnapshot("AA", "5RMINI", image, 1)
        assertEquals(10, s.groups.size)
        assertEquals(999, s.groups.sumOf { it.channels.size })
        assertEquals(100, s.groups[0].channels.size)
        assertEquals(99, s.groups[9].channels.size)
        assertEquals("CALL", s.groups[0].channels[0].nameText)
        assertEquals(12, s.model.nameMax)
    }

    @Test fun packedRegionsCoverTheClone() {
        var n = 0
        for ((start, size) in MINI_REGIONS) for (addr in start until start + size step MINI_READ_BLOCK) {
            assertEquals(n, miniPackedOffset(addr)); n += MINI_READ_BLOCK
        }
        assertEquals(MINI_IMAGE, n)
    }
}
