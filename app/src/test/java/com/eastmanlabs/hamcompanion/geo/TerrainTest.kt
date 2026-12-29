package com.eastmanlabs.hamcompanion.geo

import android.graphics.Bitmap
import android.graphics.Color
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TerrainTest {
    @get:Rule val tmp = TemporaryFolder()
    private val a = 33.74 to -118.28
    private val b = 33.90 to -118.10

    /** A height tile where every pixel is [m] metres. */
    private fun tile(m: Double): ByteArray {
        val v = ((m + 32768) * 256).toInt()
        val bmp = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.rgb(v shr 16 and 255, v shr 8 and 255, v and 255))
        return ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    @Test fun readsHeightsAlongThePath() = runBlocking {
        val g = Terrain(tmp.root) { _, _, _ -> tile(123.5) }.path(a, b)
        assertTrue(g.points.size > 100)
        g.points.forEach { assertEquals(123.5, it.ground, 0.01) }
        assertEquals(0.0, g.points.first().meters, 0.0)
        assertEquals(distanceMiles(a.first, a.second, b.first, b.second) * 1609.344, g.points.last().meters, 1.0)
    }

    @Test fun seaFloorCountsAsSeaLevel() = runBlocking {
        Terrain(tmp.root) { _, _, _ -> tile(-800.0) }.path(a, b).points.forEach { assertEquals(0.0, it.ground, 0.0) }
    }

    @Test fun secondLookWorksWithoutInternet() = runBlocking {
        Terrain(tmp.root) { _, _, _ -> tile(10.0) }.path(a, b)
        val offline = Terrain(tmp.root) { _, _, _ -> throw IOException("offline") }
        assertEquals(10.0, offline.path(a, b).points.first().ground, 0.01)
    }

    @Test fun damagedSavedTileIsFetchedAgain() = runBlocking {
        Terrain(tmp.root) { _, _, _ -> tile(10.0) }.path(a, b)
        tmp.root.listFiles()!!.forEach { it.writeText("broken") }
        assertEquals(20.0, Terrain(tmp.root) { _, _, _ -> tile(20.0) }.path(a, b).points.first().ground, 0.01)
    }

    @Test fun noInternetSaysSo() = runBlocking {
        try { Terrain(tmp.root) { _, _, _ -> throw IOException("x") }.path(a, b); fail() }
        catch (e: IOException) { assertTrue(e.message!!, e.message!!.contains("internet")) }
    }

    @Test fun oldTilesAreDroppedPastTheLimit() = runBlocking {
        val t = Terrain(tmp.root, maxBytes = 1) { _, _, _ -> tile(10.0) }
        t.path(a, b)
        assertTrue(tmp.root.listFiles()!!.isEmpty())
    }

    @Test fun veryLongPathsAreRefused() = runBlocking {
        try { Terrain(tmp.root) { _, _, _ -> tile(0.0) }.path(a, 40.0 to -100.0); fail() }
        catch (e: IOException) { assertTrue(e.message!!.contains("300 miles")) }
    }

    @Test fun tilesForThe3dViewHaveNoSeaFloor() {
        val png = Terrain(tmp.root) { _, _, _ -> tile(-800.0) }.tile(12, 703, 1640)
        val c = android.graphics.BitmapFactory.decodeByteArray(png, 0, png.size).getPixel(100, 100)
        assertEquals(0.0, Color.red(c) * 256.0 + Color.green(c) + Color.blue(c) / 256.0 - 32768, 0.01)
    }

    @Test fun spikesGoButHillsStay() {
        val n = 64
        fun tile(f: (Int, Int) -> Double) = DoubleArray(n * n) { f(it % n, it / n) }
        val spikes = tile { x, y -> if (x in 20..21 && y == 20) 305.0 else if (x == 23 && y == 21) 90.0 else 2.0 }
        assertTrue(withoutSpikes(spikes, n, 32.0).all { it == 2.0 })
        val hill = tile { x, y -> maxOf(0.0, 300 - 18 * kotlin.math.hypot(x - 32.0, y - 32.0)) } // about 30 degrees
        assertTrue(withoutSpikes(hill, n, 32.0).contentEquals(hill))
        val ridge = tile { x, _ -> maxOf(0.0, 200 - 20 * kotlin.math.abs(x - 32.0)) }
        assertTrue(withoutSpikes(ridge, n, 32.0).contentEquals(ridge))
    }

    @Test fun manyTilesAtOnceDoNotUpsetTheCleanUp() {
        // The 3D view loads tiles in parallel, which changes the files' times while old ones are being looked for.
        repeat(400) { java.io.File(tmp.root, "1-$it-0.png").writeText("x") }
        val stop = java.util.concurrent.atomic.AtomicBoolean()
        val busy = Thread { val f = tmp.root.listFiles()!!; val r = java.util.Random(1); while (!stop.get()) f[r.nextInt(f.size)].setLastModified(1_000_000L * (1 + r.nextInt(1_000_000))) }
        busy.start()
        try { val t = Terrain(tmp.root, maxBytes = 300_000) { _, _, _ -> tile(10.0) }; repeat(150) { t.tile(5, it % 32, it / 32) } } finally { stop.set(true); busy.join() }
    }

    @Test fun wideSpikesInCoarseTilesGoToo() {
        // Zoom 10 (127 m a pixel) over Long Beach harbor: 883 m, three pixels wide.
        val n = 64
        val h = DoubleArray(n * n) { 2.0 }
        listOf(883, 633, 445, 392, 254, 247, 229, 330, 120).forEachIndexed { i, v -> h[(30 + i / 3) * n + 30 + i % 3] = v.toDouble() }
        assertTrue(withoutSpikes(h, n, 127.0).max() < 20)
        val mountain = DoubleArray(n * n) { maxOf(0.0, 900 - 80 * kotlin.math.hypot(it % n - 32.0, it / n - 32.0)) } // about 32 degrees
        assertTrue(withoutSpikes(mountain, n, 127.0).contentEquals(mountain))
    }

    @Test fun pathsIgnoreWideSpikesBesideThem() = runBlocking {
        val spiky = { _: Int, _: Int, _: Int ->
            val bmp = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888); bmp.eraseColor(Color.rgb(128, 2, 0))
            for (x in 20 until 240 step 40) for (y in 0 until 256) if (y % 40 < 4) for (d in 0..3) bmp.setPixel(x + d, y, Color.rgb(131, 0, 0)) // 768 m
            ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        }
        val g = Terrain(tmp.root, fetch = spiky).path(33.2 to -119.0, 34.3 to -117.4)
        assertTrue("${g.points.maxOf { it.ground }}", g.points.maxOf { it.ground } < 20)
    }

    @Test fun groundAroundAStationIsReadAndSaved() = runBlocking {
        var asked = 0
        val g = Terrain(tmp.root) { _, _, _ -> synchronized(this@TerrainTest) { asked++ }; tile(77.0) }.around(33.74, -118.28)
        assertTrue("$asked", asked in 16..49)
        assertEquals(77.0, g.groundAt(33.74, -118.28), 0.1); assertEquals(77.0, g.groundAt(34.3, -117.6), 0.1)
        val offline = Terrain(tmp.root) { _, _, _ -> throw IOException("offline") }.around(33.74, -118.28)
        assertEquals(77.0, offline.groundAt(33.2, -118.9), 0.1)
    }
    @Test fun groundAroundWorksFarNorthAndAcrossTheDateLine() = runBlocking {
        val t = Terrain(tmp.root) { z, x, y -> assertTrue(x in 0 until (1 shl z) && y in 0 until (1 shl z)); tile(5.0) }
        assertEquals(5.0, t.around(71.3, -156.8).groundAt(71.5, -156.0), 0.1)
        assertEquals(5.0, t.around(-17.0, 179.9).groundAt(-17.0, -179.8), 0.1)
    }
}
