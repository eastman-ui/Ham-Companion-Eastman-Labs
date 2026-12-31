package com.eastmanlabs.hamcompanion.sdr

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.hardware.usb.UsbManager
import android.net.Uri
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowDropUp
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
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
import com.eastmanlabs.hamcompanion.js8.JS8_SDR
import com.eastmanlabs.hamcompanion.js8.Js8Panel
import com.eastmanlabs.hamcompanion.js8.isJs8
import com.eastmanlabs.hamcompanion.ui.GroupRow
import com.eastmanlabs.hamcompanion.ui.InfoButton
import com.eastmanlabs.hamcompanion.ui.LargeTitle
import com.eastmanlabs.hamcompanion.ui.OutlinedButton
import com.eastmanlabs.hamcompanion.ui.PrimaryButton
import com.eastmanlabs.hamcompanion.ui.Segmented
import com.eastmanlabs.hamcompanion.ui.Tag
import com.eastmanlabs.hamcompanion.ui.TextButton
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** What has worked with a real receiver so far; the pages of the other tools say "Experimental" themselves. */
internal const val RECEIVER_TESTED = "Listening, APRS and aircraft on 1090 MHz work with a real receiver, a NooElec plugged into a phone. The other tools are still experimental."
internal const val TRIED = "Tested with a real receiver, a NooElec plugged into a phone."
internal const val UNTESTED = "Experimental: not yet tested with a real SDR receiver."
private const val REPORT_URL = "https://github.com/eastman-ui/Ham-Companion-Eastman-Labs/issues"

private const val ABOUT = "$RECEIVER_TESTED They have only run with simulated signals, so they may not work. Receivers on the network haven't been tried with a real one either.\n\n" +
    "Listens with a USB receiver (RTL-SDR), such as a NooElec NESDR. It can't transmit.\n\n" +
    "• Plugged into this phone: needs a USB-C adapter. Receivers with an R820T, R860 or R828D tuner work directly. For others, use the free \"SDR driver\" app.\n" +
    "• On the network: a Raspberry Pi or computer running rtl_tcp -a 0.0.0.0. rtl_tcp has no password, so only use it on your own network. " +
    "It sends about 1 GB every 8 minutes, so use Wi-Fi.\n\n" +
    "Tuning: tap the top or bottom of a digit, slide the picture sideways, or tap a signal.\n\n" +
    "Packets, such as APRS, are decoded on any FM channel. FT8 shows the stations it hears, with their distance. SSTV pictures draw themselves as they come in, and are kept.\n\n" +
    "SSB is upper sideband, which hams use for voice on 10 m and up.\n\n" +
    "Locking the phone or opening another app doesn't stop it, which uses more battery. Stop it here or from the notification. Opening another page in this app stops it too."

/** "162.55", "118.3 MHz" or "162550" (kHz) as Hz. */
internal fun parseHz(text: String): Long? {
    val v = text.trim().removeSuffix("MHz").trim().replace(',', '.').toDoubleOrNull()?.takeIf { it > 0 && it < 1e7 } ?: return null
    return ((if (v >= 10_000) v / 1000 else v) * 1_000_000).roundToLong()
}

/** 162.550 or 146.5125 */
internal fun mhzText(hz: Long): String = String.format(Locale.US, if (hz % 1000 == 0L) "%.3f" else "%.4f", hz / 1e6)

/** The frequency at [x] (0 to 1 across the picture), on the mode's usual steps. */
internal fun tapped(hz: Long, x: Float, step: Int): Long = ((hz + ((x - 0.5) * 2 * SPAN_HZ)) / step).roundToLong() * step

