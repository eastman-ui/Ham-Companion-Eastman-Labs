package com.eastmanlabs.hamcompanion.callsign

import com.eastmanlabs.hamcompanion.geo.bearingCompass
import com.eastmanlabs.hamcompanion.geo.distanceMiles
import com.eastmanlabs.hamcompanion.geo.gridCenter
import com.eastmanlabs.hamcompanion.geo.maidenhead
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private val RST = Regex("""([1-5])[-/ ]?([1-9])(?:[-/ ]?([1-9]))?(\+\d{1,2})?""")
private val DB = Regex("""[+-]\d{1,2}""")

/** True for a signal report like 5-5, 59, 599, 59+20, or -12 (dB, for digital modes). Blank is fine too. */
fun reportOk(raw: String) = raw.isBlank() || RST.matches(raw.trim()) || DB.matches(raw.trim())

/** How logging programs write a report: "5-5" becomes "55". Null when there is none. */
internal fun reportDigits(raw: String?): String? = raw?.trim()?.let { r ->
    RST.matchEntire(r)?.groupValues?.drop(1)?.joinToString("") ?: r.takeIf(DB::matches)
}

/** Modes whose programs give a report in dB instead of 5-9. */
internal fun reportsInDb(mode: String?) = mode == "FT8" || mode == "FT4" || mode == "JS8"

/** The first two numbers of a report like 5-9: how clear, and how strong. Null for anything else. */
internal fun reportParts(raw: String): Pair<Int, Int>? = RST.matchEntire(raw.trim())?.let { it.groupValues[1].toInt() to it.groupValues[2].toInt() }

/** A report from the buttons: "5-9", or "5-9-9" in CW, which has a tone too. A tone already in [old] stays. */
internal fun reportFrom(clear: Int, strong: Int, mode: String?, old: String = ""): String =
    if (mode != "CW") "$clear-$strong" else "$clear-$strong-${RST.matchEntire(old.trim())?.groupValues?.get(3)?.ifEmpty { null } ?: "9"}"

/** A dB report the way FT8 programs write it: "-05", "+12". */
internal fun dbReport(db: Int) = String.format(Locale.US, "%+03d", db)
internal fun reportDb(raw: String): Int? = raw.trim().takeIf(DB::matches)?.toInt()

/** A typed report the way the buttons write it: "59" becomes "5-9" and "599" becomes "5-9-9". Null when blank. */
internal fun tidyReport(raw: String): String? = raw.trim().ifEmpty { null }?.let { r ->
    RST.matchEntire(r)?.groupValues?.let { g -> listOf(g[1], g[2], g[3]).filter { it.isNotEmpty() }.joinToString("-") + g[4] } ?: r
}

internal fun dayOf(at: Long): LocalDate = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate()
internal fun dayLabel(day: LocalDate, today: LocalDate = LocalDate.now()): String = when (day) {
    today -> "Today"
    today.minusDays(1) -> "Yesterday"
    else -> day.format(DateTimeFormatter.ofPattern(if (day.year == today.year) "EEEE, MMMM d" else "MMMM d, yyyy", Locale.US))
}

val CallLogEntry.mySpot: Pair<Double, Double>? get() = grid?.let(::gridCenter)
val CallLogEntry.theirSpot: Pair<Double, Double>? get() = theirGrid?.let(::gridCenter)
val CallLogEntry.miles: Double? get() = mySpot?.let { a -> theirSpot?.let { b -> distanceMiles(a.first, a.second, b.first, b.second) } }

/** "2,481 mi NE", "about" in front when their place is only the town on their license. Grid squares are too coarse to say more under 5 miles. */
fun CallLogEntry.distanceText(): String? {
    val m = miles ?: return null
    if (m < 5) return "under 5 mi"
    val a = mySpot!!; val b = theirSpot!!
    return (if (gridGuessed) "about " else "") + String.format(Locale.US, "%,d mi %s", m.roundToInt(), bearingCompass(a.first, a.second, b.first, b.second))
}

/** "Sent 5-5 · Received 3-1" */
fun CallLogEntry.reportText(): String? = listOfNotNull(sent?.let { "Sent $it" }, received?.let { "Received $it" }).joinToString(" · ").ifEmpty { null }

/** The town on a license, as a place to look up. */
fun CallsignRecord.town(): String? = if (city.isNullOrBlank() || state.isNullOrBlank()) null else "$city, $state"

/**
 * Looks up where contacts were: the park or summit they gave ([park]), otherwise the town on their license ([town], placed by [find]),
 * which is marked as guessed. A park that can't be reached is tried again next time. Grid squares the user typed stay.
 */
suspend fun placeContacts(log: CallLog, park: suspend (String) -> Park?, town: (String) -> String?, find: suspend (String) -> Pair<Double, Double>?) {
    val parks = HashMap<String, Park?>(); val towns = HashMap<String, String?>()
    log.entries.value.forEach { e ->
        val number = e.park?.let(::parkNumber)
        val at = if (number == null || e.parkName != null) null else parks.getOrPut(number) { runCatching { park(number) }.getOrNull() }
        if (at != null) { log.place(e.id, at.grid, guessed = false, at.name); return@forEach }
        if (e.theirSpot != null) return@forEach
        val t = town(e.call) ?: return@forEach
        towns.getOrPut(t) { find(t)?.let { (la, lo) -> maidenhead(la, lo) } }?.let { log.place(e.id, it, guessed = true) }
    }
}
