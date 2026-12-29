package com.eastmanlabs.hamcompanion.map

import com.eastmanlabs.hamcompanion.geo.GroundPath
import com.eastmanlabs.hamcompanion.geo.GroundPoint
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Terrain3dTest {
    private val files = Terrain3dFiles("{}", { "asset $it".toByteArray() }, { z, x, y -> if (z == 9) throw IOException("offline") else "$z $x $y".toByteArray() })
    private fun code(url: String) = files.answer(url)?.code

    @Test fun onlyTheBaseMapMayUseTheInternet() {
        val home = "https://$TERRAIN_3D_HOST"
        assertEquals("asset view.mjs", String(files.answer("$home/3d/view.mjs")!!.bytes))
        assertEquals("{}", String(files.answer("$home/3d/scene.json")!!.bytes))
        assertEquals("12 703 1640", String(files.answer("$home/dem/12/703/1640.png")!!.bytes))
        assertEquals(404, code("$home/dem/9/1/1.png"))
        assertNull(files.answer("https://tiles.openfreemap.org/planet"))
        listOf("https://example.com/x.js", "http://tiles.openfreemap.org/planet", "file:///data/data/x", "$home/3d/../seed/hearham.json",
            "$home/3d/seed.json", "https://tiles.openfreemap.org.example.com/x", "not a url").forEach { assertEquals(it, 403, code(it)) }
    }

    @Test fun pageFilesAreInTheApp() {
        val assets = RuntimeEnvironment.getApplication().assets
        val real = Terrain3dFiles("{}", { assets.open("terrain3d/$it").use { s -> s.readBytes() } }, { _, _, _ -> ByteArray(0) })
        listOf("index.html", "view.mjs", "maplibre-gl.mjs", "maplibre-gl-worker.mjs", "maplibre-gl.css").forEach {
            assertTrue(it, real.answer("https://$TERRAIN_3D_HOST/3d/$it")!!.bytes.size > 500)
        }
    }

    @Test fun sceneKeepsRealHeightsAndTheWorstSpot() {
        val ground = GroundPath((0..2_000).map { GroundPoint(it * 20.0, 33.7, -118.3 + it / 10_000.0, if (it == 777) 900.0 else 10.0) })
        val sight = ground.sight(2.0, 30.0, 146.0)
        val points = JSONObject(sceneJson("A\"B", ground, sight)).also { assertEquals("A\"B", it.getString("name")) }.getJSONArray("points")
        assertTrue(points.length() in 300..700)
        val first = points.getJSONArray(0); val last = points.getJSONArray(points.length() - 1)
        assertEquals(12.0, first.getDouble(2), 0.01); assertEquals(10.0, first.getDouble(3), 0.01)
        assertEquals(40.0, last.getDouble(2), 0.01)
        val others = JSONObject(sceneJson("X", ground, sight, listOf(com.eastmanlabs.hamcompanion.station.rpt("NI6BB", 146.88, lat = 33.74)))).getJSONArray("stations")
        assertEquals("NI6BB", others.getJSONArray(0).getString(2)); assertEquals(33.74, others.getJSONArray(0).getDouble(1), 0.0)
        assertTrue((0 until points.length()).any { points.getJSONArray(it).getDouble(3) == 900.0 })
    }
}
