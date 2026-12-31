package com.eastmanlabs.hamcompanion.callsign

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.eastmanlabs.hamcompanion.geo.gridCenter
import com.eastmanlabs.hamcompanion.geo.maidenhead
import com.eastmanlabs.hamcompanion.map.PinPicker
import com.eastmanlabs.hamcompanion.map.Spot
import com.eastmanlabs.hamcompanion.ui.GroupLabel
import com.eastmanlabs.hamcompanion.ui.HamCard
import com.eastmanlabs.hamcompanion.ui.PrimaryButton
import com.eastmanlabs.hamcompanion.ui.TextButton
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val TIME = SimpleDateFormat("h:mm a", Locale.US)
private val DAY_TIME = SimpleDateFormat("MMM d, h:mm a", Locale.US)
private fun mhzText(mhz: Double) = "%.3f MHz".format(Locale.US, mhz)

/** One contact in a list: who, then when and how, then where, with the signal reports on the right. */
@Composable
internal fun ContactRow(e: CallLogEntry, first: Boolean, withDay: Boolean = false, onClick: () -> Unit) {
    if (!first) HorizontalDivider(color = HamColors.Border, thickness = 0.5.dp, modifier = Modifier.padding(start = 12.dp))
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(e.call, Modifier.alignByBaseline(), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = HamColors.Text, maxLines = 1)
                e.name?.let { Text(it, Modifier.alignByBaseline(), fontSize = 13.sp, color = HamColors.Secondary, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            Text(listOfNotNull((if (withDay) DAY_TIME else TIME).format(Date(e.at)), e.mhz?.let(::mhzText), e.mode).joinToString(" · "),
                fontSize = 13.sp, color = HamColors.Secondary)
            listOfNotNull(e.distanceText(), e.parkName ?: e.park).joinToString(" · ").ifEmpty { null }
                ?.let { Text(it, fontSize = 13.sp, color = HamColors.Secondary, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        e.sent?.let { Report("Sent", it) }
        e.received?.let { Report("Rcvd", it) }
    }
}

@Composable
private fun Report(label: String, value: String) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
    Text(value, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = HamColors.Text)
    Text(label, fontSize = 11.sp, color = HamColors.Secondary)
}

/** New or existing contact, as a full page. When and where the user was are filled in. */
@Composable
internal fun LogSheet(e: CallLogEntry, town: suspend () -> Spot?, onDismiss: () -> Unit, onSave: (CallLogEntry) -> Unit, onDelete: (() -> Unit)?) {
    var mhz by remember { mutableStateOf(e.mhz?.let { "%.4f".format(Locale.US, it).trimEnd('0').trimEnd('.') }.orEmpty()) }
    var note by remember { mutableStateOf(e.note) }
    var mode by remember { mutableStateOf(e.mode) }
    var sent by remember { mutableStateOf(e.sent.orEmpty()) }
    var received by remember { mutableStateOf(e.received.orEmpty()) }
    var grid by remember { mutableStateOf(e.theirGrid.orEmpty()) }
    var guessed by remember { mutableStateOf(e.gridGuessed) }
    var gridTouched by remember { mutableStateOf(false) }
    var pinning by remember { mutableStateOf(false) }
    var park by remember { mutableStateOf(e.park.orEmpty()) }
    var parkName by remember { mutableStateOf(e.parkName) }
    var parkNote by remember { mutableStateOf<String?>(null) }
    var gridFromPark by remember { mutableStateOf(false) }
    val parkOk = park.isBlank() || parkNumber(park) != null
    LaunchedEffect(park) {
        val number = parkNumber(park)
        if (number == e.park && e.parkName != null) return@LaunchedEffect
        parkName = null; parkNote = null
        if (gridFromPark) { grid = ""; gridFromPark = false } // it belonged to the number that was just changed
        number ?: return@LaunchedEffect
        kotlinx.coroutines.delay(600) // until typing stops
        parkNote = "Looking it up…"
        withContext(Dispatchers.IO) { runCatching { findPark(number) } }.fold({ p ->
            parkName = p?.name; parkNote = if (p == null) "No park or summit has that number" else null
            if (p != null && !gridTouched) { grid = p.grid; guessed = false; gridFromPark = true }
        }, { parkNote = "Can't look it up now. The contact map tries again." })
    }
    val gridOk = grid.isBlank() || gridCenter(grid) != null
    LaunchedEffect(Unit) {
        if (e.id != 0L || grid.isNotEmpty()) return@LaunchedEffect
        val at = town() ?: return@LaunchedEffect
        if (!gridTouched && grid.isEmpty()) { grid = maidenhead(at.first, at.second); guessed = true }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(HamColors.Background).safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(e.call, Modifier.alignByBaseline(), fontSize = 26.sp, fontWeight = FontWeight.Bold, color = HamColors.Amber, maxLines = 1)
                        e.name?.let { Text(it, Modifier.alignByBaseline(), fontSize = 15.sp, color = HamColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                    Text(listOf(DAY_TIME.format(Date(e.at)), listOfNotNull(e.place, e.grid).joinToString(" ").ifBlank { "your location unknown" }).joinToString(" · "),
                        fontSize = 13.sp, color = HamColors.Secondary)
                }
                IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, "Close", tint = HamColors.Secondary) }
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                GroupLabel("Frequency and mode")
                HamCard {
                    OutlinedTextField(mhz, { mhz = it.filter { c -> c.isDigit() || c == '.' } }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Frequency, MHz") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        LOG_MODES.keys.forEach { m -> FilterChip(mode == m, { mode = if (mode == m) null else m }, label = { Text(m) }) }
                    }
                }
                SignalReports(mode, sent, received, onSent = { sent = it }, onReceived = { received = it })
                GroupLabel("Where they were")
                HamCard {
                    OutlinedTextField(park, { park = it.uppercase().trim().take(12) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Park or summit (optional)") }, isError = !parkOk,
                        supportingText = { Text(if (!parkOk) "Like US-0052 (POTA) or W6/CT-001 (SOTA)" else parkName ?: parkNote ?: "POTA or SOTA number, if they gave one") })
                    OutlinedTextField(grid, { grid = it.trim().take(6); guessed = false; gridTouched = true; gridFromPark = false }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("Their grid square") }, isError = !gridOk,
                        supportingText = {
                            val far = e.copy(theirGrid = grid, gridGuessed = guessed).distanceText()
                            Text(when {
                                !gridOk -> "Like FN31 or FN31pr"
                                guessed -> listOfNotNull("The town on their license", far).joinToString(" · ")
                                else -> far ?: "Type it, or tap the pin to use the map"
                            })
                        },
                        trailingIcon = { IconButton(onClick = { pinning = true }) { Icon(Icons.Filled.Place, "Pick on the map") } })
                }
                GroupLabel("Note")
                HamCard { OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), placeholder = { Text("Optional") }) }
                onDelete?.let { TextButton(onClick = it, Modifier.padding(top = 12.dp)) { Text("Delete contact", color = HamColors.Red) } }
                Spacer(Modifier.height(16.dp))
            }
            PrimaryButton(if (e.id == 0L) "Save contact" else "Save changes", modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                enabled = gridOk && parkOk && reportOk(sent) && reportOk(received),
                onClick = { onSave(e.copy(mhz = mhz.toDoubleOrNull(), note = note.trim(), mode = mode,
                    sent = tidyReport(sent), received = tidyReport(received), theirGrid = grid.ifBlank { null }, gridGuessed = guessed && grid.isNotBlank(), park = parkNumber(park), parkName = parkName)) })
        }
    }
    if (pinning) PinPicker("Where was ${e.call}?", gridCenter(grid), e.mySpot, null, onDismiss = { pinning = false }) { (la, lo) ->
        pinning = false; grid = maidenhead(la, lo); guessed = false; gridTouched = true; gridFromPark = false
    }
}

