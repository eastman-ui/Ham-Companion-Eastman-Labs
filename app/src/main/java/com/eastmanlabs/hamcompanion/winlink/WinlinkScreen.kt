package com.eastmanlabs.hamcompanion.winlink


import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import com.eastmanlabs.hamcompanion.ui.TextButton
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.eastmanlabs.hamcompanion.aprs.ListenPrefs
import kotlinx.coroutines.launch
import com.eastmanlabs.hamcompanion.ui.InfoButton
import com.eastmanlabs.hamcompanion.ui.MoreMenu
import com.eastmanlabs.hamcompanion.ui.PrimaryButton
import com.eastmanlabs.hamcompanion.ui.Segmented
import com.eastmanlabs.hamcompanion.ui.GroupRow
import com.eastmanlabs.hamcompanion.ui.Group
import com.eastmanlabs.hamcompanion.ui.GroupLabel
import com.eastmanlabs.hamcompanion.ui.LargeTitle
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.Icons
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.eastmanlabs.hamcompanion.aprs.AprsDao
import com.eastmanlabs.hamcompanion.aprs.GatewayPick
import com.eastmanlabs.hamcompanion.aprs.lastLocation
import com.eastmanlabs.hamcompanion.aprs.recommendGateways
import com.eastmanlabs.hamcompanion.aprs.possibleGateways
import com.eastmanlabs.hamcompanion.map.freqLabel
import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.StationQueries
import com.eastmanlabs.hamcompanion.ui.AlertCard
import com.eastmanlabs.hamcompanion.ui.HamCard
import com.eastmanlabs.hamcompanion.ui.Tag
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class Draft(val to: String, val subject: String, val body: String, val at: Long)

/** Pre-0.9.12 drafts file; only read once to move drafts into the outbox (migrateDrafts). */
class DraftStore(private val file: File) {
    fun list(): List<Draft> = runCatching {
        val a = JSONArray(file.readText())
        (0 until a.length()).map { a.getJSONObject(it) }.map { Draft(it.getString("to"), it.getString("subject"), it.getString("body"), it.getLong("at")) }
    }.getOrDefault(emptyList())
    fun save(list: List<Draft>) {
        file.parentFile?.mkdirs()
        file.writeText(JSONArray().also { a -> list.forEach { a.put(JSONObject().put("to", it.to).put("subject", it.subject).put("body", it.body).put("at", it.at)) } }.toString())
    }
}

private enum class Page { Home, List, Log, Weather }
private val BOXES = listOf("inbox", "outbox", "sent")

