package com.eastmanlabs.hamcompanion.staging

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import com.eastmanlabs.hamcompanion.ui.OutlinedButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.eastmanlabs.hamcompanion.aprs.ListenPrefs
import com.eastmanlabs.hamcompanion.map.freqLabel
import com.eastmanlabs.hamcompanion.radio.RfChannel
import com.eastmanlabs.hamcompanion.radio.RadioChannel
import com.eastmanlabs.hamcompanion.ui.HamCard
import androidx.compose.foundation.background
import com.eastmanlabs.hamcompanion.ui.Tag
import com.eastmanlabs.hamcompanion.ui.SectionLabel
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.foundation.selection.selectable
import com.eastmanlabs.hamcompanion.radio.RadioModel
import com.eastmanlabs.hamcompanion.radio.SavedRadio
import com.eastmanlabs.hamcompanion.radio.SavedRadios
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size

private fun label(c: RadioChannel): String {
    if (c.isEmpty) return "— empty —"
    val tx = if (c.txHz != c.rxHz && c.txHz != 0L) "  TX ${freqLabel(c.txHz / 1e6)}" else ""
    return "${c.nameText.ifEmpty { "(no name)" }}  ${freqLabel(c.rxHz / 1e6)}$tx${if (c.txDisabled) " · RX only" else ""}${if (c.digitalText.isNotEmpty()) "\n${c.digitalText}" else ""}"
}

/** "+5 · 118.8" style offset and transmit tone for a channel on the radio. */
internal fun offsetTone(c: RadioChannel): String {
    val off = if (c.txHz == 0L || c.txHz == c.rxHz) "" else "%+.${if ((c.txHz - c.rxHz) % 100_000 == 0L) 1 else 3}f".format(Locale.US, (c.txHz - c.rxHz) / 1e6).replace("-", "−")
    return listOf(off, c.toneText).filter { it.isNotEmpty() }.joinToString(" · ")
}

/** What [model] calls its lists of channels. */
internal fun groupWord(model: com.eastmanlabs.hamcompanion.radio.RadioModel?) =
    if (model == com.eastmanlabs.hamcompanion.radio.RadioModel.Dm32 || model == com.eastmanlabs.hamcompanion.radio.RadioModel.Ferrite) "zone" else "group"

/** The channel number the radio itself shows: the Mini counts 1 to 999, the others start again in each group. */
internal fun channelNumber(model: com.eastmanlabs.hamcompanion.radio.RadioModel?, g: Int, s: Int) =
    if (model == com.eastmanlabs.hamcompanion.radio.RadioModel.Uv5rMini) g * 100 + s + 1 else s + 1
internal fun where(model: com.eastmanlabs.hamcompanion.radio.RadioModel?, g: Int, s: Int) =
    if (model == com.eastmanlabs.hamcompanion.radio.RadioModel.Uv5rMini) "Channel ${channelNumber(model, g, s)}" else if (g == com.eastmanlabs.hamcompanion.radio.ferrite.FE_NO_ZONE) "No zone ch ${s + 1}"
    else "${if (model == com.eastmanlabs.hamcompanion.radio.RadioModel.Dm32 || model == com.eastmanlabs.hamcompanion.radio.RadioModel.Ferrite) "Zone" else "Group"} ${g + 1} ch ${s + 1}"
internal fun counted(n: Int, one: String) = if (n == 1) "1 $one" else "$n ${one}s"

/** Human row label: the radio's own name if it is saved, or its model (the file's model field, absent = UV-Pro) + date. */
internal fun backupLabel(f: File, nameOf: (String) -> String? = { null }): String = runCatching {
    val o = org.json.JSONObject(f.readText())
    val model = when (o.optString("model")) { "Rt950" -> "RT-950 Pro"; "Ferrite" -> "RT-950 Pro (Ferrite)"; "Uv5rMini" -> "UV-5R Mini"; "Dm32" -> "DM-32UV"; else -> "UV-Pro" }
    val d = SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).parse(f.name.removePrefix("backup-").removeSuffix(".json"))!!
    SimpleDateFormat("MMM d, yyyy h:mm a", Locale.US).format(d).let { "${nameOf(o.optString("address")) ?: model} · $it" }
}.getOrDefault(f.name)

/** The "On the radio" half of the Radio tab: read, plan by slot, review & write, backups. */
fun LazyListScope.radioSection(prog: RadioProgramViewModel, prefs: ListenPrefs) {
    item { RadioHeader(prog, prefs) }
    item { if (prog.reachable.collectAsStateWithLifecycle().value) GroupSlots(prog, prefs) }
    item { Backups(prog) }
}

/** While this page is open and the radio has been read, checks that it's still there. Listens or stays connected; never transmits. */
@Composable
internal fun WatchRadio(prog: RadioProgramViewModel, prefs: ListenPrefs) {
    val ctx = LocalContext.current.applicationContext
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val read = prog.snapshot.collectAsStateWithLifecycle().value != null
    val model by prog.radioModel.collectAsStateWithLifecycle()
    val radio by SavedRadios.version.collectAsStateWithLifecycle() // another radio may be the same kind
    androidx.compose.runtime.LaunchedEffect(read, model, radio) {
        if (!read) return@LaunchedEffect
        owner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) { watchRadio(ctx, prog, prefs, model) }
    }
}

private suspend fun watchRadio(ctx: android.content.Context, prog: RadioProgramViewModel, prefs: ListenPrefs, model: RadioModel) {
    val busy = com.eastmanlabs.hamcompanion.radio.Radio.busy
    suspend fun listenFor(address: String, services: Set<java.util.UUID>, health: kotlinx.coroutines.flow.MutableStateFlow<com.eastmanlabs.hamcompanion.radio.RadioHealth?>) = kotlinx.coroutines.coroutineScope {
        val aprs = com.eastmanlabs.hamcompanion.radio.Radio.aprsLink(ctx)
        // An old battery reading would look like the radio is still on.
        launch { prog.reachable.collect { if (!it) health.value = null } }
        com.eastmanlabs.hamcompanion.radio.watchAdverts(com.eastmanlabs.hamcompanion.radio.advertsOf(ctx, address, services),
            held = { busy.value != null || prog.working.value || aprs.connectionState.value == com.eastmanlabs.hamcompanion.radio.LinkState.Connected }, prog.reachable) { dbm ->
            health.update { com.eastmanlabs.hamcompanion.radio.RadioHealth(it?.batteryPercent, dbm) }
        }
    }
    when (model) {
        RadioModel.Rt950 -> prefs.rt950Address?.let { listenFor(it, emptySet(), com.eastmanlabs.hamcompanion.radio.rt950.Rt950Health.last) }
        RadioModel.Uv5rMini -> prefs.miniAddress?.let { listenFor(it, com.eastmanlabs.hamcompanion.radio.uv5rmini.miniServices(it), com.eastmanlabs.hamcompanion.radio.uv5rmini.MiniHealth.last) }
        RadioModel.Dm32 -> com.eastmanlabs.hamcompanion.radio.watchCable(prog.reachable) { com.eastmanlabs.hamcompanion.radio.dm32.pluggedCable(ctx) != null }
        else -> prefs.radioAddress?.let { address ->
            val link = com.eastmanlabs.hamcompanion.radio.Radio.link(ctx)
            com.eastmanlabs.hamcompanion.radio.Radio.watching = true
            try {
                com.eastmanlabs.hamcompanion.radio.watchLink(link, address, combine(busy, prog.working) { b, w -> b == null && !w }, prog.reachable)
            } finally {
                com.eastmanlabs.hamcompanion.radio.Radio.watching = false
                if (!prefs.radioOn && busy.value == null && !prog.working.value) link.close()
            }
        }
    }
}

private fun savedAs(saved: SavedRadios, address: String) = saved.nameOf(address)?.let { " · saved as $it" }.orEmpty()

