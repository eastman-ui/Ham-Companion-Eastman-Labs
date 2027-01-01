package com.eastmanlabs.hamcompanion.aprs

import androidx.compose.foundation.rememberScrollState

import androidx.compose.foundation.verticalScroll

import androidx.compose.foundation.layout.imePadding
import androidx.compose.material.icons.filled.Close

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import com.eastmanlabs.hamcompanion.ui.OutlinedButton
import androidx.compose.material3.Text
import com.eastmanlabs.hamcompanion.ui.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.eastmanlabs.hamcompanion.radio.LinkState
import com.eastmanlabs.hamcompanion.ui.AlertCard
import com.eastmanlabs.hamcompanion.ui.HamCard
import com.eastmanlabs.hamcompanion.ui.SectionLabel
import com.eastmanlabs.hamcompanion.ui.Tag
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import kotlinx.coroutines.launch

/** What the SDR receiver is doing. */
@Composable
internal fun SdrLine(text: String) = Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(text, color = HamColors.Secondary, fontSize = 13.sp, modifier = Modifier.weight(1f, fill = false))
    com.eastmanlabs.hamcompanion.ui.InfoButton("APRS from your SDR receiver", "${com.eastmanlabs.hamcompanion.sdr.TRIED}\n\n" +
        "Hears APRS on 144.390 MHz without tying up a radio. It keeps listening with the screen off, which uses more battery, and pauses while the Receiver page or the map's aircraft use the receiver.\n\n" +
        "It only receives. Sending still needs a radio or the internet.")
}

