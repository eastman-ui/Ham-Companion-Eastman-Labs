package com.eastmanlabs.hamcompanion.callsign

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
data class CallLogEntry(val id: Long, val call: String, val name: String?, val at: Long, val grid: String?, val place: String?, val mhz: Double?, val note: String)

/** The call log, a JSON file on the phone only (leaves it only by the user's CSV export). */
class CallLog(private val file: File) {
    private val _entries = MutableStateFlow(load())
    /** Newest first. */
    val entries: StateFlow<List<CallLogEntry>> = _entries.asStateFlow()

    @Synchronized fun add(e: CallLogEntry) {
        val id = maxOf(System.currentTimeMillis(), (_entries.value.maxOfOrNull { it.id } ?: 0) + 1)
        save(listOf(e.copy(id = id)) + _entries.value)
    }
    @Synchronized fun update(e: CallLogEntry) = save(_entries.value.map { if (it.id == e.id) e else it })
    @Synchronized fun delete(id: Long) = save(_entries.value.filter { it.id != id })

    fun csv(): String {
        val d = SimpleDateFormat("yyyy-MM-dd", Locale.US); val t = SimpleDateFormat("HH:mm", Locale.US)
        val rows = _entries.value.map { e ->
            listOf(e.call, e.name.orEmpty(), d.format(Date(e.at)), t.format(Date(e.at)), e.grid.orEmpty(), e.place.orEmpty(),
                e.mhz?.let { "%.4f".format(Locale.US, it) }.orEmpty(), e.note).joinToString(",") { q(it) }
        }
        return (listOf("call,name,date,time,grid,place,mhz,note") + rows).joinToString("\n")
    }

    private fun q(v: String) = if (v.any { it == ',' || it == '"' || it == '\n' }) "\"" + v.replace("\"", "\"\"") + "\"" else v

    private fun save(list: List<CallLogEntry>) {
        val a = JSONArray()
        list.forEach { e ->
            a.put(JSONObject().put("id", e.id).put("call", e.call).put("name", e.name ?: JSONObject.NULL).put("at", e.at)
                .put("grid", e.grid ?: JSONObject.NULL).put("place", e.place ?: JSONObject.NULL).put("mhz", e.mhz ?: JSONObject.NULL).put("note", e.note))
        }
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp"); tmp.writeText(a.toString()); tmp.renameTo(file) // never a half-written log
        _entries.value = list
    }

    // A damaged file reads as empty and is left alone until the next save.
    private fun load(): List<CallLogEntry> = runCatching {
        if (!file.exists()) return emptyList()
        val a = JSONArray(file.readText())
        (0 until a.length()).map { a.getJSONObject(it) }.map { o ->
            CallLogEntry(o.getLong("id"), o.getString("call"), o.optStr("name"), o.getLong("at"), o.optStr("grid"), o.optStr("place"),
                if (o.isNull("mhz")) null else o.getDouble("mhz"), o.optString("note"))
        }.sortedByDescending { it.at }
    }.getOrDefault(emptyList())

    private fun JSONObject.optStr(k: String) = if (isNull(k)) null else optString(k)
}
