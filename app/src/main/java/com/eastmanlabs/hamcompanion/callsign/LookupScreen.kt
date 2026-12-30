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
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import com.eastmanlabs.hamcompanion.ui.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.eastmanlabs.hamcompanion.geo.gridCenter
import com.eastmanlabs.hamcompanion.geo.maidenhead
import com.eastmanlabs.hamcompanion.map.PinPicker
import com.eastmanlabs.hamcompanion.map.Spot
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
 * The Log tab: callsign lookup, or the contacts when [contacts]. [onContacts] opens those. [townSpot] finds a town without the internet. [knownMhz] gives the radio's last known frequency without opening a connection.
 */
@Composable
fun LookupScreen(contacts: Boolean, onContacts: () -> Unit, repo: CallsignRepository, log: CallLog, townSpot: suspend (String) -> Spot?, knownMhz: suspend () -> Double?) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<CallsignRecord?>(null) }
    var asOf by remember { mutableStateOf<LocalDate?>(null) }
    var editing by remember { mutableStateOf<CallLogEntry?>(null) }
    val entries by log.entries.collectAsStateWithLifecycle()
    suspend fun find(town: String) = geocodeTown(ctx, town) ?: townSpot(town)
    var showMap by rememberSaveable { mutableStateOf(false) }
    var placing by remember { mutableStateOf(false) }
    // Contacts without a place get their park or summit, or the town on their license, each time the map opens.
    LaunchedEffect(showMap) {
        if (!showMap) return@LaunchedEffect
        placing = true
        try { withContext(Dispatchers.IO) { runCatching { placeContacts(log, ::findPark, { repo.lookup(it)?.town() }) { find(it) } } } } finally { placing = false }
    }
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
        if (contacts) Contacts(entries, onEdit = { editing = it }, onMap = { showMap = true }, onAdif = { saveAdif.launch("contacts-${LocalDate.now()}.adi") }, onCsv = {
            ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/csv")
                .putExtra(Intent.EXTRA_SUBJECT, "Call log").putExtra(Intent.EXTRA_TEXT, log.csv()), "Export call log"))
        }) else {
        LargeTitle("Lookup")
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("Callsign") },
            leadingIcon = { Icon(Icons.Filled.Search, null, tint = HamColors.Secondary) })
        Spacer(Modifier.height(12.dp))
        when {
            asOf == null -> Text("Import the callsign database in Settings → Callsigns.", color = HamColors.Secondary)
            result != null -> RecordCard(result!!)
            query.length >= 3 -> Text("No active US license for ${query.trim().uppercase()}", color = HamColors.Secondary)
        }
        if (query.trim().length >= 3) {
            Spacer(Modifier.height(10.dp))
            PrimaryButton("Log contact", onClick = { startLog(result?.call ?: query.trim().uppercase(), result?.name) })
        }
        entries.firstOrNull()?.let {
            GroupLabel("Last contact")
            Group { GroupRow(it.call, sub = contactLine(it), first = true, onClick = { editing = it }) }
        }
        asOf?.let { Text("Callsign data · as of $it", color = HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.padding(vertical = 12.dp)) }
        }
    }
    if (showMap) ContactMap(entries, "Finding where they were…".takeIf { placing }, onDismiss = { showMap = false }, onEdit = { editing = it })
    editing?.let { e -> LogSheet(e, town = { withContext(Dispatchers.IO) { runCatching { repo.lookup(e.call)?.town()?.let { find(it) } }.getOrNull() } }, onDismiss = { editing = null }, onSave = { if (it.id == 0L) log.add(it) else log.update(it); editing = null; onContacts() },
        onDelete = if (e.id != 0L) ({ log.delete(e.id); editing = null }) else null) }
}

@Composable
private fun Contacts(entries: List<CallLogEntry>, onEdit: (CallLogEntry) -> Unit, onMap: () -> Unit, onAdif: () -> Unit, onCsv: () -> Unit) {
    LargeTitle("Contacts") {
        if (entries.isNotEmpty()) {
            TextButton(onClick = onMap) { Text("Map") }
            MoreMenu(listOf("Export ADIF" to onAdif, "Export CSV" to onCsv))
        }
    }
    if (entries.isEmpty()) Text("None yet. Look up a callsign, then tap Log contact.", color = HamColors.Secondary)
    else Group { entries.forEachIndexed { i, e -> GroupRow(e.call, sub = contactLine(e), first = i == 0, onClick = { onEdit(e) }) } }
    Spacer(Modifier.height(24.dp))
}