/** Listen → Receiver. Opening another page stops it, so aircraft and APRS can have the receiver; locking the phone doesn't. [onAircraft] gets whether one is plugged in. */
@Composable
fun ReceiverScreen(queries: StationQueries, location: () -> Pair<Double, Double>?, onAircraft: (Boolean) -> Unit, onShips: () -> Unit, onBalloons: () -> Unit, onAprs: () -> Unit, onSatellites: () -> Unit) {
    val vm: SdrViewModel = viewModel()
    val activity = LocalActivity.current
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        fun leave() { if (activity?.isChangingConfigurations != true) vm.stop() }
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP && !SdrService.keeps(vm.radio)) leave() }
        owner.lifecycle.addObserver(o); onDispose { owner.lifecycle.removeObserver(o); leave() }
    }
    val ctx = LocalContext.current
    val askToNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(vm.radio.link) {
        if (vm.radio.link != SdrLink.On) return@LaunchedEffect
        SdrService.start(ctx.applicationContext, vm.radio, vm::stop); vm.takeSound()
        // Asked once: without it listening still goes on, but there is no Stop button outside the app.
        val asked = ctx.getSharedPreferences("sdr", android.content.Context.MODE_PRIVATE)
        if (!ctx.getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled() && !asked.getBoolean("askedToNotify", false)) {
            asked.edit { putBoolean("askedToNotify", true) }
            askToNotify.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    ReceiverPage(vm.radio, queries, location, vm::stop, vm::takeSound, vm::connectUsb, onAircraft, onShips, onBalloons, onAprs, onSatellites)
}

@Composable
internal fun ReceiverPage(
    radio: SdrRadio, queries: StationQueries, location: () -> Pair<Double, Double>?, onStop: () -> Unit, onSound: () -> Unit, onUsb: () -> Unit,
    onAircraft: (Boolean) -> Unit, onShips: () -> Unit, onBalloons: () -> Unit, onAprs: () -> Unit, onSatellites: () -> Unit = {},
) {
    val view = LocalView.current
    DisposableEffect(radio.link) { view.keepScreenOn = radio.link == SdrLink.On; onDispose { view.keepScreenOn = false } }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        LargeTitle("Receiver") {
            InfoButton("Receiver", ABOUT)
            if (radio.link == SdrLink.On) TextButton(onClick = onStop) { Text("Stop") }
        }
        Text(when (radio.link) { SdrLink.Off -> "Not connected"; SdrLink.Connecting -> "Connecting…"; SdrLink.On -> "Connected · ${radio.tuner?.name}" }, color = HamColors.Secondary, fontSize = 13.sp, modifier = Modifier.padding(bottom = 6.dp))
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())) {
            radio.following?.let { com.eastmanlabs.hamcompanion.sat.FollowCard(it, radio.link == SdrLink.On, radio::stopFollowing) }
            if (radio.link == SdrLink.On) Listening(radio, queries, location, onSound) else Connect(radio, onUsb, onAircraft, onShips, onBalloons, onAprs, onSatellites)
        }
    }
}

