package com.eastmanlabs.hamcompanion.packet

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.eastmanlabs.hamcompanion.aprs.ListenPrefs
import com.eastmanlabs.hamcompanion.radio.RadioModel
import com.eastmanlabs.hamcompanion.ui.AlertCard
import com.eastmanlabs.hamcompanion.ui.Group
import com.eastmanlabs.hamcompanion.ui.GroupLabel
import com.eastmanlabs.hamcompanion.ui.GroupRow
import com.eastmanlabs.hamcompanion.ui.MoreMenu
import com.eastmanlabs.hamcompanion.ui.PrimaryButton
import com.eastmanlabs.hamcompanion.ui.Segmented
import com.eastmanlabs.hamcompanion.ui.TextButton
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import com.eastmanlabs.hamcompanion.winlink.LogLine
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

private val QUICK = listOf("?", "BBS", "LB", "LM", "B")
private const val APRS_MHZ = 144.390
/** Widely used for packet in the US (ARRL band plan). */
private val PACKET_MHZ = listOf(145.01, 145.03, 145.05, 145.07, 145.09)
private fun mhz(v: Double) = String.format(Locale.US, "%.3f", v)
private tailrec fun Context.activity(): Activity? = when (this) { is Activity -> this; is ContextWrapper -> baseContext.activity(); else -> null }

/** Why calling now looks wrong, or null. [want] is the frequency saved with the route, if any. */
fun tuneProblem(radio: Double?, want: Double?, canRead: Boolean = true): String? = when {
    radio == null && !canRead -> want?.let { "This route is on ${mhz(it)} MHz, and the app doesn't know where this radio is. Tune it first, or check that the radio shows ${mhz(it)}." }
    radio != null && want != null && abs(radio - want) >= 0.0005 -> "Your radio is on ${mhz(radio)} MHz, but this route is on ${mhz(want)}. Tune the radio first?"
    radio != null && abs(radio - APRS_MHZ) < 0.0005 -> "Your radio is on ${mhz(radio)} MHz, the APRS frequency. Packet sessions don't belong there. Tap Tune at the top to go to the node's frequency."
    else -> null
}

fun statusText(s: PacketStatus): String = when (s.phase) {
    Phase.Off -> "Radio not connected"
    Phase.Opening -> "Connecting to the radio…"
    Phase.Listening -> "Radio connected · listening"
    Phase.Connecting -> "Calling ${s.remote}, try ${s.tries.coerceAtLeast(1)} of ${s.maxTries}"
    Phase.Connected -> "Connected to ${s.remote}" + if (s.waiting > 0) " · ${s.waiting} bytes to send" else ""
    Phase.Retrying -> "Connected to ${s.remote} · retrying ${s.tries.coerceAtLeast(1)}/${s.maxTries}"
    Phase.Disconnecting -> "Disconnecting from ${s.remote}…"
}

/** The session as text to send to someone, with the raw frames for finding faults. */
fun sessionText(lines: List<LogLine>, frames: List<String>): String {
    val f = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
    return "Packet session\n" + lines.joinToString("\n") { "${f.format(Date(it.at))} ${it.kind} ${it.text}" } +
        "\n\nRaw frames (> sent, < heard)\n" + frames.joinToString("\n")
}

