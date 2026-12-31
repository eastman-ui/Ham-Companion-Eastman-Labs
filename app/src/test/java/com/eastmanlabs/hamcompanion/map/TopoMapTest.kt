package com.eastmanlabs.hamcompanion.map

import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class TopoMapTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(Dispatchers.Default + Job())
    private val golden = MapArea("", 39.74, -105.23, 39.76, -105.21)
    private val extra = { k: Outdoor, _: MapArea -> if (k == noExtra) throw IOException() else "{}" }
    private var noExtra: Outdoor? = null
    private val jpg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2)
    @After fun stop() = scope.cancel()
    private fun wait(what: () -> Boolean) { val end = System.currentTimeMillis() + 15_000; while (!what()) { check(System.currentTimeMillis() < end) { "took too long" }; Thread.sleep(10) } }

    @Test fun plansTheMostDetailThatFits() {
        val small = topoPlan(golden)!!; assertEquals(16, small.zoom); assertEquals(small.count, small.tiles().count().toLong())
        // The tile over Golden, Colorado, as the USGS server numbers it.
        assertTrue(Tile(15, 6806, 12434) in small.tiles().toSet())
        val wide = topoPlan(MapArea("", 39.5, -105.6, 39.9, -105.1))!!; assertTrue(wide.zoom < 16); assertTrue(wide.count <= MAX_TILES)
        assertNull("all of Colorado", topoPlan(MapArea("", 37.0, -109.0, 41.0, -102.0)))
    }

    @Test fun savesAnAreaTheMapCanRead() {
        val asked = AtomicInteger(); val s = TopoState(tmp.root, scope, extra) { asked.incrementAndGet(); if (it.z == 8) null else jpg }
        val plan = topoPlan(golden)!!; s.save("Mt. Zion / north", plan); wait { s.saved.isNotEmpty() }
        assertEquals("Mt Zion north", s.saved.single().name); assertEquals("Saved Mt Zion north, with trails and public land" to false, s.result);
        kotlinx.coroutines.runBlocking { val (a, f) = s.withKind(Outdoor.Trails).single(); assertEquals(39.74, a.south, 1e-6); assertEquals(-105.23, a.west, 1e-6); assertEquals("{}", f.readText()) }
        assertEquals(plan.count.toInt(), asked.get()); assertNull(s.progress)
        SQLiteDatabase.openDatabase(s.saved.single().file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            val t = plan.tiles().first { it.z == 12 }
            db.rawQuery("SELECT tile_data FROM tiles WHERE zoom_level=12 AND tile_column=${t.x} AND tile_row=${4095 - t.y}", null).use { assertTrue(it.moveToFirst()); assertTrue(jpg.contentEquals(it.getBlob(0))) }
            db.rawQuery("SELECT value FROM metadata WHERE name='maxzoom'", null).use { it.moveToFirst(); assertEquals("16", it.getString(0)) }
        }
        // The app's own check for map files agrees.
        assertTrue(ImportedMaps(File(tmp.root, "x")).import(s.saved.single().file.inputStream(), "a.mbtiles").isSuccess)
        s.delete(s.saved.single()); wait { s.saved.isEmpty() }; assertTrue("its trails go too", tmp.root.listFiles()!!.none { it.isFile })
    }

    @Test fun aFailedDownloadLeavesNothing() {
        val n = AtomicInteger(); val s = TopoState(tmp.root, scope, extra) { if (n.incrementAndGet() > 20) throw IOException("x") else jpg }
        s.save("a", topoPlan(golden)!!); wait { s.result != null }
        assertEquals("Not saved. No answer from the USGS server. Check your internet." to true, s.result); assertTrue(tmp.root.listFiles()!!.isEmpty())
    }

    @Test fun saysWhenThereIsNoMap() {
        val s = TopoState(tmp.root, scope, extra) { null }; s.save("a", topoPlan(golden)!!); wait { s.result != null }
        assertTrue(s.result!!.first.contains("US only")); assertTrue(s.saved.isEmpty())
    }

    @Test fun oneSlowMomentDoesNotEndIt() {
        val n = AtomicInteger(); val s = TopoState(tmp.root, scope, extra) { if (n.incrementAndGet() == 5) throw IOException("x") else jpg }
        s.save("", topoPlan(golden)!!); wait { s.saved.isNotEmpty() }; assertEquals("Area", s.saved.single().name); assertEquals("Area 1", s.freeName())
    }

    @Test fun saysWhenTrailsAreMissing() {
        noExtra = Outdoor.Trails; val s = TopoState(tmp.root, scope, extra) { jpg }; s.save("a", topoPlan(golden)!!); wait { s.saved.isNotEmpty() }
        assertEquals("Saved a, but without its trails" to true, s.result)
        kotlinx.coroutines.runBlocking { assertTrue(s.withKind(Outdoor.Trails).isEmpty()); assertEquals(1, s.withKind(Outdoor.Land).size) }
    }
}
