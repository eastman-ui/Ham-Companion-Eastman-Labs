package com.eastmanlabs.hamcompanion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp

/** Candidates (most relevant first) filtered by what's typed: prefix matches, then contains; case-insensitive, deduped. */
fun toSuggestions(typed: String, candidates: List<String>, max: Int = 8): List<String> {
    val q = typed.trim().uppercase()
    val all = candidates.map { it.trim().uppercase() }.filter { it.isNotEmpty() }.distinct()
    if (q.isNotEmpty() && q in all) return emptyList()
    return (all.filter { it.startsWith(q) } + all.filter { !it.startsWith(q) && it.contains(q) }).take(max)
}

/**
 * "To" box with suggested stations as chips underneath while it's focused, so a reply doesn't need typing.
 * Inline chips, not a popup: a dropdown popup inside the send sheet sat over the To and Message boxes and ate taps.
 */
@Composable
fun ToField(value: String, onValueChange: (String) -> Unit, candidates: List<String>, label: String, modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    val shown = toSuggestions(value, candidates)
    Column(modifier) {
        OutlinedTextField(value, onValueChange, Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
            singleLine = true, label = { Text(label) })
        if (focused && shown.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(shown) { s -> SuggestionChip(onClick = { onValueChange(s) }, label = { Text(s) }) }
        }
    }
}
