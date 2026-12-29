package com.eastmanlabs.hamcompanion.callsign

import android.content.Intent
import android.widget.Toast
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import com.eastmanlabs.hamcompanion.ui.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.eastmanlabs.hamcompanion.aprs.ListenPrefs
import com.eastmanlabs.hamcompanion.aprs.lastLocation
import com.eastmanlabs.hamcompanion.geo.maidenhead
import com.eastmanlabs.hamcompanion.settings.writeTo
import com.eastmanlabs.hamcompanion.ui.Group
import com.eastmanlabs.hamcompanion.ui.GroupLabel
import com.eastmanlabs.hamcompanion.ui.GroupRow
import com.eastmanlabs.hamcompanion.ui.HamCard
import com.eastmanlabs.hamcompanion.ui.LargeTitle
import com.eastmanlabs.hamcompanion.ui.MoreMenu
import com.eastmanlabs.hamcompanion.ui.PrimaryButton
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Date
import java.util.Locale

private val CLASS_NAMES = mapOf("T" to "Technician", "G" to "General", "E" to "Extra", "A" to "Advanced", "N" to "Novice", "P" to "Tech Plus")
private val WHEN = SimpleDateFormat("MMM d h:mm a", Locale.US)

/**
 * Callsign lookup plus the call log. [knownMhz] gives the radio's last known frequency without opening a connection.
 */
@Composable
fun LookupScreen(repo: CallsignRepository, log: CallLog, knownMhz: suspend () -> Double?) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<CallsignRecord?>(null) }
    var asOf by remember { mutableStateOf<LocalDate?>(null) }
    var showLog by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<CallLogEntry?>(null) }
    val entries by log.entries.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { asOf = withContext(Dispatchers.IO) { runCatching { repo.asOf() }.getOrNull() } }
    LaunchedEffect(query) { result = if (query.length < 3) null else withContext(Dispatchers.IO) { runCatching { repo.lookup(query) }.getOrNull() } }

    val saveAdif = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val list = entries; val noMode = list.count { it.mode == null }
            val done = withContext(Dispatchers.IO) { runCatching { writeTo(ctx, uri, adif(list, ListenPrefs(ctx).callsign)) } }
            Toast.makeText(ctx, done.fold({
                "Saved ${list.size} contact${if (list.size == 1) "" else "s"}." +
                    if (noMode > 0) " $noMode without a mode, which some logging programs refuse. Tap a contact to set it." else ""
            }, { "Export failed: ${it.message}" }), Toast.LENGTH_LONG).show()
        }
    }

    fun startLog(call: String, name: String?) = scope.launch {
        val here = lastLocation.value
        val place = here?.let { (la, lo) -> withContext(Dispatchers.IO) { nearestTown(ctx, la, lo) } }
        val mhz = runCatching { knownMhz() }.getOrNull()
        editing = CallLogEntry(0, call, name, System.currentTimeMillis(), here?.let { (la, lo) -> maidenhead(la, lo) }, place, mhz, "",
            mode = "FM".takeIf { mhz != null && mhz >= 29.5 }) // what these radios talk on up there; the sheet shows it
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).verticalScroll(rememberScrollState())) {
        LargeTitle("Lookup")
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("Callsign") },
            leadingIcon = { Icon(Icons.Filled.Search, null, tint = HamColors.Secondary) })
        Spacer(Modifier.height(12.dp))
        when {
            asOf == null -> Text("Import the callsign database in More → Callsigns.", color = HamColors.Secondary)
            result != null -> RecordCard(result!!)
            query.length >= 3 -> Text("No active US license for ${query.trim().uppercase()}", color = HamColors.Secondary)
        }
        if (query.trim().length >= 3) {
            Spacer(Modifier.height(10.dp))
            PrimaryButton("Log contact", onClick = { startLog(result?.call ?: query.trim().uppercase(), result?.name) })
        }
        GroupLabel("Call log · ${entries.size}") {
            Row(horizontalArrangement = Arrangement.spacedBy(0.dp)) {
                if (entries.isNotEmpty()) TextButton(onClick = { showLog = !showLog }) { Text(if (showLog) "Hide" else "Show") }
                if (entries.isNotEmpty()) MoreMenu(listOf("Export ADIF" to { saveAdif.launch("contacts-${LocalDate.now()}.adi") }, "Export CSV" to {
                    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/csv")
                        .putExtra(Intent.EXTRA_SUBJECT, "Call log").putExtra(Intent.EXTRA_TEXT, log.csv()), "Export call log"))
                }))
            }
        }
        if (!showLog) entries.firstOrNull()?.let { Text("Last: ${it.call} · ${WHEN.format(Date(it.at))}", color = HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.padding(start = 6.dp)) }
        else Group {
            entries.forEachIndexed { i, e ->
                GroupRow(e.call, sub = listOfNotNull(WHEN.format(Date(e.at)), listOfNotNull(e.grid, e.place).joinToString(" ").ifBlank { null },
                    e.mhz?.let { "%.3f MHz".format(Locale.US, it) }, e.mode).joinToString(" · "), first = i == 0, onClick = { editing = e })
            }
        }
        asOf?.let { Text("Callsign data · as of $it", color = HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.padding(vertical = 12.dp)) }
    }
    editing?.let { e -> LogSheet(e, onDismiss = { editing = null }, onSave = { if (it.id == 0L) log.add(it) else log.update(it); editing = null; showLog = true },
        onDelete = if (e.id != 0L) ({ log.delete(e.id); editing = null }) else null) }
}

