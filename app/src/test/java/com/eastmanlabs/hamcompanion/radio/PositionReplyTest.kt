package com.eastmanlabs.hamcompanion.radio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** benlink GET_POSITION (76): reply = status u8, lat i24, lon i24 (degrees * 60 * 500), then optional fields. */
class PositionReplyTest {
    private fun b(vararg x: Int) = ByteArray(x.size) { x[it].toByte() }

    @Test fun request() = assertArrayEquals(b(0x00, 0x02, 0x00, 0x4C), encodeGetPosition())

    @Test fun decodesLatLon() {
        // 33.74 N, 118.29 W, followed by extra fields we ignore
        val (lat, lon) = decodePositionReply(b(0x00, 0x02, 0x80, 0x4C, 0x00, 0x0F, 0x71, 0xE8, 0xC9, 0xD9, 0xE4, 0, 0, 0, 0))!!
        assertEquals(33.74, lat, 1e-4); assertEquals(-118.29, lon, 1e-4)
    }

    @Test fun noFixOrErrorIsNull() {
        assertNull(decodePositionReply(b(0x00, 0x02, 0x80, 0x4C, 0x05)))                      // status not success
        assertNull(decodePositionReply(b(0x00, 0x02, 0x80, 0x4C, 0x00, 0, 0, 0, 0, 0, 0)))    // 0,0 = no fix
        assertNull(decodePositionReply(b(0x00, 0x02, 0x80, 0x0D, 0x00, 0x0F, 0x71, 0xE8, 0xC9, 0xD9, 0xE4))) // other command
        assertNull(decodePositionReply(b(0x00, 0x02, 0x80, 0x4C, 0x00, 0x0F)))                // short
    }
}