/** Full-screen packet terminal. Opening it listens only; closing it hangs up and gives the radio back to APRS. */
@Composable
fun PacketDialog(listen: ListenPrefs, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val t = remember { Packet.terminal(ctx) }
    val prefs = remember { PacketPrefs(ctx) }
    val mini = listen.radioModel == RadioModel.Uv5rMini
    val rt950 = listen.radioModel == RadioModel.Rt950
    val noAprs = remember { rt950 && com.eastmanlabs.hamcompanion.radio.ferrite.hiramSelected(ctx) }
    val works = mini || rt950 && !noAprs || listen.radioModel == RadioModel.UvPro
    fun start() = t.open(com.eastmanlabs.hamcompanion.radio.Radio.aprsAddress(ctx))
    val need = listOfNotNull(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN.takeIf { mini })
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r -> if (r.values.all { it }) start() }
    fun open() {
        if (need.all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }) start()
        else ask.launch(need.toTypedArray())
    }
    DisposableEffect(Unit) {
        if (works) open()
        onDispose { if (ctx.activity()?.isChangingConfigurations != true) t.leave() }
    }
    var leaving by remember { mutableStateOf(false) }
    fun close() { if (t.status.value.inSession) leaving = true else onClose() }
    Dialog(onDismissRequest = ::close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().imePadding(), color = HamColors.Background) {
            if (works) PacketScreen(t, prefs, listen.callsign, onOpen = ::open, onClose = ::close)
            else Column(Modifier.padding(12.dp)) {
                Header(emptyList(), onClose)
                AlertCard(if (noAprs) com.eastmanlabs.hamcompanion.radio.ferrite.HIRAM_PACKET_TEXT
                    else "The packet terminal works with the UV-Pro, the RT-950 Pro on Ferrite or Hiram with APRS, and the UV-5R Mini on HRL firmware. Pick one on the Radio tab first.")
            }
        }
        if (leaving) AlertDialog(
            onDismissRequest = { leaving = false },
            title = { Text("End the session?") },
            text = { Text("Closing the terminal disconnects from ${t.status.value.remote}.") },
            confirmButton = { TextButton(onClick = { leaving = false; onClose() }) { Text("Disconnect and close") } },
            dismissButton = { TextButton(onClick = { leaving = false }) { Text("Stay") } },
        )
    }
}

@Composable
private fun Header(menu: List<Pair<String, () -> Unit>>, onClose: () -> Unit) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Close", tint = HamColors.Secondary) }
    Text("Packet terminal", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = HamColors.Text, modifier = Modifier.weight(1f))
    if (menu.isNotEmpty()) MoreMenu(menu)
}

