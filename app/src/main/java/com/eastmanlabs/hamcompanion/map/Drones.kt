package com.eastmanlabs.hamcompanion.map

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.FlightTakeoff
import androidx.compose.material.icons.filled.Height
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.NearMe
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.eastmanlabs.hamcompanion.drone.DRONE_PERMISSIONS
import com.eastmanlabs.hamcompanion.drone.Drone
import com.eastmanlabs.hamcompanion.drone.DroneEars
import com.eastmanlabs.hamcompanion.drone.DroneTracker
import com.eastmanlabs.hamcompanion.drone.mayHearDrones
import com.eastmanlabs.hamcompanion.geo.bearingCompass
import com.eastmanlabs.hamcompanion.geo.compassOf
import com.eastmanlabs.hamcompanion.geo.distanceMiles
import com.eastmanlabs.hamcompanion.ui.InfoButton
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import com.eastmanlabs.hamcompanion.ui.theme.Palette
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** The drones layer. Lives with the map's view model, so changing tabs keeps the drones. */
@Stable
class DroneState(private val clock: () -> Long = System::currentTimeMillis) {
    val tracker = DroneTracker(clock)
    var now by mutableLongStateOf(clock()); private set
    var drones by mutableStateOf<List<Drone>>(emptyList()); private set
    var allowed by mutableStateOf(true); var bluetooth by mutableStateOf(true); var wifi by mutableStateOf(true)
    var selected by mutableStateOf<String?>(null)
    val shown: Drone? get() = selected?.let { s -> drones.firstOrNull { it.key == s } }
    fun tick() { drones = tracker.list(); now = clock() }
}

/** Listens only while the map is on screen. */
@Composable
fun DronesListening(state: DroneState) {
    val ctx = LocalContext.current; val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(state, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val ears = DroneEars(ctx, state.tracker)
            try { while (true) { state.allowed = mayHearDrones(ctx); state.bluetooth = ears.bluetoothOn; state.wifi = ears.wifiOn; ears.keepUp(); state.tick(); delay(1_000) } } finally { ears.stop() }
        }
    }
}

internal fun droneStatus(count: Int, allowed: Boolean, bluetooth: Boolean, wifi: Boolean): Pair<String, Boolean> = when {
    !allowed -> "Tap to allow listening" to true
    !bluetooth && !wifi -> "Turn on Bluetooth and Wi-Fi" to true
    count == 0 -> "Listening for drones…" to false
    else -> "$count drone${if (count == 1) "" else "s"} heard" to false
}

internal const val DRONES_UNTESTED = "Experimental: this hasn't been tried with a real drone yet, only with made-up messages."

@Composable
fun DronesBar(state: DroneState, modifier: Modifier = Modifier) {
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r -> state.allowed = r.values.all { it } }
    val (text, warn) = droneStatus(state.drones.size, state.allowed, state.bluetooth, state.wifi)
    val how = when { state.bluetooth && !state.wifi -> "Wi-Fi is off, so it hears fewer"; state.wifi && !state.bluetooth -> "Bluetooth is off, so it hears fewer"; else -> "Bluetooth + Wi-Fi · experimental" }
    StatusCard("Drones", Icons.Filled.Sensors, "Drones", null, text, warn, listOf(how to HamColors.Secondary), modifier,
        onTap = if (state.allowed) null else ({ ask.launch(DRONE_PERMISSIONS) }), tapLabel = "Allow".takeIf { !state.allowed }) {
        InfoButton("Drones", "$DRONES_UNTESTED\n\nMost drones must broadcast an ID with their position (Remote ID). Your phone hears it with its own Bluetooth and Wi-Fi, with no internet. " +
            "It listens only while the map is open, and sends nothing.\n\nExpect a few hundred yards to about a mile. Drones that use Wi-Fi show up only about every half minute, because Android limits how often an app may look. " +
            "Location has to be on, or Android hides Wi-Fi signals. What a phone hears depends on its model.\n\nSmall drones flown for fun don't always have to send an ID, and one that breaks the rules may send nothing or something false. " +
            "Don't count on this to keep clear of drones.\n\nThe card also says where the pilot is, because drones send that. Leave pilots alone: flying is usually legal, and interrupting a pilot can be dangerous. If something looks unsafe, call the local police.")
    }
}

private const val FEET = 3.28084
private const val MPH = 2.23694

internal fun droneType(t: Int?): String? = when (t) {
    1 -> "Airplane"; 2 -> "Multirotor or helicopter"; 3 -> "Gyroplane"; 4 -> "Vertical takeoff airplane"; 5 -> "Flapping wings"; 6 -> "Glider"; 7 -> "Kite"; 8 -> "Free balloon"; 9 -> "Tethered balloon"
    10 -> "Airship"; 11 -> "Parachute"; 12 -> "Rocket"; 13 -> "Tethered aircraft"; 14 -> "Ground obstacle"; else -> null
}

private fun feet(m: Double) = String.format(Locale.US, "%,d ft", (m * FEET).roundToInt())

