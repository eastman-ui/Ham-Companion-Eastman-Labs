package com.eastmanlabs.hamcompanion.aprs

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import com.eastmanlabs.hamcompanion.ui.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import com.eastmanlabs.hamcompanion.ui.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.eastmanlabs.hamcompanion.radio.Radio
import com.eastmanlabs.hamcompanion.radio.sendNow
import com.eastmanlabs.hamcompanion.ui.AlertCard
import com.eastmanlabs.hamcompanion.ui.Group
import com.eastmanlabs.hamcompanion.ui.GroupLabel
import com.eastmanlabs.hamcompanion.ui.GroupRow
import com.eastmanlabs.hamcompanion.ui.InfoButton
import com.eastmanlabs.hamcompanion.ui.SectionLabel
import com.eastmanlabs.hamcompanion.ui.Segmented
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import com.eastmanlabs.hamcompanion.winlink.OpenDraft
import com.eastmanlabs.hamcompanion.winlink.WinlinkDb
import com.eastmanlabs.hamcompanion.winlink.WinlinkPrefs
import com.eastmanlabs.hamcompanion.winlink.attachmentsOf
import com.eastmanlabs.hamcompanion.winlink.composeOutbox
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

data class SentMessage(val to: String, val text: String, val id: String, val at: Long)

/** Messages this phone has sent, newest first (last 50), and the next message id. */
class SentLog(ctx: Context) {
    private val p = ctx.getSharedPreferences("aprs_sent", Context.MODE_PRIVATE)
    fun list(): List<SentMessage> = runCatching {
        val a = JSONArray(p.getString("sent", "[]"))
        (0 until a.length()).map { a.getJSONObject(it) }.map { SentMessage(it.getString("to"), it.getString("text"), it.getString("id"), it.getLong("at")) }
    }.getOrDefault(emptyList())
    fun add(m: SentMessage) {
        val a = JSONArray()
        (listOf(m) + list()).take(50).forEach { a.put(JSONObject().put("to", it.to).put("text", it.text).put("id", it.id).put("at", it.at)) }
        p.edit().putString("sent", a.toString()).apply()
    }
    fun nextId(): String { val n = p.getInt("next", 1); p.edit().putInt("next", if (n >= 999) 1 else n + 1).apply(); return n.toString() }
}

/** What the send page is for; each keeps its own text. */
private enum class SendTo(val label: String, val address: String?) { Station("Message", null), Phone("Text", "SMS"), Winlink("Winlink", APRS_LINK), Position("Position", null) }

/** Talking with Winlink, started by the operator: until [until] its messages are confirmed the way they were asked for. */
private class WinlinkTalk(val internet: Boolean, val until: Long)

private class AskSend(val packets: String, val go: () -> Unit)

/** An email that can go to Winlink by APRS. [save] puts it in the outbox if it isn't there yet and returns its id. */
private class WaitingMail(val key: String, val to: String, val subject: String, val note: String?, val mail: AprsMail, val save: suspend () -> String)