/** Runs [action] with the radio's address, asking for Bluetooth permission and a paired radio first if needed. */
@SuppressLint("MissingPermission")
@Composable
private fun rememberWithRadio(prefs: ListenPrefs): ((String) -> Unit) -> Unit {
    val ctx = LocalContext.current
    val saved = remember { SavedRadios(ctx) }
    var waiting by remember { mutableStateOf<((String) -> Unit)?>(null) }
    var picking by remember { mutableStateOf(false) }
    fun granted() = ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    fun go() { val a = prefs.radioAddress; if (a == null) picking = true else { waiting?.invoke(a); waiting = null } }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) go() else { waiting = null; Toast.makeText(ctx, "Bluetooth permission is needed to talk to the radio", Toast.LENGTH_LONG).show() }
    }
    if (picking) {
        val bonded = if (granted()) ctx.getSystemService(BluetoothManager::class.java)?.adapter?.bondedDevices.orEmpty().sortedBy { it.name } else emptyList()
        AlertDialog(
            onDismissRequest = { picking = false; waiting = null },
            confirmButton = { TextButton(onClick = { picking = false; waiting = null }) { Text("Cancel") } },
            title = { Text("Which radio?") },
            text = {
                Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                    if (bonded.isEmpty()) Text("No paired radios. Pair the UV-Pro in Android Bluetooth settings first.")
                    bonded.forEach { d ->
                        Text((d.name ?: d.address) + savedAs(saved, d.address), Modifier.fillMaxWidth().clickable {
                            saved.found(d.address); picking = false; go()
                        }.padding(vertical = 12.dp))
                    }
                }
            },
        )
    }
    return { action -> waiting = action; if (granted()) go() else ask.launch(Manifest.permission.BLUETOOTH_CONNECT) }
}

/** Like [rememberWithRadio] for the RT-950, which isn't paired: finds it with a 10 s Bluetooth scan. */
@SuppressLint("MissingPermission")
@Composable
internal fun rememberWithRt950(prefs: ListenPrefs): ((String) -> Unit) -> Unit {
    val ctx = LocalContext.current
    val saved = remember { SavedRadios(ctx) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var waiting by remember { mutableStateOf<((String) -> Unit)?>(null) }
    var found by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    var scanning by remember { mutableStateOf(false) }
    val scanPerm = Manifest.permission.BLUETOOTH_SCAN
    val perms = arrayOf(scanPerm, Manifest.permission.BLUETOOTH_CONNECT)
    fun scanGranted() = ContextCompat.checkSelfPermission(ctx, scanPerm) == PackageManager.PERMISSION_GRANTED
    fun scan() {
        scanning = true; found = emptyList()
        scope.launch {
            found = try { com.eastmanlabs.hamcompanion.radio.rt950.scanBle(ctx) } catch (e: Exception) {
                Toast.makeText(ctx, e.message ?: "Scan failed", Toast.LENGTH_LONG).show(); emptyList()
            }
            scanning = false
        }
    }
    fun go() { val a = prefs.rt950Address; if (a == null) scan() else { waiting?.invoke(a); waiting = null } }
    // Scanning only needs BLUETOOTH_SCAN; BLUETOOTH_CONNECT is needed later by GATT.
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r[scanPerm] == true) go() else {
            waiting = null
            Toast.makeText(ctx, "Bluetooth scan permission is needed to find the RT-950", Toast.LENGTH_LONG).show()
        }
    }
    found?.let { list ->
        AlertDialog(
            onDismissRequest = { found = null; waiting = null },
            confirmButton = { TextButton(onClick = { found = null; waiting = null }) { Text("Cancel") } },
            title = { Text("Which RT-950?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (scanning) { LinearProgressIndicator(Modifier.fillMaxWidth()); Text("Looking for 10 seconds… turn the radio on with Bluetooth enabled.", fontSize = 12.sp) }
                    else if (list.isEmpty()) Text("Nothing found. Turn on the radio's Bluetooth and try again.")
                    list.forEach { (name, addr) ->
                        Text("$name  ($addr)${savedAs(saved, addr)}", Modifier.fillMaxWidth().clickable {
                            saved.found(addr); prefs.rt950Name = name; found = null; go()
                        }.padding(vertical = 12.dp))
                    }
                }
            },
        )
    }
    return { action -> waiting = action; if (scanGranted()) go() else ask.launch(perms) }
}

/** Finds a UV-5R Mini by scan. It advertises as "walkie-talkie" and is not paired in Android settings. */
@SuppressLint("MissingPermission")
@Composable
internal fun rememberWithMini(prefs: ListenPrefs): ((String) -> Unit) -> Unit {
    val ctx = LocalContext.current
    val saved = remember { SavedRadios(ctx) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var waiting by remember { mutableStateOf<((String) -> Unit)?>(null) }
    var found by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    var scanning by remember { mutableStateOf(false) }
    val scanPerm = Manifest.permission.BLUETOOTH_SCAN
    val perms = arrayOf(scanPerm, Manifest.permission.BLUETOOTH_CONNECT)
    fun scanGranted() = ContextCompat.checkSelfPermission(ctx, scanPerm) == PackageManager.PERMISSION_GRANTED
    fun scan() {
        scanning = true; found = emptyList()
        scope.launch {
            found = try { com.eastmanlabs.hamcompanion.radio.uv5rmini.scanMini(ctx) } catch (e: Exception) {
                Toast.makeText(ctx, e.message ?: "Scan failed", Toast.LENGTH_LONG).show(); emptyList()
            }
            scanning = false
        }
    }
    fun go() { val a = prefs.miniAddress; if (a == null) scan() else { waiting?.invoke(a); waiting = null } }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r[scanPerm] == true) go() else {
            waiting = null
            Toast.makeText(ctx, "Bluetooth scan permission is needed to find the UV-5R Mini", Toast.LENGTH_LONG).show()
        }
    }
    found?.let { list ->
        AlertDialog(
            onDismissRequest = { found = null; waiting = null },
            confirmButton = { TextButton(onClick = { found = null; waiting = null }) { Text("Cancel") } },
            title = { Text("Which UV-5R Mini?") },
            text = {
                Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                    if (scanning) { LinearProgressIndicator(Modifier.fillMaxWidth()); Text("Looking for 10 seconds… ${com.eastmanlabs.hamcompanion.radio.uv5rmini.MINI_READY}", fontSize = 12.sp) }
                    else if (list.isEmpty()) Text("Nothing found. ${com.eastmanlabs.hamcompanion.radio.uv5rmini.MINI_READY} Then try again.")
                    list.forEach { (name, addr) ->
                        Text("$name  ($addr)${savedAs(saved, addr)}", Modifier.fillMaxWidth().clickable {
                            saved.found(addr); prefs.miniName = name; found = null; go()
                        }.padding(vertical = 12.dp))
                    }
                }
            },
        )
    }
    return { action -> waiting = action; if (scanGranted()) go() else ask.launch(perms) }
}

/** For the DM-32UV: there is nothing to find or pair, only a cable Android has to let the app use. */
@Composable
private fun rememberWithCable(prog: RadioProgramViewModel): ((String) -> Unit) -> Unit {
    val ctx = LocalContext.current
    var stopAsking by remember { mutableStateOf({}) }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { stopAsking() } }
    return { action ->
        stopAsking()
        val cable = com.eastmanlabs.hamcompanion.radio.dm32.pluggedCable(ctx)
        if (cable == null) prog.message.value = com.eastmanlabs.hamcompanion.radio.dm32.noCable(ctx)
        else stopAsking = com.eastmanlabs.hamcompanion.sdr.askForUsb(ctx, cable) { yes ->
            if (yes) action(com.eastmanlabs.hamcompanion.radio.dm32.DM32_ADDRESS)
            else prog.message.value = "The app can't use the cable without your OK. Try again and choose OK."
        }
    }
}

