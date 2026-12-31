package com.eastmanlabs.hamcompanion.map

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Emergency
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.VectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.eastmanlabs.hamcompanion.geo.bearingCompass
import com.eastmanlabs.hamcompanion.geo.distanceMiles
import com.eastmanlabs.hamcompanion.ui.AlertCard
import com.eastmanlabs.hamcompanion.ui.Group
import com.eastmanlabs.hamcompanion.ui.GroupRow
import com.eastmanlabs.hamcompanion.ui.InfoButton
import com.eastmanlabs.hamcompanion.ui.LargeTitle
import com.eastmanlabs.hamcompanion.ui.PrimaryButton
import com.eastmanlabs.hamcompanion.ui.TextButton
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MAX_FILE = 2_000_000

/** The card on the map while the layer is on; it opens the list, where stations are added, imported and shared. */
@Composable
fun AresBar(state: AresStations, me: Spot?, center: () -> Spot?, modifier: Modifier = Modifier, pinMap: PinMap? = null, onOpen: (AresStation) -> Unit) {
    var list by remember { mutableStateOf(false) }
    val n = state.list.size
    StatusCard("ARES stations", Icons.Filled.Emergency, "", null, if (n == 0) "No ARES stations yet. Tap to add" else "$n ARES station${if (n == 1) "" else "s"}", false, if (n == 0) emptyList() else listOf("Tap to list, add or share" to HamColors.Blue), modifier,
        onTap = { list = true }, tapLabel = "List and add") {
        InfoButton("ARES stations", "Places where your Amateur Radio Emergency Service group has a station or sets one up: emergency operations centers, hospitals, shelters.\n\n" +
            "There's no public national list of these, so add your group's yourself, or import a file from someone in the group. Share the list to give it to the others.\n\nThey stay on this phone. Ask your group before sharing where stations are.")
    }
    if (list) AresList(state, me, center, pinMap, onDismiss = { list = false }) { list = false; onOpen(it) }
}

internal fun AresStation.how() = listOfNotNull(call.ifEmpty { null }, mhz?.let(::freqLabel), tone.ifEmpty { null }).joinToString(" · ")

@Composable
internal fun AresList(state: AresStations, me: Spot?, center: () -> Spot?, pinMap: PinMap?, onDismiss: () -> Unit, onOpen: (AresStation) -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var adding by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf("") }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            said = try {
                val (l, bad) = withContext(Dispatchers.IO) { readAresCsv(ctx.contentResolver.openInputStream(uri)!!.use { it.readNBytes(MAX_FILE) }.decodeToString()) }
                state.add(l)
                "${l.size} station${if (l.size == 1) "" else "s"} added." + if (bad > 0) " $bad row${if (bad == 1) "" else "s"} had no name or location." else ""
            } catch (e: CancellationException) { throw e } catch (e: Exception) { "Couldn't import: ${e.message}" }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri: Uri? ->
        if (uri != null) said = runCatching { ctx.contentResolver.openOutputStream(uri)!!.use { it.write(aresCsv(state.list).toByteArray()) } }.fold({ "Saved. Send that file to your group." }, { "Couldn't save: ${it.message}" })
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(HamColors.Background).safeDrawingPadding().padding(horizontal = 16.dp).verticalScroll(rememberScrollState())) {
            LargeTitle("ARES stations") { IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, "Close", tint = HamColors.Secondary) } }
            if (said.isNotEmpty()) AlertCard(said)
            if (state.list.isEmpty()) Text("Add the places your ARES group works from, or import a list from someone in the group.", color = HamColors.Secondary)
            else Group {
                val near = if (me == null) state.list else state.list.sortedBy { distanceMiles(me.first, me.second, it.lat, it.lon) }
                near.forEachIndexed { i, s -> GroupRow(s.name, listOfNotNull(s.place, s.how().ifEmpty { null }, me?.let { distanceLabel(distanceMiles(it.first, it.second, s.lat, s.lon), bearingCompass(it.first, it.second, s.lat, s.lon)) }).joinToString(" · "), onClick = { onOpen(s) }, first = i == 0) }
            }
            PrimaryButton("Add a station", onClick = { adding = true }, modifier = Modifier.padding(top = 12.dp))
            Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { open.launch(arrayOf("text/*", "application/csv", "application/vnd.ms-excel", "application/octet-stream")) }) { Text("Import a file") }
                TextButton(enabled = state.list.isNotEmpty(), onClick = { save.launch("ares-stations.csv") }) { Text("Save to share") }
            }
        }
    }
    if (adding) AresSheet(null, center, pinMap, onDismiss = { adding = false }, onDelete = null) { state.save(it); adding = false; said = "${it.name} added." }
}

