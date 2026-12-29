package com.eastmanlabs.hamcompanion.winlink

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** kind: '*' event for the person, '>' protocol line sent, '<' protocol line received. */
data class LogLine(val at: Long, val kind: Char, val text: String)

/** Connection log like PocketPacket's: the live session plus the last 5 finished ones, saved as JSON. */
class SessionLog(private val file: File, private val now: () -> Long = System::currentTimeMillis) {
    private val _lines = MutableStateFlow<List<LogLine>>(emptyList())
    val lines: StateFlow<List<LogLine>> = _lines.asStateFlow()
    private var title = ""

    fun start(title: String) { this.title = title; _lines.value = emptyList() }
    fun add(kind: Char, text: String) { _lines.update { it + LogLine(now(), kind, text) } }

    fun finish(summary: String) {
        add('*', summary)
        val keep = (listOf(title to _lines.value) + past()).take(5)
        file.parentFile?.mkdirs()
        file.writeText(JSONArray().also { a ->
            keep.forEach { (t, ls) ->
                a.put(JSONObject().put("title", t).put("lines", JSONArray().also { la ->
                    ls.forEach { la.put(JSONObject().put("at", it.at).put("kind", it.kind.toString()).put("text", it.text)) }
                }))
            }
        }.toString())
    }

    /** Finished sessions, newest first. */
    fun past(): List<Pair<String, List<LogLine>>> = runCatching {
        val a = JSONArray(file.readText())
        (0 until a.length()).map { a.getJSONObject(it) }.map { o ->
            val la = o.getJSONArray("lines")
            o.getString("title") to (0 until la.length()).map { la.getJSONObject(it) }.map { LogLine(it.getLong("at"), it.getString("kind")[0], it.getString("text")) }
        }
    }.getOrDefault(emptyList())
}
