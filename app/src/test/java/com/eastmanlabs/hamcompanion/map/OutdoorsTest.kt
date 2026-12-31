package com.eastmanlabs.hamcompanion.map

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class OutdoorsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val golden = MapArea("", 39.70, -105.30, 39.80, -105.20)
    private fun answer(n: Int) = """{"type":"FeatureCollection","features":[${(1..n).joinToString(",") { """{"type":"Feature","id":$it,"properties":{"name":"T"},"geometry":null}""" }}]}"""
    private fun count(s: String) = JSONObject(s).getJSONArray("features").length()

    @Test fun loadsEveryPage() {
        val asked = mutableListOf<String>()
        assertEquals(2003, count(loadOutdoor(Outdoor.Trails, golden, 3) { asked += it; answer(if ("resultOffset=0&" in it) 2000 else 3) }))
        assertEquals(2, asked.size); assertTrue("resultOffset=2000&" in asked[1]); assertTrue("geometry=-105.3000,39.7000,-105.2000,39.8000" in asked[0])
        assertThrows(IOException::class.java) { loadOutdoor(Outdoor.Land, golden, 3) { answer(2000) } }
        assertThrows("an error isn't an empty map", IOException::class.java) { loadOutdoor(Outdoor.Land, golden, 3) { """{"error":{"code":500}}""" } }
    }

    @Test fun findsTheFeaturesInAnyText() {
        val one = """{"type":"Feature","properties":{"name":"A \"[{B"},"geometry":{"type":"LineString","coordinates":[[1,2],[3,4]]}}"""
        assertEquals("$one,$one" to 2, features("""{"type":"FeatureCollection","features":[$one,$one],"properties":{"more":[1]}}""")); assertEquals("" to 0, features("""{"features":[]}"""))
        assertThrows(IOException::class.java) { features("""{"features":[$one""") }
    }

    @Test fun aCrowdedPlaceAsksToZoomIn() = runBlocking {
        var now = 1_000_000L; var asked = 0; val l = OutdoorLayer(Outdoor.Trails, { now }) { asked++; if (asked > 100) answer(1) else answer(2000) }
        l.view = golden; l.tick(); assertEquals("Zoom in to see trails" to false, outdoorStatus(listOf(l)))
        asked = 200; now += 5_000; l.view = MapArea("", 39.74, -105.26, 39.76, -105.24); assertFalse(l.tooWide); l.tick(); assertTrue(l.ready)
    }

    @Test fun loadsAsTheMapMoves() = runBlocking {
        var now = 1_000_000L; var asked = 0; var fail = false
        val l = OutdoorLayer(Outdoor.Trails, { now }) { asked++; if (fail) throw IOException() else answer(1) }
        l.tick(); assertEquals(0, asked)
        l.view = golden; assertEquals("Loading trails…" to false, outdoorStatus(listOf(l))); l.tick(); assertTrue(l.ready); assertEquals("Trails" to false, outdoorStatus(listOf(l)))
        now += 5_000; l.view = MapArea("", 39.72, -105.31, 39.82, -105.21); l.tick(); assertEquals("a small move", 1, asked)
        l.view = MapArea("", 40.0, -105.3, 40.1, -105.2); assertFalse(l.ready); assertEquals("Loading trails…" to false, outdoorStatus(listOf(l)))
        fail = true; l.tick(); assertEquals("Couldn't load all trails here" to true, outdoorStatus(listOf(l)))
        now += 5_000; l.tick(); assertEquals("waits before trying again", 2, asked)
        l.view = MapArea("", 37.0, -109.0, 41.0, -102.0); assertEquals("Zoom in to see trails" to false, outdoorStatus(listOf(l))); now += 60_000; l.tick(); assertEquals(2, asked)
    }

    @Test fun savedAreasNeedNoInternet() = runBlocking {
        var now = 1_000_000L; val f = tmp.newFile().apply { writeText(answer(7)) }
        val l = OutdoorLayer(Outdoor.Land, { now }) { throw IOException() }; l.saved = listOf(MapArea("Golden", 39.6, -105.4, 39.9, -105.1) to f)
        l.view = golden; l.tick(); assertTrue(l.ready); assertEquals(7, count(l.json!!))
        // Half off the saved area: shows what there is, and says it isn't everything.
        now += 5_000; l.view = MapArea("", 39.85, -105.3, 39.95, -105.2); l.tick(); assertEquals(7, count(l.json!!)); assertEquals("Couldn't load all public land here" to true, outdoorStatus(listOf(l)))
    }

    @Test fun describesWhatWasTapped() {
        val t = mapOf("name" to "Chimney Gulch", "hikerpedestrian" to "Yes", "bicycle" to "Yes", "motorcycle" to "No", "primarytrailmaintainer" to "USFS")
        assertEquals(OutdoorPick("Chimney Gulch", listOf("Listed for hiking, bikes", "Kept by: US Forest Service")), trailPick(t::get))
        assertEquals(OutdoorPick("Trail without a name", emptyList()), trailPick { null })
        assertEquals(OutdoorPick("Arapaho National Forest", listOf("Managed by: US Forest Service"), "OA"), landPick(mapOf("Unit_Nm" to "Arapaho National Forest", "Mang_Name" to "USFS", "Loc_Mang" to "Region 02", "Pub_Access" to "OA")::get))
        assertEquals("Access isn't known", accessText(landPick { null }.access))
    }
}
