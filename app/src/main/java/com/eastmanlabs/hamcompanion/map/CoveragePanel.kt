package com.eastmanlabs.hamcompanion.map

import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eastmanlabs.hamcompanion.geo.Coverage
import com.eastmanlabs.hamcompanion.geo.CoverageSetup
import com.eastmanlabs.hamcompanion.geo.METERS_PER_FOOT
import com.eastmanlabs.hamcompanion.geo.Strength
import com.eastmanlabs.hamcompanion.geo.strengthOf
import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import kotlin.math.roundToInt

/** About 250 m per pixel, as fine as the estimate is. */
internal const val COVERAGE_PIXELS = 640
internal const val COVERAGE_OPACITY = 0.7f
/** The base map is nearly black in every theme. */
private val MAP_DARK = Color(0xFF0C0C0C)

/** One hue, lighter = stronger. Light themes have a blue too dark for the map, so they borrow the Night one. */
internal fun coverageColor(s: Strength): Color {
    val blue = if (HamColors.palette.light) Color(0xFF58A6FF) else HamColors.Blue
    return when (s) {
        Strength.VeryStrong -> lerp(blue, Color.White, 0.65f)
        Strength.Strong -> blue
        Strength.Fair -> lerp(blue, Color.Black, 0.32f)
        Strength.Weak -> lerp(blue, Color.Black, 0.58f)
    }
}

/** The radio listening: antenna height and gain (a short handheld antenna loses signal). */
internal enum class Listener(val label: String, val feet: Int, val gainDbi: Double) {
    Handheld("Handheld", 5, -5.0), Car("Car", 6, 2.0), Home("Home", 25, 6.0)
}

internal data class CoverageChoice(val watts: Int, val feet: Int, val gainDbi: Int, val listener: Listener) {
    fun setup() = CoverageSetup(watts.toDouble(), gainDbi.toDouble(), feet * METERS_PER_FOOT, listener.feet * METERS_PER_FOOT, listener.gainDbi)
}

/** Remembers power and antenna per station once changed, and what you listen with. The height is shared with line of sight. */
internal class CoveragePrefs(private val prefs: SharedPreferences, private val heights: SightHeights) {
    fun of(s: Station): CoverageChoice {
        val (watts, gain) = when (s.kind) {
            StationKind.AprsHeard -> 25 to 2
            StationKind.Airport -> 10 to 2
            else -> 50 to 6
        }
        return CoverageChoice(prefs.getInt("coverWatts:${s.id}", watts), heights.of(s), prefs.getInt("coverGain:${s.id}", gain),
            Listener.entries.firstOrNull { it.name == prefs.getString("coverListener", null) } ?: Listener.Handheld)
    }
    fun save(s: Station, c: CoverageChoice) =
        prefs.edit().putInt("coverWatts:${s.id}", c.watts).putInt("coverGain:${s.id}", c.gainDbi).putString("coverListener", c.listener.name).apply()
}

internal fun signalText(dbm: Double?): String = when {
    dbm == null -> "more than 50 miles away"
    else -> strengthOf(dbm)?.let { "${it.label.lowercase()}, about ${dbm.roundToInt()} dBm" } ?: "probably too weak to hear"
}

/** Color key, the signal where you are and where you tapped, and what the estimate is based on. */
@Composable
internal fun CoveragePanel(
    view: CoverageView, choice: CoverageChoice, coverage: Coverage?, me: Pair<Double, Double>?, tapped: Pair<Double, Double>?,
    onChoice: (CoverageChoice) -> Unit, onBack: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 16.dp)) {
        Text("COVERAGE (ESTIMATE)", color = HamColors.Secondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp)
        Text("${view.station.callsign ?: "Station"} · ${freqLabel(view.station.outputMhz)}", fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(end = 40.dp))
        when {
            view.error != null -> Text(view.error, color = HamColors.Amber, fontSize = 14.sp, modifier = Modifier.padding(vertical = 12.dp))
            coverage == null -> {
                Text(if (view.area == null) "Getting ground heights for 50 miles around…" else "Working out the signal…", color = HamColors.Secondary, fontSize = 14.sp, modifier = Modifier.padding(top = 12.dp, bottom = 8.dp))
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            else -> {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    Strength.entries.forEach { s ->
                        Column(Modifier.weight(1f)) {
                            Box(Modifier.fillMaxWidth().height(10.dp).background(coverageColor(s).copy(alpha = COVERAGE_OPACITY).compositeOver(MAP_DARK)))
                            Text(s.label, fontSize = 11.sp)
                            Text("over ${s.minDbm} dBm", fontSize = 10.sp, color = HamColors.Secondary)
                        }
                    }
                }
                me?.let { (la, lo) -> Text("Where you are: ${signalText(coverage.at(la, lo))}", fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp)) }
                Text(tapped?.let { (la, lo) -> "Where you tapped: ${signalText(coverage.at(la, lo))}" } ?: "Tap the map to read the signal at a spot.",
                    fontSize = 14.sp, color = if (tapped == null) HamColors.Secondary else HamColors.Text, modifier = Modifier.padding(top = 2.dp))
                Text("You listen with", fontSize = 12.sp, color = HamColors.Secondary, modifier = Modifier.padding(top = 10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Listener.entries.forEach { l -> FilterChip(choice.listener == l, { onChoice(choice.copy(listener = l)) }, { Text(l.label) }) }
                }
                Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FeetField("Power (W)", choice.watts, Modifier.weight(1f), 1_500) { onChoice(choice.copy(watts = it)) }
                    FeetField("Antenna (ft)", choice.feet, Modifier.weight(1f)) { onChoice(choice.copy(feet = it)) }
                    FeetField("Gain (dBi)", choice.gainDbi, Modifier.weight(1f), 20, 0) { onChoice(choice.copy(gainDbi = it)) }
                }
                Text("The station's power, antenna height above the ground and gain are guesses until you change them. This is the signal from the station to you; " +
                    "it may not hear you back as far. Hills are counted; trees, buildings and interference aren't, so expect less in towns and woods.",
                    color = HamColors.Secondary, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
            }
        }
        TextButton(onClick = onBack) { Text("Back to station") }
    }
}