/** The radio's talkgroups, the ones nothing uses first. Only those can be ticked and deleted. */
@Composable
private fun TalkgroupsDialog(list: List<com.eastmanlabs.hamcompanion.radio.dm32.Dm32Talkgroup>, onDelete: (List<com.eastmanlabs.hamcompanion.radio.dm32.Dm32Talkgroup>) -> Unit, onClose: () -> Unit) {
    var picked by remember(list) { mutableStateOf(setOf<Int>()) }
    var sure by remember(list) { mutableStateOf(false) }
    val gone = list.filter { it.n in picked }
    if (sure) {
        AlertDialog(
            onDismissRequest = { sure = false },
            title = { Text(if (gone.size == 1) "Delete ${gone[0].name}?" else "Delete ${gone.size} talkgroups?") },
            text = { Text(gone.take(8).joinToString("\n") { if (it.name == it.what) it.name else "${it.name} · ${it.what}" } + (if (gone.size > 8) "\nand ${gone.size - 8} more" else "") +
                "\n\nThis changes the radio now. A backup can't bring a talkgroup back, but adding a channel with the same talkgroup does.") },
            confirmButton = { TextButton(onClick = { onDelete(gone) }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { sure = false }) { Text("Cancel") } },
        )
        return
    }
    val (used, free) = remember(list) { list.partition { it.usedBy.isNotEmpty() } }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Talkgroups") },
        text = {
            androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 460.dp)) {
                item { Text(if (free.isEmpty()) "Everything in the list is in use, so nothing can be deleted." else "NOT USED · ${free.size}", fontSize = 12.sp, color = HamColors.Secondary) }
                items(free.size, key = { free[it].n }) { i ->
                    val t = free[i]; val on = t.n in picked
                    Row(Modifier.fillMaxWidth().toggleable(on, role = androidx.compose.ui.semantics.Role.Checkbox) { picked = if (on) picked - t.n else picked + t.n }.heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        androidx.compose.material3.Checkbox(on, null)
                        Column { Text(t.name); Text(t.what, fontSize = 12.sp, color = HamColors.Secondary) }
                    }
                }
                if (used.isNotEmpty()) item { Text("IN USE · ${used.size}", Modifier.padding(top = 12.dp), fontSize = 12.sp, color = HamColors.Secondary) }
                items(used.size, key = { used[it].n }) { i ->
                    val t = used[i]
                    Column(Modifier.padding(vertical = 6.dp)) {
                        Text(t.name)
                        Text("${t.what} · ${t.usedBy.take(2).joinToString(", ")}${if (t.usedBy.size > 2) " and ${t.usedBy.size - 2} more" else ""}", fontSize = 12.sp, color = HamColors.Secondary)
                    }
                }
            }
        },
        confirmButton = { if (free.isNotEmpty()) TextButton(onClick = { sure = true }, enabled = gone.isNotEmpty()) { Text(if (gone.isEmpty()) "Delete" else "Delete ${gone.size}") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Close") } },
    )
}

@Composable
private fun RadioLogDialog(onClose: () -> Unit) {
    run {
        val lines by com.eastmanlabs.hamcompanion.radio.RadioLog.lines.collectAsStateWithLifecycle()
        AlertDialog(
            onDismissRequest = onClose,
            confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
            title = { Text("Radio log") },
            text = {
                SelectionContainer {
                    Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                        if (lines.isEmpty()) Text("Nothing yet.", fontSize = 12.sp)
                        lines.forEach { Text(it, fontSize = 11.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace) }
                    }
                }
            },
        )
    }
}

/** UV-Pro packet capture, KISS-on probe, VFO check and the confirmed transmit test, full screen. */
@Composable
private fun UvProDebugDialog(onClose: () -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onClose,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = HamColors.Background) {
            com.eastmanlabs.hamcompanion.radio.RadioDebugScreen(onClose = onClose)
        }
    }
}

@Composable
private fun RadioHeader(prog: RadioProgramViewModel, prefs: ListenPrefs) {
    val snap by prog.snapshot.collectAsStateWithLifecycle()
    val busy by prog.busyText.collectAsStateWithLifecycle()
    val working by prog.working.collectAsStateWithLifecycle()
    val progress by prog.progress.collectAsStateWithLifecycle()
    val message by prog.message.collectAsStateWithLifecycle()
    val idle = busy == null && !working
    val reachable by prog.reachable.collectAsStateWithLifecycle()
    val model by prog.radioModel.collectAsStateWithLifecycle()
    val isRt = model == com.eastmanlabs.hamcompanion.radio.RadioModel.Rt950
    val isMini = model == com.eastmanlabs.hamcompanion.radio.RadioModel.Uv5rMini
    val isDm = model == com.eastmanlabs.hamcompanion.radio.RadioModel.Dm32
    val uvPro = rememberWithRadio(prefs)
    val cable = rememberWithCable(prog)
    val rt = rememberWithRt950(prefs)
    val mini = rememberWithMini(prefs)
    val withRadio = when { isRt -> rt; isMini -> mini; isDm -> cable; else -> uvPro }
    val pinReq by prog.pinRequest.collectAsStateWithLifecycle()
    if (pinReq) PinDialog(onDone = { prog.answerPin(it) }, onDismiss = { prog.answerPin(null) })
    val waiting by prog.waitingRequest.collectAsStateWithLifecycle()
    waiting?.let { com.eastmanlabs.hamcompanion.radio.ferrite.WaitingMessagesDialog(it, prog::answerWaiting) }
    val rtHealth by com.eastmanlabs.hamcompanion.radio.rt950.Rt950Health.last.collectAsStateWithLifecycle()
    val uvHealth by com.eastmanlabs.hamcompanion.radio.Radio.health.collectAsStateWithLifecycle()
    val miniHealth by com.eastmanlabs.hamcompanion.radio.uv5rmini.MiniHealth.last.collectAsStateWithLifecycle()
    val health = when { isRt -> rtHealth; isMini -> miniHealth; isDm -> null; else -> uvHealth }
    var showLog by remember { mutableStateOf(false) }
    var showDebug by remember { mutableStateOf(false) }
    val talkgroups by prog.talkgroups.collectAsStateWithLifecycle()
    talkgroups?.let { list -> TalkgroupsDialog(list, onDelete = { gone -> withRadio { prog.deleteTalkgroups(it, gone) } }, onClose = prog::closeTalkgroups) }
    if (showLog) RadioLogDialog { showLog = false }
    if (showDebug) UvProDebugDialog { showDebug = false }
    val ctx = LocalContext.current
    val saved = remember { SavedRadios(ctx) }
    val version by SavedRadios.version.collectAsStateWithLifecycle()
    val radios = remember(version) { saved.all() }
    val current = remember(version) { saved.current }
    var adding by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<SavedRadio?>(null) }
    var forgetting by remember { mutableStateOf<SavedRadio?>(null) }
    /** Runs [change], and if that put another radio in use, drops what was read from the old one. */
    fun use(change: () -> Unit) {
        val was = saved.current
        change()
        if (saved.current?.id == was?.id) return
        com.eastmanlabs.hamcompanion.radio.Radio.switched(ctx)
        prog.selectModel(prefs.radioModel, another = true, wasNamed = was?.name)
    }
    if (adding) AddRadioDialog(saved, onAdd = { m, n -> use { saved.add(m, n) }; adding = false }, onDismiss = { adding = false })
    renaming?.let { radio -> NameDialog("Rename radio", radio.name, com.eastmanlabs.hamcompanion.radio.RADIO_NAME_MAX, "Only in this app. Nothing changes on the radio.", confirm = "Save", upper = false,
        warn = { n -> "Another radio has this name.".takeIf { radios.any { it.id != radio.id && it.name.equals(n.trim(), ignoreCase = true) } } },
        onDone = { saved.rename(radio.id, it); renaming = null }, onDismiss = { renaming = null }) }
    forgetting?.let { radio -> AlertDialog(
        onDismissRequest = { forgetting = null },
        title = { Text("Forget ${radio.name}?") },
        text = { Text("Takes it off this list. Nothing changes on the radio, and its backups stay." + if (radio.id == current?.id) " APRS stops using it." else "") },
        confirmButton = { TextButton(onClick = { use { saved.forget(radio.id) }; forgetting = null }) { Text("Forget") } },
        dismissButton = { TextButton(onClick = { forgetting = null }) { Text("Cancel") } },
    ) }
    com.eastmanlabs.hamcompanion.ui.GroupLabel("On the radio")
    HamCard {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        RadioMenu(radios, current, idle, onPick = { r -> if (r.id != current?.id) use { saved.select(r.id) } }, onAdd = { adding = true }, onRename = { renaming = it },
            onForget = { forgetting = it }, modifier = Modifier.weight(1f))
        if (!isDm) com.eastmanlabs.hamcompanion.ui.BatteryBadge(health?.batteryPercent)
        if (!isDm) com.eastmanlabs.hamcompanion.ui.SignalBars(health?.rssi)
        androidx.compose.material3.FilledTonalButton(onClick = { if (current == null) adding = true else withRadio { prog.read(it) } }, enabled = idle,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 0.dp),
            modifier = Modifier.heightIn(min = 32.dp)) { Text(if (current == null) "Add radio" else "Read", fontSize = 13.sp) }
        com.eastmanlabs.hamcompanion.ui.MoreMenu(listOfNotNull(current?.let { "Rename radio" to { renaming = it } }, "Radio log" to { showLog = true }, ("Radio debug" to { showDebug = true }).takeIf { !isRt && !isDm }), "Radio tools")
    }
    val line = if (current == null) "Add each radio you have and give it a name" else listOfNotNull(
        model.label.takeIf { it != current.name },
        snap?.takeIf { it.model == com.eastmanlabs.hamcompanion.radio.RadioModel.Ferrite }?.let { "Ferrite ${it.firmware}" },
        snap?.firmware.takeIf { isDm },
        snap?.let { "read " + SimpleDateFormat("h:mm a", Locale.US).format(Date(it.readAt)) } ?: "not read yet",
        "nothing is transmitted".takeIf { isRt || isMini || isDm },
        "Wireless CPS or Bluetooth on".takeIf { isMini && snap == null },
        "programming cable".takeIf { isDm && snap == null },
    ).joinToString(" · ")
    Text(line, color = HamColors.Secondary, fontSize = 12.sp)
    snap?.notes?.forEach { Text(it, color = HamColors.Amber, fontSize = 12.sp) }
    if (progress != null || busy != null) {
        LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 6.dp))
        Text(progress ?: "Radio busy: $busy", fontSize = 12.sp)
    }
    // Selectable so a radio error (which may include raw bytes) can be copied.
    message?.let { SelectionContainer { Text(it, color = HamColors.Amber, fontSize = 13.sp, modifier = Modifier.padding(vertical = 4.dp)) } }
    if (reachable && isDm && snap?.writable == true) com.eastmanlabs.hamcompanion.ui.OutlinedButton(onClick = { withRadio { prog.openTalkgroups(it) } }, Modifier.fillMaxWidth().padding(top = 4.dp), enabled = idle) { Text("Talkgroups") }
    if (reachable) ReviewAndWrite(prog, withRadio) else NotAnswering(prog, isDm)
    }
    if (reachable && isRt && snap?.model == com.eastmanlabs.hamcompanion.radio.RadioModel.Ferrite) TuneCard(prog, prefs, idle)
}

