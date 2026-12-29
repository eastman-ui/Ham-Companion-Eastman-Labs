package com.eastmanlabs.hamcompanion.map

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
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

/** Which search match is open, with arrows to the previous and next one. */
@Composable
fun MatchStepper(index: Int, total: Int, more: Boolean, onStep: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(matchLabel(index, total, more), Modifier.padding(start = 12.dp, end = if (total == 0) 12.dp else 0.dp, top = 8.dp, bottom = 8.dp),
            color = HamColors.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        if (total > 0) {
            IconButton(onClick = { onStep(-1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous match", tint = HamColors.Accent) }
            IconButton(onClick = { onStep(1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next match", tint = HamColors.Accent) }
        }
    }
}