@Composable
fun PacketScreen(t: PacketTerminal, prefs: PacketPrefs, myCall: String, onOpen: () -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val s by t.status.collectAsStateWithLifecycle()
    val lines by t.log.lines.collectAsStateWithLifecycle()
    val heard by t.heard.collectAsStateWithLifecycle()
    val frames by t.frames.collectAsStateWithLifecycle()
    val radioMhz by t.mhz.collectAsStateWithLifecycle()
    var set by remember { mutableStateOf(prefs.settings) }
    var routes by remember { mutableStateOf(prefs.routes) }
    var page by rememberSaveable { mutableStateOf(if (s.inSession) 1 else 0) }
    var to by rememberSaveable { mutableStateOf("") }
    var via by rememberSaveable { mutableStateOf("") }
    var want by rememberSaveable { mutableStateOf<Double?>(null) } // the picked route's frequency
    var problem by remember { mutableStateOf<String?>(null) }
    var tune by remember { mutableStateOf<String?>(null) }
    val tuning by t.tuning.collectAsStateWithLifecycle()
    val tuneNote by t.tuneNote.collectAsStateWithLifecycle()
    val askAdd by t.askAdd.collectAsStateWithLifecycle()
    var changing by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var past by remember { mutableStateOf(false) }

    val view = LocalView.current
    DisposableEffect(s.inSession) { view.keepScreenOn = s.inSession; onDispose { view.keepScreenOn = false } }
    // Someone may turn the knob while this is open.
    LaunchedEffect(s.phase) { while (s.phase == Phase.Listening) { delay(5_000); t.refreshFrequency() } }

    fun call() { problem = t.connect(myCall, to, via, set); if (problem == null) page = 1 }
    fun share() = ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
        .putExtra(Intent.EXTRA_TEXT, sessionText(lines, frames.takeLast(150))), "Share session"))

    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        Header(listOf("Share session" to ::share, "Past sessions" to { past = true }, "Settings" to { settings = true }), onClose)
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val dot = when (s.phase) { Phase.Connected -> HamColors.Green; Phase.Off, Phase.Listening -> HamColors.Secondary; else -> HamColors.Amber }
            Box(Modifier.size(9.dp).background(dot, CircleShape))
            Column(Modifier.weight(1f)) {
                Text(if (tuning) "Tuning the radio…" else statusText(s), color = HamColors.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                if (s.phase != Phase.Off && s.phase != Phase.Opening)
                    Text((radioMhz?.let { "Radio on ${mhz(it)} MHz" } ?: if (t.tunesFirst) "Tap Tune to set its frequency" else "Couldn't read the radio's frequency") + " · APRS paused", color = HamColors.Secondary, fontSize = 12.sp)
            }
            if (s.inSession) TextButton(onClick = { t.disconnect() }) { Text(if (s.phase == Phase.Connecting) "Stop" else "Disconnect") }
            else if (s.phase == Phase.Off) TextButton(onClick = onOpen) { Text("Try again") }
            if (s.phase == Phase.Listening || s.phase == Phase.Off && t.tunesFirst) TextButton(onClick = { changing = true }, enabled = !tuning) { Text("Tune") }
        }
        tuneNote?.let { AlertCard(it) }
        s.note?.let { AlertCard(it, color = if (it.startsWith("Disconnected from")) HamColors.Blue else HamColors.Amber) }
        Segmented(listOf("Connect", "Session", "Frames"), page, { page = it })
        when (page) {
            0 -> ConnectPage(Modifier.weight(1f), to, { to = it.uppercase(); want = null }, via, { via = it.uppercase() }, problem,
                canCall = s.phase == Phase.Listening && !tuning, tunesFirst = t.tunesFirst, routes, heard,
                onCall = { val why = tuneProblem(radioMhz, want, canRead = !t.tunesFirst); if (why == null) call() else tune = why },
                onSave = { problem = if (packetCall(to) == null) "Enter a callsign or node name, like KE6ONV-2." else if (packetVia(via) == null) "Via must be callsigns separated by commas, like N6BFG-1." else { saving = true; null } },
                onRoute = { to = it.to; via = it.via; want = it.mhz; problem = null },
                onDelete = { r -> routes = routes - r; prefs.routes = routes },
                onHeard = { to = it.call; via = it.via.joinToString(", "); want = null; problem = null })
            1 -> SessionPage(t, Modifier.weight(1f), s, lines)
            else -> FramesPage(Modifier.weight(1f), frames)
        }
    }

    tune?.let { why ->
        AlertDialog(onDismissRequest = { tune = null }, title = { Text("Check the frequency") }, text = { Text(why) },
            confirmButton = {
                val f = want
                if (f != null) TextButton(onClick = { tune = null; t.tune(f) }) { Text("Tune to ${mhz(f)}") }
                TextButton(onClick = { tune = null; call() }) { Text("Call anyway") }
            },
            dismissButton = { TextButton(onClick = { tune = null }) { Text("Cancel") } })
    }
    if (changing) FrequencyDialog(want, (routes.mapNotNull { it.mhz } + PACKET_MHZ).distinct().sorted(), t.howItTunes, onDismiss = { changing = false }) { changing = false; t.tune(it) }
    askAdd?.let { p ->
        AlertDialog(onDismissRequest = { t.answerAdd(false) }, title = { Text("Add ${mhz(p.hz / 1e6)} to the radio?") },
            text = { Text("No saved channel has this frequency. The app can add it as channel ${p.slot + 1} in group ${p.group + 1}, an empty one. It stays on the radio.") },
            confirmButton = { TextButton(onClick = { t.answerAdd(true) }) { Text("Add and tune") } },
            dismissButton = { TextButton(onClick = { t.answerAdd(false) }) { Text("Cancel") } })
    }
    if (settings) SettingsDialog(myCall, set, onDismiss = { settings = false }) { set = it; prefs.settings = it; settings = false }
    if (saving) SaveDialog(to, want ?: radioMhz, onDismiss = { saving = false }) { f, label ->
        val r = PacketRoute(packetCall(to)!!, packetVia(via)!!.joinToString(", "), f, label)
        routes = listOf(r) + routes.filterNot { it.to == r.to && it.via == r.via && it.mhz == r.mhz }; prefs.routes = routes
        want = f; saving = false
    }
    if (past) PastDialog(t) { past = false }
}

