package com.eastmanlabs.hamcompanion.map

import android.database.sqlite.SQLiteDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class ImportedMapsTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun mbtiles(format: String?, tiles: Boolean = true): File {
        val f = File(tmp.root, "src-${System.nanoTime()}.mbtiles")
        SQLiteDatabase.openOrCreateDatabase(f, null).use { db ->
            db.execSQL("CREATE TABLE metadata (name TEXT, value TEXT)")
            format?.let { db.execSQL("INSERT INTO metadata VALUES ('format', '$it')") }
            db.execSQL("INSERT INTO metadata VALUES ('bounds', '-118.5,33.6,-118.1,33.9')")
            if (tiles) {
                db.execSQL("CREATE TABLE tiles (zoom_level INTEGER, tile_column INTEGER, tile_row INTEGER, tile_data BLOB)")
                db.execSQL("INSERT INTO tiles VALUES (10, 1, 1, x'89504E47')")
            }
        }
        return f
    }

    private val maps get() = ImportedMaps(File(tmp.root, "files"))

    @Test fun rasterAccepted() {
        val m = maps.import(mbtiles("png").inputStream(), "San Pedro 1:25k.mbtiles").getOrThrow()
        assertEquals("San Pedro 1_25k", m.name)
        assertTrue(m.file.exists())
        assertEquals(listOf("San Pedro 1_25k"), maps.list().map { it.name })
    }

    @Test fun missingFormatAcceptedFromTileBytes() = assertTrue(maps.import(mbtiles(null).inputStream(), "a.mbtiles").isSuccess)

    @Test fun vectorRejected() {
        val r = maps.import(mbtiles("pbf").inputStream(), "v.mbtiles")
        assertEquals("Vector MBTiles aren't supported. Export a raster (image) map.", r.exceptionOrNull()?.message)
        assertTrue(maps.list().isEmpty())
    }

    @Test fun notMbtilesRejected() {
        val r = maps.import("hello".byteInputStream(), "x.mbtiles")
        assertEquals("Not an MBTiles map file.", r.exceptionOrNull()?.message)
        assertTrue(maps.list().isEmpty())
    }

    @Test fun noTilesTableRejected() =
        assertEquals("Not an MBTiles map file.", maps.import(mbtiles("png", tiles = false).inputStream(), "x.mbtiles").exceptionOrNull()?.message)

    @Test fun deleteRemoves() {
        val m = maps.import(mbtiles("jpg").inputStream(), "a.mbtiles").getOrThrow()
        maps.delete(m)
        assertTrue(maps.list().isEmpty())
    }
}
