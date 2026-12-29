package com.eastmanlabs.hamcompanion.sdr

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.eastmanlabs.hamcompanion.geo.bearingCompass
import com.eastmanlabs.hamcompanion.geo.distanceMiles
import com.eastmanlabs.hamcompanion.map.distanceLabel
import com.eastmanlabs.hamcompanion.staging.stationsNear
import com.eastmanlabs.hamcompanion.station.Band
import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.StationQueries
import com.eastmanlabs.hamcompanion.station.airportType
import com.eastmanlabs.hamcompanion.ui.Group
import com.eastmanlabs.hamcompanion.ui.GroupLabel
import com.eastmanlabs.hamcompanion.ui.GroupRow
import com.eastmanlabs.hamcompanion.ui.InfoButton
import com.eastmanlabs.hamcompanion.ui.OutlinedButton
import com.eastmanlabs.hamcompanion.ui.PrimaryButton
import com.eastmanlabs.hamcompanion.ui.Segmented
import com.eastmanlabs.hamcompanion.ui.TextButton
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private const val ABOUT = "Listens with a USB receiver (RTL-SDR), such as a NooElec NESDR. It can't transmit.\n\n" +
    "• Plugged into this phone: needs a USB-C adapter and the free \"SDR driver\" app, which runs the receiver.\n" +
    "• On the network: a Raspberry Pi or computer running rtl_tcp -a 0.0.0.0. rtl_tcp has no password, so only use it on your own network. " +
    "It sends about 1 GB every 8 minutes, so use Wi-Fi.\n\n" +
    "Listening stops when you close this page or leave the app."

/** "162.55", "118.3 MHz" or "162550" (kHz) as Hz. */
internal fun parseHz(text: String): Long? {
    val v = text.trim().removeSuffix("MHz").trim().replace(',', '.').toDoubleOrNull()?.takeIf { it > 0 && it < 1e7 } ?: return null
    return ((if (v >= 10_000) v / 1000 else v) * 1_000_000).roundToLong()
}

/** 162.550 or 146.5125 */
internal fun mhzText(hz: Long): String = String.format(Locale.US, if (hz % 1000 == 0L) "%.3f" else "%.4f", hz / 1e6)

/** The frequency at [x] (0 to 1 across the picture), on the mode's usual steps. */
internal fun tapped(hz: Long, x: Float, step: Int): Long = ((hz + ((x - 0.5) * 2 * SPAN_HZ)) / step).roundToLong() * step

@Composable
fun SdrDialog(queries: StationQueries, location: () -> Pair<Double, Double>?, onDismiss: () -> Unit) {
    val vm: SdrViewModel = viewModel()
    val activity = LocalActivity.current
    val owner = LocalLifecycleOwner.current
    val close = { vm.stop(); onDismiss() }
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP && activity?.isChangingConfigurations != true) vm.stop() }
        owner.lifecycle.addObserver(o); onDispose { owner.lifecycle.removeObserver(o) }
    }
    LaunchedEffect(vm.radio.link) { if (vm.radio.link == SdrLink.On) vm.takeSound() }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        SdrPage(vm.radio, queries, location, close, vm::takeSound)
    }
}

@Composable
internal fun SdrPage(radio: SdrRadio, queries: StationQueries, location: () -> Pair<Double, Double>?, onClose: () -> Unit, onSound: () -> Unit) {
    val view = LocalView.current
    DisposableEffect(radio.link) { view.keepScreenOn = radio.link == SdrLink.On; onDispose { view.keepScreenOn = false } }
    Column(Modifier.fillMaxSize().background(HamColors.Background).safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("SDR receiver", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = HamColors.Text)
                Text(when (radio.link) { SdrLink.Off -> "Not connected"; SdrLink.Connecting -> "Connecting…"; SdrLink.On -> "Connected · ${radio.tuner?.name}" }, color = HamColors.Secondary, fontSize = 13.sp)
            }
            InfoButton("SDR receiver", ABOUT)
            TextButton(onClick = onClose) { Text("Close") }
        }
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            if (radio.link == SdrLink.On) Listening(radio, queries, location, onSound) else Connect(radio)
        }
    }
}

