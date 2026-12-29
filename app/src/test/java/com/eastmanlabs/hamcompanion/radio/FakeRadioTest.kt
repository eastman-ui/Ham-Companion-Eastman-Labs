package com.eastmanlabs.hamcompanion.radio

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeRadioTest {
    private fun radio() = FakeRadio(List(3) { g -> List(4) { ch(it, "G${g}C$it") } })

    @Test fun setRegionThenStatusReportsGroup() = runTest {
        val r: RadioLink = radio()
        r.send(encodeSetRegion(2))
        var g: Int? = null
        repeat(3) { g = decodeHtStatus(r.call(encodeGetHtStatus(), REPLY_HT_STATUS))!!.currentGroup }
        assertEquals(2, g)
    }

    @Test fun noHtSendDataEver() = runTest {
        val r = radio()
        r.startAprsReceive()
        r.send(encodeSetRegion(1)); r.call(encodeGetHtStatus(), REPLY_HT_STATUS)
        r.call(encodeWriteRfCh(ch(0, "NEW")), REPLY_WRITE_RF_CH)
        assertTrue(r.sent.isNotEmpty())
        assertTrue(r.sent.none { ((it[2].toInt() and 0x7F) shl 8 or (it[3].toInt() and 0xFF)) == 31 })
    }
}
