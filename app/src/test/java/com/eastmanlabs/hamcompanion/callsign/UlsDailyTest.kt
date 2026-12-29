package com.eastmanlabs.hamcompanion.callsign

import android.database.sqlite.SQLiteDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
class UlsDailyTest {
    private fun zip(vararg files: Pair<String, String>): ByteArray = ByteArrayOutputStream().also { b ->
        ZipOutputStream(b).use { z -> files.forEach { (n, t) -> z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray(Charsets.ISO_8859_1)); z.closeEntry() } }
    }.toByteArray()

    private fun db(): SQLiteDatabase = SQLiteDatabase.create(null).apply {
        execSQL("CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT)")
        execSQL("CREATE TABLE callsign(call TEXT PRIMARY KEY, service TEXT, name TEXT, license_class TEXT, city TEXT, state TEXT, zip TEXT, grant_date TEXT, expiry_date TEXT)")
        execSQL("INSERT INTO meta VALUES ('as_of', '2026-12-20')")
        execSQL("INSERT INTO callsign VALUES ('KA8HUF','HAM','Ben Lockard','T','X','OH','45000','2014-10-10','2024-12-19')")
        execSQL("INSERT INTO callsign VALUES ('KA8KRQ','HAM','New Holder','E','Y','MI','48000','2025-03-01','2035-03-01')")
        execSQL("INSERT INTO callsign VALUES ('W1OLD','HAM','Old Name','G','Old City','MA','01000','2020-01-01','2030-01-01')")
    }

    private val day = zip(
        "counts" to "File Creation Date: Wed Dec 23 08:00:35 EST 2026\n",
        "HD.dat" to listOf(
            "HD|315893|0006499588||KA8HUF|E|HA|10/10/2014|12/19/2024|12/22/2026|", // expired: removed
            "HD|316384|9605300413||KA8KRQ|E|HA|05/31/1996|05/31/2006|06/03/2008|", // old licence of a reissued call: kept
            "HD|900001|0000000001||KO6NEW|A|HA|12/22/2026|12/22/2036||",            // new: added
        ).joinToString("\r\n"),
        "EN.dat" to listOf(
            "EN|900001|||KO6NEW|L||DOE, JANE Q|JANE|Q|DOE|||||1 MAIN ST|SAN PEDRO|CA|907310000|||000||I|",
            "EN|555555|||W1OLD|L||SMITH, ANN|ANN||SMITH|||||9 ELM ST|BOSTON|MA|021100000|||000||I|", // address change only
        ).joinToString("\r\n"),
        "AM.dat" to "AM|900001|||KO6NEW|T|||||||||||||",
    )

    @Test fun appliesOneDay() {
        val d = db()
        assertEquals(LocalDate.of(2026, 12, 22), applyUlsDay(d, day)) // file made the 23rd holds the 22nd's changes
        fun row(c: String) = d.rawQuery("SELECT name, license_class, city, state, zip, grant_date FROM callsign WHERE call = ?", arrayOf(c))
            .use { if (it.moveToFirst()) (0..5).map { i -> it.getString(i) } else null }
        assertNull(row("KA8HUF"))
        assertEquals("New Holder", row("KA8KRQ")!![0])
        assertEquals(listOf("JANE Q DOE", "T", "SAN PEDRO", "CA", "90731", "2026-12-22"), row("KO6NEW"))
        assertEquals(listOf("ANN SMITH", "G", "BOSTON", "MA", "02110"), row("W1OLD")!!.take(5))
    }

    @Test fun dayOfFile() {
        assertEquals(LocalDate.of(2026, 12, 22), ulsFileDay(day))
        assertNull(ulsFileDay(zip("counts" to "nothing here")))
    }

    @Test fun catchUpNeedsEveryDaySinceCopy() {
        val have = LocalDate.of(2026, 12, 20)
        val days = (21..26).map { LocalDate.of(2026, 12, it) }
        assertTrue(canCatchUp(have, days))
        assertFalse(canCatchUp(have, days - LocalDate.of(2026, 12, 23)))
        assertFalse(canCatchUp(LocalDate.of(2026, 12, 10), days)) // older than the week the FCC keeps
        assertTrue(canCatchUp(LocalDate.of(2026, 12, 26), days))  // already current
    }

    @Test fun repositoryAppliesNewerDaysAndAdvancesDate() {
        val dir = java.nio.file.Files.createTempDirectory("cs").toFile()
        SQLiteDatabase.openOrCreateDatabase(java.io.File(dir, "callsigns.sqlite"), null).use { f ->
            f.execSQL("CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT)")
            f.execSQL("CREATE TABLE callsign(call TEXT PRIMARY KEY, service TEXT, name TEXT, license_class TEXT, city TEXT, state TEXT, zip TEXT, grant_date TEXT, expiry_date TEXT)")
            f.execSQL("INSERT INTO meta VALUES ('as_of', '2026-12-21')")
        }
        val repo = CallsignRepository(dir)
        assertEquals(1, repo.applyDailyUpdates(listOf(day)))
        assertEquals(LocalDate.of(2026, 12, 22), repo.asOf())
        assertEquals("JANE Q DOE", repo.lookup("KO6NEW")!!.name)
        assertEquals(0, repo.applyDailyUpdates(listOf(day))) // already current
    }

    @Test fun repositoryRefusesWhenTooOld() {
        val dir = java.nio.file.Files.createTempDirectory("cs").toFile()
        SQLiteDatabase.openOrCreateDatabase(java.io.File(dir, "callsigns.sqlite"), null).use { f ->
            f.execSQL("CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT)"); f.execSQL("INSERT INTO meta VALUES ('as_of', '2026-12-01')")
            f.execSQL("CREATE TABLE callsign(call TEXT PRIMARY KEY, service TEXT, name TEXT, license_class TEXT, city TEXT, state TEXT, zip TEXT, grant_date TEXT, expiry_date TEXT)")
        }
        val e = runCatching { CallsignRepository(dir).applyDailyUpdates(listOf(day)) }.exceptionOrNull()
        assertTrue(e is java.io.IOException && "older than" in e.message!!)
    }
}