@Composable
private fun Connect(radio: SdrRadio) {
    val ctx = LocalContext.current
    var address by rememberSaveable { mutableStateOf(radio.host) }
    var getDriver by rememberSaveable { mutableStateOf(false) }
    val driver = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) radio.connectDriver()
        else radio.error = r.data?.getStringExtra("detailed_exception_message")?.let { "The SDR driver says: ${it.take(200)}" } ?: "The SDR driver didn't start. Check that the receiver is plugged in."
    }
    val idle = radio.link == SdrLink.Off
    radio.error?.let { Text(it, color = HamColors.Amber, fontSize = 14.sp, modifier = Modifier.padding(vertical = 8.dp)) }
    GroupLabel("Plugged into this phone")
    PrimaryButton("Connect USB receiver", enabled = idle, onClick = {
        radio.error = null
        try { driver.launch(driverIntent(radio.hz - SDR_OFFSET)) } catch (_: ActivityNotFoundException) { getDriver = true }
    })
    GroupLabel("On the network")
    OutlinedTextField(address, { address = it }, label = { Text("Address of the computer running rtl_tcp") }, placeholder = { Text("192.168.1.20") }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth())
    if (radio.link == SdrLink.Connecting) OutlinedButton(onClick = radio::stop, modifier = Modifier.padding(top = 8.dp)) { Text("Cancel") }
    else OutlinedButton(onClick = { radio.connectNetwork(address) }, enabled = address.isNotBlank(), modifier = Modifier.padding(top = 8.dp)) { Text("Connect to network receiver") }
    if (getDriver) AlertDialog(onDismissRequest = { getDriver = false }, title = { Text("Get the SDR driver app") },
        text = { Text("A receiver plugged into the phone needs the free \"SDR driver\" app by SDRtouch. Install it, plug in the receiver, then come back here.") },
        confirmButton = { TextButton(onClick = {
            getDriver = false
            try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$DRIVER_PACKAGE"))) }
            catch (_: ActivityNotFoundException) { radio.error = "Couldn't open Google Play. Search it for \"SDR driver\"." }
        }) { Text("Open Google Play") } },
        dismissButton = { TextButton(onClick = { getDriver = false }) { Text("Cancel") } })
}

