package com.eastmanlabs.hamcompanion.radio.ferrite

import com.eastmanlabs.hamcompanion.station.Tone
import com.eastmanlabs.hamcompanion.station.rpt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fixtures are real records read from the author's RT-950 on Ferrite v0.9.18. */
val FE_ZONE0 = "5765617468657200000000000000000000010000ff00ffffffff".unhexTest()
val FE_CH990 = "de03000080cdf7005758310000000000000000000000000000000000000000000000000b0400000400".unhexTest()
fun String.unhexTest() = ByteArray(length / 2) { substring(it * 2, it * 2 + 2).toInt(16).toByte() }

class FerriteRecordsTest {
    private val wx1 = FerriteChannel(990, FE_CH990, 0)

    @Test fun realChannelDecodes() {
        assertEquals(990, wx1.number); assertEquals(0, wx1.zone)
        assertEquals(162_400_000L, wx1.rxHz); assertEquals("WX1", wx1.nameText)
        assertTrue(wx1.txDisabled); assertEquals(0L, wx1.txHz); assertFalse(wx1.isEmpty)
    }

    @Test fun renameOnlyTouchesName() {
        val r = wx1.withName("home base radio 1") as FerriteChannel
        assertEquals("HOME BASE RADIO", r.nameText)
        for (i in FE_CH990.indices) if (i !in 8..23) assertEquals("byte $i", FE_CH990[i], r.bytes!![i])
    }

    @Test fun withStationRepeater() {
        val c = FerriteChannel(null, null, 2).withStation(rpt("NI6BB", 146.94, input = 146.34, tone = Tone.Ctcss(100.0)), "NI6BB2", false, 0) as FerriteChannel
        val b = c.bytes!!
        assertNull(c.number); assertEquals(2, c.zone)
        assertEquals(146_940_000L, c.rxHz); assertEquals(146_340_000L, c.txHz); assertFalse(c.txDisabled)
        assertEquals(-60000, java.nio.ByteBuffer.wrap(b, 30, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int)
        assertEquals(1000, (b[28].toInt() and 0xFF) or ((b[29].toInt() and 0xFF) shl 8))
        assertEquals("100.0", c.toneText); assertEquals("NI6BB2", c.nameText)
    }

    @Test fun offHamIsRxOnly() {
        val c = FerriteChannel(null, null, 0).withStation(rpt("WX", 162.55, input = 162.55), "WX7", false, 0) as FerriteChannel
        assertTrue(c.bytes!![39].toInt() and 4 != 0); assertTrue(c.txDisabled)
    }

    @Test fun newRecordDefaults() {
        val b = (FerriteChannel(null, null, 0).withStation(rpt("X", 446.0, input = 446.0), "X", false, 0) as FerriteChannel).bytes!!
        assertEquals(FE_CHANNEL_LEN, b.size); assertEquals(10, b[35].toInt()); assertEquals(10, b[36].toInt())
    }

    @Test fun dcsToneRoundTrips() {
        val c = FerriteChannel(null, null, 0).withStation(rpt("X", 146.52, input = 146.52, tone = Tone.Dcs(23)), "X", false, 0) as FerriteChannel
        assertEquals(0x8000 or 0x13, (c.bytes!![28].toInt() and 0xFF) or ((c.bytes!![29].toInt() and 0xFF) shl 8))
        assertEquals("D023", c.toneText)
    }

    @Test fun movedChannelDropsItsNumber() {
        val m = wx1.movedTo(5) as FerriteChannel
        assertNull(m.number); assertEquals("WX1", m.nameText); assertEquals(0, m.zone)
    }

    @Test fun clearedKeepsNumberSoItCanBeDeleted() {
        val c = wx1.cleared(0) as FerriteChannel
        assertTrue(c.isEmpty); assertEquals(990, c.number)
    }

    @Test fun zoneDecodesAndRenames() {
        val z = FerriteZone(0, FE_ZONE0)
        assertEquals("Weather", z.name)
        val r = z.renamed("Trip")
        assertEquals("Trip", r.name); assertArrayEquals(FE_ZONE0.copyOfRange(16, 26), r.bytes.copyOfRange(16, 26))
    }

    @Test fun newZoneTemplate() {
        val z = newFerriteZone(3, "Drive")
        assertEquals(FE_ZONE_LEN, z.bytes.size); assertEquals("Drive", z.name)
        assertArrayEquals(FE_ZONE0.copyOfRange(16, 26), z.bytes.copyOfRange(16, 26))
    }

    @Test fun airportChannelIsAmAndReceiveOnly() {
        val atis = rpt("KTOA", 125.6, mode = "AM", input = 125.6, kind = com.eastmanlabs.hamcompanion.station.StationKind.Airport)
        val c = FerriteChannel(null, null, 0).withStation(atis, "KTOA-ATIS", false, 0) as FerriteChannel
        assertEquals(2, c.bytes!![24].toInt()); assertEquals(2, c.bytes!![25].toInt()) // Ferrite modulation: 2 = AM
        assertTrue(c.txDisabled)
        assertEquals(125_600_000L, c.rxHz)
    }
}