@Composable
internal fun AresSheet(old: AresStation?, center: () -> Spot?, pinMap: PinMap?, onDismiss: () -> Unit, onDelete: (() -> Unit)?, onSave: (AresStation) -> Unit) {
    var name by remember { mutableStateOf(old?.name.orEmpty()) }; var place by remember { mutableStateOf(old?.place ?: ARES_PLACES[0]) }
    var at by remember { mutableStateOf(old?.let { it.lat to it.lon }) }; var group by remember { mutableStateOf(old?.group.orEmpty()) }
    var call by remember { mutableStateOf(old?.call.orEmpty()) }; var mhz by remember { mutableStateOf(old?.mhz?.let { freqLabel(it).removeSuffix(" MHz") }.orEmpty()) }
    var tone by remember { mutableStateOf(old?.tone.orEmpty()) }; var note by remember { mutableStateOf(old?.note.orEmpty()) }
    var pinning by remember { mutableStateOf(false) }
    val mhzOk = mhz.isBlank() || mhz.toDoubleOrNull()?.let { it in 0.1..3000.0 } == true
    val spot = at
    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (old == null) "Add an ARES station" else "Change this station") },
        confirmButton = { TextButton(enabled = name.isNotBlank() && spot != null && mhzOk, onClick = { spot?.let { (la, lo) -> onSave(AresStation(name.trim(), place, la, lo, group.trim(), call.trim(), mhz.toDoubleOrNull(), tone.trim(), note.trim())) } }) { Text("Save") } },
        dismissButton = { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { onDelete?.let { TextButton(onClick = it) { Text("Delete", color = HamColors.Red) } }; TextButton(onClick = onDismiss) { Text("Cancel") } } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(name, { name = it.take(60) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Name") }, placeholder = { Text("County EOC") })
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { ARES_PLACES.forEach { p -> FilterChip(p == place, { place = p }, label = { Text(p) }) } }
                TextButton(onClick = { pinning = true }) { Text(if (spot == null) "Pick the place on the map" else "Place set. Tap to move it") }
                OutlinedTextField(call, { v -> call = v.uppercase().filter { it.isLetterOrDigit() || it == '-' || it == '/' }.take(14) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Callsign (optional)") },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(mhz, { v -> mhz = v.filter { it.isDigit() || it == '.' }.take(10) }, Modifier.weight(1f), singleLine = true, label = { Text("MHz") }, isError = !mhzOk, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    OutlinedTextField(tone, { tone = it.take(20) }, Modifier.weight(1f), singleLine = true, label = { Text("Tone") })
                }
                OutlinedTextField(group, { group = it.take(60) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Group (optional)") })
                OutlinedTextField(note, { note = it.take(300) }, Modifier.fillMaxWidth(), label = { Text("Note (optional)") })
            }
        })
    if (pinning) PinPicker(name.ifBlank { "ARES station" }, spot, center(), pinMap, onDismiss = { pinning = false }) { at = it; pinning = false }
}

@Composable
internal fun AresCard(s: AresStation, me: Spot?, onWinlink: (String) -> Unit, onEdit: () -> Unit) = Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
    Text(s.name, Modifier.padding(end = 40.dp), color = HamColors.Text, fontWeight = FontWeight.Bold, fontSize = 20.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Text(listOfNotNull(s.place, s.group.ifEmpty { null }, me?.let { distanceLabel(distanceMiles(it.first, it.second, s.lat, s.lon), bearingCompass(it.first, it.second, s.lat, s.lon)) }).joinToString(" · "), color = HamColors.Secondary, fontSize = 13.sp)
    s.how().ifEmpty { null }?.let { Text(it, color = HamColors.Text, fontSize = 16.sp, modifier = Modifier.padding(top = 4.dp)) }
    if (s.note.isNotEmpty()) Text(s.note, color = HamColors.Secondary, fontSize = 13.sp, maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (s.call.isNotEmpty()) ActionButton("Winlink email", Icons.Filled.Email) { onWinlink(s.call) }
        ActionButton("Change", Icons.Filled.Edit, onClick = onEdit)
    }
}

/** A star of life on a rounded square, apart from the round station badges. */
internal fun aresBitmap(star: VectorPainter, fill: Color, edge: Color, density: Density): Bitmap = mapPicture(26f, density) {
    drawRoundRect(edge, Offset(0.5f, 0.5f), Size(25f, 25f), CornerRadius(7f)); drawRoundRect(Color.White, Offset(2f, 2f), Size(22f, 22f), CornerRadius(6f)); drawRoundRect(fill, Offset(3.5f, 3.5f), Size(19f, 19f), CornerRadius(5f))
    val s = size.width / 26; val g = s * 15f
    scale(1 / s, Offset.Zero) { translate(13 * s - g / 2, 13 * s - g / 2) { with(star) { draw(Size(g, g), colorFilter = ColorFilter.tint(onBadge(fill))) } } }
}
