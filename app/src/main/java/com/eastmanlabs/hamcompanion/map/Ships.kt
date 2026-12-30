package com.eastmanlabs.hamcompanion.map

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SettingsInputAntenna
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.eastmanlabs.hamcompanion.geo.bearingCompass
import com.eastmanlabs.hamcompanion.geo.compassOf
import com.eastmanlabs.hamcompanion.geo.distanceMiles
import com.eastmanlabs.hamcompanion.sdr.AirFrom
import com.eastmanlabs.hamcompanion.sdr.SdrLink
import com.eastmanlabs.hamcompanion.sdr.ShipReceiver
import com.eastmanlabs.hamcompanion.sdr.UNTESTED
import com.eastmanlabs.hamcompanion.sdr.networkReceiver
import com.eastmanlabs.hamcompanion.sdr.pluggedName
import com.eastmanlabs.hamcompanion.sdr.receiverGain
import com.eastmanlabs.hamcompanion.sdr.startListening
import com.eastmanlabs.hamcompanion.ui.InfoButton
import com.eastmanlabs.hamcompanion.ui.TextButton
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import com.eastmanlabs.hamcompanion.ui.theme.Palette
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

enum class ShipKind { Ship, Shore, Mark, Aircraft, Distress }

/** What is drawn: a hull pointing where the ship points, or a shape for what has no direction. */
enum class ShipIcon { ShipHull, ShipStill, ShipMark, ShipDistress }

/** Something that sends its position on the ship channels. [heardAt] is when its position last came, 0 if it never did; [lastAt] is when anything did. */
data class Ship(
    val mmsi: Int, val kind: ShipKind, val name: String? = null, val callsign: String? = null, val type: Int? = null, val lat: Double = 0.0, val lon: Double = 0.0,
    val knots: Double? = null, val course: Double? = null, val heading: Int? = null, val status: Int? = null, val destination: String? = null, val meters: Int? = null,
    val heardAt: Long = 0, val lastAt: Long = 0,
) {
    val title: String get() = name ?: callsign ?: "%09d".format(mmsi)
    /** Where it points. A ship that lies still has a course that jumps around, so only its compass counts then. */
    val way: Double? get() = heading?.toDouble() ?: course?.takeIf { (knots ?: 0.0) >= 0.5 }
    val icon: ShipIcon get() = when (kind) {
        ShipKind.Distress -> ShipIcon.ShipDistress
        ShipKind.Shore, ShipKind.Mark -> ShipIcon.ShipMark
        else -> if (way != null) ShipIcon.ShipHull else ShipIcon.ShipStill
    }
}

/** The ships layer. Lives with the map's view model, so changing tabs keeps the ships. */
@Stable
class ShipState(private val clock: () -> Long = System::currentTimeMillis) {
    var now by mutableLongStateOf(clock()); private set
    var ships by mutableStateOf<List<Ship>>(emptyList()); private set
    var selected by mutableStateOf<Int?>(null)
    val shown: Ship? get() = selected?.let { s -> ships.firstOrNull { it.mmsi == s } }
    fun heard(l: List<Ship>) { ships = l; now = clock() }
}

/** Keeps [state] showing what [receiver] hears, only while the map is on screen: the plugged-in receiver, or else the network one. [again] restarts it. */
@Composable
fun ShipsListening(state: ShipState, receiver: ShipReceiver, again: Int, me: () -> Pair<Double, Double>?) {
    val ctx = LocalContext.current; val lifecycle = LocalLifecycleOwner.current.lifecycle; val view = LocalView.current; val plugged = pluggedName()
    val where by rememberUpdatedState(me)
    LaunchedEffect(state, receiver, plugged, again, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            receiver.gain = receiverGain(ctx)
            val stop = startListening(ctx, receiver, if (plugged == null && networkReceiver(ctx) != null) AirFrom.Network else AirFrom.Usb)
            view.keepScreenOn = true
            try { while (true) { state.heard(receiver.list(where())); delay(2_000) } } finally { stop(); view.keepScreenOn = false }
        }
    }
}

@Composable
fun ShipsBar(state: ShipState, receiver: ShipReceiver, me: Pair<Double, Double>?, modifier: Modifier = Modifier, onAgain: () -> Unit) {
    val ready = pluggedName() != null || networkReceiver(LocalContext.current) != null
    val all = state.ships.all { it.kind == ShipKind.Ship }
    val (text, warn) = listeningStatus(state.ships.size, receiver.messages, receiver.link, receiver.error, ready, receiver.since?.let { state.now - it } ?: 0, if (all) "ship" else "buoy or station", if (all) "ships" else "ships and buoys", "Ships", 60_000)
    StatusCard("Ships", Icons.Filled.SettingsInputAntenna, "Ships from your receiver", null, text, warn,
        listOf((if (receiver.link == SdrLink.On) listeningDetail(receiver.messages, state.ships.map { it.lat to it.lon }, me) else "162 MHz · experimental") to HamColors.Secondary),
        modifier, onRetry = onAgain.takeIf { receiver.error != null }) {
        InfoButton("Ships from your receiver", "$UNTESTED\n\nShips and boats heard straight from the air (AIS) by your RTL-SDR receiver, with no internet. It listens only while the map is open, and can't be used for anything else at the same time.\n\n" +
            "The signals travel in straight lines: expect 5 to 40 miles, more from a hill by the sea. Large ships must send their position; many small boats don't. A moving ship sends every few seconds, one at anchor every 3 minutes. Names take up to 6 minutes to come in.\n\n" +
            "Hearing nothing near a harbor? Set the frequency correction in Listen → Receiver → Receiver settings.\n\nDon't use this to steer or to keep clear of ships.")
    }
}