/**
 * Both signal reports, entered by tapping. Pick Sent or Received, then a strength: a clear signal takes one tap, and the first
 * report moves on to the second. FT8 and JS8 get a dB slider. Type is for anything else, like 59+20.
 */
@Composable
internal fun SignalReports(mode: String?, sent: String, received: String, onSent: (String) -> Unit, onReceived: (String) -> Unit) {
    var onReceivedSide by remember { mutableStateOf(sent.isNotEmpty() && received.isEmpty()) }
    // A report the buttons can't show or that is wrong opens as text, so it can be seen and fixed.
    var typing by remember { mutableStateOf(!reportOk(sent) || !reportOk(received)) }
    GroupLabel("Signal reports") { TextButton(onClick = { typing = !typing; tidyReport(sent)?.let(onSent); tidyReport(received)?.let(onReceived) }) { Text(if (typing) "Use buttons" else "Type") } }
    HamCard {
        if (typing) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ReportField("You sent", sent, Modifier.weight(1f), onSent)
                ReportField("You received", received, Modifier.weight(1f), onReceived)
            }
            return@HamCard
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ReportBox("You sent", sent, !onReceivedSide, Modifier.weight(1f)) { onReceivedSide = false }
            ReportBox("You received", received, onReceivedSide, Modifier.weight(1f)) { onReceivedSide = true }
        }
        val value = if (onReceivedSide) received else sent
        fun set(v: String) = if (onReceivedSide) onReceived(v) else onSent(v)
        if (reportsInDb(mode)) {
            val db = reportDb(value)
            Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { set(dbReport(((db ?: -10) - 1).coerceAtLeast(DB_RANGE.first))) }, Modifier.semantics { contentDescription = "1 dB weaker" }) { Text("−") }
                Slider((db ?: -10).toFloat(), { set(dbReport(Math.round(it))) }, Modifier.weight(1f).semantics { contentDescription = "Signal, dB" },
                    valueRange = DB_RANGE.first.toFloat()..DB_RANGE.last.toFloat())
                TextButton(onClick = { set(dbReport(((db ?: -10) + 1).coerceAtMost(DB_RANGE.last))) }, Modifier.semantics { contentDescription = "1 dB stronger" }) { Text("+") }
            }
        } else {
            val parts = reportParts(value)
            var clear by remember(onReceivedSide) { mutableStateOf(parts?.first ?: 5) }
            NumberRow("How clear", 1..5, clear) { clear = it; parts?.let { p -> set(reportFrom(it, p.second, mode, value)) } }
            NumberRow("How strong", 1..9, parts?.second) {
                val movesOn = !onReceivedSide && received.isEmpty()
                set(reportFrom(clear, it, mode, value)); if (movesOn) onReceivedSide = true
            }
        }
        if (value.isNotEmpty()) TextButton(onClick = { set("") }, Modifier.padding(top = 8.dp)) { Text(if (onReceivedSide) "Erase received" else "Erase sent") }
    }
}

