package com.eastmanlabs.hamcompanion.staging

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Slider
import com.eastmanlabs.hamcompanion.station.Band
import com.eastmanlabs.hamcompanion.station.defaultName
import com.eastmanlabs.hamcompanion.station.gmrsTransmit
import com.eastmanlabs.hamcompanion.station.gmrsTxAsked
import com.eastmanlabs.hamcompanion.station.isGmrs
import com.eastmanlabs.hamcompanion.station.withGmrsTransmit
import kotlinx.coroutines.launch
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.zIndex
import com.eastmanlabs.hamcompanion.ui.Tag
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import com.eastmanlabs.hamcompanion.ui.OutlinedButton
import com.eastmanlabs.hamcompanion.aprs.ListenPrefs
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import com.eastmanlabs.hamcompanion.ui.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.eastmanlabs.hamcompanion.export.ExportResult
import com.eastmanlabs.hamcompanion.map.freqLabel
import com.eastmanlabs.hamcompanion.map.offsetLabel
import com.eastmanlabs.hamcompanion.map.toneLabel
import com.eastmanlabs.hamcompanion.station.UV_PRO_NAME_MAX
import com.eastmanlabs.hamcompanion.ui.HamCard
import com.eastmanlabs.hamcompanion.ui.SectionLabel
import com.eastmanlabs.hamcompanion.ui.InfoButton
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")

