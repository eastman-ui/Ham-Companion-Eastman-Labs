package com.eastmanlabs.hamcompanion.station

import java.io.InputStream
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/*
 * FAA NASR airports and frequencies (public domain), the same rules as tools/airports/build.py, which builds the
 * bundled list. Keep the two in step. Phone numbers in the FAA files are deliberately not read.
 */

private val CYCLE_EPOCH = LocalDate.of(2026, 12, 24) // a known NASR effective date; cycles are every 28 days

/** The NASR cycle in effect on [day]. */
fun faaCycle(day: LocalDate): LocalDate = CYCLE_EPOCH.plusDays(Math.floorDiv(ChronoUnit.DAYS.between(CYCLE_EPOCH, day), 28L) * 28)

/** e.g. https://nfdc.faa.gov/webContent/28DaySub/extra/24_Dec_2026_FRQ_CSV.zip */
fun faaCsvUrl(cycle: LocalDate, name: String): String =
    "https://nfdc.faa.gov/webContent/28DaySub/extra/${cycle.format(DateTimeFormatter.ofPattern("dd_MMM_yyyy", Locale.US))}_${name}_CSV.zip"

/** Rows of a quoted CSV as header → value. shortcut: no line breaks inside a field (none in APT_BASE/FRQ), else use a real CSV reader. */
internal fun csvRows(input: InputStream): Sequence<Map<String, String>> = sequence {
    val lines = input.bufferedReader(Charsets.ISO_8859_1).lineSequence().iterator()
    if (!lines.hasNext()) return@sequence
    val header = splitCsv(lines.next())
    while (lines.hasNext()) { val v = splitCsv(lines.next()); yield(header.indices.associate { header[it] to v.getOrElse(it) { "" } }) }
}

internal fun splitCsv(line: String, delimiter: Char = ','): List<String> {
    val out = ArrayList<String>(); val f = StringBuilder(); var q = false; var i = 0
    while (i < line.length) {
        val c = line[i]
        when {
            q && c == '"' && line.getOrNull(i + 1) == '"' -> { f.append('"'); i++ }
            c == '"' -> q = !q
            c == delimiter && !q -> { out += f.toString(); f.clear() }
            else -> f.append(c)
        }
        i++
    }
    out += f.toString(); return out
}

private val NOT_K = setOf("AK", "HI", "PR", "VI", "GU", "AS", "MP") // outside the contiguous US the K prefix doesn't apply
private val WORD = Regex("[A-Za-z']+")
private fun title(s: String) = WORD.replace(s) { m -> if (m.value in setOf("FAA", "II", "III")) m.value else m.value.lowercase().replaceFirstChar(Char::titlecase) }

private class Apt(val ident: String, val name: String, val city: String?, val lat: Double, val lon: Double) {
    val freqs = ArrayList<Triple<String, Double, String>>()
}

private fun kindOf(r: Map<String, String>): Pair<String, String>? {
    fun join(vararg s: String?) = s.filterNot { it.isNullOrBlank() }.joinToString(" ")
    if (r["FACILITY_TYPE"] == "ASOS_AWOS") {
        val site = r["SERVICED_SITE_TYPE"].orEmpty().ifEmpty { "AWOS" }
        return (if (site.startsWith("ASOS")) "ASOS" else "AWOS") to site
    }
    val use = r["FREQ_USE"].orEmpty().uppercase()
    return when {
        "ATIS" in use -> "ATIS" to join(use.takeIf { it != "ATIS" }, r["SECTORIZATION"])
        use.startsWith("CTAF") -> "CTAF" to ""
        use.startsWith("UNICOM") -> "UNICOM" to ""
        use.startsWith("LCL") -> "TWR" to join(r["TOWER_OR_COMM_CALL"], r["SECTORIZATION"])
        use.startsWith("GND") -> "GND" to r["SECTORIZATION"].orEmpty()
        else -> null
    }
}

/** Reads APT_BASE.csv and FRQ.csv into receive-only AM airport stations, the same shape as the bundled list. */
fun parseFaaAirports(aptBase: InputStream, frq: InputStream): Pair<LocalDate, List<Station>> {
    val airports = HashMap<String, Apt>(); var asOf: LocalDate? = null
    for (r in csvRows(aptBase)) {
        if (r["SITE_TYPE_CODE"] !in setOf("A", "C") || r["ARPT_STATUS"] != "O" || r["FACILITY_USE_CODE"] != "PU") continue
        val lid = r["ARPT_ID"].orEmpty(); val lat = r["LAT_DECIMAL"]?.toDoubleOrNull() ?: continue; val lon = r["LONG_DECIMAL"]?.toDoubleOrNull() ?: continue
        asOf = asOf ?: LocalDate.parse(r["EFF_DATE"]!!.replace('/', '-'))
        val ident = r["ICAO_ID"].orEmpty().ifEmpty { if (lid.length == 3 && r["STATE_CODE"] !in NOT_K) "K$lid" else lid }
        airports[lid] = Apt(ident, title(r["ARPT_NAME"].orEmpty()), r["CITY"]?.takeIf { it.isNotBlank() }?.let(::title), lat, lon)
    }
    for (r in csvRows(frq)) {
        val a = airports[r["SERVICED_FACILITY"]] ?: continue
        val mhz = Regex("""\d+\.\d+""").find(r["FREQ"].orEmpty())?.value?.toDouble() ?: continue
        val (kind, desc) = kindOf(r) ?: continue
        if (mhz in 118.0..137.0 && a.freqs.none { it.first == kind && it.second == mhz }) a.freqs += Triple(kind, mhz, desc.trim())
    }
    val day = asOf ?: throw java.io.IOException("FAA airport file had no airports")
    return day to airports.values.flatMap { a ->
        a.freqs.map { (kind, mhz, desc) ->
            Station(
                id = "apt:${a.ident}:$kind:%.3f".format(Locale.US, mhz), kind = StationKind.Airport, callsign = a.ident,
                outputMhz = mhz, inputMhz = mhz, txTone = Tone.None, rxTone = Tone.None, mode = "AM", lat = a.lat, lon = a.lon,
                city = a.city, notes = listOfNotNull(kind, a.name, desc.takeIf { it.isNotBlank() && !it.equals(kind, true) }).joinToString(" · "),
                source = FAA_SOURCE, asOf = day,
            )
        }
    }
}

const val FAA_SOURCE = "FAA NASR"