private const val MPH_PER_KNOT = 1.15078
private const val FEET_PER_METER = 3.28084

internal fun shipType(type: Int?): String? = when (type) {
    30 -> "Fishing"; 31, 32 -> "Towing"; 33 -> "Dredging"; 34 -> "Diving"; 35 -> "Military"; 36 -> "Sailing"; 37 -> "Pleasure boat"
    in 40..49 -> "High-speed craft"; 50 -> "Pilot boat"; 51 -> "Search and rescue"; 52 -> "Tug"; 53 -> "Port tender"; 55 -> "Law enforcement"; 58 -> "Medical"
    in 60..69 -> "Passenger ship"; in 70..79 -> "Cargo ship"; in 80..89 -> "Tanker"; else -> null
}

internal fun shipStatus(s: Ship): String? = if (s.kind == ShipKind.Distress) (if (s.status == 15) "Distress beacon being tested" else "Distress beacon") else when (s.status) {
    1 -> "At anchor"; 2 -> "Not under command"; 3 -> "Can't steer freely"; 4 -> "Limited by its depth"; 5 -> "Moored"; 6 -> "Aground"; 7 -> "Fishing"; 14 -> "Distress signal"; else -> null
}

/** What the card says under the name. */
internal fun shipLines(s: Ship, me: Pair<Double, Double>?, now: Long): List<String> = listOfNotNull(
    listOfNotNull(when (s.kind) { ShipKind.Shore -> "Shore station"; ShipKind.Mark -> "Buoy or beacon"; ShipKind.Aircraft -> "Rescue aircraft"; else -> shipType(s.type) },
        s.callsign?.takeIf { it != s.title }, s.meters?.let { String.format(Locale.US, "%,d ft long", (it * FEET_PER_METER).roundToInt()) }).joinToString(" · ").ifEmpty { null },
    shipStatus(s),
    s.knots?.let { k -> if (k < 0.5) "Not moving" else String.format(Locale.US, "%.1f kt (%d mph)", k, (k * MPH_PER_KNOT).roundToInt()) + (s.course?.let { " · heading ${compassOf(it)}" } ?: "") }?.takeIf { s.kind != ShipKind.Mark },
    s.destination?.let { "Going to $it" },
    me?.let { (la, lo) -> "${distanceLabel(distanceMiles(la, lo, s.lat, s.lon), bearingCompass(la, lo, s.lat, s.lon))} of you" },
    "%09d · position %s old".format(s.mmsi, spanText(((now - s.heardAt) / 1000).coerceAtLeast(0))),
)

@Composable
internal fun ShipCard(s: Ship, me: Pair<Double, Double>?, now: Long) = Column(Modifier.padding(start = 16.dp, end = 48.dp, bottom = 14.dp)) {
    Text(s.title, color = HamColors.Text, fontWeight = FontWeight.Bold, fontSize = 18.sp)
    shipLines(s, me, now).forEach { Text(it, color = if (it.startsWith("Distress")) HamColors.Red else HamColors.Secondary, fontSize = 13.sp) }
}

/** What is drawn on the map for [icon], pointing up, with a dark edge so it shows on any background. */
internal fun shipBitmap(icon: ShipIcon, ink: Palette, density: Density): Bitmap = mapPicture(24f, density) {
    val fill = if (icon == ShipIcon.ShipDistress) ink.red else HamColors.movingIcons.ship; val edge = ink.background
    movingShape(Path().apply {
        when (icon) {
            ShipIcon.ShipHull -> { moveTo(12f, 2f); quadraticTo(17.5f, 7f, 17.5f, 12f); lineTo(16.5f, 22f); lineTo(7.5f, 22f); lineTo(6.5f, 12f); quadraticTo(6.5f, 7f, 12f, 2f) }
            ShipIcon.ShipStill -> addOval(Rect(6.5f, 6.5f, 17.5f, 17.5f))
            ShipIcon.ShipMark -> { moveTo(12f, 4f); lineTo(20f, 12f); lineTo(12f, 20f); lineTo(4f, 12f) }
            ShipIcon.ShipDistress -> { moveTo(12f, 2.5f); lineTo(22.5f, 21f); lineTo(1.5f, 21f) }
        }
        close()
    }, fill, edge, 12f, if (icon == ShipIcon.ShipDistress) fill else shade(fill)) // alarms stay plain, full red
    when (icon) { // the bridge, a hole, or an exclamation mark
        ShipIcon.ShipHull -> drawRoundRect(edge, Offset(9.2f, 14.5f), Size(5.6f, 3.6f), CornerRadius(1f))
        ShipIcon.ShipStill -> drawCircle(edge, 2f, Offset(12f, 12f))
        ShipIcon.ShipMark -> drawPath(Path().apply { moveTo(12f, 8.8f); lineTo(15.2f, 12f); lineTo(12f, 15.2f); lineTo(8.8f, 12f); close() }, edge)
        ShipIcon.ShipDistress -> { drawLine(edge, Offset(12f, 9f), Offset(12f, 14.2f), 2.4f, StrokeCap.Round); drawCircle(edge, 1.4f, Offset(12f, 17.8f)) }
    }
}

/** Turns on ships, so the map opens showing them. Aircraft from the same receiver give way. */
fun showOwnShips(ctx: Context) {
    val p = ctx.getSharedPreferences("map", Context.MODE_PRIVATE)
    p.edit { putBoolean("showShips", true); if (p.getBoolean("ownBalloons", false)) putBoolean("showBalloons", false); if (p.getString("aircraftFrom", null) !in listOf(null, AirFrom.Internet.name)) putBoolean("showAircraft", false) }
}