/** "Dec 29 10:16 AM · 14.250 MHz · SSB · 2,481 mi NE · Sent 5-5" */
internal fun contactLine(e: CallLogEntry) = listOfNotNull(WHEN.format(Date(e.at)), listOfNotNull(e.grid, e.place).joinToString(" ").ifBlank { null },
    e.mhz?.let { "%.3f MHz".format(Locale.US, it) }, e.mode, listOfNotNull(e.park, e.parkName).joinToString(" ").ifEmpty { null }, e.distanceText(), e.reportText()).joinToString(" · ")

/** New or existing entry: when and where are filled in; frequency and note are editable. */
@Composable
private fun LogSheet(e: CallLogEntry, town: suspend () -> Spot?, onDismiss: () -> Unit, onSave: (CallLogEntry) -> Unit, onDelete: (() -> Unit)?) {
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
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ReportField("Sent", sent, Modifier.weight(1f)) { sent = it }
                    ReportField("Received", received, Modifier.weight(1f)) { received = it }
                }
                OutlinedTextField(park, { park = it.uppercase().trim().take(12) }, singleLine = true, label = { Text("Park or summit (optional)") }, isError = !parkOk,
                    supportingText = { Text(if (!parkOk) "Like US-0052 (POTA) or W6/CT-001 (SOTA)" else parkName ?: parkNote ?: "POTA or SOTA number, if they gave one") })
                OutlinedTextField(grid, { grid = it.trim().take(6); guessed = false; gridTouched = true; gridFromPark = false }, singleLine = true, label = { Text("Their grid square") }, isError = !gridOk,
                    supportingText = {
                        val far = e.copy(theirGrid = grid, gridGuessed = guessed).distanceText()
                        Text(when {
                            !gridOk -> "Like FN31 or FN31pr"
                            guessed -> listOfNotNull("The town on their license", far).joinToString(" · ")
                            else -> far ?: "Type it, or tap the pin to use the map"
                        })
                    },
                    trailingIcon = { IconButton(onClick = { pinning = true }) { Icon(Icons.Filled.Place, "Pick on the map") } })
                OutlinedTextField(note, { note = it }, label = { Text("Note (optional)") })
            }
        },
        confirmButton = { TextButton(enabled = gridOk && parkOk && reportOk(sent) && reportOk(received), onClick = { onSave(e.copy(mhz = mhz.toDoubleOrNull(), note = note.trim(), mode = mode,
            sent = sent.trim().ifEmpty { null }, received = received.trim().ifEmpty { null }, theirGrid = grid.ifBlank { null }, gridGuessed = guessed && grid.isNotBlank(), park = parkNumber(park), parkName = parkName)) }) { Text("Save") } },
        dismissButton = {
            Row {
                onDelete?.let { TextButton(onClick = it) { Text("Delete", color = HamColors.Red) } }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        })
    if (pinning) PinPicker("Where was ${e.call}?", gridCenter(grid), e.mySpot, null, onDismiss = { pinning = false }) { (la, lo) ->
        pinning = false; grid = maidenhead(la, lo); guessed = false; gridTouched = true; gridFromPark = false
    }
}

/** A signal report, like 5-5. */
@Composable
private fun ReportField(label: String, value: String, modifier: Modifier, onChange: (String) -> Unit) =
    OutlinedTextField(value, { onChange(it.filter { c -> c.isDigit() || c in "+-/ " }.take(7)) }, modifier, singleLine = true, label = { Text(label) }, placeholder = { Text("5-5") },
        isError = !reportOk(value), supportingText = if (reportOk(value)) null else ({ Text("Like 5-5, 599 or -12") }),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone))

/** Where a town is, from the phone's geocoder; null offline, on phones without one, or when it isn't known. */
@Suppress("DEPRECATION")
private fun geocodeTown(ctx: android.content.Context, town: String): Spot? = runCatching {
    if (!android.location.Geocoder.isPresent()) return null
    android.location.Geocoder(ctx, Locale.US).getFromLocationName("$town, USA", 1)?.firstOrNull()?.let { it.latitude to it.longitude }
}.getOrNull()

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
