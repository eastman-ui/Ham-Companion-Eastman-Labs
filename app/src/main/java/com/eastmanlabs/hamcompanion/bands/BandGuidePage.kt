package com.eastmanlabs.hamcompanion.bands

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eastmanlabs.hamcompanion.ui.Group
import com.eastmanlabs.hamcompanion.ui.InfoButton
import com.eastmanlabs.hamcompanion.ui.LargeTitle
import com.eastmanlabs.hamcompanion.ui.Segmented
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import java.util.Locale

/** What the user's license allows on each band. [find] gives the FCC's class letter for their callsign. */
@Composable
fun BandGuidePage(prefs: LicensePrefs, find: suspend () -> String? = { null }) {
    var c by remember { mutableStateOf(prefs.current ?: OpClass.Technician) }
    LaunchedEffect(Unit) { if (!prefs.picked) find()?.let { prefs.found(it); prefs.current?.let { f -> c = f } } }
    var typed by rememberSaveable { mutableStateOf("") }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).verticalScroll(rememberScrollState())) {
        LargeTitle("Band guide") {
            InfoButton("Band guide", "Where US hams may transmit and what they may send, from FCC rules 97.301, 97.305 and 97.313 as of 2026, for the 50 states and Region 2. Bands above 1.3 GHz aren't listed.\n\n" +
                "Each kind has its own color. A band's bar is green where you may use voice, blue for data without voice, and amber for Morse code only. Dark parts aren't yours.\n\nYour whole signal has to fit inside the edges, not just the number on the radio. On voice, stay at least 3 kHz inside.\n\nThe usual power limit is 1,500 W. These are the legal limits. Local band plans say which part of a band is used for what.")
        }
        Segmented(OpClass.entries.map { it.label }, c.ordinal, { c = OpClass.entries[it]; prefs.pick(c) })
        Text(if (prefs.picked) "The app uses this class when you add channels and tune." else if (prefs.current != null) "From the FCC list, for your callsign." else "Pick your license class.",
            color = HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
        val mhz = typed.toDoubleOrNull()
        OutlinedTextField(typed, { v -> typed = v.filter { it.isDigit() || it == '.' }.take(10) }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true, label = { Text("Check a frequency, MHz") },
            supportingText = mhz?.let { m -> { Text(bandLine(m, c) ?: "Not in a ham band") } }, trailingIcon = if (typed.isEmpty()) null else ({ IconButton(onClick = { typed = "" }) { Icon(Icons.Filled.Close, "Clear and show all bands", tint = HamColors.Secondary) } }),
            isError = mhz != null && allowed(mhz, c).isEmpty(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        val typedBand = mhz?.let(::hamBand)
        if (typedBand != null) { Band(typedBand, c, mhz); Spacer(Modifier.height(24.dp)); return@Column }
        val (mine, others) = HAM_BANDS.partition { b -> pieces(b, c).any { it.uses.isNotEmpty() } }
        mine.forEach { b -> Band(b, c) }
        if (others.isNotEmpty()) Text("Not with a ${c.label} license: " + others.joinToString(", ") { it.name } + ".", color = HamColors.Secondary, fontSize = 13.sp, modifier = Modifier.padding(top = 14.dp, start = 6.dp))
        Spacer(Modifier.height(24.dp))
    }
}

private fun color(u: Use): Color = when (u) { Use.Voice -> HamColors.Green; Use.Data -> HamColors.Blue; Use.Cw -> HamColors.Amber; Use.Image -> HamColors.Purple }

/** The bar shows the widest thing allowed: voice, else data, else CW. */
private fun shade(u: Set<Use>): Color = listOf(Use.Voice, Use.Data, Use.Cw).firstOrNull { it in u }?.let(::color) ?: HamColors.Raised

/** The types by name, each in its own color. */
private fun colored(u: Set<Use>) = buildAnnotatedString {
    Use.entries.filter { it in u }.forEachIndexed { i, x -> if (i > 0) append(", "); withStyle(SpanStyle(color = color(x), fontWeight = FontWeight.SemiBold)) { append(x.label) } }
}

@Composable
private fun Band(b: HamBand, c: OpClass, at: Double? = null) {
    val all = pieces(b, c); val mine = all.filter { it.uses.isNotEmpty() }
    Spacer(Modifier.height(10.dp))
    Group {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(b.name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = HamColors.Text)
            // The rows below say the same in words.
            Row(Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(4.dp)).clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                all.forEach { p -> Box(Modifier.weight(((p.to - p.from) / (b.to - b.from)).toFloat().coerceAtLeast(0.004f)).height(12.dp).background(shade(p.uses))) }
            }
            if (mine.isEmpty()) Text("Not with a ${c.label} license.", color = HamColors.Secondary, fontSize = 14.sp)
            val here = at?.let { f -> mine.firstOrNull { f in it.from..it.to } }
            mine.forEach { p ->
                Row(Modifier.fillMaxWidth().then(if (p == here) Modifier.clip(RoundedCornerShape(6.dp)).background(HamColors.Raised).padding(horizontal = 6.dp, vertical = 3.dp) else Modifier)) { Text("${edge(p.from)} – ${edge(p.to)} MHz", Modifier.weight(1f), fontSize = 14.sp, color = HamColors.Text); Text(colored(p.uses), fontSize = 14.sp, color = HamColors.Secondary) }
            }
            listOfNotNull(powerNote(b, c), b.note).joinToString(" ").takeIf { it.isNotEmpty() }?.let { Text(it, color = HamColors.Secondary, fontSize = 12.sp, lineHeight = 16.sp) }
        }
    }
}

/** "14.225", "144.1", "0.1357" */
internal fun edge(mhz: Double) = String.format(Locale.US, "%.4f", mhz).trimEnd('0').let { if (it.endsWith('.')) it + "0" else it }