private enum class Source { Radio, Internet, Sdr }

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("MissingPermission")
@Composable
fun AprsScreen(vm: AprsViewModel, dao: AprsDao, prefs: ListenPrefs, onWinlink: (String) -> Unit = {}, onSeeOnMap: (String, Double, Double) -> Unit = { _, _, _ -> }) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val rows by vm.rows.collectAsStateWithLifecycle()
    val unread by vm.inboxUnread.collectAsStateWithLifecycle()
    val quiet by vm.quietHint.collectAsStateWithLifecycle()
    remember { TuningBanner.load(ctx) }
    val banner by TuningBanner.visible.collectAsStateWithLifecycle()
    val status by AprsService.status.collectAsStateWithLifecycle()
    var radioOn by remember { mutableStateOf(prefs.radioOn) }
    val hiram = com.eastmanlabs.hamcompanion.radio.ferrite.rememberHiramSelected() // no packet on Hiram: internet only
    var internetOn by remember { mutableStateOf(prefs.internetOn) }
    var sdrOn by remember { mutableStateOf(prefs.sdrOn) }
    val plugged = com.eastmanlabs.hamcompanion.sdr.pluggedName()
    // Only for those who have a receiver.
    val hasSdr = sdrOn || plugged != null || remember { com.eastmanlabs.hamcompanion.sdr.networkReceiver(ctx) != null }
    val sdrProblem by AprsService.sdrProblem.collectAsStateWithLifecycle()
    var stopAsking by remember { mutableStateOf({}) }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { stopAsking() } }
    val mini = prefs.radioModel == com.eastmanlabs.hamcompanion.radio.RadioModel.Uv5rMini // on HRL firmware, found by name
    var pending by remember { mutableStateOf<Source?>(null) }
    var pickRadio by remember { mutableStateOf(false) }
    var askBackground by remember { mutableStateOf(false) }
    var showInbox by remember { mutableStateOf(false) }
    var sendTo by remember { mutableStateOf<String?>(null) } // null = closed, "" = new message
    val quick by com.eastmanlabs.hamcompanion.ui.QuickMessage.aprs.collectAsState()
    LaunchedEffect(quick) { quick?.let { sendTo = it; com.eastmanlabs.hamcompanion.ui.QuickMessage.aprs.value = null } }
    var beacon by remember { mutableStateOf(false) }
    var weather by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf<String?>(null) }

    fun granted(p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED
    fun apply() { radioOn = prefs.radioOn; internetOn = prefs.internetOn; sdrOn = prefs.sdrOn; AprsService.sync(ctx) }
    fun enable(src: Source) {
        if (src == Source.Radio) {
            if (com.eastmanlabs.hamcompanion.radio.Radio.aprsAddress(ctx) == null) {
                if (prefs.radioModel == com.eastmanlabs.hamcompanion.radio.RadioModel.Dm32)
                    android.widget.Toast.makeText(ctx, "The app can't use the DM-32UV for APRS. Pick another radio on the Radio page.", android.widget.Toast.LENGTH_LONG).show()
                // An RT-950 isn't paired in Android, so it can't be in the list this page offers.
                else if (prefs.radioModel == com.eastmanlabs.hamcompanion.radio.RadioModel.Rt950)
                    android.widget.Toast.makeText(ctx, "Tap Read on the Radio page once, so the app can find your RT-950", android.widget.Toast.LENGTH_LONG).show()
                else pickRadio = true
                return
            }
            prefs.radioOn = true
        } else if (src == Source.Sdr) { prefs.sdrNetwork = plugged == null; prefs.sdrOn = true } else prefs.internetOn = true
        if (!prefs.batteryAsked) {
            prefs.batteryAsked = true
            val pm = ctx.getSystemService(PowerManager::class.java)
            if (!pm.isIgnoringBatteryOptimizations(ctx.packageName)) runCatching {
                ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}")))
            }
        }
        apply()
    }
    val bgLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { pending?.let(::enable); pending = null }
    fun afterPermissions() {
        val fg = granted(Manifest.permission.ACCESS_FINE_LOCATION) || granted(Manifest.permission.ACCESS_COARSE_LOCATION)
        if (fg && !granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)) askBackground = true
        else { pending?.let(::enable); pending = null }
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { afterPermissions() }
    fun turnOn(src: Source) {
        pending = src
        val need = buildList {
            add(Manifest.permission.POST_NOTIFICATIONS); add(Manifest.permission.ACCESS_FINE_LOCATION); add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (src == Source.Radio) add(Manifest.permission.BLUETOOTH_CONNECT)
            if (src == Source.Radio && mini) add(Manifest.permission.BLUETOOTH_SCAN)
        }.filterNot(::granted)
        if (need.isEmpty()) afterPermissions() else permissions.launch(need.toTypedArray())
    }

    fun turnOnSdr() {
        AprsService.sdrProblem.value = null; stopAsking()
        val device = com.eastmanlabs.hamcompanion.sdr.pluggedReceiver(ctx) ?: return turnOn(Source.Sdr)
        stopAsking = com.eastmanlabs.hamcompanion.sdr.askForUsb(ctx, device) { yes ->
            if (yes) turnOn(Source.Sdr) else AprsService.sdrProblem.value = "The app can't use the receiver without your OK. Try again and choose OK."
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        com.eastmanlabs.hamcompanion.ui.LargeTitle("APRS") {
            TextButton(onClick = { showInbox = true; scope.launch { dao.markAllRead() } }) {
                Text(if (unread > 0) "Inbox $unread" else "Inbox", color = HamColors.AccentText, fontWeight = FontWeight.SemiBold)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!hiram) SourceChip("Radio", radioOn, status.radio) { if (radioOn) { prefs.radioOn = false; apply() } else turnOn(Source.Radio) }
            SourceChip("Internet", internetOn, status.internet) { if (internetOn) { prefs.internetOn = false; apply() } else turnOn(Source.Internet) }
            if (hasSdr) SourceChip("SDR", sdrOn, status.sdr) { if (sdrOn) { prefs.sdrOn = false; apply() } else turnOnSdr() }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            com.eastmanlabs.hamcompanion.ui.PrimaryButton("Message", onClick = { sendTo = "" }, Modifier.weight(1f), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp))
            com.eastmanlabs.hamcompanion.ui.OutlinedButton(onClick = { weather = true }, Modifier.weight(1f)) { Text("Weather", maxLines = 1) }
            if (!hiram) com.eastmanlabs.hamcompanion.ui.OutlinedButton(onClick = { beacon = true }, Modifier.weight(1f)) { Text("Beacon", maxLines = 1) }
        }
        LaunchedEffect(sdrProblem) { sdrOn = prefs.sdrOn }
        if (hasSdr) SdrLine(if (sdrOn && status.sdr == LinkState.Connected) "SDR on 144.390 · ${status.sdrHeard} packet${if (status.sdrHeard == 1) "" else "s"}" else "SDR receiver")
        sdrProblem?.let { Notice(it, HamColors.Amber) { AprsService.sdrProblem.value = null } }
        Spacer(Modifier.height(6.dp))
        if (!prefs.hasCallsign) Notice("Set your callsign in Settings → APRS. Sending and Internet listening wait for it.", HamColors.Amber, null)
        if (hiram) Notice(com.eastmanlabs.hamcompanion.radio.ferrite.HIRAM_APRS_TEXT, HamColors.Amber, null) else com.eastmanlabs.hamcompanion.radio.RadioStatusLine()
        if (mini && status.radio != LinkState.Connected) Notice(MINI_APRS_TEXT, HamColors.Blue, null)
        else if (banner && !hiram && (radioOn || !sdrOn)) Notice(TUNING_BANNER_TEXT, HamColors.Blue) { TuningBanner.dismiss() }
        val radioProblem by AprsService.radioProblem.collectAsStateWithLifecycle()
        // The service turns Radio off itself when retrying can't help: show the switch as it is now.
        androidx.compose.runtime.LaunchedEffect(radioProblem) { radioOn = prefs.radioOn }
        if (!hiram) radioProblem?.let { Notice(it, HamColors.Amber) { AprsService.radioProblem.value = null } }
        val radioBusy by com.eastmanlabs.hamcompanion.radio.Radio.busy.collectAsStateWithLifecycle()
        if (hiram) Unit
        else if (radioOn && radioBusy != null) Notice("Listening paused — $radioBusy", HamColors.Amber, null)
        else if (quiet) Notice(QUIET_RADIO_TEXT, HamColors.Amber, null)
        var filter by remember { mutableStateOf(prefs.heardFilter) }
        com.eastmanlabs.hamcompanion.ui.GroupLabel("Heard · ${rows.size}")
        // Without radio there is nothing to choose between, and a saved "Radio" filter would hide every station.
        LaunchedEffect(hiram) { if (hiram) { filter = HeardFilter.All; prefs.heardFilter = filter; AprsService.radioProblem.value = null } }
        if (!hiram) com.eastmanlabs.hamcompanion.ui.Segmented(HeardFilter.entries.map { it.name }, filter.ordinal, { filter = HeardFilter.entries[it]; prefs.heardFilter = filter })
        Spacer(Modifier.height(6.dp))
        if (rows.isEmpty() && filter != HeardFilter.All && (radioOn || internetOn || sdrOn)) Text(
            "Nothing heard by ${filter.name.lowercase()} yet. Tap All to see every station.",
            color = HamColors.Secondary, modifier = Modifier.padding(top = 8.dp),
        )
        else if (rows.isEmpty()) Text(
            if (radioOn || sdrOn || internetOn && prefs.hasCallsign) "Listening… stations appear here as they are heard." else if (hiram) (if (hasSdr) "Turn on Internet or SDR to start listening." else "Turn on Internet to start listening.") else if (hasSdr) "Turn on Radio, Internet or SDR to start listening." else "Turn on Radio or Internet to start listening.",
            color = HamColors.Secondary, modifier = Modifier.padding(top = 8.dp),
        )
        val listState = androidx.compose.foundation.lazy.rememberLazyListState()
        val top = rows.firstOrNull()
        // New packets move a station to the top; Compose keeps the old first row in view, so follow the top
        // unless the user has scrolled down to read (then offer a jump button instead).
        LaunchedEffect(top) { if (listState.firstVisibleItemIndex <= 3 && !listState.isScrollInProgress) listState.scrollToItem(0) }
        Box(Modifier.weight(1f)) {
            LazyColumn(Modifier.fillMaxSize(), state = listState) {
                items(rows, key = { it.call }) { r -> StationRow(r) { detail = r.call } }
            }
            if (listState.firstVisibleItemIndex > 3) androidx.compose.material3.SmallFloatingActionButton(
                onClick = { scope.launch { listState.animateScrollToItem(0) } },
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 4.dp),
                containerColor = HamColors.Accent,
            ) { Text("Newest", Modifier.padding(horizontal = 12.dp), fontWeight = FontWeight.SemiBold) }
        }
    }

    if (pickRadio) RadioPicker(onPick = { addr -> pickRadio = false; com.eastmanlabs.hamcompanion.radio.SavedRadios(ctx).found(addr); enable(Source.Radio) }, onDismiss = { pickRadio = false })
    if (askBackground) AlertDialog(
        onDismissRequest = { askBackground = false; pending?.let(::enable); pending = null },
        title = { Text("Location while listening") },
        text = { Text("To keep distances right and the internet area centred on you while the phone is in your pocket, choose \"Allow all the time\". You can say no; distances then use your last position.") },
        confirmButton = { TextButton(onClick = { askBackground = false; bgLocation.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }) { Text("Continue") } },
        dismissButton = { TextButton(onClick = { askBackground = false; pending?.let(::enable); pending = null }) { Text("Not now") } },
    )
    if (showInbox) ModalBottomSheet(onDismissRequest = { showInbox = false }, containerColor = HamColors.Panel) { Inbox(dao) { showInbox = false; sendTo = it } }
    if (beacon) BeaconDialog(prefs) { beacon = false }
    if (weather) WeatherScreen(prefs) { weather = false }
    // Full-screen dialog, not a bottom sheet: text fields in a fully expanded sheet couldn't be tapped on a Galaxy S23 FE.
    sendTo?.let { to ->
        androidx.compose.ui.window.Dialog(onDismissRequest = { sendTo = null },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
            androidx.compose.material3.Surface(Modifier.fillMaxSize().imePadding(), color = HamColors.Panel) {
                Column {
                    Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.IconButton(onClick = { sendTo = null }) {
                            androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Filled.Close, "Close", tint = HamColors.Secondary)
                        }
                    }
                    AprsSendSheet(dao, prefs, to)
                }
            }
        }
    }
    detail?.let { call -> ModalBottomSheet(onDismissRequest = { detail = null }, containerColor = HamColors.Panel) {
        Detail(call, dao, onMessage = { detail = null; sendTo = call }, onWinlink = { detail = null; onWinlink(call) }) { lat, lon -> detail = null; onSeeOnMap(call, lat, lon) } } }
}