/** Stands in for the channels while the radio doesn't answer. */
@Composable
private fun NotAnswering(prog: RadioProgramViewModel, cable: Boolean) {
    val changes by prog.changes.collectAsStateWithLifecycle()
    Text(if (cable) "The programming cable is unplugged. The channels come back when you plug it in."
        else "The radio isn't answering. It may be off, out of range, or have its Bluetooth off. The channels come back when it answers.", color = HamColors.Amber, fontSize = 13.sp, modifier = Modifier.padding(vertical = 4.dp))
    if (changes.isNotEmpty()) Text("Your ${counted(changes.size, "unwritten change")} ${if (changes.size == 1) "is" else "are"} kept.", color = HamColors.Secondary, fontSize = 12.sp)
}

/** The radio in use by name; tapping it opens a panel with all of them. */
@Composable
internal fun RadioMenu(radios: List<SavedRadio>, current: SavedRadio?, enabled: Boolean, onPick: (SavedRadio) -> Unit, onAdd: () -> Unit, onRename: (SavedRadio) -> Unit, onForget: (SavedRadio) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(Modifier.clickable(enabled = enabled) { if (radios.isEmpty()) onAdd() else open = true }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(current?.name ?: if (radios.isEmpty()) "No radio yet" else "Choose a radio", fontWeight = FontWeight.SemiBold, fontSize = 16.sp,
                maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            if (radios.isNotEmpty()) Icon(Icons.Filled.ExpandMore, contentDescription = "Choose radio", tint = HamColors.Secondary)
        }
    }
    if (open) RadioListSheet(radios, current, onPick, onAdd, onRename, onForget) { open = false }
}