@Composable
private fun Listening(radio: SdrRadio, queries: StationQueries, location: () -> Pair<Double, Double>?, onSound: () -> Unit) {
    var typing by rememberSaveable { mutableStateOf(false) }
    var picking by rememberSaveable { mutableStateOf(false) }
    val step = radio.mode.stepHz
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedButton(onClick = { radio.tune(radio.hz - step, radio.mode) }) { Text("−", Modifier.semantics { contentDescription = "Down ${step / 1000} kHz" }) }
        Column(Modifier.weight(1f).clickable(onClickLabel = "Type a frequency") { typing = true }.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(mhzText(radio.hz), fontSize = 30.sp, fontWeight = FontWeight.Bold, color = HamColors.Text, maxLines = 1)
            Text("MHz · tap to type", fontSize = 12.sp, color = HamColors.Secondary)
        }
        OutlinedButton(onClick = { radio.tune(radio.hz + step, radio.mode) }) { Text("+", Modifier.semantics { contentDescription = "Up ${step / 1000} kHz" }) }
    }
    Segmented(SdrMode.entries.map { it.label }, radio.mode.ordinal, { radio.pickMode(SdrMode.entries[it]) }, Modifier.padding(vertical = 6.dp))
    WaterfallView(radio)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        listOf(-SPAN_HZ, 0, SPAN_HZ).forEach { Text(mhzText(radio.hz + it), color = HamColors.Secondary, fontSize = 11.sp) }
    }
    Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(when { radio.muted -> "Sound off"; radio.hearing -> "Signal ${radio.signalDb.roundToInt().coerceAtLeast(0)} dB above noise"; else -> "Quiet" },
            color = if (radio.hearing && !radio.muted) HamColors.Green else HamColors.Secondary, fontSize = 14.sp, modifier = Modifier.weight(1f))
        TextButton(onClick = { if (radio.muted) onSound() else radio.muted = true }) { Text(if (radio.muted) "Sound on" else "Mute") }
        OutlinedButton(onClick = { picking = true }) { Text("Stations") }
    }
    if (radio.mode != SdrMode.Broadcast) {
        Text(if (radio.squelch < 1) "Squelch off" else "Squelch: ${radio.squelch.roundToInt()} dB above noise", color = HamColors.Text, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
        Slider(radio.squelch, { radio.pickSquelch(if (it < 1) 0f else it) }, valueRange = 0f..30f, modifier = Modifier.semantics { contentDescription = "Squelch" })
    }
    val steps = radio.tuner?.gains ?: 0
    if (steps > 1) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Gain: ${radio.gain?.let { "${it + 1} of $steps" } ?: "automatic"}", color = HamColors.Text, fontSize = 13.sp, modifier = Modifier.weight(1f))
            if (radio.gain != null) TextButton(onClick = { radio.pickGain(null) }) { Text("Automatic") }
        }
        Slider((radio.gain ?: (steps * 2 / 3)).toFloat(), { if (it.roundToInt() != radio.gain) radio.pickGain(it.roundToInt()) }, valueRange = 0f..(steps - 1f), modifier = Modifier.semantics { contentDescription = "Gain" })
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Frequency correction: ${radio.ppm} ppm", color = HamColors.Text, fontSize = 13.sp, modifier = Modifier.weight(1f))
        InfoButton("Frequency correction", "If signals sit to one side of the line in the picture, change this until they line up. Good receivers need 0; cheap ones can be off by 50 or more.")
        OutlinedButton(onClick = { radio.pickPpm((radio.ppm - 1).coerceAtLeast(-200)) }) { Text("−", Modifier.semantics { contentDescription = "Less correction" }) }
        OutlinedButton(onClick = { radio.pickPpm((radio.ppm + 1).coerceAtMost(200)) }, modifier = Modifier.padding(start = 6.dp)) { Text("+", Modifier.semantics { contentDescription = "More correction" }) }
    }
    TextButton(onClick = radio::stop, modifier = Modifier.padding(vertical = 8.dp)) { Text("Disconnect", color = HamColors.Red) }
    if (typing) FrequencyDialog(radio) { typing = false }
    if (picking) StationsDialog(queries, location, onDismiss = { picking = false }) { hz, mode -> radio.tune(hz, mode); picking = false }
}

@Composable
private fun WaterfallView(radio: SdrRadio) {
    val bitmap = remember { Bitmap.createBitmap(WATERFALL_WIDTH, WATERFALL_ROWS, Bitmap.Config.ARGB_8888) }
    val pixels = remember { IntArray(WATERFALL_WIDTH * WATERFALL_ROWS) }
    val stops = listOf(HamColors.Panel, HamColors.Blue, HamColors.Amber, HamColors.Text)
    val colors = remember(stops) { IntArray(64) { val x = it / 63f * 3; val i = x.toInt().coerceAtMost(2); lerp(stops[i], stops[i + 1], x - i).toArgb() } }
    val mark = HamColors.Text
    Canvas(Modifier.fillMaxWidth().height(220.dp).semantics { contentDescription = "Signals near this frequency. Tap one to tune to it." }
        .pointerInput(radio) { detectTapGestures { p ->
            val x = p.x / size.width; val near = radio.waterfall.signalNear(x, radio.mode.widthHz)
            radio.tune(tapped(radio.hz, if (near == null) x else (0.5 + near / (2 * SPAN_HZ)).toFloat(), radio.mode.stepHz), radio.mode)
        } }) {
        radio.lines // redraw for each new line
        radio.waterfall.paint(colors, pixels); bitmap.setPixels(pixels, 0, WATERFALL_WIDTH, 0, 0, WATERFALL_WIDTH, WATERFALL_ROWS)
        drawImage(bitmap.asImageBitmap(), IntOffset.Zero, IntSize(WATERFALL_WIDTH, WATERFALL_ROWS), IntOffset.Zero, IntSize(size.width.toInt(), size.height.toInt()))
        val half = size.width * radio.mode.widthHz / (4f * SPAN_HZ)
        drawRect(mark.copy(alpha = 0.12f), Offset(size.width / 2 - half, 0f), Size(2 * half, size.height))
        drawLine(mark.copy(alpha = 0.7f), Offset(size.width / 2, 0f), Offset(size.width / 2, 10.dp.toPx()), 2.dp.toPx())
    }
}