@Composable
private fun SourceChip(label: String, on: Boolean, state: LinkState, onClick: () -> Unit) {
    val dot = when { !on -> HamColors.Secondary; state == LinkState.Connected -> HamColors.Green; else -> HamColors.Amber }
    FilterChip(selected = on, onClick = onClick, label = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(dot, CircleShape)); Spacer(Modifier.width(6.dp)); Text(label)
        }
    })
}

@Composable
private fun Notice(text: String, color: Color, onDismiss: (() -> Unit)?) =
    AlertCard(text, color = color, action = onDismiss?.let { { TextButton(onClick = it) { Text("OK") } } })

@Composable
private fun StationRow(r: AprsRow, onClick: () -> Unit) {
    HamCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            androidx.compose.material3.Icon(r.symbol, contentDescription = null, tint = HamColors.Accent, modifier = Modifier.size(22.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(r.call, fontWeight = FontWeight.Bold, color = HamColors.Text, fontSize = 16.sp, maxLines = 1)
                    r.heard?.let { Tag(it, if (it == "Internet") HamColors.Blue else HamColors.Green) }
                    Text(listOfNotNull(r.where, r.ago).joinToString(" · "), color = HamColors.Secondary, fontSize = 12.sp, maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.weight(1f))
                }
                if (r.summary.isNotEmpty()) Text(r.summary, color = HamColors.Secondary, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                if (r.winlink) Tag("Mentions Winlink", com.eastmanlabs.hamcompanion.ui.theme.kindTextColor(com.eastmanlabs.hamcompanion.station.StationKind.WinlinkGateway))
            }
        }
    }
}