/** Every saved radio in a scrolling list, with adding one always in reach. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun RadioListSheet(radios: List<SavedRadio>, current: SavedRadio?, onPick: (SavedRadio) -> Unit, onAdd: () -> Unit, onRename: (SavedRadio) -> Unit, onForget: (SavedRadio) -> Unit, onClose: () -> Unit) {
    val at = radios.indexOfFirst { it.id == current?.id }
    // Opens with the radio in use on screen, however long the list is.
    val list = androidx.compose.foundation.lazy.rememberLazyListState((at - 2).coerceAtLeast(0))
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onClose, containerColor = HamColors.Panel,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
            Text("Your radios · ${radios.size}", fontWeight = FontWeight.SemiBold, fontSize = 18.sp, modifier = Modifier.padding(bottom = 8.dp))
            androidx.compose.foundation.lazy.LazyColumn(Modifier.weight(1f, fill = false), state = list) {
                items(radios.size, key = { radios[it].id }) { i ->
                    val r = radios[i]; val on = r.id == current?.id
                    Row(Modifier.fillMaxWidth().background(if (on) HamColors.Raised else androidx.compose.ui.graphics.Color.Transparent, androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
                        .selectable(on, role = androidx.compose.ui.semantics.Role.RadioButton) { onClose(); onPick(r) }.heightIn(min = 56.dp).padding(start = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(r.name, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            val sub = listOfNotNull(r.model.label.takeIf { it != r.name }, "in use".takeIf { on }).joinToString(" · ")
                            if (sub.isNotEmpty()) Text(sub, color = if (on) HamColors.Green else HamColors.Secondary, fontSize = 12.sp)
                        }
                        androidx.compose.material3.IconButton(onClick = { onClose(); onRename(r) }) { Icon(Icons.Filled.Edit, contentDescription = "Rename ${r.name}", tint = HamColors.Secondary, modifier = Modifier.size(20.dp)) }
                        androidx.compose.material3.IconButton(onClick = { onClose(); onForget(r) }) { Icon(Icons.Filled.Delete, contentDescription = "Forget ${r.name}", tint = HamColors.Secondary, modifier = Modifier.size(20.dp)) }
                    }
                }
            }
            com.eastmanlabs.hamcompanion.ui.OutlinedButton(onClick = { onClose(); onAdd() }, Modifier.fillMaxWidth().padding(top = 12.dp)) { Text("+ Add a radio") }
        }
    }
}

@Composable
private fun AddRadioDialog(saved: SavedRadios, onAdd: (RadioModel, String) -> Unit, onDismiss: () -> Unit) {
    var model by remember { mutableStateOf(RadioModel.UvPro) }
    var typed by remember { mutableStateOf("") }
    val suggested = saved.freeName(model.label)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add a radio") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                listOf(RadioModel.UvPro, RadioModel.Rt950, RadioModel.Uv5rMini, RadioModel.Dm32).forEach { m ->
                    Row(Modifier.fillMaxWidth().selectable(selected = m == model, role = androidx.compose.ui.semantics.Role.RadioButton) { model = m }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        androidx.compose.material3.RadioButton(selected = m == model, onClick = null)
                        Text(m.label)
                    }
                }
                OutlinedTextField(typed, { typed = it.filterNot(Char::isISOControl).take(com.eastmanlabs.hamcompanion.radio.RADIO_NAME_MAX) }, label = { Text("Name, such as Truck") }, placeholder = { Text(suggested) }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                Text(if (saved.all().any { it.name.equals(typed.trim(), ignoreCase = true) }) "Another radio has this name."
                    else if (model == RadioModel.Dm32) "Uses the programming cable with a USB-C adapter. The app can write to it only on RadioFoundry firmware." else "The first time you tap Read, the app asks which Bluetooth device it is.",
                    color = HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
            }
        },
        confirmButton = { TextButton(onClick = { onAdd(model, typed.ifBlank { suggested }) }) { Text("Add") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private val MODES = listOf("FM", "NFM", "AM")

/** Ferrite only: point slot A, B or C at a frequency (its VFO). Doesn't transmit. */
@Composable
private fun TuneCard(prog: RadioProgramViewModel, prefs: ListenPrefs, idle: Boolean) {
    val slots by prog.slots.collectAsStateWithLifecycle()
    var slot by remember { mutableStateOf(0) }
    var text by remember { mutableStateOf("") }
    com.eastmanlabs.hamcompanion.ui.GroupLabel("Tune")
    HamCard {
        com.eastmanlabs.hamcompanion.ui.Segmented(listOf("A", "B", "C"), slot, { slot = it })
        val cur = slots.getOrNull(slot)
        if (cur != null) {
            val bits = listOfNotNull(
                "%.3f MHz".format(Locale.US, cur.hz / 1e6),
                MODES.getOrElse(cur.mode) { "mode ${cur.mode}" },
                cur.channel?.let { "channel $it" } ?: "VFO",
                "active".takeIf { cur.active },
                cur.offsetHz.takeIf { it != 0L }?.let { "offset %+.3f".format(Locale.US, it / 1e6) },
                "tones set".takeIf { cur.rxTone != 0 || cur.txTone != 0 },
            )
            Text(bits.joinToString(" · "), fontSize = 13.sp, color = HamColors.Secondary, modifier = Modifier.padding(vertical = 6.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(text, { text = it.filter { c -> c.isDigit() || c == '.' } }, Modifier.weight(1f), singleLine = true,
                placeholder = { Text("146.520") }, suffix = { Text("MHz") },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal))
            Button(onClick = { prefs.rt950Address?.let { prog.tune(it, slot, text) } }, enabled = idle && text.isNotBlank()) { Text("Set") }
        }
    }
}

@Composable
private fun GroupSlots(prog: RadioProgramViewModel, prefs: ListenPrefs) {
    val snap by prog.snapshot.collectAsStateWithLifecycle()
    val s = snap ?: return
    val group by prog.selectedGroup.collectAsStateWithLifecycle()
    val changes by prog.changes.collectAsStateWithLifecycle()
    val pending by prog.pendingOld.collectAsStateWithLifecycle()
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        s.groups.forEach { g ->
            val n = changes.count { it.group == g.index }
            FilterChip(selected = g.index == group, onClick = { prog.selectedGroup.value = g.index },
                label = { Text((if (g.index == com.eastmanlabs.hamcompanion.radio.ferrite.FE_NO_ZONE || s.model == com.eastmanlabs.hamcompanion.radio.RadioModel.Uv5rMini) g.name else "${g.index + 1} ${g.name}") + if (n > 0) " · $n" else "") })
        }
    }
    val g = s.groups.firstOrNull { it.index == group } ?: return
    val sel by prog.selectedStaged.collectAsStateWithLifecycle()
    val staged by prog.stagedNames.collectAsStateWithLifecycle()
    var picked by remember(group) { mutableStateOf(setOf<Int>()) }
    var renamingSlot by remember { mutableStateOf<Int?>(null) }
    var savingPreset by remember(group) { mutableStateOf<Set<Int>?>(null) }
    var savingGroup by remember(group) { mutableStateOf(false) }
    var renamingGroup by remember { mutableStateOf(false) }
    var addingZone by remember { mutableStateOf(false) }
    var deletingZone by remember(group) { mutableStateOf(false) }
    var deletingGroup by remember(group) { mutableStateOf(false) }
    val uvPro = rememberWithRadio(prefs); val rt = rememberWithRt950(prefs); val mini = rememberWithMini(prefs); val cable = rememberWithCable(prog)
    val withRadio = when (s.model) {
        com.eastmanlabs.hamcompanion.radio.RadioModel.UvPro -> uvPro
        com.eastmanlabs.hamcompanion.radio.RadioModel.Uv5rMini -> mini
        com.eastmanlabs.hamcompanion.radio.RadioModel.Dm32 -> cable
        else -> rt
    }
    val idle = !prog.working.collectAsStateWithLifecycle().value
    val isFe = s.model == com.eastmanlabs.hamcompanion.radio.RadioModel.Ferrite
    val isDm = s.model == com.eastmanlabs.hamcompanion.radio.RadioModel.Dm32
    val canWrite = !isDm || s.writable
    var menuSlot by remember { mutableStateOf<Int?>(null) }
    var editingSlot by remember { mutableStateOf<Int?>(null) }
    val nameMax = s.model.nameMax
    editingSlot?.let { slot ->
        val cur = prog.plan?.current(g.index, slot)
        val n = channelNumber(s.model, g.index, slot)
        ChannelDialog(if (cur?.isEmpty != false) "Add channel $n" else "Edit channel $n", cur?.takeUnless { it.isEmpty }, nameMax, canDmr = isDm,
            onDone = { n, rx, off, tone, gmrsTx, dmr, rxOnly -> prog.editSlot(g.index, slot, n, rx, off, tone, gmrsTx, dmr, rxOnly); editingSlot = null }, onDismiss = { editingSlot = null })
    }
    renamingSlot?.let { slot ->
        val shown = prog.plan?.current(g.index, slot)
        NameDialog("Rename channel ${channelNumber(s.model, g.index, slot)}", shown?.nameText.orEmpty(), nameMax,
            "Shows in Review; written with your other changes.",
            onDone = { n -> prog.renameSlot(g.index, slot, n); renamingSlot = null; picked = emptySet() }, onDismiss = { renamingSlot = null })
    }
    if (renamingGroup) NameDialog("Rename ${if (isFe) "zone" else "group"} ${g.index + 1}", g.name, if (isFe) 16 else 10,
        "Writes the new name to the radio as soon as you tap Write, then reads it back.",
        confirm = "Write", upper = !isFe,
        onDone = { n -> renamingGroup = false; (if (isFe) prefs.rt950Address else prefs.radioAddress)?.let { prog.renameGroup(it, g.index, n) } },
        onDismiss = { renamingGroup = false })
    if (addingZone) NameDialog("Add zone", "", 16, "Writes an empty zone to the radio as soon as you tap Write, then reads it back.",
        confirm = "Write", upper = false,
        onDone = { n -> addingZone = false; prefs.rt950Address?.let { prog.addZone(it, n) } }, onDismiss = { addingZone = false })
    if (deletingZone) {
        val n = s.groups.firstOrNull { it.index == g.index }?.channels?.count { !it.isEmpty } ?: 0
        fun go(channelsToo: Boolean) { deletingZone = false; prefs.rt950Address?.let { prog.deleteZone(it, g.index, channelsToo) } }
        AlertDialog(
            onDismissRequest = { deletingZone = false },
            title = { Text("Delete zone ${g.index + 1} ${g.name}?") },
            text = { Text((if (n == 0) "It has no channels. " else "It has $n channel${if (n == 1) "" else "s"}. ") +
                "This changes the radio right away and can't be undone from the app: backups made before it can only be restored once the same zones are back in the same order. Later zones move down one number.") },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    if (n == 0) TextButton(onClick = { go(false) }) { Text("Delete zone") }
                    else {
                        TextButton(onClick = { go(true) }) { Text("Delete zone and its channels") }
                        TextButton(onClick = { go(false) }) { Text("Delete zone, keep channels in No zone") }
                    }
                    TextButton(onClick = { deletingZone = false }) { Text("Cancel") }
                }
            },
        )
    }
    if (deletingGroup) DeleteGroupDialog(s, g, onDismiss = { deletingGroup = false }) { deletingGroup = false; withRadio { prog.deleteGroup(it, g.index) } }
    sel?.let { staged.getOrNull(it) }?.let {
        Text("Tap a channel for $it", color = HamColors.Green, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 2.dp))
    }
    if (savingGroup || savingPreset != null) {
        val slots = savingPreset // null = the whole group
        fun close() { savingGroup = false; savingPreset = null }
        val taken by prog.presets.collectAsStateWithLifecycle()
        val filled = remember { if (slots == null) prog.filledGroups() else emptyList() }
        var groups by remember { mutableStateOf(setOf(g.index)) }
        val radioName = com.eastmanlabs.hamcompanion.radio.SavedRadios(androidx.compose.ui.platform.LocalContext.current).currentName
        val start = when { slots != null -> ""; groups.size > 1 -> radioName; else -> filled.firstOrNull { it.first in groups }?.second.orEmpty() }
        NameDialog("Save as preset", start.take(PRESET_NAME_MAX), PRESET_NAME_MAX,
            "Saves names, frequencies, tones and FM width on this phone. Add them to any radio from + Add channels.", confirm = "Save", upper = false,
            warn = { n -> "Replaces your preset with this name.".takeIf { taken.any { it.name.equals(n.trim(), ignoreCase = true) } } },
            extra = if (filled.size > 1) { { PresetGroups(filled, groups, if (isFe || isDm) "zones" else "groups") { groups = it } } } else null, ready = groups.isNotEmpty(),
            onDone = { n -> if (slots == null) prog.savePreset(n, groups) else prog.savePreset(n, g.index, slots); close(); picked = emptySet() }, onDismiss = ::close)
    }
    if (picked.isNotEmpty()) Column {
        Text("${picked.size} selected", color = HamColors.Green, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (picked.size == 1 && !g.channels[picked.first()].locked && prog.plan?.current(g.index, picked.first())?.isEmpty == false)
            TextButton(onClick = { renamingSlot = picked.first() }) { Text("Rename") }
        if (canWrite) Button(onClick = { prog.clearSlots(g.index, picked); picked = emptySet() }) {
            Text(if (picked.size == 1) "Clear channel" else "Clear ${picked.size} channels")
        }
        TextButton(onClick = { savingPreset = picked }, enabled = picked.any { prog.plan?.current(g.index, it)?.isEmpty == false }) { Text("Save as preset") }
        TextButton(onClick = { picked = emptySet() }) { Text("Done") }
        }
    } else if (sel == null) Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Tap channels to select them", color = HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.weight(1f).padding(start = 6.dp))
        val word = if (isFe || isDm) "zone" else "group"
        val zone = g.index != com.eastmanlabs.hamcompanion.radio.ferrite.FE_NO_ZONE
        val filled = g.channels.any { !it.isEmpty }
        val actions = buildList {
            if (s.model == com.eastmanlabs.hamcompanion.radio.RadioModel.UvPro || (isFe && zone)) add("Rename $word" to { renamingGroup = true })
            if (isFe) add("Add zone" to { addingZone = true })
            if (filled) add("Save as preset" to { savingGroup = true })
            if (filled && canWrite) add("Clear $word" to { prog.clearGroup(g.index) })
            // The last zone stays: Ferrite needs somewhere to put new channels.
            if (idle && isFe && zone && s.groups.count { it.index != com.eastmanlabs.hamcompanion.radio.ferrite.FE_NO_ZONE } > 1) add("Delete zone" to { deletingZone = true })
            if (idle && !isFe && !isDm && s.groups.size > 1) add("Delete group" to { deletingGroup = true })
        }
        if (actions.isNotEmpty()) GroupMenu(if (canWrite) "Edit $word" else "This zone", actions)
    }
    HamCard {
        var extra by remember(g.index) { mutableStateOf(0) } // "Show 16 more" taps for this zone
        val shownSlots = if (!isFe && !isDm) g.channels.size
            else minOf(g.channels.size, extra + com.eastmanlabs.hamcompanion.radio.ferrite.ferriteSlotsShown(g.channels.size, g.channels.indices.lastOrNull { slot ->
                !((changes.firstOrNull { it.group == g.index && it.slot == slot }?.after ?: g.channels[slot]).isEmpty) } ?: -1))
        g.channels.take(shownSlots).forEachIndexed { slot, c ->
            val change = changes.firstOrNull { it.group == g.index && it.slot == slot }
            val shown = change?.after ?: c
            val isPicked = slot in picked
            Row(Modifier.fillMaxWidth()
                .background(if (isPicked) HamColors.Raised else androidx.compose.ui.graphics.Color.Transparent)
                .clickable { if (sel != null) prog.tapSlot(g.index, slot) else picked = if (isPicked) picked - slot else picked + slot }
                .padding(vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val number = channelNumber(s.model, g.index, slot)
                Text("$number", Modifier.width(if (number >= 100) 32.dp else 24.dp), color = HamColors.Secondary, fontSize = 13.sp)
                if (shown.isEmpty) Text("· empty ·", color = HamColors.Secondary, fontSize = 13.sp, modifier = Modifier.weight(1f))
                else Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(shown.nameText.ifEmpty { "(no name)" }, fontSize = 14.sp, fontWeight = if (change != null) FontWeight.Bold else FontWeight.Normal,
                            color = if (change != null) HamColors.Green else HamColors.Text, maxLines = 2, modifier = Modifier.width(96.dp))
                        Text(freqLabel(shown.rxHz / 1e6), color = HamColors.Text, fontSize = 13.sp, maxLines = 1)
                        Text(offsetTone(shown), color = HamColors.Secondary, fontSize = 12.sp, maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    }
                    if (shown.digitalText.isNotEmpty()) Text(shown.digitalText, color = HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.padding(start = 104.dp))
                }
                // Undo goes under the tag: beside it, a narrow phone has no room left for either.
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    when {
                        change == null -> if (!c.isEmpty && c.txDisabled) Tag("RX only", HamColors.Secondary)
                        change.note?.startsWith(NOTE_MOVED_PREFIX) == true -> Tag("moved", HamColors.Blue)
                        change.after.isEmpty -> Tag("delete", HamColors.Amber)
                        change.note != null && change.after.txDisabled -> Tag("RX only", HamColors.Amber)
                        else -> Tag("new", HamColors.Green)
                    }
                    if (change != null) Text("Undo", color = HamColors.Amber, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false,
                        modifier = Modifier.clickable { prog.undo(g.index, slot) }.padding(horizontal = 6.dp, vertical = 4.dp))
                }
                if (!c.locked) Box {
                    androidx.compose.material3.IconButton(onClick = { menuSlot = slot }, modifier = Modifier.size(28.dp)) {
                        androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Filled.MoreVert, contentDescription = "Channel $number options", tint = HamColors.Secondary)
                    }
                    androidx.compose.material3.DropdownMenu(expanded = menuSlot == slot, onDismissRequest = { menuSlot = null }) {
                        val items = if (shown.isEmpty) listOf("Add channel" to { editingSlot = slot })
                            else listOf("Rename" to { renamingSlot = slot }, (if (isDm) "Edit channel" else "Edit frequency, offset, tone") to { editingSlot = slot },
                                "Delete" to { prog.clearSlots(g.index, setOf(slot)) })
                        items.forEach { (label, act) ->
                            androidx.compose.material3.DropdownMenuItem(text = { Text(label) }, onClick = { menuSlot = null; act() })
                        }
                    }
                }
            }
            if (slot < g.channels.lastIndex) HorizontalDivider(color = HamColors.Border)
        }
        if (shownSlots < g.channels.size) TextButton(onClick = { extra += com.eastmanlabs.hamcompanion.radio.ferrite.FE_FREE_SLOTS }, modifier = Modifier.fillMaxWidth()) {
            Text("Show ${minOf(com.eastmanlabs.hamcompanion.radio.ferrite.FE_FREE_SLOTS, g.channels.size - shownSlots)} more · zone holds up to ${g.channels.size}")
        }
    }
    pending?.let { (pg, ps) ->
        val old = s.groups.first { it.index == pg }.channels[ps]
        val free = prog.plan?.firstFree(pg)
        AlertDialog(
            onDismissRequest = prog::cancelOld,
            title = { Text("What happens to ${old.nameText.ifEmpty { "channel ${channelNumber(s.model, pg, ps)}" }}?") },
            text = { Text("${where(s.model, pg, ps)} already has ${label(old)}.") },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    if (free != null) TextButton(onClick = { prog.confirmOld(OldChannel.MoveTo(free)) }) { Text("Move it to channel ${channelNumber(s.model, pg, free)}") }
                    TextButton(onClick = { prog.confirmOld(OldChannel.Delete) }) { Text("Delete it") }
                    TextButton(onClick = prog::cancelOld) { Text("Cancel") }
                }
            },
        )
    }
}

