package com.eastmanlabs.hamcompanion.callsign

import com.eastmanlabs.hamcompanion.radio.writeAtomically
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One contact: who, when, where the user was, on what frequency. */
data class CallLogEntry(val id: Long, val call: String, val name: String?, val at: Long, val grid: String?, val place: String?, val mhz: Double?, val note: String,
    /** One of [LOG_MODES], or null when not given. */ val mode: String? = null,
    /** Signal reports as typed: what the user gave them, and what they gave the user. */ val sent: String? = null, val received: String? = null,
    /** Where they were. [gridGuessed]: only the town on their license. */ val theirGrid: String? = null, val gridGuessed: Boolean = false,
    /** Park or summit number they were at, from [parkNumber], and its name once looked up. */ val park: String? = null, val parkName: String? = null,
    /** The park or summit the user was at, when they logged it from an activation. */ val myPark: String? = null, val myParkName: String? = null)

/** The call log, a JSON file on the phone only (leaves it only by the user's own exports). */
class CallLog(private val file: File) {
    private val _entries = MutableStateFlow(load())
    /** Newest first. */
    val entries: StateFlow<List<CallLogEntry>> = _entries.asStateFlow()

    @Synchronized fun add(e: CallLogEntry) {
        val id = maxOf(System.currentTimeMillis(), (_entries.value.maxOfOrNull { it.id } ?: 0) + 1)
        save(listOf(e.copy(id = id)) + _entries.value)
    }
    /** Adds contacts from another phone's log, skipping ones already here. */
    @Synchronized fun addAll(from: List<CallLogEntry>) {
        val have = _entries.value.map { it.call to it.at }.toMutableSet()
        var id = maxOf(System.currentTimeMillis(), (_entries.value.maxOfOrNull { it.id } ?: 0) + 1)
        val new = from.filter { have.add(it.call to it.at) }.map { it.copy(id = id++) }
        if (new.isNotEmpty()) save((new + _entries.value).sortedByDescending { it.at })
    }
    @Synchronized fun update(e: CallLogEntry) = save(_entries.value.map { if (it.id == e.id) e else it })
    /** Sets a place that was looked up. A grid square the user typed stays. */
    @Synchronized fun place(id: Long, theirGrid: String, guessed: Boolean, parkName: String? = null) = save(_entries.value.map {
        if (it.id != id) return@map it
        val named = it.copy(parkName = parkName ?: it.parkName)
        if (it.theirSpot == null || it.gridGuessed) named.copy(theirGrid = theirGrid, gridGuessed = guessed) else named
    })
    @Synchronized fun delete(id: Long) = save(_entries.value.filter { it.id != id })

    fun csv(): String {
        val d = SimpleDateFormat("yyyy-MM-dd", Locale.US); val t = SimpleDateFormat("HH:mm", Locale.US)
        val rows = _entries.value.map { e ->
            listOf(e.call, e.name.orEmpty(), d.format(Date(e.at)), t.format(Date(e.at)), e.grid.orEmpty(), e.place.orEmpty(),
                e.mhz?.let { "%.4f".format(Locale.US, it) }.orEmpty(), e.mode.orEmpty(), e.sent.orEmpty(), e.received.orEmpty(), e.park.orEmpty(), e.theirGrid.orEmpty(),
                e.miles?.let { "%.0f".format(Locale.US, it) }.orEmpty(), e.note, e.myPark.orEmpty()).joinToString(",") { q(it) }
        }
        return (listOf("call,name,date,time,grid,place,mhz,mode,sent,received,park_summit,their_grid,miles,note,my_park_summit") + rows).joinToString("\n")
    }

    private fun q(v: String) = if (v.any { it == ',' || it == '"' || it == '\n' }) "\"" + v.replace("\"", "\"\"") + "\"" else v

    private fun save(list: List<CallLogEntry>) {
        writeAtomically(file, callLogJson(list).toString()) // never a half-written log
        _entries.value = list
    }

    // A damaged file reads as empty and is left alone until the next save.
    private fun load(): List<CallLogEntry> = runCatching {
        if (!file.exists()) return emptyList()
        callLogFromJson(JSONArray(file.readText())).sortedByDescending { it.at }
    }.getOrDefault(emptyList())
}

internal fun callLogJson(list: List<CallLogEntry>) = JSONArray(list.map { e ->
    JSONObject().put("id", e.id).put("call", e.call).put("name", e.name).put("at", e.at).put("grid", e.grid).put("place", e.place)
        .put("mhz", e.mhz).put("note", e.note).put("mode", e.mode)
        .put("sent", e.sent).put("received", e.received).put("theirGrid", e.theirGrid).put("gridGuessed", e.gridGuessed)
        .put("park", e.park).put("parkName", e.parkName).put("myPark", e.myPark).put("myParkName", e.myParkName)
})

/** Throws JSONException when a contact can't be read. */
internal fun callLogFromJson(a: JSONArray): List<CallLogEntry> {
    fun JSONObject.optStr(k: String) = if (isNull(k)) null else optString(k)
    return (0 until a.length()).map { a.getJSONObject(it) }.map { o ->
        CallLogEntry(o.getLong("id"), o.getString("call"), o.optStr("name"), o.getLong("at"), o.optStr("grid"), o.optStr("place"),
            if (o.isNull("mhz")) null else o.getDouble("mhz"), o.optString("note"), o.optStr("mode"),
            o.optStr("sent"), o.optStr("received"), o.optStr("theirGrid"), o.optBoolean("gridGuessed"),
            o.optStr("park"), o.optStr("parkName"), o.optStr("myPark"), o.optStr("myParkName"))
    }
}
