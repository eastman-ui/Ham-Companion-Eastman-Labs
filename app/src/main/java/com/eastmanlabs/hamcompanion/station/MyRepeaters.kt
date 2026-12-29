package com.eastmanlabs.hamcompanion.station

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.util.Locale
import kotlin.math.abs

/** Source name of repeaters the user added or imported. Refreshing station data never touches them. */
const val MY_SOURCE = "mine"

private val NUMBER = Regex("""[+-]?\d*\.?\d+""")
private val DASHES = Regex("[\u2010-\u2015\u2212]")
internal val REPEATER_RANGE = 28.0..1300.0

private fun num(s: String?): Double? = s?.replace(DASHES, "-")?.replace(" ", "")?.let { NUMBER.find(it) }?.value?.toDoubleOrNull()
private fun mhz6(v: Double) = BigDecimal(v).setScale(6, RoundingMode.HALF_UP).toDouble()
internal fun trimMhz(v: Double): String = BigDecimal(v).setScale(5, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

/** The usual US offset for a repeater output, used only to pre-fill the form. Null = no convention. */
fun usualOffset(outputMhz: Double): Double? = when (outputMhz) {
    in 29.5..29.7 -> -0.1
    in 144.5..145.5 -> -0.6
    in 146.0..146.4 -> 0.6
    in 146.6..146.9999 -> -0.6
    in 147.0..147.3999 -> 0.6
    in 147.6..148.0 -> -0.6
    in 222.0..225.0 -> -1.6
    in 440.0..444.9999 -> 5.0
    in 445.0..450.0 -> -5.0
    in 462.5..462.75 -> 5.0
    in 927.0..928.0 -> -25.0
    in 1282.0..1288.0 -> -12.0
    else -> null
}

/** "FM DMR CC/NAC 1", "YSF/FM", "FMN" → the mode the app stores. FM wins when the repeater also does FM. */
internal fun modeOf(raw: String?): String? {
    val s = raw?.uppercase().orEmpty()
    fun has(re: String) = Regex("""(?<![A-Z0-9])(?:$re)(?![A-Z0-9])""").containsMatchIn(s)
    return when {
        has("FM|NFM|FMN|ANALOG") -> "FM"
        has("DMR") -> "DMR"
        has("D-?STAR|DV") -> "D-STAR"
        has("YSF|C4FM|FUSION|DN") -> "YSF"
        has("P-?25") -> "P25"
        has("NXDN") -> "NXDN"
        else -> null
    }
}

private fun kindOf(outputMhz: Double, mode: String) = when {
    mode == "DMR" -> StationKind.Dmr
    outputMhz in 462.5..467.75 -> StationKind.Gmrs
    else -> StationKind.Repeater
}

private fun myStation(
    call: String?, output: Double, input: Double, tx: Tone, rx: Tone, mode: String, lat: Double, lon: Double,
    city: String?, notes: String?, today: LocalDate, located: Boolean = true,
): Station {
    val c = call?.trim()?.uppercase()?.ifEmpty { null }
    // The same repeater imported twice replaces itself; the same channel at another site stays separate.
    val site = if (located) String.format(Locale.US, "%.2f,%.2f", lat, lon) else "unplaced"
    return Station(
        id = String.format(Locale.US, "%s:%s:%.4f:%s", MY_SOURCE, c.orEmpty(), output, site), kind = kindOf(output, mode), callsign = c,
        outputMhz = mhz6(output), inputMhz = mhz6(input), txTone = tx, rxTone = rx, mode = mode, lat = lat, lon = lon,
        city = city?.trim()?.ifEmpty { null }, notes = notes?.trim()?.ifEmpty { null }, source = MY_SOURCE, asOf = today,
    )
}

/** Drops downloaded copies of a repeater the user has added, so it shows once. */
internal fun preferMine(rows: List<Station>): List<Station> {
    val mine = rows.filter { it.source == MY_SOURCE && it.callsign != null }.groupBy { it.callsign }
    if (mine.isEmpty()) return rows
    return rows.filter { r -> r.source != "hearham" || mine[r.callsign].orEmpty().none { abs(it.outputMhz - r.outputMhz) < 0.001 && (!r.hasLocation || abs(it.lat - r.lat) < 0.5 && abs(it.lon - r.lon) < 0.5) } }
}

// ---- Add by hand ----

/** The add/edit form, as typed. */
data class RepeaterDraft(
    val callsign: String = "", val output: String = "", val offset: String = "", val txTone: String = "", val rxTone: String = "",
    val mode: String = "FM", val colorCode: String = "", val city: String = "", val lat: String = "", val lon: String = "", val notes: String = "",
) {
    /** The station to save, or an exception whose message says what to fix. */
    fun toStation(today: LocalDate = LocalDate.now()): Result<Station> = runCatching {
        val out = num(output)
        require(out != null && out in REPEATER_RANGE) { "Enter the output frequency in MHz, like 146.880" }
        val off = if (offset.isBlank()) 0.0 else requireNotNull(num(offset)) { "Offset should look like -0.6 or +5" }
        require(abs(off) <= 60) { "Offset is in MHz, like -0.6 or +5" }
        val la = num(lat); val lo = num(lon)
        require(la != null && lo != null && la in -90.0..90.0 && lo in -180.0..180.0 && (la != 0.0 || lo != 0.0)) { "Set where the repeater is" }
        val cc = colorCode.trim().toIntOrNull()
        require(mode != "DMR" || colorCode.isBlank() || cc in 0..15) { "Color code is 0 to 15" }
        myStation(callsign, out, out + off, tone(txTone, "Tone to send"), tone(rxTone, "Tone to receive"), mode, la, lo, city,
            listOfNotNull(cc?.takeIf { mode == "DMR" }?.let { "CC$it" }, notes.trim().ifEmpty { null }).joinToString("\n"), today)
    }

    private fun tone(s: String, label: String): Tone {
        val t = parseTone(s.replace(Regex("""\s*Hz\s*$""", RegexOption.IGNORE_CASE), ""))
        require(t != Tone.None || s.isBlank() || s.trim().lowercase() in setOf("0", "none", "off")) { "$label should look like 88.5 or DCS 023" }
        return t
    }
}

fun Station.toDraft(): RepeaterDraft {
    fun t(t: Tone) = when (t) { is Tone.Ctcss -> t.hz.toString(); is Tone.Dcs -> "DCS %03d".format(Locale.US, t.code); Tone.None -> "" }
    val cc = notes?.lineSequence()?.firstOrNull()?.takeIf { mode == "DMR" && Regex("CC\\d{1,2}").matches(it) }
    val off = mhz6(inputMhz - outputMhz)
    return RepeaterDraft(callsign.orEmpty(), trimMhz(outputMhz), if (off == 0.0) "" else (if (off > 0) "+" else "") + trimMhz(off), t(txTone), t(rxTone), mode,
        cc?.drop(2).orEmpty(), city.orEmpty(), trimMhz(lat), trimMhz(lon), (if (cc != null) notes?.substringAfter('\n', "") else notes).orEmpty())
}

// ---- Import a file ----

/** [unplaced] rows have no coordinates in the file (CHIRP files never do); their lat/lon are 0 until [place]d. */
data class RepeaterImport(val placed: List<Station>, val unplaced: List<Station>, val skipped: Int) {
    fun place(lat: Double, lon: Double): List<Station> =
        unplaced.map { it.copy(lat = lat, lon = lon, notes = listOfNotNull("Location not in the imported file: shown at a spot you picked.", it.notes).joinToString("\n")) }
}

private fun key(h: String) = h.lowercase().filter { it.isLetterOrDigit() }.removeSuffix("mhz").removeSuffix("hz")

/** One line of an imported list, by column name (any case, spaces and units dropped). */
internal class Row(raw: Map<String, String>) {
    private val v = raw.entries.associate { key(it.key) to it.value.trim() }
    val chirp = "rtonefreq" in v
    fun has(vararg names: String) = names.any { it in v }
    operator fun get(vararg names: String): String? = names.firstNotNullOfOrNull { v[it]?.takeIf { s -> s.isNotEmpty() } }
}

/** "88.5 / same", "97.4 / 100.0": what you send, then what the repeater sends. */
private fun tonePair(s: String): Pair<Tone, Tone> {
    val p = s.split('/', limit = 2).map { it.trim() }
    val up = parseTone(p[0])
    return up to when { p.size < 2 -> Tone.None; p[1].equals("same", true) -> up; else -> parseTone(p[1]) }
}

internal fun chirpTones(r: Row): Pair<Tone, Tone> {
    val t = parseTone(r["rtonefreq"]); val sq = parseTone(r["ctonefreq"])
    fun dcs(s: String?) = s?.toIntOrNull()?.let { Tone.Dcs(it) } ?: Tone.None
    val dt = dcs(r["dtcscode"]); val rdt = dcs(r["rxdtcscode"]).takeIf { it != Tone.None } ?: dt
    return when (r["tone"]?.uppercase()) {
        "TONE" -> t to Tone.None
        "TSQL" -> sq to sq
        "DTCS" -> dt to dt
        "CROSS" -> {
            val m = r["crossmode"].orEmpty().uppercase().split("->")
            (when (m[0]) { "TONE" -> t; "DTCS" -> dt; else -> Tone.None }) to (when (m.getOrNull(1)) { "TONE" -> sq; "DTCS" -> rdt; else -> Tone.None })
        }
        else -> Tone.None to Tone.None
    }
}

private val OUTPUT = arrayOf("output", "outputfrequency", "outputfreq", "frequency", "freq", "rxfrequency", "rxfreq", "rx", "receivefrequency", "downlink")
internal val INPUT = arrayOf("input", "inputfrequency", "inputfreq", "txfrequency", "txfreq", "tx", "transmitfrequency", "uplink")
internal val TONE_UP = arrayOf("uplinktone", "inputtone", "toneup", "tonein", "txtone", "txctcss", "ctcssencode", "encode", "encodetone", "pl", "pltone", "ctcss", "tone", "uptone")
internal val TONE_DOWN = arrayOf("downlinktone", "outputtone", "tonedown", "toneout", "rxtone", "rxctcss", "ctcssdecode", "decode", "decodetone", "tsq", "downtone")

internal fun Row.outputMhz(): Double? = num(get(*OUTPUT))?.let { if (it > 1e6) it / 1e6 else it }?.takeIf { it in REPEATER_RANGE }

/** The transmit frequency an offset column gives for [out]; null when the row has no offset. */
internal fun Row.offsetInput(out: Double): Double? {
    val r = this
    val duplex = r["duplex", "offsetdirection", "shift", "direction"].orEmpty().replace(DASHES, "-")
    val offset = num(r["offset", "offsetfrequency"])?.let { if (abs(it) >= 1e5) it / 1e6 else if (abs(it) >= 100 && duplex != "split") it / 1000 else it }
    return when {
        offset == null -> null
        duplex == "off" || (r.chirp && duplex.isEmpty()) -> out
        duplex == "split" -> offset
        duplex.startsWith("-") || duplex.startsWith("minus", true) -> out - abs(offset)
        else -> out + offset
    }
}

/** The mode column, or the names of the yes/no mode columns that say yes. */
internal fun Row.modeText(): String = get("mode", "modes") ?: listOf("fm", "analog", "dmr", "dstar", "fusion", "ysf", "p25", "nxdn")
    .filter { get(it)?.lowercase() in setOf("yes", "y", "true", "1", "x") }.joinToString(" ")

private fun station(r: Row, today: LocalDate): Pair<Station, Boolean>? {
    val out = r.outputMhz() ?: return null
    val input = num(r.get(*INPUT))?.let { if (it > 1e6) it / 1e6 else it }?.takeIf { it in REPEATER_RANGE } ?: r.offsetInput(out) ?: out
    val combined = r["toneupdown", "tones"]
    val (tx, rx) = when {
        r.chirp -> chirpTones(r)
        combined != null -> tonePair(combined)
        else -> {
            val up = r.get(*TONE_UP)
            val (a, b) = tonePair(up.orEmpty())
            val down = r.get(*TONE_DOWN)
            a to (down?.let { if (it.equals("same", true)) a else parseTone(it) } ?: b)
        }
    }
    val rawMode = r.modeText()
    val mode = modeOf(rawMode) ?: if (rawMode.isBlank()) "FM" else rawMode.uppercase().take(12)
    val cc = r["colorcode", "dmrcolorcode", "cc", "ccnac", "dmrcc"]?.let { num(it) }?.toInt()
        ?: Regex("""CC\D{0,5}(\d{1,2})""", RegexOption.IGNORE_CASE).find(rawMode)?.groupValues?.get(1)?.toInt()
    val lat = num(r["latitude", "lat"]); val lon = num(r["longitude", "lon", "lng", "long"])
    val located = lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0 && (lat != 0.0 || lon != 0.0)
    val city = listOfNotNull(r["city", "nearestcity", "town", "location".takeIf { !r.chirp } ?: "city"], r["state", "st"]).joinToString(", ")
    val notes = listOfNotNull(cc?.takeIf { mode == "DMR" && it in 0..15 }?.let { "CC$it" }, r["landmark", "site", "locationdetail"], r["clubsponsor", "club", "sponsor"], r["comment", "comments", "notes"])
    return myStation(r["callsign", "call", "name"], out, input, tx, rx, mode, if (located) lat!! else 0.0, if (located) lon!! else 0.0,
        city, notes.joinToString("\n"), today, located) to located
}

/** Quoted fields may contain line breaks: joins lines until the quotes balance. */
private fun csvRecords(text: String): List<String> {
    val out = ArrayList<String>(); var open: StringBuilder? = null
    for (line in text.lineSequence()) {
        val cur = open?.append(' ')?.append(line) ?: StringBuilder(line)
        if (cur.count { it == '"' } % 2 == 1) open = cur else { open = null; if (cur.isNotBlank()) out += cur.toString() }
    }
    return out
}

private fun jsonRows(text: String): List<Row> {
    val array = if (text.startsWith("[")) JSONArray(text) else JSONObject(text).let { o ->
        requireNotNull(o.keys().asSequence().firstNotNullOfOrNull { o.optJSONArray(it) }) { "No repeater list in this file" }
    }
    return (0 until array.length()).mapNotNull { array.optJSONObject(it) }.map { o ->
        Row(buildMap {
            for (k in o.keys()) when (val v = o.get(k)) {
                is JSONObject -> for (n in v.keys()) if (!v.isNull(n)) putIfAbsent(n, v.get(n).toString())
                is JSONArray -> put(k, (0 until v.length()).joinToString(" ") { v.get(it).toString() })
                JSONObject.NULL -> {}
                else -> put(k, v.toString())
            }
        })
    }
}

/** The rows of a list saved as CSV (any site's column names), CHIRP CSV or JSON. Throws with a message for the user when it can't. */
internal fun fileRows(raw: String): List<Row> {
    val text = raw.removePrefix("\uFEFF").trim()
    require(!text.startsWith("<") && !text.startsWith("%PDF") && !text.startsWith("PK")) { "This isn't a CSV or JSON file. Export the list as CSV and try again." }
    return if (text.startsWith("[") || text.startsWith("{")) jsonRows(text) else {
        val lines = csvRecords(text)
        val delimiter = listOf(',', ';', '\t').maxBy { d -> lines.firstOrNull().orEmpty().count { it == d } }
        // Some exports put a title above the column names.
        val h = lines.take(10).indexOfFirst { l -> splitCsv(l, delimiter).map(::key).any { it.startsWith("freq") || it.startsWith("output") || it.startsWith("rx") || it.startsWith("receivefreq") } }
        require(h >= 0) { "No frequency column found. Export the list as CSV and try again." }
        val header = splitCsv(lines[h], delimiter)
        lines.drop(h + 1).map { l -> val v = splitCsv(l, delimiter); Row(header.indices.associate { header[it] to v.getOrElse(it) { "" } }) }
    }
}

/** Reads a repeater list from a file (see [fileRows]). Throws with a message for the user when it can't. */
fun parseRepeaterFile(raw: String, today: LocalDate = LocalDate.now()): RepeaterImport {
    val rows = fileRows(raw)
    val found = rows.mapNotNull { station(it, today) }
    require(found.isNotEmpty()) { "No repeaters found in this file" }
    return RepeaterImport(found.filter { it.second }.map { it.first }.distinctBy { it.id }, found.filterNot { it.second }.map { it.first }.distinctBy { it.id }, rows.size - found.size)
}
