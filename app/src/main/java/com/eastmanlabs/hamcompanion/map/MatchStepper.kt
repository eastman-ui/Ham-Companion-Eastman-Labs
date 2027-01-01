package com.eastmanlabs.hamcompanion.map

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import java.util.Locale

/** "3 of 12", or "12 matches" before any is open ([index] -1). [more] adds "+": the search has more than [total]. */
fun matchLabel(index: Int, total: Int, more: Boolean): String {
    val n = String.format(Locale.US, "%,d", total) + if (more) "+" else ""
    return when {
        total == 0 -> "No matches"
        index >= 0 -> String.format(Locale.US, "%,d of %s", index + 1, n)
        total == 1 && !more -> "1 match"
        else -> "$n matches"
    }
}

/** [matchLabel] short enough to sit inside the search box: "3/12", "12" or "None". */
fun shortMatchLabel(index: Int, total: Int, more: Boolean): String =
    if (total == 0) "None" else (if (index >= 0) String.format(Locale.US, "%,d/", index + 1) else "") + String.format(Locale.US, "%,d", total) + if (more) "+" else ""

/** [MatchStepper] for the end of the search box. */
@Composable
fun MatchStepperInside(index: Int, total: Int, more: Boolean, onClear: () -> Unit, onStep: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        val full = matchLabel(index, total, more)
        Text(shortMatchLabel(index, total, more), Modifier.padding(start = 4.dp, end = if (total == 0) 4.dp else 0.dp).semantics { contentDescription = full },
            color = HamColors.Secondary, fontSize = 13.sp, maxLines = 1, softWrap = false)
        val narrow = Modifier.size(34.dp, 48.dp)
        if (total > 0) {
            IconButton(onClick = { onStep(-1) }, narrow) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous match", tint = HamColors.Accent) }
            IconButton(onClick = { onStep(1) }, narrow) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next match", tint = HamColors.Accent) }
        }
        IconButton(onClick = onClear, narrow) { Icon(Icons.Filled.Close, "Clear search", Modifier.size(20.dp), tint = HamColors.Secondary) }
    }
}

/** The search while its box is folded away: what was searched and which match is open, with arrows to the others. A tap opens the box. */
@Composable
internal fun SearchBar(query: String, index: Int, total: Int, more: Boolean, modifier: Modifier = Modifier, onOpen: () -> Unit, onClear: () -> Unit, onStep: (Int) -> Unit) =
    StatusFrame(modifier, onOpen, "Change the search", start = { Spacer(Modifier.width(12.dp)) }, end = {
        val narrow = Modifier.size(38.dp, 40.dp)
        if (total > 0) {
            IconButton(onClick = { onStep(-1) }, narrow) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous match", tint = HamColors.Accent) }
            IconButton(onClick = { onStep(1) }, narrow) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next match", tint = HamColors.Accent) }
        }
        IconButton(onClick = onClear, narrow) { Icon(Icons.Filled.Close, "Clear search", Modifier.size(20.dp), tint = HamColors.Text) }
    }) {
        Text(query.trim(), color = HamColors.Text, fontSize = 13.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        StatusLine(matchLabel(index, total, more), HamColors.Secondary, small = true)
    }
