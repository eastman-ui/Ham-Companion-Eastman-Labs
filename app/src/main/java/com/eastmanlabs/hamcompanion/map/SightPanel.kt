package com.eastmanlabs.hamcompanion.map

import android.content.SharedPreferences
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eastmanlabs.hamcompanion.geo.Clearance
import com.eastmanlabs.hamcompanion.geo.METERS_PER_FOOT
import com.eastmanlabs.hamcompanion.geo.SightPath
import com.eastmanlabs.hamcompanion.geo.feetLabel
import com.eastmanlabs.hamcompanion.geo.milesLabel
import com.eastmanlabs.hamcompanion.geo.verdictDetail
import com.eastmanlabs.hamcompanion.station.Band
import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.hasLocation
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.bandOf
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import kotlin.math.roundToInt

internal fun clearanceColor(c: Clearance, palette: com.eastmanlabs.hamcompanion.ui.theme.Palette = HamColors.palette): Color = when (c) {
    Clearance.Clear -> palette.green
    Clearance.Tight -> palette.amber
    Clearance.Blocked -> palette.red
}

internal fun verdictTitle(c: Clearance) = when (c) {
    Clearance.Clear -> "Clear path"
    Clearance.Tight -> "Open, but close to the ground"
    Clearance.Blocked -> "Blocked by terrain"
}

/** HF doesn't depend on line of sight. */
internal fun canCheckSight(s: Station) = s.hasLocation && s.outputMhz >= 30 && bandOf(s.outputMhz) != Band.Hf

/** Antenna heights above the ground in feet, remembered per station once changed. */
internal class SightHeights(private val prefs: SharedPreferences) {
    var mine: Int
        get() = prefs.getInt("sightMyFeet", 5)
        set(v) = prefs.edit().putInt("sightMyFeet", v).apply()
    fun of(s: Station) = prefs.getInt("sightFeet:${s.id}", if (s.kind == StationKind.AprsHeard) 6 else 30)
    fun set(s: Station, feet: Int) = prefs.edit().putInt("sightFeet:${s.id}", feet).apply()
}

/** Verdict, side view and antenna heights for one path. */
@Composable
internal fun SightPanel(
    view: SightView, path: SightPath?, myFeet: Int, stationFeet: Int,
    onMyFeet: (Int) -> Unit, onStationFeet: (Int) -> Unit, onBack: () -> Unit, on3d: () -> Unit = {},
) {
    val name = view.station.callsign ?: freqLabel(view.station.outputMhz)
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 16.dp)) {
        Text("LINE OF SIGHT", color = HamColors.Secondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp)
        Text("You to $name", fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(end = 40.dp))
        when {
            view.error != null -> Text(view.error, color = HamColors.Amber, fontSize = 14.sp, modifier = Modifier.padding(vertical = 12.dp))
            path == null -> {
                Text("Getting ground heights…", color = HamColors.Secondary, fontSize = 14.sp, modifier = Modifier.padding(top = 12.dp, bottom = 8.dp))
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            else -> {
                Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(10.dp).background(clearanceColor(path.verdict), CircleShape))
                    Text(verdictTitle(path.verdict), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    TextButton(onClick = on3d) { Text("3D view") }
                }
                Text(verdictDetail(path), fontSize = 13.sp, color = HamColors.Secondary, modifier = Modifier.padding(top = 2.dp))
                SideView(path, name)
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FeetField("Your antenna (ft)", myFeet, Modifier.weight(1f), onFeet = onMyFeet)
                    FeetField("Their antenna (ft)", stationFeet, Modifier.weight(1f), onFeet = onStationFeet)
                }
                Text("Heights are above the ground; theirs is a guess until you change it. Trees aren't counted, and a large building or bridge " +
                    "can show up as a hill. Signals can bend over a hill, so blocked means less likely, not impossible.",
                    color = HamColors.Secondary, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onBack) { Text("Back to station") }
        }
    }
}

