package com.eastmanlabs.hamcompanion.station

import android.content.Context
import android.location.Geocoder
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.eastmanlabs.hamcompanion.map.PinMap
import com.eastmanlabs.hamcompanion.map.PinPicker
import com.eastmanlabs.hamcompanion.map.freqLabel
import com.eastmanlabs.hamcompanion.map.offsetLabel
import com.eastmanlabs.hamcompanion.map.phoneLocation
import com.eastmanlabs.hamcompanion.ui.AlertCard
import com.eastmanlabs.hamcompanion.ui.Group
import com.eastmanlabs.hamcompanion.ui.GroupLabel
import com.eastmanlabs.hamcompanion.ui.GroupRow
import com.eastmanlabs.hamcompanion.ui.HamCard
import com.eastmanlabs.hamcompanion.ui.OutlinedButton
import com.eastmanlabs.hamcompanion.ui.PrimaryButton
import com.eastmanlabs.hamcompanion.ui.Segmented
import com.eastmanlabs.hamcompanion.ui.TextButton
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Text in a photo, read on the phone (the reader ships inside the app, so it works offline). */
internal suspend fun textInPhoto(ctx: Context, uri: Uri): String {
    val image = withContext(Dispatchers.IO) { InputImage.fromFilePath(ctx, uri) }
    val reader = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    return try {
        suspendCancellableCoroutine { c ->
            reader.process(image).addOnSuccessListener { c.resume(it.text) }.addOnFailureListener { c.resumeWithException(it) }
        }
    } finally { reader.close() }
}

private suspend fun findTown(ctx: Context, name: String): Pair<Double, Double>? = suspendCancellableCoroutine { c ->
    runCatching {
        Geocoder(ctx).getFromLocationName(name, 1, object : Geocoder.GeocodeListener {
            override fun onGeocode(found: MutableList<android.location.Address>) { c.resume(found.firstOrNull()?.let { it.latitude to it.longitude }) }
            override fun onError(message: String?) { c.resume(null) }
        })
    }.onFailure { c.resume(null) }
}

/** One fixed file, overwritten by each photo and deleted after reading. */
private fun photoFile(ctx: Context) = File(ctx.cacheDir, "repeater-photo").apply { mkdirs() }.resolve("photo.jpg")

private val draftSaver = listSaver<RepeaterDraft?, String>(
    save = { d -> if (d == null) emptyList() else listOf(d.callsign, d.output, d.offset, d.txTone, d.rxTone, d.mode, d.colorCode, d.city, d.lat, d.lon, d.notes) },
    restore = { l -> if (l.size < 11) null else RepeaterDraft(l[0], l[1], l[2], l[3], l[4], l[5], l[6], l[7], l[8], l[9], l[10]) },
)

