package com.eastmanlabs.hamcompanion.trip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TripDataTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun tripMilesNamesTheRouteKind() {
        val road = Trip("To Bishop", LatLon(0.0, 0.0), "Bishop", LatLon(1.0, 1.0), Route(emptyList(), 212.4, routed = true))
        val line = road.copy(route = road.route.copy(routed = false))
        assertEquals("212 mi by road", tripMiles(road))
        assertEquals("212 mi · straight line", tripMiles(line))
    }

    @Test fun parsesNominatim() {
        val json = """[{"display_name":"Bishop, Inyo County, California, United States","lat":"37.3635","lon":"-118.3951"},
            {"display_name":"Bishop, Texas","lat":"27.586","lon":"-97.799"}]"""
        val got = parsePlaces(json)
        assertEquals(2, got.size)
        assertEquals("Bishop, Inyo County, California, United States", got[0].name)
        assertEquals(37.3635, got[0].lat, 1e-6); assertEquals(-118.3951, got[0].lon, 1e-6)
    }

    @Test fun parsesOsrmGeojsonLonLatOrder() {
        val json = """{"code":"Ok","routes":[{"distance":16093.4,"geometry":{"type":"LineString",
            "coordinates":[[-118.29,33.74],[-118.25,33.90],[-118.20,34.05]]}}]}"""
        val r = parseOsrm(json)
        assertEquals(LatLon(33.74, -118.29), r.points.first())
        assertEquals(10.0, r.miles, 0.01)
        assertTrue(r.routed)
    }

    @Test(expected = java.io.IOException::class)
    fun osrmNoRouteFails() { parseOsrm("""{"code":"NoRoute","routes":[]}""") }

    @Test fun straightLineFallback() {
        val r = straightRoute(listOf(LatLon(33.74, -118.29), LatLon(34.74, -118.29)))
        assertEquals(2, r.points.size); assertTrue(!r.routed); assertEquals(69.0, r.miles, 1.0)
    }

    @Test fun simplifyDropsClosePointsKeepsEnds() {
        val pts = (0..100).map { LatLon(33.74 + it * 0.001, -118.29) } // ~0.07 mi apart
        val s = simplify(pts, minMiles = 0.5)
        assertEquals(pts.first(), s.first()); assertEquals(pts.last(), s.last())
        assertTrue(s.size in 10..16)
    }

    @Test fun stopsNameTheTripAndAreSaved() {
        val home = LatLon(39.74, -104.99); val route = Route(listOf(home), 1.0, true)
        fun at(n: String) = Place("$n, Colorado", 39.0, -106.0)
        assertEquals("To Moab", tripThrough(home, listOf(at("Moab")), route).name)
        assertEquals("To Moab via Vail and Rifle", tripThrough(home, listOf(at("Vail"), at("Rifle"), at("Moab")), route).name)
        val t = tripThrough(home, listOf(at("Vail"), at("Rifle"), at("Aspen"), at("Moab")), route)
        assertEquals("To Moab via Vail and 2 more", t.name)
        assertEquals(t, tripFromJson(tripJson(t)))
        assertEquals(1, tripFromJson(tripJson(t).apply { remove("via") }).stops.size) // saved by an older version
    }

    @Test fun tripsSaveListDelete() {
        val store = TripStore(tmp.root)
        val t = Trip("To Bishop", LatLon(33.74, -118.29), "Bishop, CA", LatLon(37.36, -118.39),
            Route(listOf(LatLon(33.74, -118.29), LatLon(37.36, -118.39)), 270.0, routed = true))
        store.save(t)
        assertEquals(listOf(t), store.list())
        store.delete(t.name)
        assertTrue(store.list().isEmpty())
    }
}