/** One button holding everything that changes the whole group or zone. */
@Composable
private fun GroupMenu(label: String, actions: List<Pair<String, () -> Unit>>) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) { Text(label); Icon(Icons.Filled.ExpandMore, contentDescription = null, Modifier.size(18.dp)) }
        DropdownMenu(open, { open = false }) {
            actions.forEach { (text, act) -> DropdownMenuItem(text = { Text(text) }, onClick = { open = false; act() }) }
        }
    }
}

/** For radios with a fixed set of groups: says what moves before [onDelete]. */
@Composable
internal fun DeleteGroupDialog(s: com.eastmanlabs.hamcompanion.radio.RadioSnapshot, g: com.eastmanlabs.hamcompanion.radio.RadioGroup, onDismiss: () -> Unit, onDelete: () -> Unit) {
    val uv = s.model == com.eastmanlabs.hamcompanion.radio.RadioModel.UvPro
    val n = g.channels.count { !it.isEmpty && !it.pinned }
    val last = g.index == s.groups.maxOf { it.index }
    val stay = s.groups.any { it.index > g.index && it.channels.any { c -> c.pinned && !c.isEmpty } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Delete group ${if (s.model == com.eastmanlabs.hamcompanion.radio.RadioModel.Uv5rMini) g.name else "${g.index + 1} ${g.name}"}?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text((if (n == 0) "It has no channels. " else "Its $n channel${if (n == 1) " is" else "s are"} erased. ") +
                    if (last) "The radio always has ${s.groups.size} groups, so this one stays, empty."
                    else "Later groups move up one, so their channels get new numbers. The radio always has ${s.groups.size} groups, so the last one ends up empty.")
                if (stay) Text("Channels ${com.eastmanlabs.hamcompanion.radio.rt950.RT_WRITABLE / com.eastmanlabs.hamcompanion.radio.rt950.RT_SECTOR * com.eastmanlabs.hamcompanion.radio.rt950.RT_SECTOR / com.eastmanlabs.hamcompanion.radio.rt950.RT_CH_SIZE + 1} and up can't be moved, so they stay where they are.")
                if (!last) Text("Radio settings that point to a channel by its number${if (uv) ", such as the location-sharing channel," else ""} may need setting again.")
                Text("This writes to the radio right away and can take a minute or more. A backup is saved first." +
                    if (uv) " Restoring it brings back channels, not group names." else "")
            }
        },
        confirmButton = { TextButton(onClick = onDelete) { Text("Delete group") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ReviewAndWrite(prog: RadioProgramViewModel, withRadio: ((String) -> Unit) -> Unit) {
    val changes by prog.changes.collectAsStateWithLifecycle()
    val restoring by prog.restoring.collectAsStateWithLifecycle()
    val busy by prog.busyText.collectAsStateWithLifecycle()
    val working by prog.working.collectAsStateWithLifecycle()
    val result by prog.result.collectAsStateWithLifecycle()
    val needsRead by prog.needsRead.collectAsStateWithLifecycle()
    val model = prog.plan?.snapshot?.model
    var reviewing by remember { mutableStateOf(false) }
    if (needsRead) Text("The radio may have changed. Read it again to see its current channels before writing.", color = HamColors.Amber, fontSize = 13.sp)
    if (changes.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { reviewing = true }, enabled = busy == null && !working && !needsRead) {
            Text(if (restoring) "Review restore · ${counted(changes.size, "channel")}" else "Review & write ${counted(changes.size, "change")}")
        }
        if (restoring) TextButton(onClick = prog::cancelRestore) { Text("Cancel restore") }
    }
    if (reviewing) AlertDialog(
        onDismissRequest = { reviewing = false },
        title = { Text(if (restoring) "Restore ${counted(changes.size, "channel")}?" else "Write ${counted(changes.size, "change")}?") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text("A backup of every ${groupWord(model)} is saved first. Each channel is read back to check it.", fontSize = 12.sp, color = HamColors.Secondary)
                changes.forEach { c ->
                    Text(where(model, c.group, c.slot), fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                    Text(label(c.before), fontSize = 12.sp, color = HamColors.Secondary)
                    Text("→ ${label(c.after)}", fontSize = 12.sp, color = HamColors.Green)
                    c.note?.let { Text(it, fontSize = 11.sp, color = HamColors.Amber) }
                }
            }
        },
        confirmButton = { TextButton(onClick = { reviewing = false; withRadio { prog.writeAll(it) } }) { Text("Write to radio") } },
        dismissButton = { TextButton(onClick = { reviewing = false }) { Text("Cancel") } },
    )
    result?.let { r ->
        AlertDialog(
            onDismissRequest = prog::dismissResult,
            title = { Text(if (r.allOk) "Written and checked" else "Stopped") },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    r.error?.let { Text(it, color = HamColors.Amber, fontSize = 13.sp) }
                    r.note?.let { Text(it, color = HamColors.Secondary, fontSize = 12.sp) }
                    r.results.forEach { s ->
                        Text("${if (s.ok) "Done" else "Failed"} ${where(model, s.group, s.slot)}: ${s.message}", fontSize = 13.sp,
                            color = if (s.ok) HamColors.Green else HamColors.Amber)
                    }
                }
            },
            confirmButton = { TextButton(onClick = prog::dismissResult) { Text("OK") } },
            dismissButton = r.backup?.takeIf { !r.allOk }?.let { b ->
                { TextButton(onClick = { prog.dismissResult(); prog.restore(b) }) { Text("Restore backup") } }
            },
        )
    }
}

