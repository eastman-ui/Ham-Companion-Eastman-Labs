package com.eastmanlabs.hamcompanion.nets

import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** A net the user joins: the same time each week, on [days]. [remind] is how many minutes before to notify, or null. */
data class Net(val id: Long, val name: String, val mhz: Double?, val days: Set<DayOfWeek>, val time: LocalTime, val remind: Int? = null, val note: String = "")

/** Someone who checked in, in order. [traffic]: they have a message to pass. */
data class CheckIn(val call: String, val name: String?, val at: Long, val traffic: Boolean = false)

/** The check-in list being taken now. */
data class NetSession(val name: String, val mhz: Double?, val startedAt: Long, val list: List<CheckIn> = emptyList())

val REMIND_CHOICES = listOf(null, 5, 15, 30, 60)

/** When it next starts, at or after [from], by the clock on the wall: 7 PM stays 7 PM when daylight saving changes. */
fun Net.next(from: Instant, zone: ZoneId = ZoneId.systemDefault()): ZonedDateTime? {
    val day = from.atZone(zone).toLocalDate()
    return (0L..7L).asSequence().map { day.plusDays(it) }.filter { it.dayOfWeek in days }.map { ZonedDateTime.of(it, time, zone) }.firstOrNull { !it.toInstant().isBefore(from) }
}

/** When to remind about it next, after [from]. A reminder whose moment has passed waits for the week after. */
fun Net.nextReminder(from: Instant, zone: ZoneId = ZoneId.systemDefault()): Instant? {
    val before = (remind ?: return null) * 60L
    return next(from.plusSeconds(before + 1), zone)?.toInstant()?.minusSeconds(before)
}

private val CLOCK = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
fun clockText(t: LocalTime): String = t.format(CLOCK)

/** "Every day", "Weekdays", "Mon, Thu" */
fun daysText(days: Set<DayOfWeek>): String = when {
    days.size == 7 -> "Every day"
    days == DayOfWeek.entries.take(5).toSet() -> "Weekdays"
    else -> days.sorted().joinToString(", ") { it.getDisplayName(TextStyle.SHORT, Locale.US) }
}

/** "Today, in 40 min", "Tomorrow", "Thu" */
fun whenText(next: ZonedDateTime, now: ZonedDateTime): String {
    val min = java.time.Duration.between(now, next).toMinutes(); val apart = java.time.temporal.ChronoUnit.DAYS.between(now.toLocalDate(), next.toLocalDate())
    return when {
        min < 1 -> "Starting now"
        apart == 0L -> "Today, in " + if (min < 60) "$min min" else "${min / 60} h" + if (min % 60 == 0L) "" else " ${min % 60} min"
        apart == 1L -> "Tomorrow"
        else -> next.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.US)
    }
}

internal fun netsJson(l: List<Net>): String = JSONArray(l.map { n ->
    JSONObject().put("id", n.id).put("name", n.name).put("mhz", n.mhz).put("days", JSONArray(n.days.sorted().map { it.value })).put("time", n.time.toString()).put("remind", n.remind).put("note", n.note)
}).toString()

/** What can't be read is left out, since the list may come from another phone. */
internal fun netsFrom(json: String?): List<Net> = runCatching {
    val a = JSONArray(json ?: return emptyList())
    (0 until a.length()).mapNotNull { i ->
        runCatching {
            val o = a.getJSONObject(i); val d = o.getJSONArray("days")
            Net(o.getLong("id"), o.getString("name").take(60), if (o.isNull("mhz")) null else o.getDouble("mhz"), (0 until d.length()).map { DayOfWeek.of(d.getInt(it)) }.toSet(),
                LocalTime.parse(o.getString("time")), (if (o.isNull("remind")) null else o.getInt("remind")).takeIf { it in REMIND_CHOICES }, o.optString("note").take(300))
        }.getOrNull()?.takeIf { it.days.isNotEmpty() && it.name.isNotBlank() }
    }.distinctBy { it.id }
}.getOrDefault(emptyList())

internal fun sessionJson(s: NetSession): String = JSONObject().put("name", s.name).put("mhz", s.mhz).put("startedAt", s.startedAt)
    .put("list", JSONArray(s.list.map { JSONObject().put("call", it.call).put("name", it.name).put("at", it.at).put("traffic", it.traffic) })).toString()

internal fun sessionFrom(json: String?): NetSession? = runCatching {
    val o = JSONObject(json ?: return null); val a = o.getJSONArray("list")
    NetSession(o.getString("name"), if (o.isNull("mhz")) null else o.getDouble("mhz"), o.getLong("startedAt"), (0 until a.length()).map(a::getJSONObject).map {
        CheckIn(it.getString("call"), if (it.isNull("name")) null else it.getString("name"), it.getLong("at"), it.optBoolean("traffic"))
    })
}.getOrNull()

/** The check-in list as text to send to someone. */
fun NetSession.report(zone: ZoneId = ZoneId.systemDefault()): String {
    val start = Instant.ofEpochMilli(startedAt).atZone(zone)
    return buildString {
        append(name).append("\n").append(start.format(DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy, h:mm a", Locale.US)))
        mhz?.let { append(" · ").append(mhzText(it)) }
        append("\n").append("${list.size} check-in${if (list.size == 1) "" else "s"}").append("\n\n")
        list.forEachIndexed { i, c ->
            append("${i + 1}. ${c.call}"); c.name?.let { append(" ").append(it) }
            append(" ").append(clockText(Instant.ofEpochMilli(c.at).atZone(zone).toLocalTime())); if (c.traffic) append(" (traffic)"); append("\n")
        }
    }.trimEnd()
}

internal fun mhzText(mhz: Double) = String.format(Locale.US, "%.4f", mhz).trimEnd('0').let { if (it.substringAfter('.').length < 3) it.padEnd(it.indexOf('.') + 4, '0') else it } + " MHz"