@Composable
fun RadioScreen(
    vm: StagingViewModel, prog: RadioProgramViewModel, prefs: ListenPrefs,
    queries: com.eastmanlabs.hamcompanion.station.StationQueries, mapCenter: () -> Pair<Double, Double>?, gear: @Composable () -> Unit = {}, location: () -> Pair<Double, Double>?,
) {
    val myPresets by prog.presets.collectAsStateWithLifecycle()
    var adding by remember { mutableStateOf(false) }
    val rows by vm.items.collectAsStateWithLifecycle()
    val selected by prog.selectedStaged.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    var refused by remember { mutableStateOf<List<String>?>(null) }
    var pending by remember { mutableStateOf<String?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        val csv = pending ?: return@rememberLauncherForActivityResult
        pending = null
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching { ctx.contentResolver.openOutputStream(uri)!!.use { it.write(csv.toByteArray()) } }
            .onSuccess { Toast.makeText(ctx, "Saved", Toast.LENGTH_SHORT).show() }
            .onFailure { Toast.makeText(ctx, "Couldn't save: ${it.message}", Toast.LENGTH_LONG).show() }
    }
    val saveYaml = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/yaml")) { uri ->
        val text = pending ?: return@rememberLauncherForActivityResult
        pending = null
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching { ctx.contentResolver.openOutputStream(uri)!!.use { it.write(text.toByteArray()) } }
            .onSuccess { Toast.makeText(ctx, "Saved. Open it in RadioFoundry's codeplug editor (Import → qdmr YAML).", Toast.LENGTH_LONG).show() }
            .onFailure { Toast.makeText(ctx, "Couldn't save: ${it.message}", Toast.LENGTH_LONG).show() }
    }
    fun export(result: ExportResult, prefix: String) = when (result) {
        is ExportResult.Refused -> refused = result.reasons
        is ExportResult.Ok -> { pending = result.csv
            if (prefix == "radiofoundry") saveYaml.launch("$prefix-${LocalDateTime.now().format(STAMP)}.yaml")
            else save.launch("$prefix-${LocalDateTime.now().format(STAMP)}.csv") }
    }
    var askDmrId by remember { mutableStateOf(false) }

    val snap by prog.snapshot.collectAsStateWithLifecycle()
    val group by prog.selectedGroup.collectAsStateWithLifecycle()
    val placedAt by prog.placedAt.collectAsStateWithLifecycle()
    var renaming by remember { mutableStateOf<Int?>(null) }
    var picked by remember { mutableStateOf(setOf<String>()) }
    var confirmClear by remember { mutableStateOf(false) }
    val seen = mutableMapOf<String, Int>()
    val keys = rows.map { r -> val n = seen.merge(r.channel.station.id, 1, Int::plus)!!; "${r.channel.station.id}#$n" }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        item {
            com.eastmanlabs.hamcompanion.ui.LargeTitle("Radio") { TextButton(onClick = { adding = true }) { Text("+ Add channels", color = HamColors.AccentText, fontWeight = FontWeight.SemiBold) }; gear() }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SectionLabel("To add · ${rows.size}", Modifier.weight(1f), top = 0.dp)
                InfoButton("To add", "Stations waiting to go on the radio. Add them from the map or + Add channels.\n\n" +
                    "• Fill group puts them in the group's empty channels, in this order.\n" +
                    "• Or tap a station, then a channel below.\n" +
                    "• Tick boxes to add or delete several at once.\n• Drag ≡ to reorder. Tap a name to rename.")
                if (rows.isNotEmpty()) TextButton(onClick = { confirmClear = true }) { Text("Clear") }
                val pickedIdx = keys.indices.filter { keys[it] in picked }.toSet()
                if (pickedIdx.isNotEmpty()) {
                    Button(onClick = { prog.fillGroup(group, only = pickedIdx); picked = emptySet() }, enabled = snap != null) { Text("Add ${pickedIdx.size}") }
                    OutlinedButton(onClick = { pickedIdx.sortedDescending().forEach(vm::remove); prog.selectedStaged.value = null; picked = emptySet() }) { Text("Delete") }
                } else if (rows.isNotEmpty()) Button(onClick = { prog.fillGroup(group) }, enabled = snap != null) { Text("Fill group ${group + 1}") }
            }
            if (rows.isNotEmpty() && snap == null) Text("Read the radio below first", color = HamColors.Secondary, fontSize = 12.sp)
        }
        // One scrolling box so a long To add list doesn't push the radio section off screen.
        if (rows.isNotEmpty()) item {
            Column(Modifier.fillMaxWidth().heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
                rows.zip(keys).forEachIndexed { i, (r, k) ->
                    androidx.compose.runtime.key(k) {
                        StagedRowView(r, i, rows.size, vm, prog, prog.plan?.blocker(r.channel), placedAt[r.channel], selected == i, onRename = { renaming = i },
                            checked = k in picked, onCheck = { picked = if (it) picked + k else picked - k })
                    }
                }
            }
        }
        if (rows.isNotEmpty()) item {
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                Text("Export:", color = HamColors.Secondary, fontSize = 12.sp)
                TextButton(onClick = { export(vm.exportUvPro(), "uvpro") }) { Text("UV-Pro") }
                TextButton(onClick = { export(vm.exportDm32(), "dm32") }) { Text("DM-32") }
                TextButton(onClick = { askDmrId = true }) { Text("RadioFoundry") }
            }
        }
        radioSection(prog, prefs)
    }
    if (askDmrId) {
        val listen = remember { com.eastmanlabs.hamcompanion.aprs.ListenPrefs(ctx) }
        var id by remember { mutableStateOf(listen.dmrId.takeIf { it > 0 }?.toString().orEmpty()) }
        AlertDialog(
            onDismissRequest = { askDmrId = false },
            title = { Text("RadioFoundry export (DM-32UV)") },
            text = { Column {
                Text("Saves a qdmr YAML codeplug for RadioFoundry's codeplug editor. One DMR channel per talkgroup. Check it in the editor before writing to the radio.", fontSize = 13.sp)
                androidx.compose.material3.OutlinedTextField(id, { v -> id = v.filter(Char::isDigit).take(8) }, label = { Text("Your DMR ID (radioid.net)") },
                    singleLine = true, keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                    modifier = Modifier.padding(top = 8.dp))
            } },
            confirmButton = { TextButton(onClick = {
                val n = id.toIntOrNull()
                if (n != null) listen.dmrId = n
                askDmrId = false
                export(vm.exportRadioFoundry(n, listen.callsign.ifEmpty { null }), "radiofoundry")
            }) { Text("Export") } },
            dismissButton = { TextButton(onClick = { askDmrId = false }) { Text("Cancel") } },
        )
    }
    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text("Clear To add?") },
        text = { Text("Remove all waiting channels and their unwritten placements? Saved radio channels stay unchanged.") },
        confirmButton = { TextButton(onClick = { prog.clearStaged(); picked = emptySet(); confirmClear = false }) { Text("Clear") } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
    )
    val storageError by vm.storageError.collectAsStateWithLifecycle()
    storageError?.let { error ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Channel list storage") },
            text = { Text(error) },
            confirmButton = { TextButton(onClick = vm::retryStorage) { Text("Retry") } },
        )
    }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var imported by remember { mutableStateOf<Pair<String, PresetImport>?>(null) } // file name, channels
    var importError by remember { mutableStateOf<String?>(null) }
    val pickPreset = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val bytes = ctx.contentResolver.openInputStream(uri)!!.use { it.readNBytes(PRESET_FILE_MAX + 1) }
                    require(bytes.size <= PRESET_FILE_MAX) { "This file is too big to be a channel list." }
                    fileName(ctx, uri) to parsePresetFile(String(bytes))
                }
            }.onSuccess { imported = it }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; importError = it.message ?: "Couldn't read this file." }
        }
    }
    if (adding) AddChannelsDialog(queries, location, mapCenter, myPresets, prog::deletePreset, room = prog.room(group), onImport = { pickPreset.launch(arrayOf("*/*")) }, onAdd = { list ->
        vm.addAll(list); adding = false
        Toast.makeText(ctx, if (list.isEmpty()) "Nothing found — try a bigger range" else "Added ${list.size} to the list", Toast.LENGTH_SHORT).show()
    }, onDismiss = { adding = false })
    imported?.let { (file, from) ->
        NameDialog("Import preset", file, PRESET_NAME_MAX, from.summary, confirm = "Save", upper = false,
            warn = { n -> "Replaces your preset with this name.".takeIf { myPresets.any { it.name.equals(n.trim(), ignoreCase = true) } } },
            onDone = { n -> prog.importPreset(n, from); imported = null }, onDismiss = { imported = null })
    }
    importError?.let { error ->
        AlertDialog(
            onDismissRequest = { importError = null },
            title = { Text("Couldn't import") },
            text = { Text(error) },
            confirmButton = { TextButton(onClick = { importError = null }) { Text("OK") } },
        )
    }
    renaming?.let { i -> rows.getOrNull(i)?.let { RenameDialog(it, prog.plan?.blocker(it.channel), prog.plan != null, onDone = { n, gmrsTx -> vm.rename(i, n); vm.setGmrsTransmit(i, gmrsTx); renaming = null }, onDismiss = { renaming = null }) } }
    refused?.let { reasons ->
        AlertDialog(
            onDismissRequest = { refused = null },
            confirmButton = { TextButton(onClick = { refused = null }) { Text("OK") } },
            title = { Text("Can't export yet") },
            text = { Text(reasons.joinToString("\n") { "• $it" }) },
        )
    }
}

