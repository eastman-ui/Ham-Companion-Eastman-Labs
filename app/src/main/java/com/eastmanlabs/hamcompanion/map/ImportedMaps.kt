package com.eastmanlabs.hamcompanion.map

import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.io.InputStream

/** A raster MBTiles map the user imported (e.g. exported from the T.REX Arms Map Server for ATAK). */
data class ImportedMap(val name: String, val file: File)

const val TREX_MAP_SERVER_URL = "https://maps.trex-arms.com/"

class ImportedMaps(filesDir: File) {
    private val dir = File(filesDir, "maps")

    fun list(): List<ImportedMap> = dir.listFiles { f -> f.name.endsWith(".mbtiles") }.orEmpty()
        .sortedBy { it.name }.map { ImportedMap(it.name.removeSuffix(".mbtiles"), it) }

    /** Copies [input] in, keeping it only if it is a raster MBTiles file. */
    fun import(input: InputStream, displayName: String): Result<ImportedMap> = runCatching {
        dir.mkdirs()
        val name = displayName.removeSuffix(".mbtiles").replace(Regex("[^A-Za-z0-9 ._-]"), "_").trim().ifEmpty { "map" }
        val tmp = File(dir, ".import.tmp")
        try {
            input.use { src -> tmp.outputStream().use { src.copyTo(it) } }
            try { check(tmp) }
            catch (e: IllegalArgumentException) { throw e }
            catch (e: Exception) { throw IllegalArgumentException("Not an MBTiles map file.") }
            val dest = File(dir, "$name.mbtiles")
            dest.delete()
            if (!tmp.renameTo(dest)) error("Couldn't save the map file.")
            ImportedMap(name, dest)
        } finally { tmp.delete() }
    }

    fun delete(m: ImportedMap) { m.file.delete() }

    private fun check(f: File) {
        val db = try { SQLiteDatabase.openDatabase(f.path, null, SQLiteDatabase.OPEN_READONLY) }
            catch (e: Exception) { throw IllegalArgumentException("Not an MBTiles map file.") }
        db.use {
            val tables = it.rawQuery("SELECT name FROM sqlite_master WHERE type IN ('table','view')", null)
                .use { c -> buildSet { while (c.moveToNext()) add(c.getString(0)) } }
            require("tiles" in tables && "metadata" in tables) { "Not an MBTiles map file." }
            val format = it.rawQuery("SELECT value FROM metadata WHERE name = 'format'", null)
                .use { c -> if (c.moveToFirst()) c.getString(0).lowercase() else null }
            require(format != "pbf" && format != "mvt") { "Vector MBTiles aren't supported. Export a raster (image) map." }
            if (format == null) {
                val head = it.rawQuery("SELECT tile_data FROM tiles LIMIT 1", null).use { c -> if (c.moveToFirst()) c.getBlob(0) else null }
                require(head != null && isImage(head)) { "Vector MBTiles aren't supported. Export a raster (image) map." }
            }
        }
    }

    private fun isImage(b: ByteArray) = b.size >= 3 && (
        (b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte()) ||           // PNG
        (b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte()) ||               // JPEG
        (b.size >= 12 && String(b, 8, 4, Charsets.US_ASCII) == "WEBP"))   // WebP
}