@Composable
private fun Connect(radio: SdrRadio, onUsb: () -> Unit, onAircraft: (Boolean) -> Unit, onShips: () -> Unit, onBalloons: () -> Unit, onAprs: () -> Unit, onSatellites: () -> Unit) {
    val ctx = LocalContext.current
    val plugged = pluggedName()
    var address by rememberSaveable { mutableStateOf(radio.host) }
    var getDriver by rememberSaveable { mutableStateOf(false) }
    val driver = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) radio.connectDriver()
        else radio.error = r.data?.getStringExtra("detailed_exception_message")?.let { "The SDR driver says: ${it.take(200)}" } ?: "The SDR driver didn't start. Check that the receiver is plugged in."
    }
    val idle = radio.link == SdrLink.Off
    Text(RECEIVER_TESTED, color = HamColors.Text, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
    TextButton(onClick = {
        try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(REPORT_URL))) }
        catch (_: ActivityNotFoundException) { radio.error = "Couldn't open a browser. Reports go to $REPORT_URL" }
    }) { Text("Tried it? Tell us how it went") }
    radio.error?.let { Text(it, color = HamColors.Amber, fontSize = 14.sp, modifier = Modifier.padding(vertical = 8.dp)) }
    GroupLabel("Plugged into this phone")
    Text(plugged?.let { "Found $it" } ?: "Plug in the receiver with a USB-C adapter.", color = if (plugged != null) HamColors.Green else HamColors.Secondary, fontSize = 14.sp, modifier = Modifier.padding(bottom = 8.dp))
    PrimaryButton("Start listening", enabled = idle && plugged != null, onClick = onUsb)
    OutlinedButton(enabled = idle, modifier = Modifier.padding(top = 8.dp), onClick = {
        radio.error = null
        try { driver.launch(driverIntent(radio.hz - SDR_OFFSET)) } catch (_: ActivityNotFoundException) { getDriver = true }
    }) { Text("Use the SDR driver app") }
    GroupLabel("On the network")
    OutlinedTextField(address, { address = it }, label = { Text("Address of the computer running rtl_tcp") }, placeholder = { Text("192.168.1.20") }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth())
    if (radio.link == SdrLink.Connecting) OutlinedButton(onClick = radio::stop, modifier = Modifier.padding(top = 8.dp)) { Text("Cancel") }
    else OutlinedButton(onClick = { radio.connectNetwork(address) }, enabled = address.isNotBlank(), modifier = Modifier.padding(top = 8.dp)) { Text("Connect to network receiver") }
    GroupLabel("Also from this receiver")
    val ft8 = isFt8(radio.hz, radio.mode)
    Group {
        GroupRow("FT8 stations", sub = if (ft8) "Ready. It starts on FT8 when you connect above" else "Who's on the air, how far away, on a map", first = true, onClick = { radio.pickBand(SdrBand.Ft8) })
        GroupRow("JS8 messages", sub = if (isJs8(radio.hz, radio.mode)) "Ready. It starts on JS8 when you connect above" else "Short typed messages between stations", onClick = { radio.tune(JS8_SDR.first { it.first == "10 m" }.second, SdrMode.Ssb) })
        GroupRow("Pictures (SSTV)", sub = if (isSstv(radio.hz)) "Ready. It starts on ${mhzText(radio.hz)} MHz when you connect above" else "Photos that hams and the space station send by radio", onClick = { radio.pickBand(SdrBand.Pictures) })
        GroupRow("Aircraft on the map", sub = "Planes your own receiver hears on 1090 and 978 MHz", onClick = { onAircraft(plugged != null) })
        GroupRow("Ships on the map", sub = "Boats and ships near water, on 162 MHz", onClick = onShips)
        GroupRow("Weather balloons on the map", sub = "They fly twice a day. It finds them on 400 to 406 MHz", onClick = onBalloons)
        GroupRow("Satellites", sub = "When they come over. It stays tuned as they move", onClick = onSatellites)
        GroupRow("APRS stations", sub = "Turn on SDR there. It keeps listening with the screen off", onClick = onAprs)
    }
    if (getDriver) AlertDialog(onDismissRequest = { getDriver = false }, title = { Text("Get the SDR driver app") },
        text = { Text("Most receivers work without it. If yours doesn't, install the free \"SDR driver\" app by SDRtouch, plug in the receiver, then come back here.") },
        confirmButton = { TextButton(onClick = {
            getDriver = false
            try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$DRIVER_PACKAGE"))) }
            catch (_: ActivityNotFoundException) { radio.error = "Couldn't open Google Play. Search it for \"SDR driver\"." }
        }) { Text("Open Google Play") } },
        dismissButton = { TextButton(onClick = { getDriver = false }) { Text("Cancel") } })
}

/** What the plugged-in receiver calls itself; follows plugging in and out. */
@Composable
internal fun pluggedName(): String? {
    val ctx = LocalContext.current
    fun name() = pluggedReceiver(ctx)?.let { it.productName?.trim()?.ifEmpty { null } ?: "a receiver" }
    var name by remember { mutableStateOf(name()) }
    DisposableEffect(ctx) {
        val r = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { name = name() } }
        ContextCompat.registerReceiver(ctx, r, IntentFilter(UsbManager.ACTION_USB_DEVICE_ATTACHED).apply { addAction(UsbManager.ACTION_USB_DEVICE_DETACHED) }, ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { ctx.unregisterReceiver(r) }
    }
    return name
}

private val NOAA = (0..6).map { SdrSpot(162_400_000L + it * 25_000, SdrMode.Fm, "NOAA weather") }

/** The name of what is at [hz], from the nearest known station. */
internal fun nameAt(hz: Long, known: List<SdrSpot>): String? = known.firstOrNull { kotlin.math.abs(it.hz - hz) < 3_000 }?.name?.ifEmpty { null }

