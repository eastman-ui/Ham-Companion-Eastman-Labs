package com.eastmanlabs.hamcompanion.nets

import android.Manifest
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eastmanlabs.hamcompanion.callsign.CallLogEntry
import com.eastmanlabs.hamcompanion.callsign.baseCall
import com.eastmanlabs.hamcompanion.ui.AlertCard
import com.eastmanlabs.hamcompanion.ui.Group
import com.eastmanlabs.hamcompanion.ui.GroupLabel
import com.eastmanlabs.hamcompanion.ui.GroupRow
import com.eastmanlabs.hamcompanion.ui.HamCard
import com.eastmanlabs.hamcompanion.ui.InfoButton
import com.eastmanlabs.hamcompanion.ui.LargeTitle
import com.eastmanlabs.hamcompanion.ui.PrimaryButton
import com.eastmanlabs.hamcompanion.ui.TextButton
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.util.Locale

/** The user's nets, soonest first, and the check-in list. [who] gives a licensee's name; [onContacts] adds the check-ins to the log. */
@Composable
fun NetsPage(prefs: NetPrefs, who: suspend (String) -> String?, onContacts: (List<CallLogEntry>) -> Unit, onChanged: () -> Unit) {
    var nets by remember { mutableStateOf(prefs.nets) }
    var session by remember { mutableStateOf(prefs.session) }
    var editing by remember { mutableStateOf<Net?>(null) }
    var now by remember { mutableStateOf(ZonedDateTime.now()) }
    LaunchedEffect(Unit) { while (true) { now = ZonedDateTime.now(); delay(20_000) } }
    fun keep(l: List<Net>) { prefs.nets = l; nets = l; onChanged() }
    fun take(s: NetSession?) { prefs.session = s; session = s }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).verticalScroll(rememberScrollState())) {
        val s = session
        if (s != null) CheckIns(s, who, onChange = ::take, onContacts = onContacts, onEnd = { take(null) })
        else {
            LargeTitle("Nets") {
                InfoButton("Nets", "A net is a group that meets on the air at a set time. Add the ones you join, and the app can remind you before they start. There's no public list of nets to load, so ask your club or repeater owner.\n\n" +
                    "If you run a net, tap Check-ins to keep the list. Nothing here transmits.")
            }
            if (nets.isEmpty()) Text("None yet. Add the nets you join to see when they're next, and get a reminder.", color = HamColors.Secondary)
            else Group {
                nets.map { it to it.next(now.toInstant(), now.zone) }.sortedBy { it.second?.toInstant() }.forEachIndexed { i, (n, next) ->
                    GroupRow(n.name, listOfNotNull(next?.let { whenText(it, now) }, "${daysText(n.days)} ${clockText(n.time)}", n.mhz?.let(::mhzText), n.remind?.let { "reminder $it min before" }).joinToString(" · "),
                        onClick = { editing = n }, first = i == 0, trailing = { TextButton(onClick = { take(NetSession(n.name, n.mhz, System.currentTimeMillis())) }) { Text("Check-ins") } })
                }
            }
            Spacer(Modifier.height(12.dp))
            PrimaryButton("Add a net", onClick = { editing = Net(0, "", null, emptySet(), LocalTime.of(19, 0), 15) })
            TextButton(onClick = { take(NetSession("Net", null, System.currentTimeMillis())) }, Modifier.padding(top = 8.dp)) { Text("Take check-ins without a saved net") }
        }
        Spacer(Modifier.height(24.dp))
    }
    editing?.let { e ->
        NetSheet(e, onDismiss = { editing = null }, onDelete = if (e.id == 0L) null else ({ keep(nets.filter { it.id != e.id }); editing = null })) { n ->
            keep(if (n.id == 0L) nets + n.copy(id = maxOf(System.currentTimeMillis(), (nets.maxOfOrNull { it.id } ?: 0) + 1)) else nets.map { if (it.id == n.id) n else it }); editing = null
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun NetSheet(e: Net, onDismiss: () -> Unit, onDelete: (() -> Unit)?, onSave: (Net) -> Unit) {
    var name by rememberSaveable { mutableStateOf(e.name) }
    var mhz by rememberSaveable { mutableStateOf(e.mhz?.let { mhzText(it).removeSuffix(" MHz") }.orEmpty()) }
    var days by remember { mutableStateOf(e.days) }
    var time by remember { mutableStateOf(e.time) }
    var remind by remember { mutableStateOf(e.remind) }
    var note by rememberSaveable { mutableStateOf(e.note) }
    var picking by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    var allowed by remember { mutableStateOf(ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
    val mhzOk = mhz.isBlank() || mhz.toDoubleOrNull()?.let { it in 0.1..3000.0 } == true
    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (e.id == 0L) "Add a net" else "Change this net") },
        confirmButton = { TextButton(enabled = name.isNotBlank() && days.isNotEmpty() && mhzOk, onClick = { onSave(e.copy(name = name.trim(), mhz = mhz.toDoubleOrNull(), days = days, time = time, remind = remind, note = note.trim())) }) { Text("Save") } },
        dismissButton = { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { onDelete?.let { TextButton(onClick = it) { Text("Delete", color = HamColors.Red) } }; TextButton(onClick = onDismiss) { Text("Cancel") } } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(name, { name = it.take(60) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Name") })
                OutlinedTextField(mhz, { v -> mhz = v.filter { it.isDigit() || it == '.' } }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Frequency, MHz (optional)") }, isError = !mhzOk,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                Text("Days", color = HamColors.Secondary, fontSize = 13.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DayOfWeek.entries.forEach { d -> FilterChip(d in days, { days = if (d in days) days - d else days + d }, label = { Text(d.getDisplayName(TextStyle.SHORT, Locale.US)) }) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) { Text("Starts at", Modifier.weight(1f)); TextButton(onClick = { picking = true }) { Text(clockText(time)) } }
                Text("Remind me before", color = HamColors.Secondary, fontSize = 13.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    REMIND_CHOICES.forEach { r -> FilterChip(r == remind, { remind = r; if (r != null && !allowed) ask.launch(Manifest.permission.POST_NOTIFICATIONS) }, label = { Text(r?.let { "$it min" } ?: "Off") }) }
                }
                if (remind != null && !allowed) AlertCard("Notifications are off for this app, so it can't remind you.") { TextButton(onClick = { ask.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text("Allow") } }
                OutlinedTextField(note, { note = it.take(300) }, Modifier.fillMaxWidth(), label = { Text("Note (optional)") }, placeholder = { Text("Tone, repeater, who runs it") })
            }
        })
    if (picking) {
        val t = rememberTimePickerState(time.hour, time.minute, false)
        AlertDialog(onDismissRequest = { picking = false }, confirmButton = { TextButton(onClick = { time = LocalTime.of(t.hour, t.minute); picking = false }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { picking = false }) { Text("Cancel") } }, text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                // The app's theme has none of the colors a clock uses.
                val c = androidx.compose.material3.MaterialTheme.colorScheme
                androidx.compose.material3.MaterialTheme(c.copy(primaryContainer = HamColors.Accent, onPrimaryContainer = HamColors.OnAccent, tertiaryContainer = HamColors.Accent, onTertiaryContainer = HamColors.OnAccent, surfaceContainerHighest = HamColors.Raised)) { TimePicker(t) }
            } })
    }
}

@Composable
private fun CheckIns(s: NetSession, who: suspend (String) -> String?, onChange: (NetSession) -> Unit, onContacts: (List<CallLogEntry>) -> Unit, onEnd: () -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var call by rememberSaveable { mutableStateOf("") }
    var ending by remember { mutableStateOf(false) }
    val base = baseCall(call); val already = base?.let { b -> s.list.indexOfFirst { baseCall(it.call) == b } }?.takeIf { it >= 0 }
    fun add() {
        if (base == null || already != null) return
        val c = call.trim(); val at = System.currentTimeMillis(); call = ""
        scope.launch { onChange(s.copy(list = s.list + CheckIn(c, withContext(Dispatchers.IO) { runCatching { who(base) }.getOrNull() }, at))) }
    }
    LargeTitle(s.name)
    Text(listOfNotNull(s.mhz?.let(::mhzText), "${s.list.size} check-in${if (s.list.size == 1) "" else "s"}").joinToString(" · "), color = HamColors.Secondary)
    Spacer(Modifier.height(8.dp))
    HamCard {
        OutlinedTextField(call, { v -> call = v.uppercase().filter { it.isLetterOrDigit() || it == '/' }.take(14) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Callsign") },
            supportingText = already?.let { { Text("Already number ${it + 1}") } },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { add() }))
        PrimaryButton("Check in", enabled = base != null && already == null, onClick = ::add)
    }
    if (s.list.isNotEmpty()) {
        GroupLabel("Checked in, newest first")
        Group {
            s.list.withIndex().reversed().forEachIndexed { row, (i, c) ->
                GroupRow("${i + 1}. ${c.call}", listOfNotNull(c.name, clockText(java.time.Instant.ofEpochMilli(c.at).atZone(java.time.ZoneId.systemDefault()).toLocalTime())).joinToString(" · "), first = row == 0, trailing = {
                    FilterChip(c.traffic, { onChange(s.copy(list = s.list.mapIndexed { j, x -> if (j == i) x.copy(traffic = !x.traffic) else x })) }, label = { Text("Traffic") })
                    IconButton(onClick = { onChange(s.copy(list = s.list.filterIndexed { j, _ -> j != i })) }) { Icon(Icons.Filled.Close, "Remove ${c.call}", tint = HamColors.Secondary) }
                })
            }
        }
    }
    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(enabled = s.list.isNotEmpty(), onClick = {
            ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, s.name).putExtra(Intent.EXTRA_TEXT, s.report()), "Share the check-in list"))
        }) { Text("Share list") }
        TextButton(onClick = { if (s.list.isEmpty()) onEnd() else ending = true }) { Text("End") }
    }
    if (ending) AlertDialog(onDismissRequest = { ending = false }, title = { Text("End check-ins?", fontWeight = FontWeight.SemiBold) },
        text = { Text("The list isn't kept after this. You can add the ${s.list.size} check-in${if (s.list.size == 1) "" else "s"} to your contacts first, or go back and share the list.") },
        confirmButton = { TextButton(onClick = { ending = false; onContacts(s.contacts()); onEnd() }) { Text("Add to contacts") } },
        dismissButton = { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { TextButton(onClick = { ending = false }) { Text("Go back") }; TextButton(onClick = { ending = false; onEnd() }) { Text("Don't keep") } } })
}

/** The check-ins as contacts for the log. How they were heard isn't known, so no mode or report is made up. */
internal fun NetSession.contacts(): List<CallLogEntry> = list.map { CallLogEntry(0, it.call, it.name, it.at, null, null, mhz, "Net: $name") }