@Composable
internal fun FeetField(label: String, feet: Int, modifier: Modifier, max: Int = 3_000, min: Int = 1, onFeet: (Int) -> Unit) {
    var text by remember(label) { mutableStateOf(feet.toString()) }
    val ok = text.toIntOrNull()?.let { it in min..max } == true
    OutlinedTextField(text, { t ->
        text = t.filter(Char::isDigit).take(4)
        text.toIntOrNull()?.takeIf { it in min..max }?.let(onFeet)
    }, label = { Text(label, fontSize = 12.sp) }, isError = !ok, singleLine = true, modifier = modifier,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
}

/** Ground from the side (with the earth's curve), the straight line, and the room signals need below it. Touch it to read a spot. */
@Composable
private fun SideView(path: SightPath, name: String) {
    val pts = path.points
    val length = pts.last().meters
    var picked by remember(length) { mutableStateOf<Float?>(null) } // 0..1 along the path
    val low = pts.minOf { it.ground }
    val top = pts.maxOf { maxOf(it.ground, it.sight) }
    val span = maxOf(top - low, 20.0)
    val summary = "Side view, ${milesLabel(length)}. ${verdictTitle(path.verdict)}. ${verdictDetail(path)}"
    val spot = picked?.let { pts[(it * pts.lastIndex).roundToInt().coerceIn(0, pts.lastIndex)] }
    Canvas(Modifier.fillMaxWidth().height(114.dp).padding(top = 8.dp, bottom = 4.dp).semantics { contentDescription = summary }
        .pointerInput(length) { detectTapGestures { picked = (it.x / size.width).coerceIn(0f, 1f) } }
        .pointerInput(length) { detectHorizontalDragGestures { c, _ -> picked = (c.position.x / size.width).coerceIn(0f, 1f) } }) {
        val w = size.width; val h = size.height
        val pad = h * 0.08f
        fun x(m: Double) = (m / length * w).toFloat()
        fun y(m: Double) = h - pad - ((m - low) / span).toFloat() * (h - 2 * pad)
        // Room wanted below the line.
        val zone = Path().apply {
            moveTo(x(0.0), y(pts.first().sight))
            pts.forEach { lineTo(x(it.meters), y(it.sight - it.zone)) }
            lineTo(x(length), y(pts.last().sight)); close()
        }
        drawPath(zone, HamColors.Blue.copy(alpha = 0.18f))
        val ground = Path().apply {
            moveTo(0f, h); pts.forEach { lineTo(x(it.meters), y(it.ground)) }; lineTo(w, h); close()
        }
        drawPath(ground, HamColors.Border)
        val edge = Path().apply { pts.forEachIndexed { i, p -> if (i == 0) moveTo(x(p.meters), y(p.ground)) else lineTo(x(p.meters), y(p.ground)) } }
        drawPath(edge, HamColors.Secondary, style = Stroke(1.5.dp.toPx()))
        path.runs().forEach { (c, run) ->
            drawLine(clearanceColor(c), Offset(x(run.first().meters), y(run.first().sight)), Offset(x(run.last().meters), y(run.last().sight)), 2.dp.toPx(),
                pathEffect = if (c == Clearance.Blocked) PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 3.dp.toPx())) else null)
        }
        path.worst?.let { drawCircle(HamColors.Panel, 6.dp.toPx(), Offset(x(it.meters), y(it.ground))); drawCircle(clearanceColor(path.verdict), 4.dp.toPx(), Offset(x(it.meters), y(it.ground))) }
        spot?.let { drawLine(HamColors.Text, Offset(x(it.meters), 0f), Offset(x(it.meters), h), 1.dp.toPx()) }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("You · ground ${feetLabel(pts.first().ground)}", fontSize = 11.sp, color = HamColors.Secondary)
        Text("$name, ${milesLabel(length)} · ${feetLabel(pts.last().ground)}", fontSize = 11.sp, color = HamColors.Secondary)
    }
    Text(spot?.let { "${milesLabel(it.meters)}: ${if (it.margin >= 0) "${feetLabel(it.margin)} of room" else "${feetLabel(-it.margin)} too high"}" }
        ?: "Touch the side view to read a spot", fontSize = 12.sp, color = if (spot != null) HamColors.Text else HamColors.Secondary,
        modifier = Modifier.padding(top = 4.dp))
    Text("Line: green clear, amber tight, red dashed blocked. Blue: room signals need.", fontSize = 11.sp, color = HamColors.Secondary)
}
