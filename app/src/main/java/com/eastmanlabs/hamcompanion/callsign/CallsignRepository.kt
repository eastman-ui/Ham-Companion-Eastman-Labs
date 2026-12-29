package com.eastmanlabs.hamcompanion.callsign

import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.LocalDate

data class CallsignRecord(
    val call: String, val service: String, val name: String?, val licenseClass: String?,
    val city: String?, val state: String?, val grantDate: LocalDate?, val expiryDate: LocalDate?,
)

/** Read-only lookups against the prebuilt FCC database (tools/callsign-db). */
class CallsignRepository(dir: File) {
    private val file = File(dir, "callsigns.sqlite")
    private val tmp = File(dir, "callsigns.sqlite.tmp")
    private var db: SQLiteDatabase? = null

    @Synchronized private fun open(): SQLiteDatabase? = db ?: file.takeIf { it.exists() }
        ?.let { SQLiteDatabase.openDatabase(it.path, null, SQLiteDatabase.OPEN_READONLY) }?.also { db = it }

    /** Copies the file aside, checks it is a callsign database, then swaps it in. A bad file leaves the old one untouched. */
    @Synchronized fun importFrom(open: () -> InputStream) {
        try {
            open().use { input -> tmp.outputStream().use { input.copyTo(it) } }
            SQLiteDatabase.openDatabase(tmp.path, null, SQLiteDatabase.OPEN_READONLY).use { check ->
                check.rawQuery("SELECT value FROM meta WHERE key = 'as_of'", null).use { if (!it.moveToFirst()) throw IOException("Not a callsign database (no as-of date)") }
                check.rawQuery("SELECT call, service, name, license_class, city, state, grant_date, expiry_date FROM callsign LIMIT 1", null).close()
            }
            db?.close(); db = null
            if (!tmp.renameTo(file)) throw IOException("Couldn't replace the callsign database")
        } catch (e: Exception) {
            throw e as? IOException ?: IOException("Not a callsign database: ${e.message}", e)
        } finally {
            tmp.delete()
        }
    }

    /** Installs the database shipped in the APK, unless the installed one is the same age or newer (e.g. a manual import). */
    @Synchronized fun installBundled(bundledAsOf: LocalDate?, open: () -> InputStream): Boolean {
        if (bundledAsOf == null) return false
        val have = asOf()
        if (have != null && !bundledAsOf.isAfter(have)) return false
        importFrom(open)
        return true
    }

    @Synchronized fun lookup(raw: String): CallsignRecord? {
        val call = raw.trim().uppercase().substringBefore('-').ifEmpty { return null }
        return open()?.rawQuery(
            "SELECT call, service, name, license_class, city, state, grant_date, expiry_date FROM callsign WHERE call = ?", arrayOf(call),
        )?.use { c ->
            if (!c.moveToFirst()) null else CallsignRecord(
                c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getString(5),
                c.getString(6)?.let(LocalDate::parse), c.getString(7)?.let(LocalDate::parse),
            )
        }
    }

    /**
     * Applies the FCC daily change files ([files], any order, see [ulsDailyUrls]) newer than the stored copy, in one
     * transaction. Returns the number of new days applied (0 = already current). Throws IOException, copy unchanged,
     * if a day is missing (copy older than the week the FCC keeps).
     */
    @Synchronized fun applyDailyUpdates(files: List<ByteArray>): Int {
        val have = asOf() ?: throw IOException("No callsign database yet")
        val byDay = files.mapNotNull { z -> ulsFileDay(z)?.let { it to z } }
        val days = byDay.map { it.first }.toSet()
        val newest = days.maxOrNull()
        if (newest == null || !newest.isAfter(have)) return 0
        if (!canCatchUp(have, days)) throw IOException("Your callsign copy (as of $have) is older than the week of changes the FCC keeps. The next app release brings a fresh copy.")
        db?.close(); db = null
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { w ->
            w.beginTransaction()
            try {
                byDay.filter { !it.first.isBefore(have) }.sortedBy { it.first }.forEach { applyUlsDay(w, it.second) }
                w.execSQL("UPDATE meta SET value = ? WHERE key = 'as_of'", arrayOf(newest.toString()))
                w.setTransactionSuccessful()
            } finally { w.endTransaction() }
        }
        return days.count { it.isAfter(have) }
    }

    /** Downloads the FCC daily files (~0.5 MB in all) and applies them; see [applyDailyUpdates]. */
    suspend fun updateFromFcc(): Int = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        applyDailyUpdates(ulsDailyUrls().map { url ->
            val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
            c.setRequestProperty("User-Agent", com.eastmanlabs.hamcompanion.station.USER_AGENT); c.connectTimeout = 15_000; c.readTimeout = 60_000
            try {
                if (c.responseCode != 200) throw IOException("FCC returned HTTP ${c.responseCode} for ${url.substringAfterLast('/')}")
                c.inputStream.readBytes()
            } finally { c.disconnect() }
        })
    }

    @Synchronized fun asOf(): LocalDate? = open()?.rawQuery("SELECT value FROM meta WHERE key = 'as_of'", null)
        ?.use { if (it.moveToFirst()) LocalDate.parse(it.getString(0)) else null }
}