@Composable
private fun ConnectPage(
    modifier: Modifier, to: String, onTo: (String) -> Unit, via: String, onVia: (String) -> Unit, problem: String?, canCall: Boolean, tunesFirst: Boolean,
    routes: List<PacketRoute>, heard: List<HeardPacket>, onCall: () -> Unit, onSave: () -> Unit,
    onRoute: (PacketRoute) -> Unit, onDelete: (PacketRoute) -> Unit, onHeard: (HeardPacket) -> Unit,
) = LazyColumn(modifier.fillMaxWidth()) {
    val keys = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false)
    item {
        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(to, onTo, Modifier.weight(1f), label = { Text("Callsign or node") }, singleLine = true, keyboardOptions = keys)
            OutlinedTextField(via, onVia, Modifier.weight(1f), label = { Text("Via (optional)") }, singleLine = true, keyboardOptions = keys)
        }
        problem?.let { Text(it, color = HamColors.Amber, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp)) }
        Text("Tap Tune to put the radio on the node's frequency. Closing the terminal puts it back." + (if (tunesFirst) " Or open PACKET on the radio and press 1 there." else "") + " Connect transmits.", color = HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.padding(vertical = 6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            PrimaryButton("Connect", onCall, Modifier.weight(1f), enabled = canCall && to.isNotBlank())
            TextButton(onClick = onSave, enabled = to.isNotBlank()) { Text("Save route") }
        }
        if (routes.isNotEmpty()) GroupLabel("Saved routes")
    }
    item {
        if (routes.isNotEmpty()) Group { routes.forEachIndexed { i, r ->
            GroupRow(r.to + if (r.via.isEmpty()) "" else " via ${r.via}", listOfNotNull(r.mhz?.let { "${mhz(it)} MHz" }, r.label.ifBlank { null }).joinToString(" · ").ifEmpty { null },
                onClick = { onRoute(r) }, first = i == 0,
                trailing = { IconButton(onClick = { onDelete(r) }, Modifier.size(32.dp)) { Icon(Icons.Filled.Close, "Delete ${r.to}", tint = HamColors.Secondary, modifier = Modifier.size(16.dp)) } })
        } }
        GroupLabel("Heard on this frequency · ${heard.size}")
        if (heard.isEmpty()) Text("Nothing yet. Stations appear here as the radio hears them; tap one to fill in Connect.", color = HamColors.Secondary, fontSize = 13.sp)
    }
    items(heard, key = { it.call }) { h ->
        Group(Modifier.padding(bottom = 4.dp)) {
            GroupRow(h.call + if (h.via.isEmpty()) "" else " via ${h.via.joinToString(", ")}",
                "${SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(h.at))} · ${h.count}×" + if (h.text.isEmpty()) "" else " · ${h.text}", onClick = { onHeard(h) }, first = true)
        }
    }
}

@Composable
private fun SessionPage(t: PacketTerminal, modifier: Modifier, s: PacketStatus, lines: List<LogLine>) {
    val partial by t.partial.collectAsStateWithLifecycle()
    var text by rememberSaveable { mutableStateOf("") }
    val list = rememberLazyListState()
    val count = lines.size + if (partial.isEmpty()) 0 else 1
    // Follow new text unless the user scrolled up to read.
    var follow by remember { mutableStateOf(true) }
    val dragged by list.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(dragged) {
        if (dragged) follow = false
        else { snapshotFlow { list.isScrollInProgress }.first { !it }; follow = !list.canScrollForward }
    }
    val height by remember { derivedStateOf { list.layoutInfo.viewportSize.height } } // shrinks when the keyboard opens
    LaunchedEffect(count, follow, height) { if (follow && count > 0) list.scrollToItem(count - 1) }
    Column(modifier.fillMaxWidth()) {
        Box(Modifier.weight(1f).fillMaxWidth().padding(top = 6.dp).background(HamColors.Panel, RoundedCornerShape(10.dp)).padding(8.dp)) {
            if (count == 0) Text("Nothing yet. Connect to a node first.", color = HamColors.Secondary, fontSize = 13.sp)
            SelectionContainer { LazyColumn(Modifier.fillMaxSize(), state = list) {
                items(lines) { l -> Text(when (l.kind) { '>' -> "> ${l.text}"; '*' -> "* ${l.text}"; else -> l.text }, fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 16.sp,
                    color = when (l.kind) { '>' -> HamColors.Amber; '*' -> HamColors.Secondary; else -> HamColors.Text }) }
                if (partial.isNotEmpty()) item { Text(partial, fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 16.sp, color = HamColors.Text) }
            } }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            QUICK.forEach { q -> TextButton(onClick = { t.send(q) }, enabled = s.canType) { Text(q, fontFamily = FontFamily.Monospace) } }
        }
        Row(Modifier.padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(text, { text = it }, Modifier.weight(1f), placeholder = { Text("Type a line") }, maxLines = 4,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false))
            TextButton(onClick = { if (t.send(text)) text = "" }, enabled = s.canType) { Text("Send") }
        }
    }
}