@Composable
private fun Backups(prog: RadioProgramViewModel) {
    val ctx = LocalContext.current
    val saved = remember { SavedRadios(ctx) }
    val backups by prog.backups.collectAsStateWithLifecycle()
    var saving by remember { mutableStateOf<File?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val f = saving ?: return@rememberLauncherForActivityResult
        saving = null
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching { ctx.contentResolver.openOutputStream(uri)!!.use { o -> f.inputStream().use { it.copyTo(o) } } }
            .onSuccess { Toast.makeText(ctx, "Saved", Toast.LENGTH_SHORT).show() }
            .onFailure { Toast.makeText(ctx, "Couldn't save: ${it.message}", Toast.LENGTH_LONG).show() }
    }
    if (backups.isEmpty()) return
    var showBackups by remember { mutableStateOf(false) } // collapsed by default; restoring is rare
    com.eastmanlabs.hamcompanion.ui.GroupLabel("Backups · ${backups.size}") {
        TextButton(onClick = { showBackups = !showBackups }) { Text(if (showBackups) "Hide" else "Show") }
    }
    if (showBackups) HamCard {
    Text("Saved automatically after every read and before every write.", color = HamColors.Secondary, fontSize = 12.sp)
    backups.forEach { f ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(backupLabel(f, saved::nameOf), Modifier.weight(1f), fontSize = 13.sp)
            TextButton(onClick = { prog.restore(f) }) { Text("Restore") }
            TextButton(onClick = { saving = f; save.launch(f.name) }) { Text("Save copy…") }
        }
    }
    }
    Text("", Modifier.padding(bottom = 24.dp))
}

