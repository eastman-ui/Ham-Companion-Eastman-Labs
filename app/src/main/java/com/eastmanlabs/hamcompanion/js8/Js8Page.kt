package com.eastmanlabs.hamcompanion.js8

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.eastmanlabs.hamcompanion.aprs.ListenPrefs
import com.eastmanlabs.hamcompanion.geo.maidenhead
import com.eastmanlabs.hamcompanion.sdr.Ft8Station
import com.eastmanlabs.hamcompanion.sdr.askForUsb
import com.eastmanlabs.hamcompanion.sdr.whereText
import com.eastmanlabs.hamcompanion.ui.Group
import com.eastmanlabs.hamcompanion.ui.GroupLabel
import com.eastmanlabs.hamcompanion.ui.GroupRow
import com.eastmanlabs.hamcompanion.ui.InfoButton
import com.eastmanlabs.hamcompanion.ui.LargeTitle
import com.eastmanlabs.hamcompanion.ui.OutlinedButton
import com.eastmanlabs.hamcompanion.ui.PrimaryButton
import com.eastmanlabs.hamcompanion.ui.Segmented
import com.eastmanlabs.hamcompanion.ui.Tag
import com.eastmanlabs.hamcompanion.ui.TextButton
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import com.eastmanlabs.hamcompanion.winlink.pluggedCh340
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal const val JS8_UNTESTED = "This hasn't been tried on the air yet. So far it has only run with simulated signals."
private const val ABOUT = "$JS8_UNTESTED\n\n" +
    "JS8 sends short typed messages with very weak signals. The app reads and makes the tones itself, so it only needs the radio's sound:\n\n" +
    "• Microphone: lay the phone next to the radio's speaker, somewhere quiet.\n" +
    "• USB sound: radios with a sound card inside, such as the QMX, IC-7300 and IC-705, on a USB-C adapter.\n" +
    "• (tr)uSDX: one USB data cable carries everything. The app sets the frequency and switches the radio to transmit. It needs firmware with sound over USB.\n" +
    "• SDR receiver: listening only, on 12 m and up.\n\n" +
    "Set other radios to upper sideband on a frequency from the list. The phone's clock must be right to about a second. Phones set to automatic time are.\n\n" +
    "The app can't switch other radios to transmit. To send with them, turn on the radio's VOX, which transmits when it hears sound."
private const val BEFORE_SENDING = "The app plays the message as sound in the next turns. If the radio has VOX on, it goes on the air.\n\n" +
    "• Use a frequency and mode your license allows.\n• Use low power: the radio transmits without a break during a turn.\n• Turn the volume down until the radio's ALC barely moves.\n• Silence calls and notifications, which would be heard too."
private const val BEFORE_TRUSDX = "The app switches the (tr)uSDX to transmit in the next turns.\n\n" +
    "• Connect an antenna made for the band, and listen first.\n• Use a frequency and mode your license allows.\n• The radio transmits without a break during a turn. Let it cool if it gets hot.\n" +
    "• Stay on this page: leaving it or locking the phone stops the radio.\n\nKeep the radio's power switch in reach. If the USB cable comes loose while it's transmitting, the app can't stop it."
/** The bands a (tr)uSDX can have. */
private val TRUSDX_DIALS = JS8_DIALS.filter { it.second < 29_000_000 }

/** What to say above the messages. */
internal fun js8Status(turns: Int, messages: Int): String = when {
    messages > 0 -> "$messages message${if (messages == 1) "" else "s"} heard"
    turns == 0 -> "Listening. The first messages show after a full 15-second turn."
    turns < 8 -> "Nothing yet. Listening again."
    else -> "Nothing after $turns turns. The band may be quiet."
}

/** How the sound coming in is, in words. */
internal fun js8Loudness(level: Float): String = when { level < 0.001f -> "No sound. Turn the radio up"; level > 0.95f -> "Too loud. Turn the radio down"; else -> "Sound is coming in" }

