package com.eastmanlabs.hamcompanion.radio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UvProCommandsTest {
    private fun b(vararg x: Int) = ByteArray(x.size) { x[it].toByte() }
    private fun reply(cmd: Int, body: ByteArray) = b(0x00, 0x02, 0x80 or (cmd shr 8), cmd and 0xFF) + body

    @Test fun devInfo() {
        val body = Pack().put(0, 8) /*status*/.put(1, 8).put(0x0102, 16).put(3, 8).put(0x0105, 16)
            .put(0b110000, 6).put(6, 6).put(0b0100, 4).put(32, 8).put(2, 4).put(0, 4).build()
        assertEquals(DevInfo("1.5", 6, 32), decodeDevInfo(reply(4, body)))
        assertNull(decodeDevInfo(reply(4, b(5))))
        assertArrayEquals(b(0x00, 0x02, 0x00, 0x04, 0x03), encodeGetDevInfo())
    }

    @Test fun htStatusExtended() {
        val base = Pack().put(0b1001_00_0_1, 8).put(0b0011_0_0_0_0, 8)
        val ext = Pack().put(0b1001_00_0_1, 8).put(0b0011_0_0_0_0, 8).put(5, 4).put(2, 6).put(0, 4).put(0, 2).build()
        assertEquals(2, decodeHtStatus(reply(20, b(0) + ext))!!.currentGroup)
        assertNull(decodeHtStatus(reply(20, b(0) + base.build()))!!.currentGroup)
        assertArrayEquals(b(0x00, 0x02, 0x00, 0x14), encodeGetHtStatus())
    }

    @Test fun htStatusChannel() {
        // channel id = lower 4 bits in the second byte + upper 4 bits after rssi/region (benlink HTStatus layout)
        val ext = Pack().put(0b1001_00_0_1, 8).put(0b0011_0_0_0_0, 8).put(5, 4).put(2, 6).put(1, 4).put(0, 2).build()
        assertEquals(19, decodeHtStatus(reply(20, b(0) + ext))!!.channel)
        val base = Pack().put(0b1001_00_0_1, 8).put(0b0011_0_0_0_0, 8).build()
        assertEquals(3, decodeHtStatus(reply(20, b(0) + base))!!.channel)
    }

    @Test fun txBands() {
        fun pair(lo: Int, hi: Int, cap: Int) = Pack().put(((cap shl 14) or lo).toLong(), 16).put(hi.toLong(), 16).build()
        val body = b(0) + pair(136, 174, 2) + pair(400, 520, 2) + pair(108, 136, 1) + b(0, 0, 0, 0)
        assertEquals(listOf(TxBand(136, 174), TxBand(400, 520)), decodeTxBands(reply(39, body)))
        assertArrayEquals(b(0x00, 0x02, 0x00, 0x27, 0x00), encodeReadFreqRange())
    }

    @Test fun regionName() {
        assertEquals("Local", decodeRegionName(reply(73, b(0, 2) + "Local".toByteArray() + ByteArray(5))))
        assertArrayEquals(b(0x00, 0x02, 0x00, 0x49, 0x02), encodeReadRegionName(2))
    }

    @Test fun readAndWriteChannel() {
        val rec = record()
        val ch = decodeReadRfCh(reply(13, b(0) + rec))!!
        assertArrayEquals(rec, ch.encode())
        assertNull(decodeReadRfCh(reply(13, b(1))))
        assertArrayEquals(b(0x00, 0x02, 0x00, 0x0D, 0x04), encodeReadRfCh(4))
        assertArrayEquals(b(0x00, 0x02, 0x00, 0x0E) + rec, encodeWriteRfCh(ch))
        assertTrue(writeOk(reply(14, b(0)))); assertTrue(!writeOk(reply(14, b(3))))
    }

    @Test fun batteryPercent() {
        assertArrayEquals(b(0x00, 0x02, 0x00, 0x05, 0x00, 0x04), encodeReadBatteryPercent())
        assertEquals(82, decodeBatteryPercent(reply(5, b(0, 0, 4, 82))))
        assertNull(decodeBatteryPercent(reply(5, b(1))))           // radio refused
        assertNull(decodeBatteryPercent(reply(5, b(0, 0, 2, 82)))) // a different status type
        assertNull(decodeBatteryPercent(reply(5, b(0, 0, 4, 140)))) // not a percentage
    }

    @Test fun signalLabels() {
        assertEquals("Strong", signalLabel(-60)); assertEquals("Strong", signalLabel(-70))
        assertEquals("OK", signalLabel(-78)); assertEquals("Weak", signalLabel(-86))
    }

    @Test fun setRegionRequest() = assertArrayEquals(b(0x00, 0x02, 0x00, 0x3C, 0x03), encodeSetRegion(3))
    @Test fun freqModeStatusRequest() =
        assertEquals("00020024", encodeFreqModeStatus().joinToString("") { "%02x".format(it) })
}