/** Drones are close, so short distances are in feet. */
private fun near(from: Pair<Double, Double>, lat: Double, lon: Double): Pair<String, String> {
    val mi = distanceMiles(from.first, from.second, lat, lon)
    return (if (mi < 0.2) String.format(Locale.US, "%,d ft", (mi * 528).roundToInt() * 10) else String.format(Locale.US, "%.1f mi", mi)) to bearingCompass(from.first, from.second, lat, lon)
}

internal fun droneAbout(d: Drone): String = listOfNotNull(droneType(d.id?.type), d.text?.let { "\u201C$it\u201D" }).joinToString(" · ").ifEmpty { "Type not sent" }

/** The big numbers: height, speed, and how far away. */
internal fun droneReadings(d: Drone, me: Pair<Double, Double>?): List<Reading> {
    val s = d.spot; val climb = s.climb?.let { if (abs(it) < 0.5) null else if (it > 0) "climbing" else "descending" }
    return listOfNotNull(
        if (s.status == 1) Reading("Height", "Landed") else s.height?.let { Reading("Height", feet(it), climb ?: if (s.overGround) "above ground" else "above takeoff") }
            ?: s.altitude?.let { Reading("Altitude", feet(it), climb ?: "above sea level") },
        if (s.status == 1) null else s.speed?.let { v -> if (v < 0.5) Reading("Speed", "Hovering") else Reading("Speed", "${(v * MPH).roundToInt()} mph", s.course?.let { "heading ${compassOf(it.toDouble())}" }) },
        me?.let { near(it, s.lat, s.lon) }?.let { (far, way) -> Reading("From you", far, "to the $way") })
}

internal fun droneAlert(d: Drone): String? = when (d.spot.status) { 3 -> "Emergency"; 4 -> "Its ID system reports a fault"; else -> null }

@Composable
internal fun DroneCard(d: Drone, me: Pair<Double, Double>?, now: Long) = Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
    Column(Modifier.padding(end = 32.dp)) {
        Text(d.title, color = HamColors.Text, fontWeight = FontWeight.Bold, fontSize = 18.sp, lineHeight = 22.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(droneAbout(d), color = HamColors.Secondary, fontSize = 13.sp, lineHeight = 17.sp)
    }
    droneAlert(d)?.let { Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Warning, contentDescription = null, tint = HamColors.Red, modifier = Modifier.size(18.dp)); Text(it, color = HamColors.Red, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.padding(start = 6.dp))
    } }
    Tiles {
        for (r in droneReadings(d, me)) when (r.label) {
            "Speed" -> d.spot.course.takeIf { r.more != null }?.let { ReadingTile(r, Icons.Filled.Navigation, HamColors.Blue, it.toFloat()) } ?: ReadingTile(r, Icons.Filled.Speed, HamColors.Blue)
            "From you" -> ReadingTile(r, Icons.Filled.NearMe, HamColors.Green)
            else -> ReadingTile(r, when (r.more) { "climbing" -> Icons.Filled.ArrowUpward; "descending" -> Icons.Filled.ArrowDownward; else -> Icons.Filled.Height }, HamColors.Amber)
        }
    }
    Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        d.pilot?.let { p ->
            Icon(if (p.live) Icons.Filled.Person else Icons.Filled.FlightTakeoff, contentDescription = null, tint = HamColors.Amber, modifier = Modifier.size(18.dp))
            Text((if (p.live) "Pilot" else "Takeoff") + (me?.let { near(it, p.lat, p.lon) }?.let { (far, way) -> " $far $way of you" } ?: " marked on the map"), color = HamColors.Text, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(start = 6.dp))
        }
        Spacer(Modifier.weight(1f))
        Text("${spanText(((now - d.heardAt) / 1000).coerceAtLeast(0))} ago", color = HamColors.Secondary, fontSize = 12.sp, lineHeight = 16.sp)
    }
}

/** Four rotors on two arms, with a dark edge so it shows on any background. */
internal fun droneBitmap(emergency: Boolean, ink: Palette, density: Density): Bitmap {
    val px = (26 * density.density).toInt(); val img = ImageBitmap(px, px); val u = px / 26f
    val rotors = listOf(Offset(7 * u, 7 * u), Offset(19 * u, 7 * u), Offset(7 * u, 19 * u), Offset(19 * u, 19 * u))
    CanvasDrawScope().draw(density, LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(img), Size(px.toFloat(), px.toFloat())) {
        fun all(c: Color, more: Float) {
            drawLine(c, rotors[0], rotors[3], 2.5f * u + more, StrokeCap.Round); drawLine(c, rotors[1], rotors[2], 2.5f * u + more, StrokeCap.Round)
            rotors.forEach { drawCircle(c, 4 * u, it, style = Stroke(2 * u + more)) }; drawCircle(c, 3 * u + more / 2, Offset(13 * u, 13 * u))
        }
        all(ink.background, 3 * u); all(if (emergency) ink.red else ink.amber, 0f)
    }
    return img.asAndroidBitmap()
}
