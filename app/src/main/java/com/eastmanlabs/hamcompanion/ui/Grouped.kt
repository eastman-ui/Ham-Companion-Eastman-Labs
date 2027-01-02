package com.eastmanlabs.hamcompanion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Battery1Bar
import androidx.compose.material.icons.filled.Battery3Bar
import androidx.compose.material.icons.filled.Battery5Bar
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material.icons.filled.BatteryUnknown
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eastmanlabs.hamcompanion.ui.theme.HamColors

private val GroupShape = RoundedCornerShape(12.dp)

/** Large bold screen title with optional trailing icon actions. */
@Composable
fun LargeTitle(title: String, modifier: Modifier = Modifier, actions: @Composable RowScope.() -> Unit = {}) {
    Row(modifier.fillMaxWidth().padding(top = 6.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = HamColors.Text, modifier = Modifier.weight(1f))
        actions()
    }
}

/** Small grey uppercase label above a group. */
@Composable
fun GroupLabel(text: String, trailing: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = 10.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text.uppercase(), fontSize = 11.sp, letterSpacing = 0.66.sp, color = HamColors.Secondary, modifier = Modifier.weight(1f))
        trailing?.invoke()
    }
}

/** Rounded panel holding rows; rows draw their own dividers. */
@Composable
fun Group(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().clip(GroupShape).background(HamColors.Panel), content = content)

/** One row in a [Group]: chevron when tappable and nothing else trails it. */
@Composable
fun GroupRow(
    title: String,
    sub: String? = null,
    onClick: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    first: Boolean = false,
    onLongClick: (() -> Unit)? = null,
) {
    if (!first) HorizontalDivider(color = HamColors.Border, thickness = 0.5.dp, modifier = Modifier.padding(start = 12.dp))
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.combinedClickable(onLongClick = onLongClick, onClick = onClick) else Modifier)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        leading?.invoke()
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, color = HamColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            sub?.let { Text(it, fontSize = 12.sp, color = HamColors.Secondary, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
        when {
            trailing != null -> trailing()
            onClick != null -> Icon(Icons.Filled.ChevronRight, null, tint = HamColors.Secondary, modifier = Modifier.size(18.dp))
        }
    }
}

/** iOS-style segmented switch. */
@Composable
fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, pad: androidx.compose.ui.unit.Dp = 6.dp) {
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(HamColors.Raised).padding(2.dp)) {
        options.forEachIndexed { i, o ->
            val on = i == selected
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(7.dp)).background(if (on) HamColors.Panel else HamColors.Raised)
                    .selectable(selected = on, enabled = enabled, role = androidx.compose.ui.semantics.Role.Tab) { onSelect(i) }.padding(vertical = pad),
                contentAlignment = Alignment.Center,
            ) {
                Text(o, fontSize = 13.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (enabled) HamColors.Text else HamColors.Secondary, maxLines = 1)
            }
        }
    }
}

/** The one filled button on a screen. */
@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, contentPadding: androidx.compose.foundation.layout.PaddingValues = ButtonDefaults.ContentPadding) =
    Button(onClick, modifier.fillMaxWidth(), enabled = enabled, contentPadding = contentPadding, shape = RoundedCornerShape(10.dp),
        colors = ButtonDefaults.buttonColors(containerColor = HamColors.Accent)) { Text(text, fontWeight = FontWeight.SemiBold) }

/** ⋯ button holding the rare actions. */
@Composable
fun MoreMenu(items: List<Pair<String, () -> Unit>>, description: String = "More") {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Filled.MoreHoriz, contentDescription = description, tint = HamColors.Secondary) }
        DropdownMenu(open, { open = false }) {
            items.forEach { (label, act) -> DropdownMenuItem(text = { Text(label) }, onClick = { open = false; act() }) }
        }
    }
}

fun batteryIcon(percent: Int?): ImageVector = when {
    percent == null -> Icons.Filled.BatteryUnknown
    percent >= 90 -> Icons.Filled.BatteryFull
    percent >= 60 -> Icons.Filled.Battery5Bar
    percent >= 30 -> Icons.Filled.Battery3Bar
    else -> Icons.Filled.Battery1Bar
}

@Composable
fun BatteryBadge(percent: Int?) = Row(verticalAlignment = Alignment.CenterVertically) {
    Icon(batteryIcon(percent), contentDescription = "Battery", tint = if ((percent ?: 100) < 20) HamColors.Red else HamColors.Secondary,
        modifier = Modifier.size(18.dp))
    Text(percent?.let { "$it%" } ?: "--", fontSize = 13.sp, color = HamColors.Secondary)
}

/** 0-4 bars; cut points follow signalLabel (Strong >= -70, OK >= -85). */
fun signalBarCount(dbm: Int?): Int = when {
    dbm == null -> 0
    dbm >= -60 -> 4
    dbm >= -70 -> 3
    dbm >= -85 -> 2
    else -> 1
}

@Composable
fun SignalBars(dbm: Int?) {
    val n = signalBarCount(dbm)
    Row(Modifier.height(14.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
        for (i in 1..4) Box(Modifier.width(3.dp).height((3 * i + 2).dp).clip(RoundedCornerShape(1.dp))
            .background(if (i <= n) HamColors.Text else HamColors.Border))
    }
}
