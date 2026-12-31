package com.eastmanlabs.hamcompanion.callsign

import android.content.Context
import androidx.core.content.edit
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** The park (POTA) or summit (SOTA) the user is on the air from now. [mhz] and [mode] carry over from contact to contact. */
data class Activation(val park: String, val name: String? = null, val grid: String? = null, val mhz: Double? = null, val mode: String? = null)

/** Remembers the activation that is running, so closing the app doesn't end it. */
class ActivationPrefs(ctx: Context) {
    private val p = ctx.applicationContext.getSharedPreferences("activation", Context.MODE_PRIVATE)
    var current: Activation?
        get() = p.getString("park", null)?.let {
            Activation(it, p.getString("name", null), p.getString("grid", null), p.getString("mhz", null)?.toDoubleOrNull(), p.getString("mode", null))
        }
        set(a) = p.edit {
            clear()
            if (a != null) { putString("park", a.park); putString("name", a.name); putString("grid", a.grid); putString("mhz", a.mhz?.toString()); putString("mode", a.mode) }
        }
}

/** Contacts that make an activation: 10 for a park, 4 for a summit's points. Both programs count from midnight to midnight UTC. */
fun contactsNeeded(park: String) = if (isSummit(park)) 4 else 10

internal fun utcDay(at: Long): LocalDate = Instant.ofEpochMilli(at).atZone(ZoneOffset.UTC).toLocalDate()

/** When the UTC day that [at] falls in ends, in milliseconds. */
internal fun utcDayEnds(at: Long): Long = utcDay(at).plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

/** One UTC day at one park or summit, oldest contact first. */
data class ActivationDay(val park: String, val day: LocalDate, val contacts: List<CallLogEntry>) {
    val needed get() = contactsNeeded(park)
    val counted get() = contacts.mapNotNull(::contactKey).distinct().size
    val done get() = counted >= needed
}

/**
 * What makes a contact count once. A park counts the same station again on another band or mode, or from another park;
 * a summit counts each station once. Null when it can't count: POTA needs a ham band and a mode.
 */
private fun contactKey(e: CallLogEntry): List<String?>? {
    val call = e.call.uppercase()
    if (isSummit(e.myPark ?: return null)) return listOf(call)
    return listOf(call, bandOf(e.mhz) ?: return null, e.mode ?: return null, e.park)
}

/** Every activation in the log, newest first. */
fun activationDays(log: List<CallLogEntry>): List<ActivationDay> = log.filter { it.myPark != null }
    .groupBy { it.myPark!! to utcDay(it.at) }
    .map { (k, list) -> ActivationDay(k.first, k.second, list.sortedBy { it.at }) }
    .sortedByDescending { it.contacts.last().at }

/** The contact already logged in [day] that makes [new] a duplicate. */
fun duplicateOf(day: ActivationDay?, new: CallLogEntry): CallLogEntry? = contactKey(new)?.let { k -> day?.contacts?.firstOrNull { it.id != new.id && contactKey(it) == k } }

/** The name POTA asks for: W1AW@US-0052-20261231.adi. A summit's slash can't be in a file name. */
fun activationFileName(myCall: String, d: ActivationDay): String =
    "${myCall.replace('/', '_')}@${d.park.replace('/', '_')}-${d.day.toString().replace("-", "")}.adi"

/** The signal report to start with, which most contacts keep: 5-9, or 5-9-9 in CW. None for modes that measure it in dB. */
internal fun usualReport(mode: String?): String = if (reportsInDb(mode)) "" else reportFrom(5, 9, mode)

private val CALL = Regex("(?=.*[A-Z])(?=.*[0-9])[A-Z0-9]{3,}")

/** The part of a callsign with a license behind it: "W1AW" from "W1AW/P" or "VE3/W1AW". Null when it isn't a callsign yet. */
fun baseCall(raw: String): String? = raw.trim().uppercase().split('/').filter(CALL::matches).maxByOrNull { it.length }
