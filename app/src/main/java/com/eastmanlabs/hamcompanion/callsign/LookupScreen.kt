package com.eastmanlabs.hamcompanion.callsign

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.eastmanlabs.hamcompanion.aprs.ListenPrefs
import com.eastmanlabs.hamcompanion.aprs.NO_CALLSIGN
import com.eastmanlabs.hamcompanion.aprs.lastLocation
import com.eastmanlabs.hamcompanion.geo.maidenhead
import com.eastmanlabs.hamcompanion.map.Spot
import com.eastmanlabs.hamcompanion.settings.writeTo
import com.eastmanlabs.hamcompanion.ui.Group
import com.eastmanlabs.hamcompanion.ui.GroupLabel
import com.eastmanlabs.hamcompanion.ui.HamCard
import com.eastmanlabs.hamcompanion.map.ParkSpotUpdates
import com.eastmanlabs.hamcompanion.map.ParkSpotsState
import com.eastmanlabs.hamcompanion.map.SpotList
import com.eastmanlabs.hamcompanion.map.contact
import com.eastmanlabs.hamcompanion.ui.LargeTitle
import com.eastmanlabs.hamcompanion.ui.MoreMenu
import com.eastmanlabs.hamcompanion.ui.PrimaryButton
import com.eastmanlabs.hamcompanion.ui.Section
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.Locale

private val CLASS_NAMES = mapOf("T" to "Technician", "G" to "General", "E" to "Extra", "A" to "Advanced", "N" to "Novice", "P" to "Tech Plus")

/**
 * The Log tab: callsign lookup, the contacts, or an activation, as [section] says. [onContacts] opens the contacts. [townSpot] finds a town without the internet. [knownMhz] gives the radio's last known frequency without opening a connection.
 */
@Composable
fun LookupScreen(section: Section, onContacts: () -> Unit, repo: CallsignRepository, log: CallLog, townSpot: suspend (String) -> Spot?, knownMhz: suspend () -> Double?,
    spots: ParkSpotsState, here: () -> Pair<Double, Double>?, onSpotMap: () -> Unit) {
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

    // Which activation the save dialog was opened for, by park and UTC day.
    var exporting by rememberSaveable { mutableStateOf<String?>(null) }
    fun ActivationDay.key() = "$park $day"
    val saveActivation = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val d = activationDays(entries).firstOrNull { it.key() == exporting }
        if (uri == null || d == null) return@rememberLauncherForActivityResult
        scope.launch {
            val done = withContext(Dispatchers.IO) { runCatching { writeTo(ctx, uri, adif(d.contacts, ListenPrefs(ctx).callsign)) } }
            val n = d.contacts.size
            Toast.makeText(ctx, done.fold({ "Saved $n contact${if (n == 1) "" else "s"}. Upload the file on ${if (isSummit(d.park)) "sotadata.org.uk" else "pota.app"}." },
                { "Export failed: ${it.message}" }), Toast.LENGTH_LONG).show()
        }
    }
    fun export(d: ActivationDay) {
        val call = ListenPrefs(ctx).callsign
        if (call.isEmpty()) { Toast.makeText(ctx, NO_CALLSIGN, Toast.LENGTH_LONG).show(); return } // the log can't be credited without it
        exporting = d.key(); saveActivation.launch(activationFileName(call, d))
    }

    // From a park spot on the map. During an activation it counts for that park too.
    val asked by LogRequest.contact.collectAsStateWithLifecycle()
    LaunchedEffect(asked) {
        val c = asked ?: return@LaunchedEffect
        val here = lastLocation.value; val my = ActivationPrefs(ctx).current
        val filled = withContext(Dispatchers.IO) {
            c.copy(name = runCatching { baseCall(c.call)?.let(repo::lookup)?.name }.getOrNull(), grid = here?.let { (la, lo) -> maidenhead(la, lo) } ?: my?.grid,
                place = here?.let { (la, lo) -> nearestTown(ctx, la, lo) }, myPark = my?.park, myParkName = my?.name)
        }
        editing = filled; LogRequest.contact.value = null
    }

    fun startLog(call: String, name: String?) = scope.launch {
        val here = lastLocation.value
        val place = here?.let { (la, lo) -> withContext(Dispatchers.IO) { nearestTown(ctx, la, lo) } }
        val mhz = runCatching { knownMhz() }.getOrNull()
        editing = CallLogEntry(0, call, name, System.currentTimeMillis(), here?.let { (la, lo) -> maidenhead(la, lo) }, place, mhz, "",
            mode = "FM".takeIf { mhz != null && mhz >= 29.5 }) // what these radios talk on up there; the sheet shows it
    }

    var listing by rememberSaveable(section) { mutableStateOf(false) }
    if (listing) {
        ParkSpotUpdates(spots)
        SpotList(spots, here(), onDismiss = { listing = false }, hint = if (ActivationPrefs(ctx).current == null) "Tap one to log a contact with them." else "Tap one to log a contact with them. It counts for your activation too.",
            onMap = { listing = false; onSpotMap() }) { listing = false; LogRequest.contact.value = it.contact(System.currentTimeMillis()) }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).verticalScroll(rememberScrollState())) {
        if (section == Section.Activate) ActivationPage(entries, remember { ActivationPrefs(ctx) }, myGrid = { lastLocation.value?.let { (la, lo) -> maidenhead(la, lo) } },
            find = { findPark(it) }, who = { repo.lookup(it)?.name }, knownMhz = knownMhz, onLog = log::add, onEdit = { editing = it }, onExport = ::export, onSpots = { listing = true })
        else if (section == Section.Contacts) Contacts(entries, onEdit = { editing = it }, onMap = { showMap = true }, onAdif = { saveAdif.launch("contacts-${LocalDate.now()}.adi") }, onCsv = {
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
            Group { ContactRow(it, first = true, withDay = true, onClick = { editing = it }) }
        }
        asOf?.let { Text("Callsign data · as of $it", color = HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.padding(vertical = 12.dp)) }
        }
    }
    if (showMap) ContactMap(entries, "Finding where they were…".takeIf { placing }, onDismiss = { showMap = false }, onEdit = { editing = it })
    editing?.let { e -> LogSheet(e, town = { withContext(Dispatchers.IO) { runCatching { repo.lookup(e.call)?.town()?.let { find(it) } }.getOrNull() } }, onDismiss = { editing = null }, onSave = { if (it.id == 0L) log.add(it) else log.update(it); editing = null; if (section != Section.Activate) onContacts() },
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
    else entries.groupBy { dayOf(it.at) }.forEach { (day, list) ->
        GroupLabel(dayLabel(day))
        Group { list.forEachIndexed { i, e -> ContactRow(e, first = i == 0, onClick = { onEdit(e) }) } }
    }
    Spacer(Modifier.height(24.dp))
}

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
