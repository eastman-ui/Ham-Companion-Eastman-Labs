package com.eastmanlabs.hamcompanion.callsign

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import java.io.ByteArrayInputStream
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.ZipInputStream

/*
 * FCC ULS daily transaction files (l_am_<day>.zip, l_gm_<day>.zip): the full HD/EN/AM records of every licence that
 * changed that day. The FCC keeps the last seven, one per weekday, overwritten weekly. Same field rules as
 * tools/callsign-db/build_callsign_db.py; street addresses are never stored.
 */

private val SERVICES = mapOf("HA" to "HAM", "HV" to "HAM", "ZA" to "GMRS")
val ULS_DAYS = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")
fun ulsDailyUrls(): List<String> = ULS_DAYS.flatMap { d -> listOf("am", "gm").map { "https://data.fcc.gov/download/pub/uls/daily/l_${it}_$d.zip" } }

private fun entries(zip: ByteArray): Map<String, String> = buildMap {
    ZipInputStream(ByteArrayInputStream(zip)).use { z ->
        while (true) { val e = z.nextEntry ?: break; put(e.name.substringAfterLast('/'), z.readBytes().toString(Charsets.ISO_8859_1)) }
    }
}

private fun rows(text: String?): List<List<String>> = text.orEmpty().lineSequence().map { it.trimEnd('\r') }.filter { it.isNotEmpty() }.map { it.split('|') }.toList()

private fun iso(mdy: String?): String? = mdy?.split('/')?.takeIf { it.size == 3 }?.let { (m, d, y) -> "$y-${m.padStart(2, '0')}-${d.padStart(2, '0')}" }

private val CREATED = Regex("""File Creation Date: \w{3} (\w{3}) +(\d+) [\d:]+ \w+ (\d{4})""")

/** The day whose changes a daily file holds: the day before it was made (made 08:00 ET the next morning). */
fun ulsFileDay(zip: ByteArray): LocalDate? = CREATED.find(entries(zip)["counts"].orEmpty())?.destructured?.let { (mon, d, y) ->
    LocalDate.parse("$d $mon $y", DateTimeFormatter.ofPattern("d MMM yyyy", Locale.US)).minusDays(1)
}

/** True if [days] has every day after [have] up to the newest, so no change is skipped. */
fun canCatchUp(have: LocalDate, days: Collection<LocalDate>): Boolean {
    val newest = days.maxOrNull() ?: return false
    var d = have.plusDays(1)
    while (!d.isAfter(newest)) { if (d !in days) return false; d = d.plusDays(1) }
    return true
}

/** Applies one daily file to the callsign table; returns its day. Call inside a transaction. */
fun applyUlsDay(db: SQLiteDatabase, zip: ByteArray): LocalDate? {
    val files = entries(zip)
    val hd = rows(files["HD.dat"]).filter { it.size > 8 && it[6] in SERVICES }
    val en = rows(files["EN.dat"]).filter { it.size > 18 && it[5] == "L" }.associateBy { it[1] }
    val am = rows(files["AM.dat"]).filter { it.size > 5 && it[5].isNotEmpty() }.associateBy { it[1] }
    fun person(f: List<String>) = listOf(f[8], f[9], f[10]).filter { it.isNotEmpty() }.joinToString(" ").ifEmpty { f[7] }.ifEmpty { null }
    val inHd = hd.map { it[1] }.toSet()
    // Removals first, and only the stored row with the same grant date: an old licence record for a reissued call leaves the new holder alone.
    hd.filter { it[5] != "A" }.forEach { db.delete("callsign", "call = ? AND grant_date IS ?", arrayOf(it[4], iso(it[7]))) }
    hd.filter { it[5] == "A" }.forEach { h ->
        val e = en[h[1]]
        db.insertWithOnConflict("callsign", null, ContentValues().apply {
            put("call", h[4]); put("service", SERVICES[h[6]]); put("name", e?.let(::person)); put("license_class", am[h[1]]?.get(5))
            put("city", e?.get(16)?.ifEmpty { null }); put("state", e?.get(17)?.ifEmpty { null }); put("zip", e?.get(18)?.take(5)?.ifEmpty { null })
            put("grant_date", iso(h[7])); put("expiry_date", iso(h[8]))
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }
    // Name/town changes without a licence record: update what we have for that call.
    en.values.filter { it[1] !in inHd }.forEach { e ->
        db.update("callsign", ContentValues().apply {
            put("name", person(e)); put("city", e[16].ifEmpty { null }); put("state", e[17].ifEmpty { null }); put("zip", e[18].take(5).ifEmpty { null })
        }, "call = ?", arrayOf(e[4]))
    }
    am.values.filter { it[1] !in inHd }.forEach { a -> db.update("callsign", ContentValues().apply { put("license_class", a[5]) }, "call = ?", arrayOf(a[4])) }
    return ulsFileDay(zip)
}