/** Settings → My repeaters: add one by hand or from a photo, import a list, edit or remove. */
@Composable
fun MyRepeatersPage(repo: StationRepository, mapCenter: () -> Pair<Double, Double>?, onChanged: () -> Unit, pinMap: PinMap? = null) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var mine by remember { mutableStateOf<List<Station>>(emptyList()) }
    var draft by rememberSaveable(stateSaver = draftSaver) { mutableStateOf<RepeaterDraft?>(null) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) } // id of the saved repeater being edited
    var status by rememberSaveable { mutableStateOf("") }
    var unplaced by remember { mutableStateOf<RepeaterImport?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var pinning by remember { mutableStateOf(false) } // choosing the spot for an imported list

    suspend fun reload() { mine = repo.mine() }
    LaunchedEffect(Unit) { reload() }
    fun save(list: List<Station>, replaces: String? = null, message: String) = scope.launch {
        status = runCatching { repo.saveMine(list, replaces); if (replaces != null) list.firstOrNull()?.let { Favorites(ctx).moved(replaces, it) } }.fold({ message }, { "Couldn't save: ${it.message}" })
        reload(); onChanged()
    }
    fun read(uri: Uri, own: File? = null) = scope.launch {
        status = "Reading the photo…"
        val found = runCatching { textInPhoto(ctx, uri) }
        own?.delete()
        found.onFailure { status = "Couldn't read that photo: ${it.message}" }.onSuccess { text ->
            val d = readRepeaterText(text)
            if (d == null) status = "No repeater frequency found in that photo. Try closer, straight on and in good light."
            else { draft = d; editing = null; status = "Filled in from the photo. Check every field before saving." }
        }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (ok) read(Uri.fromFile(photoFile(ctx)), photoFile(ctx)) else photoFile(ctx).delete()
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let { uri -> read(uri) } }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            status = "Reading the file…"
            runCatching {
                withContext(Dispatchers.IO) { parseRepeaterFile(ctx.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }) }
            }.onFailure { status = "Import failed: ${it.message}" }.onSuccess { r ->
                val skipped = if (r.skipped > 0) " ${r.skipped} rows had no usable frequency." else ""
                if (r.placed.isNotEmpty()) save(r.placed, message = "${r.placed.size} repeaters imported.$skipped") else status = skipped.trim()
                if (r.unplaced.isNotEmpty()) unplaced = r
            }
        }
    }

    if (status.isNotEmpty()) AlertCard(status)
    val d = draft
    if (d != null) {
        BackHandler { draft = null; status = "" }
        RepeaterForm(d, editing != null, mapCenter, pinMap, onChange = { draft = it }, onStatus = { status = it }, onCancel = { draft = null; status = "" },
            onDelete = editing?.let { id -> { scope.launch { repo.deleteMine(id); draft = null; status = "Removed"; reload(); onChanged() } } },
            onSave = {
                d.toStation().fold({ s -> save(listOf(s), editing, "${s.callsign ?: freqLabel(s.outputMhz)} saved. It shows on the map and in Add channels."); draft = null },
                    { status = it.message ?: "Check the fields" })
            })
        return
    }

    GroupLabel("Add")
    Group {
        GroupRow("Take a photo", sub = "Of a repeater listing, sign or card. Fills in the form for you to check", first = true, onClick = {
            runCatching { camera.launch(FileProvider.getUriForFile(ctx, "${ctx.packageName}.photos", photoFile(ctx))) }
                .onFailure { status = "Couldn't open the camera: ${it.message}" }
        })
        GroupRow("Use a photo or screenshot", sub = "Already on this phone", onClick = { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) })
        GroupRow("Type it in", onClick = { draft = RepeaterDraft(); editing = null; status = "" })
        GroupRow("Import a list", sub = "CSV, CHIRP CSV or JSON, for example from USRepeaters", onClick = { file.launch(arrayOf("*/*")) })
    }
    GroupLabel("Saved on this phone")
    Group {
        if (mine.isEmpty()) GroupRow("None yet", first = true)
        mine.forEachIndexed { i, s ->
            GroupRow("${s.callsign ?: "No callsign"} · ${freqLabel(s.outputMhz)}", sub = listOfNotNull(offsetLabel(s), s.mode, s.city).joinToString(" · "),
                first = i == 0, onClick = { draft = s.toDraft(); editing = s.id; status = "" })
        }
    }
    Text("Refreshing station data keeps these.", color = HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.padding(start = 6.dp, top = 6.dp))
    if (mine.size > 1) TextButton(onClick = { confirmClear = true }) { Text("Remove all") }

    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text("Remove all ${mine.size}?") },
        text = { Text("This removes every repeater you added or imported. Channels already in your Radio list stay.") },
        confirmButton = { TextButton(onClick = { confirmClear = false; scope.launch { mine.forEach { repo.deleteMine(it.id) }; status = "Removed"; reload(); onChanged() } }) { Text("Remove all") } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
    )
    unplaced?.let { r ->
        fun put(at: Pair<Double, Double>?) {
            unplaced = null
            if (at == null) status = "No location available. Import again after opening the Map tab."
            else save(r.place(at.first, at.second), message = "${r.unplaced.size} repeaters imported at the spot you picked.")
        }
        AlertDialog(
            onDismissRequest = { unplaced = null },
            title = { Text("No locations in this file") },
            text = { Text("${r.unplaced.size} repeaters have no location, which is normal for CHIRP files. They can all go at one spot, so distances will be off. A CSV with latitude and longitude avoids this.") },
            confirmButton = {
                Column {
                    TextButton(onClick = { pinning = true }) { Text("Pick a spot on the map") }
                    TextButton(onClick = { scope.launch { put(phoneLocation(ctx)) } }) { Text("Put them where I am") }
                    TextButton(onClick = { put(mapCenter()) }) { Text("Put them at the middle of the map") }
                    TextButton(onClick = { unplaced = null }) { Text("Don't import them") }
                }
            },
        )
        if (pinning) PinPicker("Where should they go?", null, mapCenter(), pinMap, onDismiss = { pinning = false }) { pinning = false; put(it) }
    }
}