@Composable
internal fun Js8Row(m: Js8Text, me: Pair<Double, Double>?, mine: String, time: SimpleDateFormat, onClick: (() -> Unit)? = null) = Column(
    Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 5.dp)) {
    val own = mine.isNotEmpty() && m.from == mine; val toMe = mine.isNotEmpty() && m.to == mine
    Text(js8Line(m), color = if (toMe) HamColors.Amber else if (own) HamColors.Secondary else HamColors.Text, fontSize = 15.sp, fontWeight = if (toMe) FontWeight.SemiBold else FontWeight.Normal)
    val where = m.grid?.takeIf { !own }?.let { Ft8Station(m.from.orEmpty(), it, m.db, "", m.at).whereText(me) }
    Text(listOfNotNull(time.format(Date(m.at)), if (own) "Sent" else (if (m.db < 0) "−" else "+") + Math.abs(m.db) + " dB", m.speed.label.takeIf { m.speed != Js8Speed.Normal }, where, "Damaged".takeIf { m.checked == false }).joinToString(" · "),
        color = HamColors.Secondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** The messages on the Receiver page. */
@Composable
internal fun Js8Panel(heard: Js8Listener, me: Pair<Double, Double>?, hz: Long, onTune: (Long) -> Unit) {
    val time = remember { SimpleDateFormat("h:mm:ss", Locale.US) }
    Column(Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(12.dp)).background(HamColors.Panel).padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(js8Status(heard.turns, heard.messages.size), color = HamColors.Secondary, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Tag("Experimental", HamColors.Amber)
            InfoButton("JS8", ABOUT)
        }
        Segmented(JS8_SDR.map { it.first }, JS8_SDR.indexOfFirst { it.second == hz }, { onTune(JS8_SDR[it].second) }, Modifier.padding(vertical = 6.dp))
        heard.messages.take(12).forEach { Js8Row(it, me, "", time) }
    }
}

/** Messages → JS8. With an RT-950 it can also run that radio's own JS8 screen, [onRadio]. Leaving the page or the app stops the sound. */
@Composable
fun Js8Page(prefs: ListenPrefs, location: () -> Pair<Double, Double>?, rt950: Boolean, onSdr: () -> Unit, onRadio: @Composable () -> Unit) {
    var own by rememberSaveable { mutableIntStateOf(1) }
    if (rt950) Segmented(listOf("This phone", "RT-950"), own, { own = it }, Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
    if (rt950 && own == 1) { onRadio(); return }
    val vm: Js8ViewModel = viewModel()
    val activity = LocalActivity.current; val owner = LocalLifecycleOwner.current; val ctx = LocalContext.current
    DisposableEffect(owner) {
        fun leave() { if (activity?.isChangingConfigurations != true) vm.phone.stop() }
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) leave() }
        owner.lifecycle.addObserver(o); onDispose { owner.lifecycle.removeObserver(o); leave() }
    }
    var usb by rememberSaveable { mutableStateOf(Js8Source.Microphone) }
    var stopAsking by remember { mutableStateOf({}) }
    DisposableEffect(Unit) { onDispose { stopAsking() } }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { yes ->
        if (yes) vm.phone.start(usb) else vm.phone.error = "The app needs the microphone permission to hear the radio, also over USB. You can allow it in the phone's settings for Ham Companion."
    }
    val words by produceState<Js8Words?>(null) { value = withContext(Dispatchers.Default) { Js8WordList.of(ctx.applicationContext).also { it.longest("A") } } }
    Js8Content(vm.phone, prefs.callsign, remember { location() }, words, onSdr) { source, hz ->
        if (source == Js8Source.Trusdx) {
            val radio = pluggedCh340(ctx); stopAsking()
            if (radio == null) vm.phone.error = "No (tr)uSDX found. Turn it on and plug it in with a USB data cable."
            else stopAsking = askForUsb(ctx, radio) { yes -> if (yes) vm.phone.start(source, hz) else vm.phone.error = "Android didn't let the app use the radio's USB cable. Tap (tr)uSDX again and allow it." }
            return@Js8Content
        }
        usb = source
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) vm.phone.start(source) else ask.launch(Manifest.permission.RECORD_AUDIO)
    }
}