@Composable
private fun FramesPage(modifier: Modifier, frames: List<String>) = LazyColumn(modifier.fillMaxWidth().padding(top = 6.dp)) {
    if (frames.isEmpty()) item { Text("Every packet heard (<) and sent (>) shows here, with its raw bytes.", color = HamColors.Secondary, fontSize = 13.sp) }
    items(frames.asReversed()) { Text(it, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 14.sp, color = HamColors.Text, modifier = Modifier.padding(bottom = 8.dp)) }
}

@Composable
private fun NumberField(label: String, value: String, onChange: (String) -> Unit) =
    OutlinedTextField(value, { onChange(it.filter(Char::isDigit).take(3)) }, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))

@Composable
private fun SettingsDialog(myCall: String, now: PacketSettings, onDismiss: () -> Unit, onSave: (PacketSettings) -> Unit) {
    var ssid by remember { mutableStateOf("${now.ssid}") }; var paclen by remember { mutableStateOf("${now.paclen}") }
    var maxframe by remember { mutableStateOf("${now.maxframe}") }; var retries by remember { mutableStateOf("${now.retries}") }
    val ctx = LocalContext.current
    val aprsSsid = remember { com.eastmanlabs.hamcompanion.aprs.ListenPrefs(ctx).aprsSsid }
    val (ok, problem) = checkSettings(ssid, paclen, maxframe, retries, aprsSsid)
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Terminal settings") },
        text = { Column {
            NumberField("SSID ($myCall-${ssid.ifEmpty { "?" }})", ssid) { ssid = it }
            NumberField("Packet length, 64 to 255 bytes", paclen) { paclen = it }
            NumberField("Frames at a time, 1 to 7", maxframe) { maxframe = it }
            NumberField("Tries before giving up", retries) { retries = it }
            Text(problem ?: "Used from the next connection.", color = if (problem == null) HamColors.Secondary else HamColors.Amber, fontSize = 12.sp)
        } },
        confirmButton = { TextButton(onClick = { ok?.let(onSave) }, enabled = ok != null) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

/** Picks the frequency. Tuning only listens. */
@Composable
private fun FrequencyDialog(start: Double?, known: List<Double>, how: String, onDismiss: () -> Unit, onTune: (Double) -> Unit) {
    var f by remember { mutableStateOf(start?.let(::mhz).orEmpty()) }
    val v = f.trim().toDoubleOrNull()?.takeIf { it in 136.0..520.0 }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Tune the radio") },
        text = { Column {
            OutlinedTextField(f, { f = it }, label = { Text("Frequency, MHz") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                known.forEach { k -> TextButton(onClick = { f = mhz(k) }) { Text(mhz(k)) } }
            }
            Text("$how Tuning never transmits.", color = HamColors.Secondary, fontSize = 12.sp)
        } },
        confirmButton = { TextButton(onClick = { v?.let(onTune) }, enabled = v != null) { Text("Tune") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

@Composable
private fun SaveDialog(to: String, startMhz: Double?, onDismiss: () -> Unit, onSave: (Double?, String) -> Unit) {
    var f by remember { mutableStateOf(startMhz?.let(::mhz).orEmpty()) }
    var label by remember { mutableStateOf("") }
    val v = f.trim().toDoubleOrNull()
    val ok = f.isBlank() || (v != null && v in 28.0..1300.0)
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Save ${to.trim()}") },
        text = { Column {
            OutlinedTextField(f, { f = it }, label = { Text("Frequency, MHz") }, singleLine = true, isError = !ok, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            OutlinedTextField(label, { label = it.take(40) }, label = { Text("Note (optional)") }, singleLine = true)
        } },
        confirmButton = { TextButton(onClick = { onSave(v, label.trim()) }, enabled = ok) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

@Composable
private fun PastDialog(t: PacketTerminal, onDismiss: () -> Unit) {
    val past = remember { t.log.past() }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Past sessions") },
        text = { LazyColumn { if (past.isEmpty()) item { Text("None yet.") }
            past.forEach { (title, ls) ->
                item { Text(title + ls.firstOrNull()?.let { " · " + SimpleDateFormat("MMM d HH:mm", Locale.US).format(Date(it.at)) }.orEmpty(), fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp)) }
                items(ls) { Text((if (it.kind == '<') "" else "${it.kind} ") + it.text, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 14.sp) }
            } } },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } })
}
