package com.eastmanlabs.hamcompanion.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.outlined.Info
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.eastmanlabs.hamcompanion.ui.theme.HamColors

private val CardShape = RoundedCornerShape(12.dp)

/** Rounded grouped panel; a border only when selected. */
@Composable
fun HamCard(
    modifier: Modifier = Modifier, selected: Boolean = false, onClick: (() -> Unit)? = null, onLongClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier.fillMaxWidth().padding(vertical = 3.dp)
            .background(if (selected) HamColors.Raised else HamColors.Panel, CardShape)
            .let { if (selected) it.border(BorderStroke(1.dp, HamColors.Green), CardShape) else it }
            .let { if (onClick != null) it.combinedClickable(onLongClick = onLongClick, onClick = onClick) else it }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        content = content,
    )
}

/** Amber-tinted card for things that need attention. */
@Composable
fun AlertCard(text: String, modifier: Modifier = Modifier, color: Color = HamColors.Amber, action: (@Composable RowScope.() -> Unit)? = null) {
    Row(
        modifier.fillMaxWidth().padding(vertical = 3.dp)
            .background(if (color == HamColors.Amber) HamColors.AmberTint else HamColors.Panel, CardShape)
            .border(BorderStroke(1.dp, color.copy(alpha = 0.45f)), CardShape)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = color, fontSize = 13.sp, modifier = Modifier.weight(1f))
        action?.invoke(this)
    }
}

/** Compose throws on negative padding; callers pass top = 0.dp. */
internal fun sectionLabelTop(top: androidx.compose.ui.unit.Dp) = (top - 4.dp).coerceAtLeast(0.dp)

/** Small grey all-caps heading above a group of cards. */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier, top: androidx.compose.ui.unit.Dp = 18.dp) =
    Text(text.uppercase(), modifier.padding(start = 6.dp, top = sectionLabelTop(top), bottom = 6.dp), color = HamColors.Secondary,
        fontSize = 11.sp, letterSpacing = 0.66.sp)

/** Small coloured status box, e.g. "Radio" or "Internet". */
@Composable
fun Tag(text: String, color: Color) =
    Box(Modifier.background(color.copy(alpha = 0.18f), RoundedCornerShape(6.dp)).padding(horizontal = 7.dp, vertical = 2.dp)) {
        Text(text, color = color, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }

/** ⓘ icon that opens [text] in a dialog: keeps long explanations off the screen. */
@Composable
fun InfoButton(title: String, text: String) {
    var open by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    androidx.compose.material3.IconButton(onClick = { open = true }, modifier = Modifier.padding(0.dp).then(Modifier.size(32.dp))) {
        androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Outlined.Info, "About $title", tint = HamColors.Secondary)
    }
    if (open) androidx.compose.material3.AlertDialog(
        onDismissRequest = { open = false },
        confirmButton = { com.eastmanlabs.hamcompanion.ui.TextButton(onClick = { open = false }) { Text("OK") } },
        title = { Text(title) }, text = { Text(text) },
    )
}

/** Section heading with an optional ⓘ on the right. */
@Composable
fun SectionLabel(text: String, info: String, modifier: Modifier = Modifier, top: androidx.compose.ui.unit.Dp = 18.dp) =
    Row(modifier.fillMaxWidth().padding(top = (top - 6.dp).coerceAtLeast(0.dp)), verticalAlignment = Alignment.CenterVertically) {
        SectionLabel(text, Modifier.weight(1f), top = 6.dp)
        InfoButton(text, info)
    }
