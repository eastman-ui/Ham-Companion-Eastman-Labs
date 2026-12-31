package com.eastmanlabs.hamcompanion.callsign

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

private const val RULES = "A park needs 10 contacts between midnight and midnight UTC. The same station counts again on another band or mode, or from another park.\n\n" +
    "A summit needs 4 different stations for its points.\n\nContacts through a repeater on the ground don't count for either. Satellites do for parks.\n\n" +
    "Nothing is sent to POTA or SOTA. Export the log and upload it on their website."

private val DAY = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)

/**
 * Logging from a park or summit. [now] is the time, [find] looks a park's name up and [who] a licensee's name.
 * [knownMhz] is the frequency the radio is on, if the app knows it.
 */
@Composable
internal fun ActivationPage(
    entries: List<CallLogEntry>, prefs: ActivationPrefs, myGrid: () -> String?, find: suspend (String) -> Park?, who: suspend (String) -> String?,
    knownMhz: suspend () -> Double?, onLog: (CallLogEntry) -> Unit, onEdit: (CallLogEntry) -> Unit, onExport: (ActivationDay) -> Unit,
    now: () -> Long = System::currentTimeMillis, onSpots: () -> Unit = {},
) {
    var running by remember { mutableStateOf(prefs.current) }
    fun keep(a: Activation?) { prefs.current = a; running = a }
    val days = activationDays(entries)
    LargeTitle("Activate") { TextButton(onClick = onSpots) { Text("Parks on the air") }; InfoButton("Parks and summits", RULES) }
    val a = running
    if (a == null) Start(find, knownMhz) { keep(it) }
    else Running(a, days, myGrid, who, now, onLog, onEdit, onExport, onChange = ::keep, onEnd = { keep(null) })
    val past = if (a == null) days else days.filter { it.park != a.park || it.day != utcDay(now()) }
    if (past.isNotEmpty()) {
        GroupLabel("Past activations")
        Group {
            past.forEachIndexed { i, d ->
                GroupRow(listOfNotNull(d.park, d.contacts.firstNotNullOfOrNull { it.myParkName }).joinToString(" · "),
                    "${d.day.format(DAY)} UTC · ${d.counted} of ${d.needed}${if (d.done) ", activated" else ""}", first = i == 0,
                    trailing = { TextButton(onClick = { onExport(d) }) { Text("Export") } })
            }
        }
    }
    Spacer(Modifier.height(24.dp))
}

@Composable
private fun Start(find: suspend (String) -> Park?, knownMhz: suspend () -> Double?, onStart: (Activation) -> Unit) {
    var raw by rememberSaveable { mutableStateOf("") }
    var park by remember { mutableStateOf<Park?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var mhz by remember { mutableStateOf<Double?>(null) }
    val number = parkNumber(raw)
    LaunchedEffect(Unit) { mhz = runCatching { knownMhz() }.getOrNull()?.takeIf { bandOf(it) != null } }
    LaunchedEffect(number) {
        park = null; note = null
        // Only parks are looked up. A summit is taken as typed.
        if (number == null || isSummit(number)) return@LaunchedEffect
        kotlinx.coroutines.delay(600) // until typing stops
        note = "Looking it up…"
        withContext(Dispatchers.IO) { runCatching { find(number) } }.fold(
            { park = it; note = if (it == null) "No park has that number" else null }, { note = "Can't look up the name now. You can still start." })
    }
    HamCard {
        Text("On the air from a park or summit? Enter its number, then log each contact with just a callsign.", color = HamColors.Secondary, fontSize = 13.sp)
        OutlinedTextField(raw, { raw = it.uppercase().trim().take(12) }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true, label = { Text("Park or summit number") },
            supportingText = { Text(park?.name ?: note ?: "Like US-0052 (POTA) or W6/CT-001 (SOTA)") },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false))
        PrimaryButton("Start", enabled = number != null, onClick = {
            onStart(Activation(number!!, park?.name, park?.grid, mhz, "FM".takeIf { mhz != null && mhz!! >= 29.5 }))
        })
    }
}