@Composable
fun WinlinkScreen(queries: StationQueries, dao: AprsDao, onShowOnMap: (Station) -> Unit = {}, onAprs: (String) -> Unit = {}, onAddToRadio: (Station) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val mail = remember { WinlinkDb.get(ctx).mail() }
    val session = remember { Winlink.session(ctx) }
    val log = remember { Winlink.log(ctx) }
    val prompts = remember { Winlink.prompts(ctx) }
    val wlPrefs = remember { WinlinkPrefs(ctx) }
    val listen = remember { ListenPrefs(ctx) }
    val state by session.state.collectAsStateWithLifecycle()
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val activity = androidx.activity.compose.LocalActivity.current
    fun turning() = activity?.isChangingConfigurations == true
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        val watch = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_START) session.shown() else if (e == androidx.lifecycle.Lifecycle.Event.ON_STOP) session.hidden(turning())
        }
        lifecycle.addObserver(watch)
        onDispose { lifecycle.removeObserver(watch); session.hidden(turning()) }
    }
    // The page has to stay on screen while the built-in modem works, so the screen mustn't turn itself off.
    val pageNeeded = state is SessionState.Running && session.needsPage
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.DisposableEffect(pageNeeded, view) {
        if (pageNeeded) view.keepScreenOn = true
        onDispose { if (pageNeeded) view.keepScreenOn = false }
    }
    val hfRadio by Winlink.hfRadio.collectAsStateWithLifecycle()
    val logLines by log.lines.collectAsStateWithLifecycle()
    val inbox by mail.folder("inbox").collectAsStateWithLifecycle(emptyList())
    val outbox by mail.folder("outbox").collectAsStateWithLifecycle(emptyList())
    val sent by mail.folder("sent").collectAsStateWithLifecycle(emptyList())
    val here by lastLocation.collectAsStateWithLifecycle()
    val heard by dao.stationsFlow().collectAsStateWithLifecycle(emptyList())
    var gateways by remember { mutableStateOf<List<GatewayPick>>(emptyList()) }
    val possible = remember(here, heard, gateways) {
        here?.let { (lat, lon) -> possibleGateways(heard, gateways.map { it.station.callsign.orEmpty().uppercase().substringBefore('-') }.toSet(), lat, lon) }.orEmpty()
    }
    var page by remember { mutableStateOf(Page.Home) }
    var box by remember { mutableStateOf(0) }
    var pickedVia by remember { mutableStateOf(wlPrefs.connectVia) }
    val hiram = com.eastmanlabs.hamcompanion.radio.ferrite.rememberHiramSelected() // no packet on Hiram: internet only, the saved choice is kept
    val via = if (hiram && pickedVia == "radio") "internet" else pickedVia
    val ways = if (hiram) listOf("internet" to "Internet", "hf" to "HF") else listOf("internet" to "Internet", "radio" to "Radio", "hf" to "HF")
    var band by remember { mutableStateOf(wlPrefs.hfBand) }
    var allHf by remember { mutableStateOf<List<HfGateway>>(emptyList()) }
    val hfNear = remember(allHf, band, here) { here?.let { (lat, lon) -> nearestHf(allHf, band, lat, lon) }.orEmpty() }
    var chosenHf by remember { mutableStateOf<HfGateway?>(null) }
    val hf = hfNear.firstOrNull { it.first == chosenHf } ?: hfNear.firstOrNull()
    var builtIn by remember { mutableStateOf(wlPrefs.hfBuiltIn) }
    val useBuiltIn = builtIn && XaraModem.available
    var cableAnswer by remember { mutableStateOf<String?>(null) }
    var stopAsking by remember { mutableStateOf({}) }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { stopAsking() } }
    var chosenId by remember { mutableStateOf(wlPrefs.gateway) }
    var reading by remember { mutableStateOf<WlMail?>(null) }
    val compose by OpenDraft.current
    var leaving by remember { mutableStateOf<(() -> Unit)?>(null) }
    /** Does [then], which closes the message being written; asks first if that would lose something. */
    fun leave(then: () -> Unit) { if (OpenDraft.changed) leaving = then else { OpenDraft.close(); then() } }
    val quick by com.eastmanlabs.hamcompanion.ui.QuickMessage.winlink.collectAsState()
    LaunchedEffect(quick) { quick?.let { call -> com.eastmanlabs.hamcompanion.ui.QuickMessage.winlink.value = null; leave { OpenDraft.open(Compose(to = com.eastmanlabs.hamcompanion.ui.winlinkAddress(call))); reading = null } } }
    var confirm by remember { mutableStateOf<ConnectTarget?>(null) }
    var deleting by remember { mutableStateOf<WlMail?>(null) }
    var checkInbox by remember { mutableStateOf(false) }
    var echoTest by remember { mutableStateOf(false) }
    var tune by remember { mutableStateOf<com.eastmanlabs.hamcompanion.radio.TunePlan?>(null) }
    var tuneDone by remember { mutableStateOf(false) }
    var setByHand by remember { mutableStateOf(false) } // the UV-5R Mini only: the app can't check it
    val running = state is SessionState.Running
    val myCall = remember { listen.callsign }
    // Past recipients and senders, then base calls of stations heard on APRS (Winlink addresses a callsign without SSID).
    val candidates = (sent + outbox).map { it.to } + inbox.map { it.from } + heard.map { it.call.substringBefore('-') }
    var typed by remember { mutableStateOf(wlPrefs.typed) }
    var typing by remember { mutableStateOf(false) }
    val picks = gateways.map { it.station } + typed
    val chosen = picks.firstOrNull { it.id == chosenId } ?: picks.firstOrNull()
    fun use(s: Station) { chosenId = s.id; wlPrefs.gateway = s.id; pickedVia = "radio"; wlPrefs.connectVia = "radio" }
    fun showLog() = leave { page = Page.Log; reading = null }
    fun home() = leave { page = Page.Home; reading = null }
    androidx.activity.compose.BackHandler(page != Page.Home || compose != null || reading != null) {
        if (compose == null && reading != null) reading = null else home() // from a message, back to its list
    }

    LaunchedEffect(Unit) { migrateDrafts(DraftStore(File(ctx.filesDir, "winlink/drafts.json")), mail, myCall) }
    LaunchedEffect(here, heard.size) {
        val (lat, lon) = here ?: return@LaunchedEffect
        val near = queries.inBox(lat - 1.5, lon - 2.0, lat + 1.5, lon + 2.0, setOf(StationKind.WinlinkGateway), lat, lon, 500)
        gateways = recommendGateways(near, heard.map { it.call }.toSet(), lat, lon)
    }
    LaunchedEffect(via) { if (via == "hf" && allHf.isEmpty()) allHf = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { loadHfGateways(ctx) } }
    // Hiram noticed while a radio connect was waiting for the yes: drop it.
    LaunchedEffect(hiram) { if (hiram && confirm is ConnectTarget.Gateway) confirm = null }
    LaunchedEffect(confirm) {
        tune = null; tuneDone = false; setByHand = false
        val g = confirm as? ConnectTarget.Gateway ?: return@LaunchedEffect
        tune = Winlink.planTune(ctx, g.station.outputMhz); tuneDone = true
    }

    var weather by remember { mutableStateOf<List<WeatherItem>>(emptyList()) }
    Column(Modifier.fillMaxSize()) {
    LazyColumn(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 12.dp)) {
        item {
            when (val st = state) {
                is SessionState.Running -> HamCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Working with ${st.target}", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            logLines.lastOrNull { it.kind == '*' }?.let { Text(it.text, color = HamColors.Secondary, fontSize = 12.sp) }
                            hfRadio?.let { HfRadioLine(it) }
                        }
                        if (page != Page.Log) TextButton(onClick = ::showLog) { Text("Log") }
                        Button(onClick = { session.stop() }) { Text("Stop") }
                    }
                }
                else -> {}
            }
            LargeTitle(if (page == Page.Home || compose != null || reading != null) "Winlink" else when (page) {
                Page.List -> BOXES[box].replaceFirstChar { it.uppercase() }; Page.Log -> "Session log"; Page.Weather -> "Request weather"; else -> "Winlink" }) {
                if (page != Page.Home || compose != null || reading != null)
                    TextButton(onClick = ::home) { Text("Done") }
                else {
                    IconButton(onClick = ::showLog) { Icon(Icons.AutoMirrored.Filled.ReceiptLong, contentDescription = "Session log", tint = HamColors.Accent) }
                    IconButton(onClick = { reading = null; OpenDraft.open(Compose()) }) { Icon(Icons.Filled.Edit, contentDescription = "New message", tint = HamColors.Accent) }
                }
            }
            if (myCall.isBlank()) AlertCard(com.eastmanlabs.hamcompanion.aprs.NO_CALLSIGN)
            (state as? SessionState.Done)?.let { if (page == Page.Home) AlertCard(it.summary, color = if (it.ok) HamColors.Green else HamColors.Amber) }
        }
        val c = compose; val r = reading
        val lists = listOf(inbox, outbox, sent)
        when {
            c != null -> item {
                ComposeMail(c, { OpenDraft.current.value = it }, candidates, onCancel = { leave {} }) { done ->
                    // The message is stored with its sender: keep it open until there is one.
                    if (myCall.isBlank()) {
                        android.widget.Toast.makeText(ctx, com.eastmanlabs.hamcompanion.aprs.NO_CALLSIGN, android.widget.Toast.LENGTH_LONG).show()
                        return@ComposeMail
                    }
                    scope.launch {
                        done.replaces?.let { mail.delete(it, "outbox") }
                        mail.insert(composeOutbox(myCall, done.to.trim(), done.subject.trim(), done.body))
                    }
                    OpenDraft.close(); box = 1
                }
            }
            r != null -> item {
                ReadMail(r, here, onBack = { reading = null },
                    onDelete = when { r.folder == "outbox" && !running -> ({ scope.launch { mail.delete(r.mid, "outbox") }; reading = null }); r.folder == "inbox" -> ({ deleting = r }); else -> null },
                    onAprs = onAprs,
                ) { reading = null; OpenDraft.open(replyTo(r)) }
            }
            page == Page.Log -> item { WinlinkLog(log) }
            page == Page.Weather -> item { WeatherPage(here, queries, inbox) { weather = it } }
            page == Page.List -> {
                val list = lists[box]
                if (list.isEmpty()) item { Text(emptyText(box), color = HamColors.Secondary, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp)) }
                items(list, key = { it.mid }) { m ->
                    MailRow(m, onOpen = { reading = m; if (!m.read) scope.launch { mail.markRead(m.mid) } },
                        onEdit = if (box == 1 && !running) ({ OpenDraft.open(Compose(m.to, m.subject, m.body, m.mid)) }) else null,
                        onDelete = if (box == 1 && !running) ({ scope.launch { mail.delete(m.mid, "outbox") } }) else null)
                }
            }
            else -> item {
                Segmented(listOf("Inbox ${inbox.count { !it.read }.takeIf { it > 0 } ?: ""}".trim(), "Outbox ${outbox.size.takeIf { it > 0 } ?: ""}".trim(), "Sent"), box, { box = it })
                Spacer(Modifier.height(8.dp))
                val list = lists[box]
                Group {
                    if (list.isEmpty()) GroupRow(emptyText(box), first = true)
                    list.take(3).forEachIndexed { i, m ->
                        val files = remember(m.mid) { attachmentsOf(m) }
                        val (title, sub) = remember(m.mid) { mailHeading(m) }
                        GroupRow(title, sub = listOfNotNull(sub, files.firstOrNull()?.takeIf { weatherReply(m) == null }?.let { "Attachment · ${it.name}" }).joinToString(" · "),
                            first = i == 0,
                            leading = if (m.folder == "inbox" && !m.read) ({ Box(Modifier.size(8.dp).clip(CircleShape).background(HamColors.Accent)) }) else null,
                            trailing = if (m.folder == "outbox" && !running) ({ MoreMenu(listOf(
                                "Edit" to { OpenDraft.open(Compose(m.to, m.subject, m.body, m.mid)) },
                                "Delete" to { scope.launch { mail.delete(m.mid, "outbox") } })) }) else null,
                            onClick = { reading = m; if (!m.read) scope.launch { mail.markRead(m.mid) } })
                    }
                    if (list.size > 3) GroupRow("Show all ${list.size}", onClick = { page = Page.List })
                }
                Spacer(Modifier.height(8.dp))
                Group { GroupRow("Request weather", sub = "Forecast, radar and satellite for where you are", first = true, onClick = { page = Page.Weather },
                    leading = { Icon(Icons.Filled.WbSunny, null, tint = HamColors.Amber, modifier = Modifier.size(22.dp)) }) }
                if (remember(sent, inbox, state) { repliesMissing(sent, inbox, System.currentTimeMillis()) }) AlertCard(REPLIES_MISSING)
                if (hiram) AlertCard(com.eastmanlabs.hamcompanion.radio.ferrite.HIRAM_WINLINK_TEXT)
                GroupLabel("Connect via")
                Segmented(ways.map { it.second }, ways.indexOfFirst { it.first == via }.coerceAtLeast(0), { pickedVia = ways[it].first; wlPrefs.connectVia = pickedVia })
                Spacer(Modifier.height(8.dp))
                if (via == "radio") Group {
                    if (chosen == null) GroupRow(if (here == null) "Open the Map tab once to get your location" else "No gateways within about 100 mi", first = true)
                    else GroupRow("${chosen.callsign ?: "?"} · ${freqLabel(chosen.outputMhz)}",
                        sub = listOf(gateways.firstOrNull { it.station == chosen }?.let { "%.1f mi".format(it.miles) } ?: "typed in", "1200 baud", com.eastmanlabs.hamcompanion.radio.SavedRadios(ctx).currentName).joinToString(" · "), first = true)
                    if (!hiram) GroupRow("Type a station", onClick = { typing = true })
                }
                Spacer(Modifier.height(8.dp))
                if (via == "hf") HfSetup(hf?.first, here != null, useBuiltIn, XaraModem.available) { builtIn = it; wlPrefs.hfBuiltIn = it; cableAnswer = null }
                if (via == "hf" && useBuiltIn) cableAnswer?.let { AlertCard(it) }
                PrimaryButton(when (via) { "radio" -> "Connect to ${chosen?.callsign ?: "a gateway"}"; "hf" -> "Connect to ${hf?.first?.call ?: "an HF gateway"}"; else -> "Connect · Internet (CMS)" },
                    enabled = !running && myCall.isNotBlank() && (via != "radio" || chosen?.callsign != null) && (via != "hf" || hf != null),
                    onClick = {
                        cableAnswer = null
                        if (via == "hf" && useBuiltIn) {
                            // The cable first, so nothing stands between the last yes and the call. Android's answer only opens that question.
                            val g = hf!!.first; val radio = pluggedCh340(ctx)
                            stopAsking()
                            if (radio == null) cableAnswer = "No (tr)uSDX found. Turn it on and plug it into the phone with a USB data cable."
                            else stopAsking = com.eastmanlabs.hamcompanion.sdr.askForUsb(ctx, radio) { yes ->
                                if (yes) confirm = ConnectTarget.Hf(g, builtIn = true) else cableAnswer = "Android didn't let the app use the radio's USB cable. Tap Connect and allow it."
                            }
                        } else confirm = when (via) { "radio" -> ConnectTarget.Gateway(chosen!!); "hf" -> ConnectTarget.Hf(hf!!.first); else -> ConnectTarget.Internet }
                    })
                if (outbox.isNotEmpty()) Text("${outbox.size} waiting to send", color = HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.padding(start = 6.dp, top = 4.dp))
                GroupLabel("More")
                Group {
                    GroupRow("Check inbox only", first = true, onClick = { if (!running && myCall.isNotBlank()) checkInbox = true })
                    GroupRow("Echo test", onClick = { if (!running && myCall.isNotBlank()) echoTest = true })
                }
                if (via == "hf") {
                    GroupLabel("HF gateways · band in meters") { InfoButton("HF gateways", "Public Winlink gateways for VARA HF, nearest first. The nearest isn't always the one you can reach: " +
                        "as a rule, use 40 or 80 at night or for a few hundred miles, and 20 or higher by day for longer distances. Hours are UTC.\n\n" +
                        "The frequency shown is the one to set on the radio, in upper sideband (USB).") }
                    Segmented(HfBand.entries.map { it.label }, band.ordinal, { band = HfBand.entries[it]; wlPrefs.hfBand = band })
                    Spacer(Modifier.height(8.dp))
                    Group {
                        if (hfNear.isEmpty()) GroupRow(if (here == null) "Open the Map tab once to get your location" else "No gateways listed on this band", first = true)
                        hfNear.forEachIndexed { i, (g, miles) ->
                            GroupRow(g.call, sub = listOfNotNull("${g.dialMhz} MHz", "%.0f mi".format(miles), "${g.bandwidth} Hz", g.hours.takeIf { it.isNotBlank() && it != "00-23" }?.let { "$it UTC" }).joinToString(" · "),
                                first = i == 0,
                                leading = { Icon(Icons.Filled.Check, null, tint = if (g == hf?.first) HamColors.Accent else androidx.compose.ui.graphics.Color.Transparent, modifier = Modifier.size(18.dp)) },
                                trailing = {}, onClick = { chosenHf = g })
                        }
                    }
                } else if (!hiram) GroupLabel("Gateways nearby") { InfoButton("Gateways", "Winlink gateways aren't APRS iGates: you connect directly on the gateway's " +
                    "own packet frequency (on 2 m usually 145.010–145.090), simplex, no tone. Nearest first. Heard means it's on the air near you.\n\n" +
                    "Possible gateways mention Winlink, RMS or WL2K in their APRS comment but aren't in the official list: check the comment for a frequency.") }
                if (!hiram && via != "hf" && typed.isNotEmpty()) {
                    Group { typed.forEachIndexed { i, s ->
                        GroupRow(s.callsign ?: "?", sub = "${freqLabel(s.outputMhz)} · typed in", first = i == 0,
                            leading = { Icon(Icons.Filled.Check, null, tint = if (s == chosen && via == "radio") HamColors.Accent else androidx.compose.ui.graphics.Color.Transparent, modifier = Modifier.size(18.dp)) },
                            onClick = { use(s) },
                            trailing = { MoreMenu(listOf("Use this gateway" to { use(s) }, "Add to radio channels" to { onAddToRadio(s) },
                                "Remove" to { typed = typed - s; wlPrefs.typed = typed })) })
                    } }
                    Spacer(Modifier.height(8.dp))
                }
                if (!hiram && via != "hf") Group {
                    if (gateways.isEmpty() && possible.isEmpty()) GroupRow(if (here == null) "Open the Map tab once to get your location" else "None within about 100 mi", first = true)
                    gateways.forEachIndexed { i, g ->
                        GroupRow(g.station.callsign ?: "?",
                            sub = listOfNotNull(freqLabel(g.station.outputMhz), "%.1f mi".format(g.miles), "heard".takeIf { g.heardOnAprs }, g.station.city).joinToString(" · "),
                            first = i == 0,
                            leading = { Icon(Icons.Filled.Check, null, tint = if (g.station == chosen && via == "radio") HamColors.Accent else androidx.compose.ui.graphics.Color.Transparent, modifier = Modifier.size(18.dp)) },
                            onClick = { use(g.station) },
                            trailing = { MoreMenu(listOf(
                                "Use this gateway" to { use(g.station) },
                                "Add to radio channels" to { onAddToRadio(g.station) },
                                "Show on map" to { onShowOnMap(g.station) })) })
                    }
                    possible.forEachIndexed { i, (h, miles) ->
                        GroupRow(h.call, sub = listOfNotNull("possible", "%.1f mi".format(miles), h.comment).joinToString(" · "), first = gateways.isEmpty() && i == 0)
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
    if (page == Page.Weather && compose == null && reading == null) WeatherFooter(weather, canAdd = myCall.isNotBlank()) {
        val items = weather
        scope.launch { weatherRequests(items, myCall).forEach { mail.insert(it) } }
        page = Page.Home; box = 1
        android.widget.Toast.makeText(ctx, "Added to Outbox. Connect to send.", android.widget.Toast.LENGTH_SHORT).show()
    }
    }

    if (typing) GatewayDialog(find = { q -> queries.search(q, setOf(StationKind.WinlinkGateway), here?.first ?: 0.0, here?.second ?: 0.0, 20).stations.filter { it.callsign.orEmpty().startsWith(q, ignoreCase = true) } },
        onDismiss = { typing = false }) { s ->
        typing = false
        // Already in the list nearby: no second row for it.
        val near = gateways.firstOrNull { it.station.callsign == s.callsign && kotlin.math.abs(it.station.outputMhz - s.outputMhz) < 0.0005 }?.station
        if (near == null) { typed = (listOf(s) + typed.filter { it.id != s.id }).take(10); wlPrefs.typed = typed }
        use(near ?: s)
    }
    leaving?.let { then ->
        AlertDialog(
            onDismissRequest = { leaving = null },
            title = { Text("Discard this message?") },
            text = { Text("It isn't saved. To keep it, go back and tap Save to outbox.") },
            confirmButton = { TextButton(onClick = { leaving = null; OpenDraft.close(); then() }) { Text("Discard") } },
            dismissButton = { TextButton(onClick = { leaving = null }) { Text("Keep writing") } },
        )
    }
    deleting?.let { m -> AlertDialog(
        onDismissRequest = { deleting = null },
        title = { Text("Delete this message?") },
        text = { Text("It's removed from this phone. Winlink doesn't keep a copy, so you can't get it back.") },
        confirmButton = { TextButton(onClick = { scope.launch { mail.delete(m.mid, "inbox") }; deleting = null; reading = null }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
    ) }
    if (echoTest) AlertDialog(
        onDismissRequest = { echoTest = false },
        title = { Text("Winlink echo test") },
        text = { Text("Queue a message to Winlink TEST. Connect to send it, wait a minute or two, then use Check inbox only. The returned message checks the round trip.") },
        confirmButton = { Button(onClick = {
            scope.launch { mail.insert(echoTestRequest(myCall)) }
            echoTest = false
            android.widget.Toast.makeText(ctx, "Echo test added to Outbox. Connect to send.", android.widget.Toast.LENGTH_SHORT).show()
        }) { Text("Queue test") } },
        dismissButton = { TextButton(onClick = { echoTest = false }) { Text("Cancel") } },
    )
    if (checkInbox) AlertDialog(onDismissRequest = { checkInbox = false }, title = { Text("Check Winlink inbox") },
        text = { Text("Connect to the CMS and receive waiting mail. Outbox messages will stay queued.") },
        confirmButton = { Button(onClick = {
            checkInbox = false; Winlink.checkInbox(ctx); page = Page.Log; reading = null
        }) { Text("Check inbox") } },
        dismissButton = { TextButton(onClick = { checkInbox = false }) { Text("Cancel") } })
    confirm?.let { target ->
        val p = prompts.connectPrompt(target)
        val dismiss = { confirm = null; if (target is ConnectTarget.Gateway && !running) Winlink.releaseRadio(ctx) }
        AlertDialog(onDismissRequest = dismiss, title = { Text(p.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(p.text)
                    if (outbox.isNotEmpty()) Text("${outbox.size} message(s) in the outbox will be sent.", fontSize = 13.sp)
                    p.warning?.let { Text(it, color = HamColors.Red, fontWeight = FontWeight.Bold) }
                    if (target is ConnectTarget.Gateway && !setByHand) Text(tune?.let { prompts.tuneText(it, target.station.outputMhz, byHand = listen.radioModel == com.eastmanlabs.hamcompanion.radio.RadioModel.UvPro) } ?: "Checking the radio's channels…",
                        color = when (tune) { is com.eastmanlabs.hamcompanion.radio.TunePlan.OnIt -> HamColors.Green; is com.eastmanlabs.hamcompanion.radio.TunePlan.Use, is com.eastmanlabs.hamcompanion.radio.TunePlan.Set -> HamColors.Secondary; else -> HamColors.Amber }, fontSize = 13.sp)
                    if (target is ConnectTarget.Gateway && listen.radioModel == com.eastmanlabs.hamcompanion.radio.RadioModel.Uv5rMini)
                        Row(Modifier.clickable { setByHand = !setByHand }, verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.material3.Checkbox(setByHand, { setByHand = it })
                            Text("I've set ${freqLabel(target.station.outputMhz)} on the radio's PACKET screen myself", fontSize = 13.sp)
                        }
                }
            },
            confirmButton = {
                Button(enabled = p.canConnect && !running && (target !is ConnectTarget.Gateway || setByHand || tuneDone &&
                    // Only the UV-Pro's own channel may be trusted when the app can't tune it.
                    (tune !is com.eastmanlabs.hamcompanion.radio.TunePlan.Cannot || listen.radioModel == com.eastmanlabs.hamcompanion.radio.RadioModel.UvPro)), onClick = {
                    val plan = tune.takeUnless { setByHand }; confirm = null; Winlink.connect(ctx, target, plan); page = Page.Log; reading = null
                }) { Text(if (target == ConnectTarget.Internet) "Connect" else "Key up and connect") }
            },
            dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
    }
}

/** What the built-in modem's radio is doing, with how loud it hears the band. */
@Composable
internal fun HfRadioLine(r: HfRadio) {
    val l = r.level
    Text(when {
        r.sending -> "Transmitting"
        l == null -> "Listening"
        l.tooLoud -> "Listening · level ${l.db} dB, too loud: check the radio's volume"
        l.tooQuiet -> "Listening · hears almost nothing: check the antenna and the radio's volume"
        else -> "Listening · level ${l.db} dB"
    }, color = if (r.sending) HamColors.Red else if (l != null && (l.tooLoud || l.tooQuiet)) HamColors.Amber else HamColors.Secondary, fontSize = 12.sp)
}

/** The HF radio's side: which gateway and frequency, and the modem that runs the radio. */
@Composable
internal fun HfSetup(gateway: HfGateway?, located: Boolean, builtIn: Boolean, canBuiltIn: Boolean, onBuiltIn: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    // Looked up again on every return to the app, which may be right after installing it.
    val shown by androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val xara = remember(shown) { ctx.packageManager.getLaunchIntentForPackage(XARA_PACKAGE) }
    var plugged by remember { mutableStateOf(pluggedCh340(ctx) != null) }
    if (builtIn) LaunchedEffect(shown) { while (true) { plugged = pluggedCh340(ctx) != null; kotlinx.coroutines.delay(1_000) } }
    if (canBuiltIn) {
        Segmented(listOf("Built-in modem", "XARA app"), if (builtIn) 0 else 1, { onBuiltIn(it == 0) })
        Spacer(Modifier.height(8.dp))
    }
    Group {
        GroupRow(gateway?.let { "${it.call} · ${it.dialMhz} MHz" } ?: if (located) "No gateways listed on this band" else "Open the Map tab once to get your location",
            sub = gateway?.let { if (builtIn) "The app sets this on the radio, upper sideband (USB)" else "Set the radio to this, upper sideband (USB)" }, first = true)
        if (builtIn) GroupRow(if (plugged) "Radio plugged in" else "No (tr)uSDX plugged in",
            sub = if (plugged) "Its frequency is checked before anything is sent" else "Use a USB data cable, and turn the radio on")
        else GroupRow(if (xara != null) "Open the XARA modem" else "Get the XARA modem",
            sub = if (xara != null) "Pick your radio there and press Start, then come back" else "A separate free app that runs the radio. It isn't installed",
            onClick = { runCatching { ctx.startActivity(xara ?: android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(XARA_URL))) } })
    }
    if (!builtIn) HfRigControl(gateway)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Experimental: not tried with a real radio yet", color = HamColors.Amber, fontSize = 12.sp, modifier = Modifier.weight(1f).padding(start = 6.dp))
        InfoButton("Winlink with a (tr)uSDX", if (builtIn) "1. Connect an antenna made for the band.\n\n" +
            "2. Plug the (tr)uSDX into the phone with a USB data cable and turn it on. It needs firmware with sound over USB.\n\n" +
            "3. Pick a band and a gateway, and listen on its frequency.\n\n" +
            "4. Tap Connect. The app sets the frequency, checks it and calls.\n\n" +
            "Stay on this page: leaving it or locking the phone ends the session and stops the radio. Turning the phone is fine.\n\n" +
            "Keep the radio's power switch in reach. If the USB cable comes loose while it's transmitting, the app can't stop it.\n\n" +
            "If the built-in modem doesn't work for you, or for another radio, use the separate XARA app. In the US, sending data on these bands takes a General license or higher."
        else "1. Install XARA. It's a modem compatible with VARA HF.\n\n" +
            "2. Plug the (tr)uSDX into the phone with a USB data cable.\n\n" +
            "3. In XARA, enter your callsign, set Connection to (tr)uSDX and an HF mode, then press Start.\n\n" +
            "4. Set the radio to the gateway's frequency, in upper sideband (USB). The app can do this for an FT-891 or a G90.\n\n" +
            "5. Come back here and connect.\n\n" +
            "Other radios work too, through a USB sound card such as a Digirig. In the US, sending data on these bands takes a General license or higher.")
    }
}

/** Reads and sets an HF radio's frequency over its own cable. It never makes the radio transmit. */
@Composable
internal fun HfRigControl(gateway: HfGateway?, plugged: (android.content.Context, HfRig) -> android.hardware.usb.UsbDevice? = ::pluggedRig) {
    val ctx = LocalContext.current
    val prefs = remember { WinlinkPrefs(ctx) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var rig by remember { mutableStateOf(prefs.hfRig) }
    var busy by remember { mutableStateOf(false) }
    var heard by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var stopAsking by remember { mutableStateOf({}) }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { stopAsking() } }
    fun run(r: HfRig, work: ((Int) -> RadioCable) -> RigState) {
        problem = null; stopAsking()
        val device = plugged(ctx, r) ?: run { heard = null; problem = "No ${r.label} found. Turn it on and plug its control cable into the phone."; return }
        stopAsking = com.eastmanlabs.hamcompanion.sdr.askForUsb(ctx, device) { yes ->
            if (!yes) problem = "Android didn't let the app use the radio's USB cable. Try again and allow it."
            else if (!busy) {
                busy = true; heard = null
                scope.launch {
                    try { heard = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { work { speed -> openRigCable(ctx, device, speed) } }.text }
                    catch (e: java.io.IOException) { problem = e.message?.replaceFirstChar(Char::uppercase) }
                    finally { busy = false }
                }
            }
        }
    }
    GroupLabel("Set the frequency") { InfoButton("Radio control", "The app reads the radio's frequency and sets the gateway's, in upper sideband, over the radio's control cable. It never makes the radio transmit.\n\n" +
        "FT-891: plug the radio's own USB port into the phone. Set menu 05-08 CAT RTS to DISABLE. The app finds the speed in 05-06 by itself, and sets the mode to DATA-USB.\n\n" +
        "G90: use its USB control cable, or an interface such as a Digirig, in the COM socket. Turn split off. The app sets USB.\n\n" +
        "Set the frequency before you press Start in XARA, since only one app can use the cable at a time.") }
    Segmented(listOf("By hand") + HfRig.entries.map { it.label }, rig?.let { it.ordinal + 1 } ?: 0,
        { rig = HfRig.entries.getOrNull(it - 1); prefs.hfRig = rig; heard = null; problem = null }, enabled = !busy)
    Spacer(Modifier.height(8.dp))
    rig?.let { r ->
        Group {
            GroupRow("Read the ${r.label}", sub = if (busy) "Asking the radio…" else heard ?: "Shows its frequency and mode", first = true, onClick = { if (!busy) run(r) { readRig(r, it) } })
            gateway?.let { g -> GroupRow("Set it to ${g.dialMhz} MHz", sub = "${g.call} · changes the radio's frequency and mode", onClick = { if (!busy) run(r) { tuneRig(r, g.dialHz, it) } }) }
        }
        problem?.let { AlertCard(it) }
    }
}

private fun emptyText(box: Int) = when (box) { 0 -> "No mail yet. Connect to fetch it."; 1 -> "Nothing waiting to send."; else -> "Nothing sent yet." }
