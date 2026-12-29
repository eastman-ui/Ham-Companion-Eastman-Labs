package com.eastmanlabs.hamcompanion.radio

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Recent radio traffic (hex) and notes, newest last, so a failing session can be pasted back. */
object RadioLog {
    private const val MAX = 400
    private val _lines = MutableStateFlow<List<String>>(emptyList())
    val lines: StateFlow<List<String>> = _lines
    private fun stamp() = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
    fun note(text: String) = _lines.update { (it + "${stamp()} $text").takeLast(MAX) }
    fun add(dir: String, bytes: ByteArray) = note("$dir ${bytes.joinToString(" ") { "%02x".format(it) }}")
    fun clear() { _lines.value = emptyList() }
}