@Composable
private fun Running(
    a: Activation, days: List<ActivationDay>, myGrid: () -> String?, who: suspend (String) -> String?, now: () -> Long, onLog: (CallLogEntry) -> Unit,
    onEdit: (CallLogEntry) -> Unit, onExport: (ActivationDay) -> Unit, onChange: (Activation) -> Unit, onEnd: () -> Unit,
) {
    // Moves on to the next UTC day by itself while the page is open.
    var time by remember { mutableLongStateOf(now()) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(20_000); time = now() } }
    val today = days.firstOrNull { it.park == a.park && it.day == utcDay(time) }
    val needed = contactsNeeded(a.park); val counted = today?.counted ?: 0

    HamCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(a.park, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = HamColors.Amber)
                a.name?.let { Text(it, fontSize = 13.sp, color = HamColors.Secondary) }
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("$counted of $needed", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = if (counted >= needed) HamColors.Green else HamColors.Text)
                Text(if (counted >= needed) "Activated" else "contacts", fontSize = 12.sp, color = HamColors.Secondary)
            }
        }
        LinearProgressIndicator({ (counted.toFloat() / needed).coerceAtMost(1f) }, Modifier.fillMaxWidth().padding(vertical = 8.dp),
            color = if (counted >= needed) HamColors.Green else HamColors.Accent, trackColor = HamColors.Raised)
        Text("Starts over at ${SimpleDateFormat("h:mm a", Locale.US).format(Date(utcDayEnds(time)))}, midnight UTC", fontSize = 12.sp, color = HamColors.Secondary)
    }

    var call by rememberSaveable { mutableStateOf("") }
    var name by remember { mutableStateOf<String?>(null) }
    var mhz by rememberSaveable { mutableStateOf(a.mhz?.let(::mhzField).orEmpty()) }
    var sent by rememberSaveable { mutableStateOf(usualReport(a.mode)) }
    var received by rememberSaveable { mutableStateOf(usualReport(a.mode)) }
    var theirPark by rememberSaveable { mutableStateOf("") }
    var more by rememberSaveable { mutableStateOf(false) }
    val base = baseCall(call)
    LaunchedEffect(base) { name = null; name = base?.let { withContext(Dispatchers.IO) { runCatching { who(it) }.getOrNull() } } }
    val band = bandOf(a.mhz)
    val parkOk = theirPark.isBlank() || parkNumber(theirPark) != null
    val entry = CallLogEntry(0, call.trim().uppercase(), name, time, a.grid, null, a.mhz, "", a.mode, tidyReport(sent), tidyReport(received),
        park = parkNumber(theirPark), myPark = a.park, myParkName = a.name)
    val twice = if (base == null) null else duplicateOf(today, entry)

    val ctx = androidx.compose.ui.platform.LocalContext.current
    val license = remember { com.eastmanlabs.hamcompanion.bands.LicensePrefs(ctx).current }
    GroupLabel("Frequency and mode")
    HamCard {
        OutlinedTextField(mhz, { v -> mhz = v.filter { it.isDigit() || it == '.' }; onChange(a.copy(mhz = mhz.toDoubleOrNull())) }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("Frequency, MHz") }, isError = mhz.isNotEmpty() && band == null, supportingText = { Text((mhz.toDoubleOrNull()?.let { f -> license?.let { com.eastmanlabs.hamcompanion.bands.bandLine(f, it) } } ?: band) ?: if (mhz.isEmpty()) "Stays for the next contact" else "Not in a ham band") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            LOG_MODES.keys.forEach { m ->
                FilterChip(a.mode == m, {
                    // Reports nobody touched follow the mode.
                    if (sent == usualReport(a.mode)) sent = usualReport(m)
                    if (received == usualReport(a.mode)) received = usualReport(m)
                    onChange(a.copy(mode = m))
                }, label = { Text(m) })
            }
        }
    }
    GroupLabel("New contact") {
        TextButton(onClick = { more = !more }) { Text(if (more) "Less" else "Reports and park") }
    }
    HamCard {
        OutlinedTextField(call, { v -> call = v.uppercase().filter { it.isLetterOrDigit() || it == '/' }.take(14) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Their callsign") },
            supportingText = { Text(name ?: listOf(sent, received).takeIf { it.any(String::isNotBlank) }?.let { "Reports ${it[0].ifBlank { "–" }} sent, ${it[1].ifBlank { "–" }} received" }.orEmpty()) },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii))
        if (more) OutlinedTextField(theirPark, { theirPark = it.uppercase().trim().take(12) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Their park or summit (optional)") },
            isError = !parkOk, supportingText = { Text(if (parkOk) "If they're at one too" else "Like US-0052 (POTA) or W6/CT-001 (SOTA)") })
    }
    if (more) SignalReports(a.mode, sent, received, { sent = it }, { received = it })
    twice?.let { AlertCard("Already logged at ${SimpleDateFormat("h:mm a", Locale.US).format(Date(it.at))}. It won't count again.") }
    PrimaryButton(if (twice == null) "Log contact" else "Log anyway", modifier = Modifier.padding(top = 6.dp),
        enabled = base != null && band != null && a.mode != null && parkOk && reportOk(sent) && reportOk(received),
        onClick = {
            time = now()
            onLog(entry.copy(at = time, grid = myGrid() ?: a.grid))
            call = ""; theirPark = ""; sent = usualReport(a.mode); received = usualReport(a.mode); more = false
        })
    if (band == null || a.mode == null) Text("Set the frequency and mode first.", Modifier.padding(start = 6.dp, top = 4.dp), color = HamColors.Secondary, fontSize = 12.sp)

    today?.let { d ->
        GroupLabel("Logged here today") { TextButton(onClick = { onExport(d) }) { Text("Export") } }
        Group { d.contacts.asReversed().forEachIndexed { i, e -> ContactRow(e, first = i == 0, onClick = { onEdit(e) }) } }
    }
    TextButton(onClick = onEnd, Modifier.padding(top = 12.dp)) { Text("End activation") }
}

private fun mhzField(mhz: Double) = "%.4f".format(Locale.US, mhz).trimEnd('0').trimEnd('.')