private val MODES = listOf("FM", "DMR", "YSF", "D-STAR", "P25", "NXDN")

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RepeaterForm(
    d: RepeaterDraft, editing: Boolean, mapCenter: () -> Pair<Double, Double>?, pinMap: PinMap?, onChange: (RepeaterDraft) -> Unit, onStatus: (String) -> Unit,
    onCancel: () -> Unit, onDelete: (() -> Unit)?, onSave: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val now by androidx.compose.runtime.rememberUpdatedState(d) // a slow location lookup must not undo typing
    @Composable fun field(label: String, value: String, modifier: Modifier = Modifier, hint: String? = null, caps: Boolean = false, set: (String) -> RepeaterDraft) =
        OutlinedTextField(value, { onChange(set(it)) }, modifier.fillMaxWidth(), singleLine = true, label = { Text(label) }, placeholder = hint?.let { { Text(it) } },
            keyboardOptions = if (caps) KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false) else KeyboardOptions.Default)
    var pinning by rememberSaveable { mutableStateOf(false) }
    var typing by rememberSaveable { mutableStateOf(false) }
    fun at(p: Pair<Double, Double>?, missing: String) {
        if (p == null) onStatus(missing) else { onChange(now.copy(lat = trimMhz(p.first), lon = trimMhz(p.second))); onStatus("") }
    }

    GroupLabel(if (editing) "Edit repeater" else "New repeater")
    HamCard {
        field("Callsign", d.callsign, caps = true) { d.copy(callsign = it) }
        field("Output MHz (you listen)", d.output, hint = "146.880") { v ->
            // Suggest the usual offset until the user has set their own.
            val before = d.output.toDoubleOrNull()?.let(::usualOffset); val auto = before?.let(::signed).orEmpty()
            d.copy(output = v, offset = if (d.offset == auto) v.toDoubleOrNull()?.let(::usualOffset)?.let(::signed).orEmpty() else d.offset)
        }
        field("Offset MHz (blank = simplex)", d.offset, hint = "-0.6") { d.copy(offset = it) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            field("Tone to send", d.txTone, Modifier.weight(1f), hint = "88.5") { d.copy(txTone = it) }
            field("Tone to receive", d.rxTone, Modifier.weight(1f), hint = "blank = none") { d.copy(rxTone = it) }
        }
        val modes = if (d.mode in MODES) MODES else MODES + d.mode
        Segmented(modes, modes.indexOf(d.mode), { onChange(d.copy(mode = modes[it])) }, Modifier.padding(vertical = 8.dp))
        if (d.mode == "DMR") field("Color code", d.colorCode, hint = "1") { d.copy(colorCode = it) }
        field("Town", d.city, hint = "Denver, CO") { d.copy(city = it) }
        val spot = d.lat.toDoubleOrNull()?.let { a -> d.lon.toDoubleOrNull()?.let { a to it } }
        Text(if (spot == null) "Location not set" else "Location ${d.lat}, ${d.lon}", fontSize = 14.sp, modifier = Modifier.padding(top = 10.dp),
            color = if (spot == null) HamColors.Amber else HamColors.Text)
        if (typing) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            field("Latitude", d.lat, Modifier.weight(1f), hint = "39.739") { d.copy(lat = it) }
            field("Longitude", d.lon, Modifier.weight(1f), hint = "-104.990") { d.copy(lon = it) }
        }
        PrimaryButton(if (spot == null) "Pick on map" else "Move the pin", onClick = { pinning = true })
        if (pinning) PinPicker(d.callsign.trim().uppercase().ifEmpty { "Repeater" } + " location", spot, mapCenter(), pinMap, onDismiss = { pinning = false }) { pinning = false; at(it, "") }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (d.city.isNotBlank()) OutlinedButton(onClick = { scope.launch { at(findTown(ctx, now.city), "Couldn't find that town. This needs internet.") } }) { Text("Middle of town") }
            OutlinedButton(onClick = { scope.launch { at(phoneLocation(ctx), "Phone location isn't available") } }) { Text("Where I am") }
            OutlinedButton(onClick = { at(mapCenter(), "Open the Map tab first") }) { Text("Middle of map") }
            if (!typing) OutlinedButton(onClick = { typing = true }) { Text("Type coordinates") }
        }
        field("Notes", d.notes) { d.copy(notes = it) }
    }
    Spacer(Modifier.height(10.dp))
    PrimaryButton("Save", onClick = onSave)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = onCancel) { Text("Cancel") }
        if (onDelete != null) TextButton(onClick = onDelete) { Text("Remove this repeater") }
    }
}

private fun signed(v: Double) = (if (v > 0) "+" else "") + trimMhz(v)
