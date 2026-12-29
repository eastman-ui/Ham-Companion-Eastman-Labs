package com.eastmanlabs.hamcompanion.aprs

import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.CellTower

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AprsRowTest {
    private val now = 10_000_000_000L
    private fun st(lat: Double? = 33.03, lon: Double? = -118.0, comment: String? = null, weather: String? = null,
                   digi: Boolean = false, igate: Boolean = false, heardAgo: Long = 30_000, rf: Boolean = false, symbol: String? = "/>", net: Boolean = false) =
        HeardStation("W6ABC-9", symbol, lat, lon, comment, weather, rf, digi, igate, now - heardAgo, isEver = net)

    @Test fun heardLabel() {
        assertEquals("Radio", toRow(st(rf = true), null, null, now).heard)
        assertEquals("Internet", toRow(st(net = true), null, null, now).heard)
        assertEquals("Radio + Internet", toRow(st(rf = true, net = true), null, null, now).heard)
        assertNull(toRow(st(), null, null, now).heard)
    }

    @Test fun filterBySource() {
        val radio = st(rf = true); val net = st(net = true); val both = st(rf = true, net = true)
        assertEquals(listOf(radio, both), listOf(radio, net, both).filter { it.shownBy(HeardFilter.Radio) })
        assertEquals(listOf(net, both), listOf(radio, net, both).filter { it.shownBy(HeardFilter.Internet) })
        assertEquals(3, listOf(radio, net, both).count { it.shownBy(HeardFilter.All) })
    }

    @Test fun distanceAndDirection() {
        val r = toRow(st(), 33.0, -118.0, now)
        assertEquals("2.1 mi N", r.where); assertEquals("W6ABC-9", r.call); assertEquals(androidx.compose.material.icons.Icons.Filled.DirectionsCar, r.symbol)
    }
    @Test fun noPositionRow() {
        assertNull(toRow(st(lat = null, lon = null), 33.0, -118.0, now).where)
        assertNull(toRow(st(), null, null, now).where)
    }
    @Test fun agoFormats() {
        assertEquals("30 s", toRow(st(heardAgo = 30_000), null, null, now).ago)
        assertEquals("3 min", toRow(st(heardAgo = 3 * 60_000L), null, null, now).ago)
        assertEquals("2 h", toRow(st(heardAgo = 2 * 3_600_000L), null, null, now).ago)
        assertEquals("1 d", toRow(st(heardAgo = 25 * 3_600_000L), null, null, now).ago)
    }
    @Test fun weatherBeatsComment() {
        assertEquals("62°F", toRow(st(comment = "hi", weather = "62°F"), null, null, now).summary)
        assertEquals("\"hi\"", toRow(st(comment = "hi"), null, null, now).summary)
    }
    @Test fun digiSummary() {
        assertEquals("digi", toRow(st(digi = true), null, null, now).summary)
        assertEquals("iGate", toRow(st(igate = true), null, null, now).summary)
    }
    @Test fun symbols() {
        // Material icons, not emoji.
        assertEquals(androidx.compose.material.icons.Icons.Filled.Cloud, symbolFor("/_"))
        assertEquals(androidx.compose.material.icons.Icons.Filled.FiberManualRecord, symbolFor(null))
        assertEquals(androidx.compose.material.icons.Icons.Filled.FiberManualRecord, symbolFor("/~"))
        assertEquals(androidx.compose.material.icons.Icons.Filled.CellTower, symbolFor("S#")) // overlay digi
    }
    @Test fun winlinkFlagFromComment() {
        assertEquals(true, toRow(st(comment = "RMS Winlink 145.07"), null, null, now).winlink)
        assertEquals(false, toRow(st(comment = "mobile"), null, null, now).winlink)
    }

    @Test fun lastPacketBeatsOldComment() {
        val s = HeardStation("N0CALL-7", null, null, null, "Ham Companion test", null, true, false, false, 0, lastPacket = "→ WXBOT: 41.7192/-83.7076 current")
        assertEquals("→ WXBOT: 41.7192/-83.7076 current", toRow(s, null, null, 0).summary)
    }
}