/** New or existing entry: when and where are filled in; frequency and note are editable. */
@Composable
private fun LogSheet(e: CallLogEntry, onDismiss: () -> Unit, onSave: (CallLogEntry) -> Unit, onDelete: (() -> Unit)?) {
    var mhz by remember { mutableStateOf(e.mhz?.let { "%.4f".format(Locale.US, it).trimEnd('0').trimEnd('.') }.orEmpty()) }
    var note by remember { mutableStateOf(e.note) }
    var mode by remember { mutableStateOf(e.mode) }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(if (e.id == 0L) "Log contact" else e.call) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(listOfNotNull(e.call, e.name).joinToString("  "), fontWeight = FontWeight.SemiBold, color = HamColors.Amber)
                Text("When  ${WHEN.format(Date(e.at))}", fontSize = 13.sp)
                Text("Where  ${listOfNotNull(e.grid, e.place).joinToString(" · ").ifBlank { "location unknown" }}", fontSize = 13.sp)
                OutlinedTextField(mhz, { mhz = it.filter { c -> c.isDigit() || c == '.' } }, singleLine = true, label = { Text("Frequency, MHz") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    LOG_MODES.keys.forEach { m -> FilterChip(mode == m, { mode = if (mode == m) null else m }, label = { Text(m) }) }
                }
                OutlinedTextField(note, { note = it }, label = { Text("Note (optional)") })
            }
        },
        confirmButton = { TextButton(onClick = { onSave(e.copy(mhz = mhz.toDoubleOrNull(), note = note.trim(), mode = mode)) }) { Text("Save") } },
        dismissButton = {
            Row {
                onDelete?.let { TextButton(onClick = it) { Text("Delete", color = HamColors.Red) } }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        })
}

/** Nearest town from the phone's geocoder; null offline or when it has nothing. */
@Suppress("DEPRECATION")
private fun nearestTown(ctx: android.content.Context, lat: Double, lon: Double): String? = runCatching {
    if (!android.location.Geocoder.isPresent()) return null
    android.location.Geocoder(ctx, Locale.US).getFromLocation(lat, lon, 1)?.firstOrNull()?.let { a ->
        listOfNotNull(a.locality ?: a.subAdminArea, a.adminArea).joinToString(", ").ifBlank { null }
    }
}.getOrNull()

@Composable
private fun RecordCard(r: CallsignRecord) {
    val expired = r.expiryDate?.isBefore(LocalDate.now()) == true
    HamCard {
        Column {
            Text(r.call, fontSize = 28.sp, fontWeight = FontWeight.Bold, color = HamColors.Amber)
            r.name?.let { Text(it, fontSize = 18.sp) }
            Text(listOfNotNull(if (r.service == "GMRS") "GMRS" else CLASS_NAMES[r.licenseClass] ?: "Club / no class",
                listOfNotNull(r.city, r.state).joinToString(", ").ifBlank { null }).joinToString(" · "), color = HamColors.Secondary)
            r.expiryDate?.let { Text(if (expired) "Expired $it" else "Expires $it", color = if (expired) HamColors.Red else HamColors.Secondary, fontSize = 13.sp) }
        }
    }
}