/** Name entry: uppercase, printable ASCII, at most [max] characters. */
/** Which of the radio's [filled] groups go into one preset. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun PresetGroups(filled: List<Triple<Int, String, Int>>, on: Set<Int>, word: String, onChange: (Set<Int>) -> Unit) {
    val all = filled.map { it.first }.toSet()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("${filled.filter { it.first in on }.sumOf { it.third }} channels from ${on.size} of ${filled.size} $word", Modifier.weight(1f), color = HamColors.Secondary, fontSize = 13.sp)
        TextButton(onClick = { onChange(all) }, enabled = on != all) { Text("All") }
    }
    androidx.compose.foundation.layout.FlowRow(Modifier.padding(bottom = 8.dp).heightIn(max = 180.dp).verticalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        filled.forEach { (index, name, n) ->
            FilterChip(selected = index in on, onClick = { onChange(if (index in on) on - index else on + index) }, label = { Text("$name · $n") })
        }
    }
}

@Composable
internal fun NameDialog(title: String, start: String, max: Int, note: String, confirm: String = "Done", upper: Boolean = true, warn: (String) -> String? = { null },
                       extra: (@Composable () -> Unit)? = null, ready: Boolean = true,
                       onDone: (String) -> Unit, onDismiss: () -> Unit) {
    var typed by remember { mutableStateOf<String?>(null) } // until then the suggestion may still change
    val name = typed ?: start
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                extra?.invoke()
                androidx.compose.material3.OutlinedTextField(name, { typed = (if (upper) it.uppercase() else it).filter { c -> c.code in 32..126 }.take(max) },
                    singleLine = true, supportingText = { Text("${name.length}/$max") })
                Text(note, color = HamColors.Secondary, fontSize = 12.sp)
                warn(name)?.let { Text(it, color = HamColors.Amber, fontSize = 12.sp) }
            }
        },
        confirmButton = { TextButton(onClick = { onDone(name.trim()) }, enabled = ready && name.isNotBlank()) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** The Ferrite radio's Bluetooth PIN: passed straight to the radio, never saved or shown again. */
@Composable
internal fun PinDialog(onDone: (String) -> Unit, onDismiss: () -> Unit) {
    var pin by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Radio PIN") },
        text = {
            Column {
                androidx.compose.material3.OutlinedTextField(pin, { pin = it.filter(Char::isDigit).take(6) }, singleLine = true,
                    label = { Text("Bluetooth PIN set in Ferrite") },
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword))
                Text("Not saved. The radio locks for a while after a few wrong PINs.", color = HamColors.Secondary, fontSize = 12.sp)
            }
        },
        confirmButton = { TextButton(onClick = { onDone(pin) }, enabled = pin.length in 4..6) { Text("Send") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Hand entry for one channel: name, receive MHz, offset MHz (signed), then the transmit tone or, for DMR ([canDmr]), color code, timeslot and talkgroup. */
@Composable
private fun ChannelDialog(title: String, start: com.eastmanlabs.hamcompanion.radio.RadioChannel?, nameMax: Int, canDmr: Boolean = false,
                          onDone: (String, Double, Double, String, Boolean, com.eastmanlabs.hamcompanion.station.DmrTarget?, Boolean) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(start?.nameText.orEmpty()) }
    var rx by remember { mutableStateOf(start?.let { "%.4f".format(Locale.US, it.rxHz / 1e6) }.orEmpty()) }
    var off by remember { mutableStateOf(start?.takeIf { it.txHz != 0L }?.let { "%.4f".format(Locale.US, (it.txHz - it.rxHz) / 1e6) } ?: "0") }
    var tone by remember { mutableStateOf(start?.toneText.orEmpty()) }
    val rxMhz = rx.toDoubleOrNull(); val offMhz = off.replace("−", "-").toDoubleOrNull()
    val gmrs = rxMhz != null && com.eastmanlabs.hamcompanion.station.bandOf(rxMhz) == com.eastmanlabs.hamcompanion.station.Band.Gmrs
    var gmrsTx by remember { mutableStateOf(gmrs && start?.txDisabled == false) }
    var rxOnly by remember { mutableStateOf(start?.txDisabled == true) } // left on, or an edit would let the channel transmit
    val now = (start as? com.eastmanlabs.hamcompanion.radio.dm32.Dm32Channel)?.dmr
    var dmr by remember { mutableStateOf(now != null) }
    var color by remember { mutableStateOf("${now?.colorCode ?: 1}") }
    var slot by remember { mutableStateOf(now?.slot ?: 1) }
    var tg by remember { mutableStateOf(now?.tg?.takeIf { it > 0 }?.toString().orEmpty()) }
    val cc = color.toIntOrNull()?.takeIf { it in 0..15 }
    // A channel that calls a person, or nobody, can keep that.
    val keeps = now != null && now.tg == 0
    val dmrReady = cc != null && (if (tg.isEmpty()) keeps else tg.toIntOrNull()?.let { it in 1..16_777_214 } == true)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            val digits = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number)
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (canDmr) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    androidx.compose.material3.FilterChip(!dmr, { dmr = false }, { Text("FM") })
                    androidx.compose.material3.FilterChip(dmr, { dmr = true }, { Text("DMR") })
                }
                androidx.compose.material3.OutlinedTextField(name, { name = it.uppercase().filter { c -> c.code in 32..126 }.take(nameMax) },
                    label = { Text("Name") }, singleLine = true)
                androidx.compose.material3.OutlinedTextField(rx, { rx = it }, label = { Text("Receive MHz") }, singleLine = true,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal))
                androidx.compose.material3.OutlinedTextField(off, { off = it }, label = { Text("Offset MHz (−0.6, +5, 0)") }, singleLine = true)
                if (dmr) {
                    androidx.compose.material3.OutlinedTextField(tg, { tg = it.filter(Char::isDigit).take(8) }, singleLine = true, keyboardOptions = digits,
                        label = { Text(if (keeps) now!!.name.ifEmpty { "no talkgroup" }.let { "Talkgroup (blank keeps $it)" } else "Talkgroup number") })
                    androidx.compose.material3.OutlinedTextField(color, { color = it.filter(Char::isDigit).take(2) }, label = { Text("Color code (0 to 15)") }, singleLine = true, keyboardOptions = digits)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (n in 1..2) androidx.compose.material3.FilterChip(slot == n, { slot = n }, { Text("Timeslot $n") })
                    }
                } else androidx.compose.material3.OutlinedTextField(tone, { tone = it }, label = { Text("Transmit tone (100.0, D023, blank)") }, singleLine = true)
                if (gmrs) GmrsTransmitSwitch(gmrsTx) { gmrsTx = it }
                else Row(Modifier.fillMaxWidth().toggleable(rxOnly, role = androidx.compose.ui.semantics.Role.Switch) { rxOnly = it }, verticalAlignment = Alignment.CenterVertically) {
                    Text("Receive only", fontSize = 14.sp, modifier = Modifier.weight(1f))
                    androidx.compose.material3.Switch(rxOnly, null)
                }
                Text(if (dmr) "A talkgroup the radio doesn't have yet is added to its list. Shows in Review; written with your other changes." else "FM. Shows in Review; written with your other changes.", color = HamColors.Secondary, fontSize = 12.sp)
            }
        },
        confirmButton = { TextButton(onClick = { 
            onDone(name.trim(), rxMhz!!, offMhz!!, if (dmr) "" else tone, gmrsTx, if (dmr) com.eastmanlabs.hamcompanion.station.DmrTarget(cc!!, slot, tg.toIntOrNull() ?: 0,
                if (now != null && tg == now.tg.toString()) now.name else "", false) else null, rxOnly)
        }, enabled = name.isNotBlank() && rxMhz != null && offMhz != null && (!dmr || dmrReady)) { Text("Done") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