private val RowShape = androidx.compose.foundation.shape.RoundedCornerShape(10.dp)

private const val PRESET_FILE_MAX = 2_000_000

/** The picked file's name without its extension, as a preset name to start from. */
private fun fileName(ctx: android.content.Context, uri: android.net.Uri): String =
    runCatching {
        ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull().orEmpty().substringBeforeLast('.').filter { it.code in 32..126 }.take(PRESET_NAME_MAX).trim()

private fun hiddenRange(c: com.eastmanlabs.hamcompanion.export.Channel, note: String) =
    note.startsWith("Out of ") && com.eastmanlabs.hamcompanion.station.bandOf(c.station.outputMhz) != com.eastmanlabs.hamcompanion.station.Band.Hf

/** What to warn about on a listed channel; once a radio is read, its range replaces the UV-Pro's. Range is only mentioned for HF; for the rest, placing the channel says so. */
internal fun channelNotes(r: StagedRow, blocker: String?, radioRead: Boolean): List<String> =
    (listOfNotNull(blocker) + r.problems.filterNot { it == "Digital mode (AM)" || radioRead && it.startsWith("Out of ") || blocker != null && it.startsWith("Digital") })
        .distinct().filterNot { hiddenRange(r.channel, it) }

/** One line per station: drag handle, name (tap to rename), frequency, tags, remove. */
@Composable
private fun StagedRowView(
    r: StagedRow, i: Int, count: Int, vm: StagingViewModel, prog: RadioProgramViewModel,
    blocker: String?, placed: Pair<Int, Int>?, selected: Boolean, onRename: () -> Unit,
    checked: Boolean, onCheck: (Boolean) -> Unit,
) {
    val s = r.channel.station
    val index by rememberUpdatedState(i)
    val size by rememberUpdatedState(count)
    var drag by remember { mutableFloatStateOf(0f) }
    var rowPx by remember { mutableIntStateOf(1) }
    val issues = channelNotes(r, blocker, prog.plan != null)
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp).onSizeChanged { rowPx = it.height.coerceAtLeast(1) }
            .zIndex(if (drag != 0f) 1f else 0f).graphicsLayer { translationY = drag }
            .background(if (selected) HamColors.Raised else HamColors.Panel, RowShape)
            .border(1.dp, if (selected) HamColors.Green else HamColors.Border, RowShape)
            .clickable(enabled = blocker == null || hiddenRange(r.channel, blocker)) { prog.selectStaged(i) }
            .padding(end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.DragHandle, "Drag to reorder", tint = HamColors.Secondary,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 10.dp).pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragStart = { prog.selectedStaged.value = null },
                    onDragEnd = { drag = 0f }, onDragCancel = { drag = 0f },
                ) { change, dy ->
                    change.consume()
                    drag += dy
                    if (drag > rowPx * 0.6f && index < size - 1) { vm.move(index, index + 1); drag -= rowPx }
                    else if (drag < -rowPx * 0.6f && index > 0) { vm.move(index, index - 1); drag += rowPx }
                }
            })
        androidx.compose.material3.Checkbox(checked, onCheck, Modifier.size(32.dp))
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(r.channel.name.ifEmpty { "(no name)" }, fontWeight = FontWeight.Bold, fontSize = 15.sp,
                    color = if (r.clash || r.channel.name.length > UV_PRO_NAME_MAX) HamColors.Amber else HamColors.Text,
                    modifier = Modifier.clickable(onClick = onRename))
                Text("${freqLabel(s.outputMhz)} ${offsetLabel(s)} ${toneLabel(s.txTone)}", color = HamColors.Secondary, fontSize = 12.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                placed?.let { (g, slot) -> Tag("→ ${g + 1}·${slot + 1}", HamColors.Green) }
            }
            if (s.isGmrs) Text(if (s.gmrsTransmit) "GMRS, can transmit" else "GMRS, receive only", color = HamColors.Secondary, fontSize = 11.sp)
            if (issues.isNotEmpty() || r.clash) Text(
                (listOfNotNull("same name as another channel".takeIf { r.clash }) + issues).joinToString(" · "),
                color = HamColors.Amber, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = { vm.remove(i); prog.selectedStaged.value = null }, Modifier.size(36.dp)) {
            Icon(Icons.Filled.Close, "Remove", tint = HamColors.Secondary)
        }
    }
}