@Composable
private fun Listening(radio: SdrRadio, queries: StationQueries, location: () -> Pair<Double, Double>?, onSound: () -> Unit) {
    var typing by rememberSaveable { mutableStateOf(false) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var more by rememberSaveable { mutableStateOf(false) }
    val me = remember { location() }
    var near by remember { mutableStateOf<List<Station>?>(null) }
    LaunchedEffect(me) {
        near = if (me == null) emptyList() else try {
            stationsNear(queries, me.first, me.second, 50.0, setOf(StationKind.Repeater, StationKind.Airport), setOf(Band.TwoMeter, Band.OneTwentyFive, Band.SeventyCm), 80)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { emptyList() }
    }
    val known = remember(near, radio.saved) { radio.saved + NOAA + near.orEmpty().map(::spot) }
    val step = stepAt(radio.hz, radio.mode); val here = nameAt(radio.hz, known); val band = SdrBand.at(radio.hz)
    val starred = radio.saved.any { it.hz == radio.hz }

    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(HamColors.Panel).padding(horizontal = 12.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (radio.scanning && !radio.hearing) "Scanning…" else radio.following?.sat?.name ?: here ?: band?.label ?: "MHz", color = if (radio.scanning) HamColors.Amber else HamColors.Text,
                fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            IconButton(onClick = { radio.toggleSaved(here ?: band?.label ?: "") }) {
                Icon(if (starred) Icons.Filled.Star else Icons.Outlined.StarBorder, if (starred) "Forget this frequency" else "Save this frequency", tint = if (starred) HamColors.Amber else HamColors.Secondary)
            }
            TextButton(onClick = { typing = true }) { Text("Type") }
        }
        Digits(radio)
        Meter(radio)
        Text(when { radio.muted -> "Sound off"; radio.hearing -> "${radio.signalDb.roundToInt().coerceAtLeast(0)} dB above noise"; else -> "Quiet" },
            color = if (radio.hearing && !radio.muted) HamColors.Green else HamColors.Secondary, fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp))
    }
    val packets = radio.packets.filter { abs(it.hz - radio.hz) <= 5_000 }
    if (radio.mode == SdrMode.Fm && (packets.isNotEmpty() || band == SdrBand.Aprs || radio.following?.use?.packets == true)) Packets(packets, me, if (band == SdrBand.Aprs) " Stations you hear also show in Messages → APRS." else "")
    if (isFt8(radio.hz, radio.mode)) Ft8Panel(radio, me)
    if (isJs8(radio.hz, radio.mode)) radio.js8?.let { Js8Panel(it, me, radio.hz) { hz -> radio.tune(hz, SdrMode.Ssb) } }
    if (radio.picture != null || isSstv(radio.hz)) SstvPanel(radio)
    SignalView(radio, known)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        listOf(-SPAN_HZ, 0, SPAN_HZ).forEach { Text(mhzText(radio.hz + it), color = HamColors.Secondary, fontSize = 11.sp) }
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val name = if (step % 1000 == 0) "${step / 1000}" else "${step / 1000.0}"
        OutlinedButton(onClick = { radio.tune(radio.hz - step, radio.mode) }, modifier = Modifier.weight(1f)) { Text("−$name kHz", Modifier.semantics { contentDescription = "Down $name kHz" }, maxLines = 1) }
        OutlinedButton(onClick = { if (radio.muted) onSound() else radio.muted = true }, modifier = Modifier.weight(1f)) { Text(if (radio.muted) "Sound on" else "Mute", maxLines = 1) }
        OutlinedButton(onClick = { radio.tune(radio.hz + step, radio.mode) }, modifier = Modifier.weight(1f)) { Text("+$name kHz", Modifier.semantics { contentDescription = "Up $name kHz" }, maxLines = 1) }
    }
    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedButton(onClick = { radio.startSweep(false) }, modifier = Modifier.weight(1f)) { Text("◀ Scan", Modifier.semantics { contentDescription = "Scan down" }, maxLines = 1) }
        if (radio.scanning) OutlinedButton(onClick = radio::stopScan, modifier = Modifier.weight(1f)) { Text("Stop scan", color = HamColors.Amber, maxLines = 1) }
        OutlinedButton(onClick = { radio.startSweep(true) }, modifier = Modifier.weight(1f)) { Text("Scan ▶", Modifier.semantics { contentDescription = "Scan up" }, maxLines = 1) }
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SdrBand.entries.forEach { b ->
            val on = b == band
            Column(Modifier.clip(RoundedCornerShape(10.dp)).background(if (on) HamColors.Raised else HamColors.Panel)
                .border(1.dp, if (on) HamColors.Accent else HamColors.Border, RoundedCornerShape(10.dp)).selectable(on) { radio.pickBand(b) }.padding(horizontal = 14.dp, vertical = 7.dp)) {
                Text(b.label, color = HamColors.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text(b.sub, color = HamColors.Secondary, fontSize = 11.sp)
            }
        }
    }
    Segmented(SdrMode.entries.map { it.label }, radio.mode.ordinal, { radio.pickMode(SdrMode.entries[it]) }, Modifier.padding(vertical = 8.dp))
    if (radio.mode.squelched) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Squelch", color = HamColors.Text, fontSize = 13.sp, modifier = Modifier.padding(end = 10.dp))
            Segmented(SQUELCH.map { if (it == 0f) "Off" else "${it.roundToInt()} dB" }, SQUELCH.indices.minBy { kotlin.math.abs(SQUELCH[it] - radio.squelch) }, { radio.pickSquelch(SQUELCH[it]) }, Modifier.weight(1f))
        }
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedButton(onClick = { picking = true }, modifier = Modifier.weight(1f)) { Text("Stations", maxLines = 1) }
        OutlinedButton(onClick = { more = !more }, modifier = Modifier.weight(1f)) { Text(if (more) "Hide settings" else "Receiver settings", maxLines = 1) }
    }
    if (more) Settings(radio)
    if (typing) FrequencyDialog(radio) { typing = false }
    if (picking) StationsDialog(radio.saved, me, near, onDismiss = { picking = false }, onScan = { radio.startScan(it); picking = false }) { hz, mode -> radio.tune(hz, mode); picking = false }
}