@Composable
private fun FrequencyDialog(radio: SdrRadio, onDone: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    var wrong by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = onDone, title = { Text("Frequency") },
        text = { Column {
            OutlinedTextField(text, { text = it; wrong = null }, label = { Text("MHz") }, placeholder = { Text(mhzText(radio.hz)) }, singleLine = true, isError = wrong != null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            wrong?.let { Text(it, color = HamColors.Amber, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp)) }
        } },
        confirmButton = { TextButton(onClick = { val hz = parseHz(text); wrong = if (hz == null) "Type a frequency in MHz, like 162.55." else radio.tune(hz); if (wrong == null) onDone() }) { Text("Tune") } },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancel") } })
}

private fun title(s: Station) = if (s.kind == StationKind.Airport) "${s.callsign} ${s.airportType ?: ""}".trim() else s.callsign ?: "Repeater"

/** Weather channels, and FM repeaters and airports within 50 miles. */
@Composable
private fun StationsDialog(queries: StationQueries, location: () -> Pair<Double, Double>?, onDismiss: () -> Unit, onPick: (Long, SdrMode) -> Unit) {
    val me = remember { location() }
    var near by remember { mutableStateOf<List<Station>?>(null) }
    LaunchedEffect(me) {
        near = if (me == null) emptyList() else try {
            stationsNear(queries, me.first, me.second, 50.0, setOf(StationKind.Repeater, StationKind.Airport), setOf(Band.TwoMeter, Band.OneTwentyFive, Band.SeventyCm), 80)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { emptyList() }
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Stations") }, confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }, text = {
        Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
            GroupLabel("NOAA weather")
            Text("Try each one: usually one or two can be heard.", color = HamColors.Secondary, fontSize = 12.sp)
            Group { (0..6).forEach { i -> val hz = 162_400_000L + i * 25_000; GroupRow("${mhzText(hz)} MHz", first = i == 0, onClick = { onPick(hz, SdrMode.Fm) }) } }
            for ((kind, label) in listOf(StationKind.Airport to "Airports", StationKind.Repeater to "FM repeaters")) {
                val l = near.orEmpty().filter { it.kind == kind }
                if (l.isNotEmpty()) { GroupLabel(label); Group { l.forEachIndexed { i, s ->
                    GroupRow("${mhzText((s.outputMhz * 1e6).roundToLong())} · ${title(s)}", first = i == 0,
                        sub = listOfNotNull(s.city, me?.let { distanceLabel(distanceMiles(it.first, it.second, s.lat, s.lon), bearingCompass(it.first, it.second, s.lat, s.lon)) }).joinToString(" · "),
                        onClick = { onPick((s.outputMhz * 1e6).roundToLong(), if (kind == StationKind.Airport) SdrMode.Am else SdrMode.Fm) })
                } } }
            }
            if (me == null) Text("Open the Map tab once to get your location, and nearby repeaters and airports show here.", color = HamColors.Secondary, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp))
            else if (near?.isEmpty() == true) Text("No FM repeaters or airports within 50 miles.", color = HamColors.Secondary, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp))
        }
    })
}