private val DB_RANGE = -30..20
private val BoxShape = RoundedCornerShape(10.dp)

@Composable
private fun ReportBox(label: String, value: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) =
    Column(modifier.clip(BoxShape).background(if (on) HamColors.Raised else HamColors.Panel).border(BorderStroke(if (on) 2.dp else 1.dp, if (on) HamColors.Accent else HamColors.Border), BoxShape)
        .selectable(on, role = Role.Tab, onClick = onClick).padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, fontSize = 12.sp, color = HamColors.Secondary)
        Text(value.ifEmpty { "–" }, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = if (value.isEmpty()) HamColors.Secondary else HamColors.Text, maxLines = 1)
    }

@Composable
private fun NumberRow(label: String, range: IntRange, picked: Int?, onPick: (Int) -> Unit) {
    Text(label, Modifier.padding(top = 10.dp, bottom = 4.dp), fontSize = 12.sp, color = HamColors.Secondary)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        range.forEach { n ->
            val on = n == picked
            Box(Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(8.dp)).background(if (on) HamColors.Accent else HamColors.Raised)
                .selectable(on, role = Role.RadioButton) { onPick(n) }.semantics { contentDescription = "$label $n" }, contentAlignment = Alignment.Center) {
                Text("$n", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = if (on) HamColors.OnAccent else HamColors.Text)
            }
        }
    }
}

/** A typed signal report, like 5-5. */
@Composable
private fun ReportField(label: String, value: String, modifier: Modifier, onChange: (String) -> Unit) =
    OutlinedTextField(value, { onChange(it.filter { c -> c.isDigit() || c in "+-/ " }.take(8)) }, modifier, singleLine = true, label = { Text(label) }, placeholder = { Text("5-5") },
        isError = !reportOk(value), supportingText = if (reportOk(value)) null else ({ Text("Like 5-5, 599 or -12") }),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone))