@Composable
internal fun Js8Content(phone: Js8Phone, call: String, me: Pair<Double, Double>?, words: Js8Words?, onSdr: () -> Unit, onStart: (Js8Source, Long) -> Unit) {
    val view = LocalView.current
    DisposableEffect(phone.listening) { view.keepScreenOn = phone.listening; onDispose { view.keepScreenOn = false } }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        LargeTitle("JS8") {
            Tag("Experimental", HamColors.Amber)
            InfoButton("JS8", ABOUT)
            if (phone.listening) TextButton(onClick = phone::stop) { Text("Stop") }
        }
        if (phone.listening) Talking(phone, call, me, words, Modifier.weight(1f)) else Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { Idle(phone, me, call, onSdr, onStart) }
    }
}

private fun mhz(hz: Long) = String.format(Locale.US, "%.3f", hz / 1e6)

@Composable
private fun Idle(phone: Js8Phone, me: Pair<Double, Double>?, call: String, onSdr: () -> Unit, onStart: (Js8Source, Long) -> Unit) {
    var band by rememberSaveable { mutableIntStateOf(TRUSDX_DIALS.indexOfFirst { it.first == "40 m" }) }
    var trusdx by remember { mutableStateOf(phone.trusdxPlugged()) }
    var plugged by remember { mutableStateOf(phone.usbName()) }
    LaunchedEffect(phone) { while (true) { delay(1_000); plugged = phone.usbName(); trusdx = phone.trusdxPlugged() } }
    Text("Short typed messages over very weak signals. $JS8_UNTESTED", color = HamColors.Text, fontSize = 14.sp, modifier = Modifier.padding(vertical = 4.dp))
    phone.error?.let { Text(it, color = HamColors.Amber, fontSize = 14.sp, modifier = Modifier.padding(vertical = 8.dp)) }
    GroupLabel("Listen with")
    Group {
        GroupRow("Microphone", sub = "Lay the phone next to the radio's speaker", first = true, onClick = { onStart(Js8Source.Microphone, 0) })
        GroupRow("USB sound", sub = plugged?.let { "Found $it" } ?: "Plug in a radio that has a sound card", onClick = { onStart(Js8Source.UsbSound, 0) }.takeIf { plugged != null })
        GroupRow("(tr)uSDX", sub = if (trusdx) "Tap to listen on ${mhz(TRUSDX_DIALS[band].second)} MHz" else "Plug it in with a USB data cable, and turn it on", onClick = { onStart(Js8Source.Trusdx, TRUSDX_DIALS[band].second) }.takeIf { trusdx })
        GroupRow("SDR receiver", sub = "Listening only, on 12 m and up", onClick = onSdr)
    }
    if (trusdx) {
        GroupLabel("(tr)uSDX band, in meters")
        Segmented(TRUSDX_DIALS.map { it.first.removeSuffix(" m") }, band, { band = it })
    }
    GroupLabel("Set other radios to upper sideband on")
    Group { Text(JS8_DIALS.joinToString("  ·  ") { (band, hz) -> "${band.replace(' ', '\u00A0')}\u00A0${mhz(hz)}" }, color = HamColors.Text, fontSize = 14.sp, lineHeight = 22.sp, modifier = Modifier.padding(12.dp)) }
    val before = phone.listener.messages
    if (before.isNotEmpty()) {
        val time = remember { SimpleDateFormat("h:mm:ss", Locale.US) }
        GroupLabel("Heard before")
        before.take(30).forEach { Js8Row(it, me, call, time) }
    }
}