/** Compose and send APRS messages, texts, Winlink email or a position, by radio or over the internet. */
@Composable
fun AprsSendSheet(dao: AprsDao, prefs: ListenPrefs, replyTo: String?) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val log = remember { SentLog(ctx) }
    var sent by remember { mutableStateOf(log.list()) }
    val heard by dao.stationsFlow().collectAsStateWithLifecycle(emptyList())
    val inbox by dao.inboxFlow().collectAsStateWithLifecycle(emptyList())
    val acks by dao.acksFlow().collectAsStateWithLifecycle(emptyList())
    val here by lastLocation.collectAsStateWithLifecycle()
    var mode by remember { mutableStateOf(SendTo.entries.firstOrNull { it.address != null && it.address == replyTo?.trim()?.uppercase() } ?: SendTo.Station) }
    var typedTo by remember { mutableStateOf(replyTo.orEmpty().takeIf { mode == SendTo.Station }.orEmpty()) }
    val texts = remember { mutableStateMapOf<SendTo, String>() }
    var confirm by remember { mutableStateOf<AskSend?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    var mailJob by remember { mutableStateOf<Job?>(null) }
    val call = prefs.aprsCall
    val internetPrefs = remember { AprsInternetPrefs(ctx) }
    val hiram = com.eastmanlabs.hamcompanion.radio.ferrite.rememberHiramSelected() // no packet on Hiram: internet only
    var pickedInternet by remember { mutableStateOf(false) }
    val viaInternet = hiram || pickedInternet
    var configured by remember { mutableStateOf(internetPrefs.configured) }
    var passcode by remember { mutableStateOf("") }
    var setup by remember { mutableStateOf(false) }
    fun preview(info: String) = if (viaInternet) internetPacket(call, info).orEmpty()
        else "$call>APZHC0,WIDE1-1,WIDE2-1:$info"

    /** Sends one packet; returns what went wrong, or null. */
    suspend fun transmit(info: String, internet: Boolean = viaInternet): String? = if (internet) {
        val code = internetPrefs.passcode()
        if (code == null) "Set your APRS-IS passcode first."
        else AprsInternetSender().send(call, code, info)
    } else sendNow(Radio.aprsLink(ctx), Radio.aprsAddress(ctx), aprsFrame(call, info), keepOpen = prefs.radioOn)

    var talk by remember { mutableStateOf<WinlinkTalk?>(null) }
    fun startTalk() { talk = WinlinkTalk(viaInternet, System.currentTimeMillis() + WINLINK_ACK_MS) }
    // Only after the operator sent Winlink something from this page, and only while it's open.
    LaunchedEffect(talk) {
        val t = talk ?: return@LaunchedEffect
        withTimeoutOrNull((t.until - System.currentTimeMillis()).coerceAtLeast(0)) {
            AprsRepository.of(ctx).toMe.collect { m ->
                val ack = winlinkAck(m, call) ?: return@collect
                // The radio may be busy with the app's own next line. If it stays busy, Winlink repeats the message.
                for (i in 1..5) if (transmit(ack, t.internet) == null) break else delay(2_000)
            }
        }
        talk = null
    }

    fun send(info: String, after: () -> Unit) {
        if (!prefs.hasCallsign) { status = NO_CALLSIGN; return }
        sending = true; status = "Sending…"
        scope.launch {
            val err = transmit(info)
            status = err ?: when {
                // Acks come back through the listener; without it "Received" can't appear.
                !prefs.internetOn && !prefs.radioOn -> if (hiram) "Sent. Turn on Internet listening to see when it's received." else "Sent. Turn on Internet or Radio listening to see when it's received."
                viaInternet -> "Submitted to APRS-IS. Watch Sent for Received."
                else -> "Sent on the air. Watch Sent for Received."
            }
            if (err == null) after()
            sending = false
        }
    }

    val routeReady = prefs.hasCallsign && (!viaInternet || configured)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState())) {
        Text("Send on APRS", fontWeight = FontWeight.Bold, fontSize = 20.sp, modifier = Modifier.padding(bottom = 8.dp))
        if (hiram) AlertCard(com.eastmanlabs.hamcompanion.radio.ferrite.HIRAM_APRS_TEXT)
        else Segmented(listOf("Radio", "Internet"), if (viaInternet) 1 else 0, { pickedInternet = it == 1 }, enabled = !sending)
        if (!prefs.hasCallsign) AlertCard(NO_CALLSIGN, Modifier.padding(top = 6.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text((if (viaInternet) "Over the internet" else "Radio on 144.390 MHz") + if (prefs.hasCallsign) " · sends as $call" else "",
                color = HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.weight(1f))
            val digi = here?.let { (lat, lon) -> nearestRfDigi(heard, lat, lon) }
            InfoButton(if (viaInternet) "Sending over the internet" else "Sending by radio", (if (viaInternet) "APRS-IS sends over the internet. An iGate near the other station may put it on the air."
                else "Tune the radio to 144.390 MHz, the APRS frequency in the US.\n\n" + (digi?.let { (d, mi) -> "Nearest digipeater your radio has heard: ${d.call}, %.1f mi.".format(mi) }
                    ?: "No digipeater heard on the radio yet. Turn on Radio listening for a few minutes to check coverage.")) + "\n\nThe app always asks before it sends. After you send something to Winlink, it also confirms Winlink's answers for 10 minutes while this page is open.")
        }
        if (viaInternet) {
            TextButton(onClick = { setup = !setup }) { Text(if (configured) "Manage APRS-IS passcode" else "Set APRS-IS passcode") }
            if (setup) {
                OutlinedTextField(passcode, { passcode = it.filter(Char::isDigit).take(5) }, Modifier.fillMaxWidth(),
                    singleLine = true, label = { Text("APRS-IS passcode") }, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                Row {
                    TextButton(enabled = validAprsPasscode(passcode), onClick = {
                        runCatching { internetPrefs.save(passcode) }.onSuccess {
                            configured = it; passcode = ""; setup = false
                        }.onFailure { status = "Couldn't save the passcode in Android Keystore." }
                    }) { Text("Save") }
                    if (configured) TextButton(onClick = { internetPrefs.clear(); configured = false; passcode = ""; setup = false }) { Text("Remove") }
                }
            }
        }
        Segmented(SendTo.entries.map { it.label }, mode.ordinal, { mode = SendTo.entries[it]; if (!sending) status = null })
        Spacer(Modifier.height(8.dp))

        when (mode) {
            SendTo.Station -> {
                // Suggestions: people you've messaged, then who messaged you, then stations heard most recently.
                com.eastmanlabs.hamcompanion.ui.ToField(typedTo, { typedTo = it.uppercase().trim() },
                    sent.map { it.to } + inbox.map { it.from } + heard.map { it.call }, "To (callsign)", Modifier.fillMaxWidth())
            }
            SendTo.Phone -> {
                GroupLabel("Text a phone") {
                    InfoButton("SMS gateway", "Both phone numbers must opt in at aprs.wiki first. The gateway texts from (866) 352-4096; save that number. " +
                        "Replies come back as APRS messages. An alias keeps the number off the air: add it once, then text @name. " +
                        "Everything is sent in the clear and archived.")
                }
                SendTiles(SMS_TILES, 2) { texts[mode] = it.text; status = null }
            }
            SendTo.Winlink -> {
                WinlinkByAprs(prefs, routeReady, sending, status.takeIf { mailJob?.isActive == true }, onStop = { mailJob?.cancel(); sending = false; status = "Stopped. Sending it again starts over from its first line." }) { w ->
                    val text = w.mail.lines.joinToString("\n")
                    val sender = AprsMailSender(log::nextId, { line, id -> transmit(messageInfo(APRS_LINK, line, id)) },
                        acked = { id, since -> dao.acks().firstOrNull { it.station == APRS_LINK && it.id == id && it.at >= since }?.let { !it.rejected } },
                        replies = { since -> dao.inbox().filter { it.from.uppercase() == APRS_LINK && it.at >= since }.sortedBy { it.at }.map { it.text } })
                    fun run(login: String?) {
                        sending = true; status = "Sending…"; startTalk()
                        mailJob = scope.launch {
                            try {
                                val refused = login?.let { status = "Logging in…"; sender.login(it) }
                                val id = w.save()
                                val result = refused?.let { MailResult.Failed(it) } ?: sender.send(w.mail.lines) { status = "Sending ${it + 1} of ${w.mail.lines.size}…" }
                                when (result) {
                                    is MailResult.Sent -> {
                                        WinlinkDb.get(ctx).mail().markSent(id)
                                        status = "Sent. Winlink answered: ${result.reply}"
                                    }
                                    MailResult.NoAnswer -> status = "Winlink got every line but hasn't said it accepted the email, so it's still in the outbox. Tap Check mail or look for its answer below before you send it again."

                                    is MailResult.Failed -> status = "Not sent. ${result.why} The email is still in the outbox."
                                    is MailResult.Login -> {
                                        val answer = WinlinkPrefs(ctx).password?.let { aprsLinkAnswer(result.question, it) }
                                        status = if (login != null) "Winlink didn't accept the login. Check your password in Settings → Winlink."
                                            else if (answer == null) "Winlink asks you to log in. Save your Winlink password in Settings → Winlink, then send the email again."
                                            else "Winlink asks you to log in first."
                                        if (login == null && answer != null) confirm = AskSend("Winlink asks for a login. This sends three characters of your password, then the email again from its first line:\n\n$answer\n$text") { run(answer) }
                                    }
                                }
                            } finally { sending = false }
                        }
                    }
                    confirm = AskSend("${w.mail.lines.size} messages to $APRS_LINK, one after another as Winlink confirms them. The app also confirms Winlink's answers for 10 minutes. Keep this page open.\n\n$text") { run(null) }
                }
                GroupLabel("Commands") {
                    InfoButton("Winlink by APRS", "Send a position first, so an iGate knows where you are. Winlink then asks you to log in: tap Log in to answer. A login lasts about 2 hours. " +
                        "Three characters of your Winlink password go out in the clear.\n\n# is the number Check mail gives each message.")
                }
                SendTiles(winlinkTiles { loginAnswer(inbox, WinlinkPrefs(ctx).password).onSuccess { texts[mode] = it; status = null }.onFailure { status = it.message } }, 3) { t ->
                    t.run?.invoke() ?: run { texts[mode] = t.text; status = null }
                }
            }
            SendTo.Position -> OutlinedButton(enabled = here != null && routeReady && !sending, modifier = Modifier.fillMaxWidth(), onClick = {
                val (lat, lon) = here ?: return@OutlinedButton
                val info = positionInfo(lat, lon, "Ham Companion")
                confirm = AskSend(preview(info)) { send(info) {} }
            }) { Text(if (here != null) "Send my position" else "Position unknown — open the Map tab") }
        }
        if (mode != SendTo.Position) {
            val to = mode.address ?: typedTo; val text = texts[mode].orEmpty()
            OutlinedTextField(text, { texts[mode] = plainAprs(it).take(67) }, Modifier.fillMaxWidth().padding(top = 4.dp),
                label = { Text(when (mode) { SendTo.Winlink -> "Command to $APRS_LINK"; SendTo.Phone -> "Message to SMS"; else -> "Message" }) },
                supportingText = { Text("${text.length}/67") })
            val problem = messageProblem(to, text)
            Button(enabled = problem == null && routeReady && !sending, modifier = Modifier.fillMaxWidth(), onClick = {
                val id = log.nextId(); val from = mode
                val info = messageInfo(to, text, id)
                confirm = AskSend(preview(info) + if (from == SendTo.Winlink) "\n\nThe app also confirms Winlink's answers for 10 minutes while this page is open." else "") {
                    if (from == SendTo.Winlink) startTalk()
                    send(info) { log.add(SentMessage(to, text, id, System.currentTimeMillis())); sent = log.list(); texts.remove(from) }
                }
            }) { Text(problem?.takeIf { text.isNotEmpty() || mode == SendTo.Station && to.isNotEmpty() } ?: if (mode == SendTo.Winlink) "Send command" else "Send message") }
        }

        // While an email is going out, its own card says how far it is.
        status?.takeIf { mode != SendTo.Winlink || mailJob?.isActive != true }?.let { Text(it, color = HamColors.Amber, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp)) }

        if (mode == SendTo.Winlink) {
            val answers = inbox.filter { it.from.trim().equals(APRS_LINK, true) }.sortedByDescending { it.at }.take(30)
            if (answers.isNotEmpty()) {
                SectionLabel("Winlink's answers")
                Group { answers.forEachIndexed { i, m ->
                    if (i > 0) HorizontalDivider(color = HamColors.Border, thickness = 0.5.dp, modifier = Modifier.padding(start = 12.dp))
                    // In full: these are whole sentences, or lines of an email.
                    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp)) {
                        Text(m.text.trim(), fontSize = 15.sp, color = HamColors.Text)
                        Text(java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(m.at)), fontSize = 12.sp, color = HamColors.Secondary)
                    }
                } }
            }
        }

        val shown = when (mode) { SendTo.Position -> emptyList(); SendTo.Station -> sent.filter { it.to != "SMS" && it.to != APRS_LINK }; else -> sent.filter { it.to == mode.address } }
        if (shown.isNotEmpty()) SectionLabel("Sent")
        if (shown.isNotEmpty()) Group { shown.forEachIndexed { i, m ->
            val acked = m.id in ackedIds(acks, m.to)
            val rejected = !acked && m.id in rejectedIds(acks, m.to)
            GroupRow(m.text, sub = (if (mode == SendTo.Station) "To ${m.to} · " else "") + when { acked -> "Received"; rejected -> "Rejected"; else -> "Not confirmed yet" }, first = i == 0,
                leading = { Box(Modifier.size(8.dp).background(if (acked) HamColors.Green else if (rejected) HamColors.Amber else HamColors.Secondary, CircleShape)) },
                trailing = if (acked) ({}) else ({ TextButton(onClick = {
                    val info = messageInfo(m.to, m.text, m.id)
                    confirm = AskSend(preview(info)) { send(info) {} }
                }, enabled = !sending && routeReady) { Text("Resend") } }))
        } }
    }

    confirm?.let { ask ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(if (viaInternet) "Submit to APRS-IS?" else "Transmit now?") },
            text = { Text((if (viaInternet) "This may be put on the air by an iGate:\n\n" else "The radio will key up on its current channel and send:\n\n") + ask.packets, Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton(onClick = { confirm = null; ask.go() }) { Text(if (viaInternet) "Send online" else "Transmit") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
}

/** The email waiting on the Winlink page, each with a Send button, and how far the one being sent is ([progress]). */
@Composable
private fun WinlinkByAprs(prefs: ListenPrefs, ready: Boolean, busy: Boolean, progress: String?, onStop: () -> Unit, onSend: (WaitingMail) -> Unit) {
    val ctx = LocalContext.current
    val db = remember { WinlinkDb.get(ctx).mail() }
    val outbox by db.folder("outbox").collectAsStateWithLifecycle(emptyList())
    val open by OpenDraft.current
    val waiting = remember(outbox, open) {
        val writing = open?.takeIf { it.to.isNotBlank() && (it.subject.isNotBlank() || it.body.isNotBlank()) }
        // Made ready to send the way the Winlink page saves it, so both send the same thing.
        listOfNotNull(writing?.let { d -> WaitingMail("open", d.to.trim(), d.subject, "Not saved yet", aprsMail(d.to, d.subject, d.body, from = prefs.callsign)) {
            val m = composeOutbox(prefs.callsign, d.to.trim(), d.subject.trim(), d.body)
            db.insert(m); d.replaces?.let { db.delete(it, "outbox") }; if (OpenDraft.current.value == d) OpenDraft.close()
            m.mid
        } }) + outbox.filter { it.mid != writing?.replaces }.map { m -> WaitingMail(m.mid, m.to, m.subject, null, aprsMail(m.to, m.subject, m.body, attachmentsOf(m).isNotEmpty(), prefs.callsign)) { m.mid } }
    }
    // Winlink's answers arrive through listening; without them there's no telling when to send the next line.
    val listening = prefs.internetOn || prefs.radioOn
    GroupLabel("Waiting in Winlink")
    if (progress != null) Group { GroupRow(progress, sub = "Keep this page open", first = true, trailing = { TextButton(onClick = onStop) { Text("Stop") } }) }
    else if (waiting.isEmpty()) Group { GroupRow("No email waiting", sub = "Write one on the Winlink page and save it to the outbox. It then shows here.", first = true) }
    else {
        if (!listening) AlertCard("Turn on Radio or Internet on the APRS page first, so the app can hear Winlink's answers.")
        Group { waiting.forEachIndexed { i, w ->
            GroupRow("To ${w.to}", sub = w.subject.ifBlank { "(no subject)" } + " · " + listOfNotNull(w.note, w.mail.problem ?: "${w.mail.lines.size} messages").joinToString(" · "), first = i == 0,
                trailing = { TextButton(onClick = { onSend(w) }, enabled = ready && listening && !busy && w.mail.problem == null) { Text("Send") } })
        } }
    }
}
