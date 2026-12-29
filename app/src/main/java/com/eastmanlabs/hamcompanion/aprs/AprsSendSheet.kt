package com.eastmanlabs.hamcompanion.aprs

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Button
import com.eastmanlabs.hamcompanion.ui.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import com.eastmanlabs.hamcompanion.ui.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
import com.eastmanlabs.hamcompanion.ui.HamCard
import com.eastmanlabs.hamcompanion.ui.SectionLabel
import com.eastmanlabs.hamcompanion.ui.Tag
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import kotlinx.coroutines.launch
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

/** Compose and send APRS messages or a position on the radio, with a frequency/coverage recommendation. */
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
    var to by remember { mutableStateOf(replyTo.orEmpty()) }
    var text by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) } // packet text → what to do
    var status by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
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

    fun send(info: String, after: () -> Unit) {
        if (!prefs.hasCallsign) { status = NO_CALLSIGN; return }
        sending = true; status = "Sending…"
        scope.launch {
            val err = if (viaInternet) {
                val code = internetPrefs.passcode()
                if (code == null) "Set your APRS-IS passcode first."
                else AprsInternetSender().send(call, code, info)
            } else sendNow(Radio.aprsLink(ctx), Radio.aprsAddress(ctx), aprsFrame(call, info), keepOpen = prefs.radioOn)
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

    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState())) {
        Text("Send on APRS", fontWeight = FontWeight.Bold, fontSize = 20.sp)
        if (hiram) AlertCard(com.eastmanlabs.hamcompanion.radio.ferrite.HIRAM_APRS_TEXT)
        else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!viaInternet, { pickedInternet = false }, label = { Text("Radio") })
            FilterChip(viaInternet, { pickedInternet = true }, label = { Text("Internet") })
        }
        val digi = here?.let { (lat, lon) -> nearestRfDigi(heard, lat, lon) }
        if (viaInternet) {
            Text("APRS-IS sends over the internet. Packets may be gated to radio by an IGate.", fontSize = 13.sp, color = HamColors.Secondary)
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
        } else AlertCard(buildString {
            append("Tune the radio to 144.390 MHz (US APRS) ")
            append(digi?.let { (d, mi) -> "Nearest digipeater your radio has heard: ${d.call}, %.1f mi.".format(mi) }
                ?: "No digipeater heard on the radio yet; turn on Radio listening for a few minutes to check coverage.")
        }, color = HamColors.Blue)
        if (!prefs.hasCallsign) AlertCard(NO_CALLSIGN)
        else Text("Sending as $call · asks before every send", color = HamColors.Secondary, fontSize = 12.sp)

        SectionLabel("Message")
        // Suggestions: people you've messaged, then who messaged you, then stations heard most recently.
        com.eastmanlabs.hamcompanion.ui.ToField(to, { to = it.uppercase().trim() },
            sent.map { it.to } + inbox.map { it.from } + heard.map { it.call }, "To (callsign)", Modifier.fillMaxWidth())
        OutlinedTextField(text, { text = it.take(67) }, Modifier.fillMaxWidth(), label = { Text("Message") },
            supportingText = { Text("${text.length}/67") })
        val problem = messageProblem(to, text)
            ?: if (text.any { it.code !in 32..126 }) "Use printable ASCII" else null
        val routeReady = prefs.hasCallsign && (!viaInternet || configured)
        Button(enabled = problem == null && routeReady && !sending, modifier = Modifier.fillMaxWidth(), onClick = {
            val id = log.nextId()
            val info = messageInfo(to, text, id)
            confirm = preview(info) to {
                send(info) { log.add(SentMessage(to, text, id, System.currentTimeMillis())); sent = log.list(); text = "" }
            }
        }) { Text(problem?.takeIf { to.isNotEmpty() || text.isNotEmpty() } ?: "Send message") }

        QuickFills(inbox, { t, m -> to = t; text = m; status = null }, { status = it })

        SectionLabel("Position")
        OutlinedButton(enabled = here != null && routeReady && !sending, modifier = Modifier.fillMaxWidth(), onClick = {
            val (lat, lon) = here ?: return@OutlinedButton
            val info = positionInfo(lat, lon, "Ham Companion")
            confirm = preview(info) to { send(info) {} }
        }) { Text(if (here != null) "Send my position" else "Position unknown — open the Map tab") }

        status?.let { Text(it, color = HamColors.Amber, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp)) }

        if (sent.isNotEmpty()) SectionLabel("Sent")
        sent.forEach { m ->
            val acked = m.id in ackedIds(acks, m.to)
            val rejected = !acked && m.id in rejectedIds(acks, m.to)
            HamCard {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("→ ${m.to}", fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    when {
                        acked -> Tag("Received", HamColors.Green)
                        rejected -> Tag("Rejected", HamColors.Amber)
                        else -> Tag("No ack yet", HamColors.Secondary)
                    }
                }
                Text(m.text, fontSize = 13.sp)
                if (!acked) TextButton(onClick = {
                    val info = messageInfo(m.to, m.text, m.id)
                    confirm = preview(info) to { send(info) {} }
                }, enabled = !sending && routeReady) { Text("Send again") }
            }
        }
    }

    confirm?.let { (packet, go) ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(if (viaInternet) "Submit to APRS-IS?" else "Transmit now?") },
            text = { Text((if (viaInternet) "This packet may be gated to RF:\n\n" else "The radio will key up on its current channel and send:\n\n") + packet) },
            confirmButton = { TextButton(onClick = { confirm = null; go() }) { Text(if (viaInternet) "Send online" else "Transmit") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
}