@Composable
private fun Talking(phone: Js8Phone, call: String, me: Pair<Double, Double>?, words: Js8Words?, modifier: Modifier) {
    val time = remember { SimpleDateFormat("h:mm:ss", Locale.US) }
    var to by rememberSaveable { mutableStateOf("") }
    var text by rememberSaveable { mutableStateOf("") }
    var speed by rememberSaveable { mutableIntStateOf(Js8Speed.Normal.ordinal) }
    var understood by rememberSaveable(phone.source) { mutableStateOf(false) }
    var asked by remember { mutableStateOf<(() -> Unit)?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    val heard = phone.listener.messages
    Column(modifier) {
        if (phone.source == Js8Source.Trusdx) Text("(tr)uSDX on ${mhz(phone.hz)} MHz, upper sideband", color = HamColors.Secondary, fontSize = 13.sp)
        Text(js8Status(phone.listener.turns, heard.count { it.from != call || call.isEmpty() }), color = HamColors.Secondary, fontSize = 13.sp)
        Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            LinearProgressIndicator({ kotlin.math.sqrt(phone.level.coerceIn(0f, 1f)) }, Modifier.weight(1f), color = if (phone.level > 0.95f) HamColors.Amber else HamColors.Green)
            Text(js8Loudness(phone.level), color = HamColors.Secondary, fontSize = 12.sp)
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(heard) { m -> Js8Row(m, me, call, time, onClick = { m.from?.takeIf { it != call }?.let { to = it } }) }
        }
        val sending = phone.sending
        if (call.isEmpty()) Text("To send, add your callsign in Settings.", color = HamColors.Secondary, fontSize = 13.sp, modifier = Modifier.padding(vertical = 10.dp))
        else if (sending != null) Column(Modifier.fillMaxWidth().padding(vertical = 8.dp).clip(RoundedCornerShape(12.dp)).background(HamColors.Panel).padding(12.dp)) {
            Text(phone.progress, color = HamColors.Amber, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(sending, color = HamColors.Text, fontSize = 15.sp)
            OutlinedButton(onClick = phone::stopSending, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) { Text("Stop sending", color = HamColors.Amber) }
        } else {
            val grid = remember(me) { me?.let { maidenhead(it.first, it.second).take(4) } }
            fun send(command: String?, said: String, all: Boolean = false) {
                val go = {
                    problem = if (phone.send(call, grid, if (all) null else to.ifBlank { null }, command, said, Js8Speed.entries[speed])) { if (command == null) text = ""; null } else "JS8 can't send some of those characters."
                }
                if (understood) go() else asked = go
            }
            val goodTo = to.isEmpty() || Regex("@?[A-Z0-9/]{3,11}").matches(to)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(to, { to = it.uppercase().filter { c -> c.isLetterOrDigit() || c in "@/" }.take(11) }, Modifier.weight(1f), label = { Text("To") }, placeholder = { Text("Everyone") }, singleLine = true, isError = !goodTo)
                OutlinedTextField(text, { text = it.uppercase().take(120) }, Modifier.weight(2f), label = { Text("Message") }, singleLine = true)
            }
            val seconds = remember(to, text, speed, words) { if (text.isBlank() || !goodTo || words == null) null else js8Seconds(call, to.ifBlank { null }, text, Js8Speed.entries[speed], words) }
            Segmented(Js8Speed.entries.map { it.label }, speed, { speed = it }, Modifier.padding(vertical = 6.dp))
            (problem ?: phone.error)?.let { Text(it, color = HamColors.Amber, fontSize = 13.sp) }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = { send("CQ CQ CQ", "", all = true) }, enabled = words != null) { Text("CQ") }
                OutlinedButton(onClick = { send("SNR?", "") }, enabled = goodTo && to.isNotEmpty() && words != null) { Text("Ask report") }
                val db = heard.firstOrNull { it.from == to }?.db
                OutlinedButton(onClick = { send("SNR", "$db") }, enabled = goodTo && db != null && words != null) { Text("Report", maxLines = 1) }
            }
            PrimaryButton(if (seconds == null) "Send" else "Send · $seconds seconds", onClick = { send(null, text) }, enabled = seconds != null, modifier = Modifier.padding(vertical = 6.dp))
        }
    }
    asked?.let { go ->
        AlertDialog(onDismissRequest = { asked = null }, title = { Text("Before you send") }, text = { Text(if (phone.source == Js8Source.Trusdx) BEFORE_TRUSDX else BEFORE_SENDING) },
            confirmButton = { TextButton(onClick = { asked = null; understood = true; go() }) { Text("Send") } }, dismissButton = { TextButton(onClick = { asked = null }) { Text("Cancel") } })
    }
}
