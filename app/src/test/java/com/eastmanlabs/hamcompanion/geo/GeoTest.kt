package com.eastmanlabs.hamcompanion.geo

import com.eastmanlabs.hamcompanion.station.rpt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeoTest {
    private val spLat = 33.7501; private val spLon = -118.2803

    @Test fun sanPedroToLongBeach() {
        val d = distanceMiles(spLat, spLon, 33.7701, -118.1937)
        assertTrue("was $d", d in 5.0..5.3)
    }
    @Test fun compassNorth() = assertEquals("N", bearingCompass(spLat, spLon, 34.0, spLon))
    @Test fun compassEast() = assertEquals("E", bearingCompass(spLat, spLon, spLat, -118.0))
    @Test fun compassSouthWest() = assertEquals("SW", bearingCompass(spLat, spLon, 33.5, -118.55))

    @Test fun nearestSortsByDistance() {
        val far = rpt("FAR", 146.1, lat = 34.5); val near = rpt("NEAR", 146.2, lat = 33.74); val mid = rpt("MID", 146.3, lat = 34.0)
        assertEquals(listOf("NEAR", "MID", "FAR"), nearest(listOf(far, near, mid), spLat, spLon).map { it.station.callsign })
    }
    @Test fun nearestLimits() = assertEquals(2, nearest(List(5) { rpt("C$it", 146.0) }, spLat, spLon, limit = 2).size)

    @Test fun noPositionKeepsOrder() {
        val list = listOf(rpt("B", 146.1), rpt("A", 146.2))
        val r = nearest(list, null, null)
        assertEquals(listOf("B", "A"), r.map { it.station.callsign })
        r.forEach { assertNull(it.miles); assertNull(it.compass) }
    }
}
