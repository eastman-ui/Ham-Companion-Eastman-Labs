package com.eastmanlabs.hamcompanion.map

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Route
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import com.eastmanlabs.hamcompanion.ui.OutlinedButton
import com.eastmanlabs.hamcompanion.ui.TextButton

private const val LONG = 36

/** What a status card has room for: long messages keep only their first sentence, and the rest opens with a tap. */
internal fun shortStatus(text: String): String = if (text.length > LONG && ". " in text) text.substringBefore(". ") + "." else text

/** The look all status cards at the top of the map share. They sit between the search and filter buttons. */
@Composable
internal fun StatusFrame(modifier: Modifier, onClick: (() -> Unit)?, clickLabel: String?, start: @Composable () -> Unit, end: @Composable () -> Unit, lines: @Composable ColumnScope.() -> Unit) =
    Row(modifier.widthIn(max = 420.dp).fillMaxWidth().heightIn(min = 40.dp).clip(RoundedCornerShape(12.dp)).background(HamColors.Panel).border(1.dp, HamColors.Border, RoundedCornerShape(12.dp))
        .then(if (onClick != null) Modifier.clickable(onClickLabel = clickLabel, onClick = onClick) else Modifier).padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        start()
        Column(Modifier.weight(1f).padding(vertical = 5.dp), content = lines)
        end()
    }

@Composable
internal fun StatusLine(text: String, color: Color, small: Boolean = false) = Text(text, color = color, fontSize = if (small) 11.sp else 13.sp, lineHeight = if (small) 14.sp else 16.sp)

/**
 * One status card: what's happening, and a smaller line under it. [icon] opens the choices, if there are any ([onChoose]); so does the card, unless [onTap] says otherwise
 * or the message was too long to show, in which case it opens the message.
 */
@Composable
internal fun StatusCard(
    title: String, icon: ImageVector, iconLabel: String, onChoose: (() -> Unit)?, text: String, warn: Boolean, details: List<Pair<String, Color>>, modifier: Modifier = Modifier,
    onTap: (() -> Unit)? = null, tapLabel: String? = null, onRetry: (() -> Unit)? = null, info: @Composable () -> Unit = {},
) {
    var reading by remember { mutableStateOf(false) }
    val short = if (onTap == null) shortStatus(text) else text; val cut = short != text
    StatusFrame(modifier, onTap ?: if (cut) ({ reading = true }) else onChoose, tapLabel ?: if (cut) "Read all of it" else iconLabel,
        start = {
            if (onChoose == null) Icon(icon, contentDescription = null, tint = HamColors.Text, modifier = Modifier.padding(horizontal = 10.dp).size(20.dp))
            else IconButton(onClick = onChoose) { Icon(icon, contentDescription = iconLabel, tint = HamColors.Text, modifier = Modifier.size(20.dp)) }
        },
        end = { if (onRetry != null) IconButton(onClick = onRetry) { Icon(Icons.Filled.Refresh, contentDescription = "Retry", tint = HamColors.Text, modifier = Modifier.size(20.dp)) } else info() }) {
        StatusLine(short, if (warn) HamColors.Amber else HamColors.Text)
        if (cut) StatusLine("Tap for more", HamColors.Blue, small = true)
        else details.forEach { (t, c) -> StatusLine(t, c, small = true) }
    }
    if (reading) AlertDialog(onDismissRequest = { reading = false }, title = { Text(title) }, text = { Text(text) }, confirmButton = { TextButton(onClick = { reading = false }) { Text("Close") } })
}

/** The trip drawn on the map, and the repeaters picked along it. */
class ShownTrip(val trip: com.eastmanlabs.hamcompanion.trip.Trip, val stations: List<com.eastmanlabs.hamcompanion.station.Station>)

/** Says which trip is on the map. A tap opens its page, and the ✕ takes it off the map; the trip itself stays. */
@Composable
internal fun TripBar(t: ShownTrip, modifier: Modifier = Modifier, onOpen: () -> Unit, onClear: () -> Unit) {
    val n = t.stations.size
    StatusCard("Trip", Icons.Filled.Route, "", null, if (t.trip.hike != null) t.trip.name else "Trip " + t.trip.name.replaceFirstChar { it.lowercase() }, false,
        listOf((com.eastmanlabs.hamcompanion.trip.tripMiles(t.trip) + if (t.trip.hike != null && n == 0) "" else " · $n ${if (n == 1) "station" else "stations"}") to HamColors.Secondary), modifier, onTap = onOpen, tapLabel = "Open the trip") {
        IconButton(onClick = onClear) { Icon(Icons.Filled.Close, contentDescription = "Clear trip from the map", tint = HamColors.Text, modifier = Modifier.size(20.dp)) }
    }
}

/** A small button with an icon, for the row of things to do with a station. [on] marks one whose result is showing. */
@Composable
internal fun ActionButton(label: String, icon: ImageVector, on: Boolean = false, onClick: () -> Unit) =
    OutlinedButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 9.dp), modifier = Modifier.height(36.dp).semantics { if (on) selected = true }) {
        val c = if (on) HamColors.Blue else HamColors.Text
        Icon(icon, contentDescription = null, tint = c, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(5.dp)); Text(label, color = c, fontSize = 13.sp, maxLines = 1)
    }