@Composable
private fun RenameDialog(r: StagedRow, blocker: String?, radioRead: Boolean, onDone: (String, Boolean) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(r.channel.name) }
    val s = r.channel.station
    var gmrsTx by remember { mutableStateOf(s.gmrsTxAsked) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Channel name") },
        text = {
            Column {
                OutlinedTextField(
                    value = name, onValueChange = { name = it.uppercase().filterNot(Char::isWhitespace) }, singleLine = true,
                    isError = name.length > UV_PRO_NAME_MAX,
                    supportingText = { Text("${name.length}/$UV_PRO_NAME_MAX") },
                )
                Text("${s.callsign ?: ""} · ${freqLabel(s.outputMhz)} ${offsetLabel(s)} · ${toneLabel(s.txTone)}", fontSize = 13.sp)
                s.city?.let { Text(it, color = HamColors.Secondary, fontSize = 12.sp) }
                channelNotes(r, blocker, radioRead).forEach { Text(it, color = HamColors.Amber, fontSize = 12.sp) }
                if (s.isGmrs) GmrsTransmitSwitch(gmrsTx) { gmrsTx = it }
            }
        },
        confirmButton = { TextButton(onClick = { onDone(name, gmrsTx) }, enabled = name.isNotBlank() && name.length <= UV_PRO_NAME_MAX) { Text("Done") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Off unless the user turns it on: these radios aren't certified for GMRS. */
@Composable
internal fun GmrsTransmitSwitch(on: Boolean, onChange: (Boolean) -> Unit) = Column(Modifier.fillMaxWidth()) {
    Row(Modifier.fillMaxWidth().toggleable(on, role = androidx.compose.ui.semantics.Role.Switch, onValueChange = onChange), verticalAlignment = Alignment.CenterVertically) {
        Text("Transmit on GMRS", fontSize = 14.sp, modifier = Modifier.weight(1f))
        androidx.compose.material3.Switch(on, null)
    }
    Text(if (on) "The FCC requires a GMRS license and a GMRS certified radio. Ham radios aren't certified. Channels 8 to 14 stay receive only (half a watt limit)."
        else "Off: GMRS channels are receive only.", color = if (on) HamColors.Amber else HamColors.Secondary, fontSize = 12.sp)
}

@Composable
private fun SetRow(p: PresetSet, onAdd: (List<com.eastmanlabs.hamcompanion.export.Channel>) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
        Text(p.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        Text(p.about, color = HamColors.Secondary, fontSize = 12.sp)
    }
    TextButton(onClick = { onAdd(p.channels) }) { Text("Add ${p.channels.size}") }
}

/** Repeaters near you by band and range, or a preset channel set (MURS, NOAA, marine...). */
@Composable
internal fun AddChannelsDialog(
    queries: com.eastmanlabs.hamcompanion.station.StationQueries, location: () -> Pair<Double, Double>?,
    mapCenter: () -> Pair<Double, Double>? = { null }, myPresets: List<PresetSet> = emptyList(), onDeletePreset: (String) -> Unit = {}, room: ZoneRoom = ZoneRoom("This radio", zoneMax(com.eastmanlabs.hamcompanion.radio.RadioModel.Rt950), null), onImport: () -> Unit = {},
    pinMap: com.eastmanlabs.hamcompanion.map.PinMap? = null, onAdd: (List<com.eastmanlabs.hamcompanion.export.Channel>) -> Unit, onDismiss: () -> Unit,
) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var gmrsTx by remember { mutableStateOf(false) }
    // Off leaves each channel as it is, so a saved preset keeps its own choice.
    val add = { list: List<com.eastmanlabs.hamcompanion.export.Channel> -> onAdd(if (gmrsTx) list.map { it.copy(station = it.station.withGmrsTransmit(true)) } else list) }
    var two by remember { mutableStateOf(true) }
    var seventy by remember { mutableStateOf(true) }
    var oneTwentyFive by remember { mutableStateOf(false) }
    var miles by remember { mutableFloatStateOf(25f) }
    var max by remember { mutableFloatStateOf(15f) }
    var repeaters by remember { mutableStateOf(true) }
    var gmrs by remember { mutableStateOf(false) }
    var winlink by remember { mutableStateOf(false) }
    var airports by remember { mutableStateOf(false) }
    var dmr by remember { mutableStateOf(false) }
    var bbs by remember { mutableStateOf(false) }
    val me = remember { location() }
    val center = remember { mapCenter() }
    var aroundMap by remember { mutableStateOf(me == null && center != null) }
    var pin by remember { mutableStateOf<Pair<Double, Double>?>(null) } // set = search around the pin instead
    var pinning by remember { mutableStateOf(false) }
    val here = pin ?: if (aroundMap) center else me
    if (pinning) com.eastmanlabs.hamcompanion.map.PinPicker("Find stations near", pin, here ?: center, pinMap, onDismiss = { pinning = false }) { pin = it; pinning = false }
    var deleting by remember { mutableStateOf<String?>(null) }
    deleting?.let { name ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete preset $name?") },
            text = { Text("Radios you already put it on keep their channels.") },
            confirmButton = { TextButton(onClick = { onDeletePreset(name); deleting = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
    var error by remember { mutableStateOf<String?>(null) }
    var searching by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add channels") },
        text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
                SectionLabel("Stations near", top = 0.dp)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = pin == null && !aroundMap, onClick = { pin = null; aroundMap = false }, label = { Text("My location") })
                    FilterChip(selected = pin == null && aroundMap, onClick = { pin = null; aroundMap = true }, label = { Text("Center of map") }, enabled = center != null)
                    FilterChip(selected = pin != null, onClick = { pinning = true }, label = { Text(if (pin == null) "Pin on map" else "Move the pin") })
                }
                when {
                    here == null -> Text("Open the Map tab once to get your location, or drop a pin", color = HamColors.Amber, fontSize = 13.sp)
                    (pin != null || aroundMap) && me != null -> Text("${if (pin != null) "The pin" else "Map center"} is ${com.eastmanlabs.hamcompanion.map.distanceLabel(
                        com.eastmanlabs.hamcompanion.geo.distanceMiles(me.first, me.second, here.first, here.second),
                        com.eastmanlabs.hamcompanion.geo.bearingCompass(me.first, me.second, here.first, here.second))} of you.${if (pin == null) " Move the map to change it." else ""}",
                        color = HamColors.Secondary, fontSize = 12.sp)
                    pin == null && center == null -> Text("To use another place, drop a pin on the map", color = HamColors.Secondary, fontSize = 12.sp)
                }
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = repeaters, onClick = { repeaters = !repeaters }, label = { Text("Repeaters") })
                    FilterChip(selected = gmrs, onClick = { gmrs = !gmrs }, label = { Text("GMRS repeaters") })
                    FilterChip(selected = winlink, onClick = { winlink = !winlink }, label = { Text("Winlink") })
                    FilterChip(selected = dmr, onClick = { dmr = !dmr }, label = { Text("DMR") })
                    FilterChip(selected = bbs, onClick = { bbs = !bbs }, label = { Text("Packet BBS") })
                    FilterChip(selected = airports, onClick = { airports = !airports }, label = { Text("Airports") })
                }
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = two, onClick = { two = !two }, label = { Text("2 m") })
                    FilterChip(selected = oneTwentyFive, onClick = { oneTwentyFive = !oneTwentyFive }, label = { Text("1.25 m") })
                    FilterChip(selected = seventy, onClick = { seventy = !seventy }, label = { Text("70 cm") })
                }
                if (gmrs) GmrsTransmitSwitch(gmrsTx) { gmrsTx = it }
                Text("Within ${miles.toInt()} miles", fontSize = 13.sp)
                Slider(miles, { miles = it }, valueRange = 5f..100f)
                Text("Up to ${max.toInt()}, nearest first", fontSize = 13.sp)
                Slider(max, { max = it }, valueRange = 1f..room.holds.toFloat())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (room.free == null) "${room.label}: up to ${room.holds} channels in one ${if (room.holds == com.eastmanlabs.hamcompanion.radio.ferrite.FE_ZONE_MAX) "zone" else "group"}"
                        else "${room.label} holds ${room.holds} · room for ${room.free} more", color = HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    val most = room.free ?: room.holds
                    if (most > 0) TextButton(onClick = { max = most.toFloat() }) { Text("Use $most") }
                }
                val kinds = buildSet {
                    if (repeaters) add(com.eastmanlabs.hamcompanion.station.StationKind.Repeater)
                    if (gmrs) add(com.eastmanlabs.hamcompanion.station.StationKind.Gmrs)
                    if (winlink) add(com.eastmanlabs.hamcompanion.station.StationKind.WinlinkGateway)
                    if (airports) add(com.eastmanlabs.hamcompanion.station.StationKind.Airport)
                    if (dmr) add(com.eastmanlabs.hamcompanion.station.StationKind.Dmr)
                    if (bbs) add(com.eastmanlabs.hamcompanion.station.StationKind.PacketBbs)
                }
                error?.let { Text(it, color = HamColors.Amber, fontSize = 13.sp) }
                Button(enabled = !searching && here != null && kinds.isNotEmpty() && (two || seventy || oneTwentyFive || (kinds - com.eastmanlabs.hamcompanion.station.StationKind.Gmrs - com.eastmanlabs.hamcompanion.station.StationKind.Airport).isEmpty()),
                    modifier = Modifier.fillMaxWidth(), onClick = {
                    val (lat, lon) = here ?: return@Button
                    val bands = buildSet { if (two) add(Band.TwoMeter); if (oneTwentyFive) add(Band.OneTwentyFive); if (seventy) add(Band.SeventyCm) }
                    searching = true
                    error = null
                    scope.launch {
                        try {
                            add(stationsNear(queries, lat, lon, miles.toDouble(), kinds, bands, max.toInt())
                                .map { com.eastmanlabs.hamcompanion.export.Channel(defaultName(it), it) })
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (e: Exception) { error = "Couldn't load nearby stations. Please try again." }
                        finally { searching = false }
                    }
                }) { Text("Add nearby") }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionLabel("Your presets", Modifier.weight(1f))
                    TextButton(onClick = onImport) { Text("Import a CSV") }
                }
                myPresets.forEach { p ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(p.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Text(p.about, color = HamColors.Secondary, fontSize = 12.sp)
                        }
                        TextButton(onClick = { deleting = p.name }) { Text("Delete") }
                        TextButton(onClick = { add(p.channels) }) { Text("Add ${p.channels.size}") }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionLabel("Channel sets", Modifier.weight(1f))
                    TextButton(onClick = { add(PRESETS.flatMap { it.channels }) }) { Text("Add all ${PRESETS.sumOf { it.channels.size }}") }
                }
                PRESETS.forEach { p ->
                    SetRow(p, add)
                    if (p.channels.any { it.station.isGmrs }) GmrsTransmitSwitch(gmrsTx) { gmrsTx = it }
                }
                SectionLabel("AM, only on some radios")
                AM_PRESETS.forEach { SetRow(it, onAdd) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