@SuppressLint("MissingPermission")
@Composable
private fun RadioPicker(onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val bonded = remember {
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) emptyList()
        else ctx.getSystemService(BluetoothManager::class.java)?.adapter?.bondedDevices.orEmpty().sortedBy { it.name }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Which radio?") },
        text = {
            Column {
                if (bonded.isEmpty()) Text("No paired devices. Pair the UV-Pro in Android Bluetooth settings first.")
                bonded.forEach { d -> OutlinedButton(onClick = { onPick(d.address) }, Modifier.fillMaxWidth()) { Text(d.name ?: d.address) } }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun Inbox(dao: AprsDao, onReply: (String) -> Unit) {
    val msgs by dao.inboxFlow().collectAsStateWithLifecycle(emptyList())
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("Messages to you", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
        Text("Replies are sent only when you tap Reply and confirm.", color = HamColors.Secondary, fontSize = 12.sp)
        if (msgs.isEmpty()) Text("No messages yet.", color = HamColors.Secondary, modifier = Modifier.padding(vertical = 16.dp))
        joinWxnowPairs(joinSplitMessages(msgs.filterNot { it.text.startsWith("ack") || it.text.startsWith("rej") }.sortedByDescending { it.at })).forEach { m ->
            HamCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(m.from, color = HamColors.Amber, fontWeight = FontWeight.SemiBold)
                        Text("To ${m.to} · " + java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(m.at)), color = HamColors.Secondary, fontSize = 12.sp)
                    }
                    TextButton(onClick = { onReply(m.from) }) { Text("Reply") }
                }
                val fields = remember(m.from, m.text) { inboxWeatherFields(m.from, m.text) }
                var original by remember(m.id, m.text) { mutableStateOf(false) }
                val metar = remember(m.id, m.text) { com.eastmanlabs.hamcompanion.weather.parseMetar(m.text, java.time.Instant.ofEpochMilli(m.at)) }
                if (metar != null) com.eastmanlabs.hamcompanion.weather.MetarView(metar)
                else if (fields.isNotEmpty()) {
                    Text("Weather", fontWeight = FontWeight.SemiBold, color = HamColors.Green)
                    fields.forEach { (label, value) -> Text("$label · $value") }
                    TextButton(onClick = { original = !original }) { Text(if (original) "Hide original" else "View original message") }
                    if (original) Text(m.text)
                } else Text(m.text)
                if (looksCut(m)) Text("… rest not heard (try Internet listening)",
                    color = HamColors.Secondary, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun Detail(call: String, dao: AprsDao, onMessage: () -> Unit, onWinlink: () -> Unit, onSeeOnMap: (Double, Double) -> Unit) {
    var raw by remember { mutableStateOf<List<RawLog>>(emptyList()) }
    var fixes by remember { mutableStateOf(0) }
    var last by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    LaunchedEffect(call) { raw = dao.rawFor(call); val t = dao.track(call); fixes = t.size; last = t.lastOrNull()?.let { it.lat to it.lon } }
    LazyColumn(Modifier.fillMaxWidth().padding(16.dp)) {
        item {
            Text(call, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, color = HamColors.Green)
            Text("$fixes position${if (fixes == 1) "" else "s"} in history", color = HamColors.Secondary, fontSize = 12.sp)
            androidx.compose.material3.Button(onClick = { last?.let { (a, b) -> onSeeOnMap(a, b) } }, enabled = last != null,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) { Text(if (last != null) "See on map" else "No position heard yet") }
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                com.eastmanlabs.hamcompanion.ui.OutlinedButton(onClick = onMessage, modifier = Modifier.weight(1f)) { Text("APRS message") }
                com.eastmanlabs.hamcompanion.ui.OutlinedButton(onClick = onWinlink, modifier = Modifier.weight(1f)) { Text("Winlink email") }
            }
            Text("Raw packets (newest first)", modifier = Modifier.padding(top = 8.dp), fontWeight = FontWeight.SemiBold)
        }
        items(raw) { r ->
            Text("${if (r.via == Via.RF) "RF" else "IS"}  ${r.tnc2}", fontFamily = FontFamily.Monospace, fontSize = 11.sp,
                modifier = Modifier.padding(vertical = 3.dp))
        }
    }
}
