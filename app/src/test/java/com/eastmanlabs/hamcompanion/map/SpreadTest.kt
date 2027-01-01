package com.eastmanlabs.hamcompanion.map

import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.rpt
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpreadTest {
    private fun at(id: String, lat: Double = 39.74, lon: Double = -104.99) = rpt(id, 146.94, lat = lat, lon = lon)
    private fun gap(m: Map<String, Shift>, a: Station, b: Station): Float {
        val p = m[a.id] ?: Shift(0f, 0f); val q = m[b.id] ?: Shift(0f, 0f); return hypot(p.x - q.x, p.y - q.y)
    }

    @Test fun twoAtOneSpotStandSideBySideAtAnyZoom() {
        val a = at("A"); val b = at("B")
        for (zoom in listOf(4.0, 11.0, 16.0)) {
            val m = spreadIcons(listOf(a, b), null, zoom)
            assertTrue(gap(m, a, b) >= 26); assertEquals(0f, m.getValue(a.id).y, 0.1f)
        }
    }

    @Test fun eightAtOneSpotCanAllBeSeenCloseToIt() {
        val l = (1..8).map { at("S$it") }; val m = spreadIcons(l, null, 12.0)
        for (i in l.indices) for (j in i + 1 until l.size) assertTrue("$i $j ${gap(m, l[i], l[j])}", gap(m, l[i], l[j]) > 18)
        assertTrue(m.values.all { hypot(it.x, it.y) <= 40.1f })
    }

    @Test fun neighborsMoveOnlyWhileTheyWouldTouch() {
        val a = at("A"); val b = at("B", lon = -104.985)
        assertEquals(2, spreadIcons(listOf(a, b), null, 11.0).size)
        assertEquals(emptyMap<String, Shift>(), spreadIcons(listOf(a, b), null, 15.0))
    }

    @Test fun clearOfMyOwnDotAndTheSameInAnyOrder() {
        val a = at("A"); val b = at("B"); val me = 39.74 to -104.99
        val m = spreadIcons(listOf(a, b), me, 12.0)
        assertTrue(m.values.all { hypot(it.x, it.y) > 22 }); assertTrue(gap(m, a, b) > 22)
        assertEquals(m, spreadIcons(listOf(b, a), me, 12.0))
    }
}