/** The last packets decoded on this frequency. */
@Composable
internal fun Packets(packets: List<HeardPacket>, me: Pair<Double, Double>?, more: String = " Stations you hear also show in Messages → APRS.") = Column(Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(12.dp)).background(HamColors.Panel).padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    if (packets.isEmpty()) Text("Listening for packets.$more", color = HamColors.Secondary, fontSize = 13.sp)
    packets.take(3).forEach { p ->
        val away = if (me != null && p.at != null) distanceLabel(distanceMiles(me.first, me.second, p.at.first, p.at.second), bearingCompass(me.first, me.second, p.at.first, p.at.second)) else null
        Column {
            Text(buildAnnotatedString { withStyle(SpanStyle(HamColors.Green, fontWeight = FontWeight.SemiBold)) { append(p.from) }; if (away != null) append("  $away") },
                color = HamColors.Secondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(p.text, color = HamColors.Text, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

private val SQUELCH = listOf(0f, 8f, 14f, 20f)

@Composable
private fun Settings(radio: SdrRadio) {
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
}

/** The frequency in MHz down to 100 Hz. The top half of a digit turns it up, the bottom half down. */
@Composable
private fun Digits(radio: SdrRadio) {
    val text = String.format(Locale.US, "%08d", radio.dial / 100); val lead = text.indexOfFirst { it != '0' }
    // Sized to fit across the page whatever the phone's text size.
    val size = with(LocalDensity.current) { 34.dp.toSp() }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        text.forEachIndexed { i, c ->
            if (i == 4 || i == 7) Text(".", fontSize = size, color = HamColors.Secondary)
            var by = 100L; repeat(7 - i) { by *= 10 }
            val unit = if (by >= 1_000_000) "${by / 1_000_000} MHz" else if (by >= 1000) "${by / 1000} kHz" else "$by Hz"
            Box(Modifier.weight(1f).height(66.dp), contentAlignment = Alignment.Center) {
                Text("$c", fontSize = size, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, color = if (i < lead) HamColors.Border else if (i < 4) HamColors.Text else HamColors.Accent)
                Column(Modifier.fillMaxSize()) {
                    for (up in listOf(true, false)) Box(Modifier.fillMaxWidth().weight(1f).clickable(onClickLabel = "$unit ${if (up) "up" else "down"}") { radio.tune(radio.hz + if (up) by else -by, radio.mode) },
                        contentAlignment = if (up) Alignment.TopCenter else Alignment.BottomCenter) {
                        Icon(if (up) Icons.Filled.ArrowDropUp else Icons.Filled.ArrowDropDown, "$unit ${if (up) "up" else "down"}", tint = HamColors.Secondary, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }
}

/** Signal strength from 0 to 40 dB above the noise, with a mark at the squelch. */
@Composable
private fun Meter(radio: SdrRadio) {
    val on = if (radio.hearing) HamColors.Green else HamColors.Secondary; val off = HamColors.Raised; val mark = HamColors.Amber
    Canvas(Modifier.fillMaxWidth().height(12.dp).semantics { contentDescription = "Signal strength" }) {
        val n = 40; val w = size.width / n; val lit = radio.signalDb.coerceIn(0f, 40f)
        for (i in 0 until n) drawRect(if (i < lit) on else off, Offset(i * w, 2.dp.toPx()), Size(w - 1.5.dp.toPx(), size.height - 4.dp.toPx()))
        if (radio.squelch > 0 && radio.mode.squelched) drawRect(mark, Offset(radio.squelch * w - 1.dp.toPx(), 0f), Size(2.dp.toPx(), size.height))
    }
}

/** What has been received, newest at the bottom, above a line of how strong each frequency is now. */
@Composable
private fun SignalView(radio: SdrRadio, known: List<SdrSpot>) {
    val bitmap = remember { Bitmap.createBitmap(WATERFALL_WIDTH, WATERFALL_ROWS, Bitmap.Config.ARGB_8888) }
    val pixels = remember { IntArray(WATERFALL_WIDTH * WATERFALL_ROWS) }
    val trace = remember { FloatArray(WATERFALL_WIDTH) }
    val stops = listOf(HamColors.Panel, HamColors.Blue, HamColors.Amber, HamColors.Text)
    val colors = remember(stops) { IntArray(64) { val x = it / 63f * 3; val i = x.toInt().coerceAtMost(2); lerp(stops[i], stops[i + 1], x - i).toArgb() } }
    val mark = HamColors.Text; val panel = HamColors.Panel; val line = HamColors.Accent
    val writer = rememberTextMeasurer(); val label = TextStyle(color = HamColors.Amber, fontSize = 11.sp)
    Canvas(Modifier.fillMaxWidth().padding(top = 8.dp).height(224.dp).clip(RoundedCornerShape(10.dp))
        .semantics { contentDescription = "Signals near this frequency. Tap one to tune to it, or slide sideways to tune." }
        .pointerInput(radio) { detectTapGestures { p ->
            val x = p.x / size.width; val near = radio.waterfall.signalNear(x, radio.mode.widthHz)
            radio.tune(tapped(radio.hz, if (near == null) x else (0.5 + (near - radio.mode.middleHz) / (2 * SPAN_HZ)).toFloat(), stepAt(radio.hz, radio.mode)), radio.mode)
        } }
        .pointerInput(radio) {
            var from = 0L; var moved = 0f
            detectHorizontalDragGestures(onDragStart = { from = radio.hz; moved = 0f }) { c, dx ->
                c.consume(); moved += dx
                val to = tapped(from, 0.5f - moved / size.width, stepAt(from, radio.mode))
                if (to != radio.hz) radio.tune(to, radio.mode)
            }
        }) {
        radio.lines // redraw for each new line
        val top = size.height * 0.62f; val px = size.width / WATERFALL_WIDTH
        radio.waterfall.paint(colors, pixels); bitmap.setPixels(pixels, 0, WATERFALL_WIDTH, 0, 0, WATERFALL_WIDTH, WATERFALL_ROWS)
        scale(1f, -1f, Offset(0f, top / 2)) { drawImage(bitmap.asImageBitmap(), IntOffset.Zero, IntSize(WATERFALL_WIDTH, WATERFALL_ROWS), IntOffset.Zero, IntSize(size.width.toInt(), top.toInt())) }
        drawRect(panel, Offset(0f, top), Size(size.width, size.height - top))
        val half = size.width * radio.mode.widthHz / (4f * SPAN_HZ)
        drawRect(mark.copy(alpha = 0.12f), Offset(size.width * (0.5f + radio.mode.middleHz / (2f * SPAN_HZ)) - half, 0f), Size(2 * half, size.height))
        fun y(db: Float) = size.height - (db.coerceIn(0f, 45f) / 45f) * (size.height - top)
        radio.waterfall.trace(trace)
        val path = Path().apply { moveTo(0f, size.height); trace.forEachIndexed { i, db -> lineTo((i + 0.5f) * px, y(db)) }; lineTo(size.width, size.height); close() }
        drawPath(path, line.copy(alpha = 0.25f)); drawPath(path, line, style = Stroke(1.5.dp.toPx()))
        drawLine(mark.copy(alpha = 0.7f), Offset(size.width / 2, 0f), Offset(size.width / 2, size.height), 1.dp.toPx())
        val used = ArrayList<Rect>()
        radio.signals.forEach { (hz, db) ->
            val x = size.width * (0.5f + (hz - radio.hz) / (2f * SPAN_HZ))
            if (x in 0f..size.width) {
                val t = writer.measure(listOfNotNull(mhzText(hz), nameAt(hz, known)).joinToString(" "), label, overflow = TextOverflow.Ellipsis, maxLines = 1, constraints = Constraints(maxWidth = (size.width * 0.45f).toInt()))
                val at = Offset((x - t.size.width / 2).coerceIn(0f, maxOf(0f, size.width - t.size.width)), maxOf(top, y(db) - t.size.height - 2.dp.toPx()))
                // Moves down until it clears stronger signals' names.
                var r = Rect(at, Size(t.size.width.toFloat(), t.size.height.toFloat()))
                while (used.any { it.overlaps(r) }) r = r.translate(0f, r.height)
                if (r.bottom <= size.height) { used += r; drawRect(panel.copy(alpha = 0.8f), r.topLeft, r.size); drawText(t, topLeft = r.topLeft) }
            }
        }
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

private fun spot(s: Station) = SdrSpot((s.outputMhz * 1e6).roundToLong(), if (s.kind == StationKind.Airport) SdrMode.Am else SdrMode.Fm, title(s))

/** Saved frequencies, weather channels, and FM repeaters and airports within 50 miles. Each list can be scanned. */
@Composable
private fun StationsDialog(saved: List<SdrSpot>, me: Pair<Double, Double>?, near: List<Station>?, onDismiss: () -> Unit, onScan: (List<SdrSpot>) -> Unit, onPick: (Long, SdrMode) -> Unit) {
    @Composable fun section(label: String, l: List<SdrSpot>, sub: (Int) -> String? = { null }) {
        if (l.isEmpty()) return
        Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f)) { GroupLabel(label) }; if (l.size > 1) TextButton(onClick = { onScan(l) }) { Text("Scan", Modifier.semantics { contentDescription = "Scan $label" }) } }
        Group { l.forEachIndexed { i, s -> GroupRow(listOf(mhzText(s.hz), s.name).filter { it.isNotEmpty() }.joinToString(" · "), first = i == 0, sub = sub(i)?.ifEmpty { null }, onClick = { onPick(s.hz, s.mode) }) } }
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Stations") }, confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }, text = {
        Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
            Text("Scan here goes round one list and stops where it hears something. To sweep a whole band, use the Scan buttons on the page.", color = HamColors.Secondary, fontSize = 13.sp)
            section("Saved", saved)
            section("NOAA weather", NOAA.map { it.copy(name = "") })
            for ((kind, label) in listOf(StationKind.Airport to "Airports", StationKind.Repeater to "FM repeaters")) {
                val l = near.orEmpty().filter { it.kind == kind }
                section(label, l.map(::spot)) { i -> val s = l[i]
                    listOfNotNull(s.city, me?.let { distanceLabel(distanceMiles(it.first, it.second, s.lat, s.lon), bearingCompass(it.first, it.second, s.lat, s.lon)) }).joinToString(" · ") }
            }
            if (me == null) Text("Open the Map tab once to get your location, and nearby repeaters and airports show here.", color = HamColors.Secondary, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp))
            else if (near?.isEmpty() == true) Text("No FM repeaters or airports within 50 miles.", color = HamColors.Secondary, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp))
        }
    })
}
