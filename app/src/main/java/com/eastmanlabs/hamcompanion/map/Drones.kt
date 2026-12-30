package com.eastmanlabs.hamcompanion.map

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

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
    !allowed -> "Tap to let the app listen for drones" to true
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

/** What the card says under the name. */
internal fun droneLines(d: Drone, me: Pair<Double, Double>?, now: Long): List<String> {
    val s = d.spot
    fun away(lat: Double, lon: Double) = me?.let { (la, lo) -> "${distanceLabel(distanceMiles(la, lo, lat, lon), bearingCompass(la, lo, lat, lon))} of you" }
    val climb = s.climb?.let { if (abs(it) < 0.5) null else if (it > 0) "climbing" else "descending" }
    return listOfNotNull(
        when (s.status) { 3 -> "Emergency"; 4 -> "Its ID system reports a fault"; else -> null },
        listOfNotNull(droneType(d.id?.type), d.text?.let { "\"$it\"" }).joinToString(" · ").ifEmpty { null },
        if (s.status == 1) "On the ground" else listOfNotNull(s.height?.let { "${feet(it)} above ${if (s.overGround) "the ground" else "takeoff"}" } ?: s.altitude?.let { "${feet(it)} above sea level" }, climb).joinToString(" · ").ifEmpty { null },
        s.speed?.let { v -> if (v < 0.5) "Hovering".takeIf { s.status != 1 } else "${(v * MPH).roundToInt()} mph" + (s.course?.let { " · heading ${compassOf(it.toDouble())}" } ?: "") },
        away(s.lat, s.lon),
        d.pilot?.let { p -> away(p.lat, p.lon)?.let { (if (p.live) "Pilot " else "Took off ") + it } },
        "Position ${spanText(((now - d.heardAt) / 1000).coerceAtLeast(0))} old",
    )
}

@Composable
internal fun DroneCard(d: Drone, me: Pair<Double, Double>?, now: Long) = Column(Modifier.padding(start = 16.dp, end = 48.dp, bottom = 14.dp)) {
    Text("DRONE", color = HamColors.Secondary, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp)
    Text(d.title, color = HamColors.Text, fontWeight = FontWeight.Bold, fontSize = 18.sp, lineHeight = 24.sp)
    droneLines(d, me, now).forEach { Text(it, color = if (it == "Emergency") HamColors.Red else HamColors.Secondary, fontSize = 13.sp, lineHeight = 18.sp) }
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
