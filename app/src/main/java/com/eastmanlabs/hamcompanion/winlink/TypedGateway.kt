package com.eastmanlabs.hamcompanion.winlink

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eastmanlabs.hamcompanion.map.freqLabel
import com.eastmanlabs.hamcompanion.packet.packetCall
import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.Tone
import com.eastmanlabs.hamcompanion.ui.Group
import com.eastmanlabs.hamcompanion.ui.GroupRow
import com.eastmanlabs.hamcompanion.ui.TextButton
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import java.time.LocalDate
import java.util.Locale

/** A packet gateway the user typed in. Its place isn't known. */
fun typedGateway(call: String, mhz: Double) = Station("typed:$call:${freqText(mhz)}", StationKind.WinlinkGateway, call, mhz, mhz, Tone.None, Tone.None,
    "PACKET", 0.0, 0.0, null, null, "typed", LocalDate.now())

private fun freqText(mhz: Double) = String.format(Locale.US, "%.4f", mhz)

/** Typed gateways as kept in the settings: "CALL 145.0500" a line. */
fun typedGatewaysText(l: List<Station>) = l.joinToString("\n") { "${it.callsign} ${freqText(it.outputMhz)}" }
fun typedGateways(text: String): List<Station> = text.lines().mapNotNull { checkGateway(it.substringBefore(' '), it.substringAfter(' ', "")).first }

/** The gateway as typed, or what's wrong with it. Data must stay above 144.1 MHz on 2 m (FCC 97.305). */
fun checkGateway(call: String, mhz: String): Pair<Station?, String?> {
    val c = packetCall(call) ?: return null to "Enter the gateway's callsign, like W1AW-10."
    val f = mhz.trim().replace(',', '.').toDoubleOrNull() ?: return null to "Enter its frequency in MHz, like 145.050."
    if (f !in 144.1..148.0 && f !in 420.0..450.0) return null to "Use a 2 m or 70 cm ham frequency: 144.1 to 148 or 420 to 450 MHz."
    return typedGateway(c, f) to null
}

/** Asks for a gateway. [find] looks the callsign up in the saved gateway list: tapping one of those uses it. Nothing is transmitted. */
@Composable
internal fun GatewayDialog(find: suspend (String) -> List<Station>, onDismiss: () -> Unit, onUse: (Station) -> Unit) {
    var call by remember { mutableStateOf("") }
    var mhz by remember { mutableStateOf("") }
    var known by remember { mutableStateOf<List<Station>>(emptyList()) }
    LaunchedEffect(call) { known = if (call.trim().length < 3) emptyList() else find(call.trim()).filter { checkGateway(it.callsign.orEmpty(), freqText(it.outputMhz)).first != null }.take(3) }
    val (gateway, problem) = checkGateway(call, mhz)
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Type a station") },
        text = { Column {
            OutlinedTextField(call, { call = it.uppercase() }, Modifier.fillMaxWidth(), label = { Text("Callsign, with its number") }, singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false))
            OutlinedTextField(mhz, { mhz = it }, Modifier.fillMaxWidth(), label = { Text("Frequency, MHz") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            if (known.isNotEmpty()) Group(Modifier.padding(top = 8.dp)) { known.forEachIndexed { i, s ->
                GroupRow(s.callsign.orEmpty(), sub = listOfNotNull(freqLabel(s.outputMhz), s.city).joinToString(" · "), first = i == 0,
                    onClick = { checkGateway(s.callsign.orEmpty(), freqText(s.outputMhz)).first?.let(onUse) })
            } }
            Text(problem.takeIf { call.isNotBlank() && mhz.isNotBlank() } ?: "For 1200 baud packet gateways. Nothing is sent until you tap Connect.",
                color = if (problem != null && call.isNotBlank() && mhz.isNotBlank()) HamColors.Amber else HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
        } },
        confirmButton = { TextButton(onClick = { gateway?.let(onUse) }, enabled = gateway != null) { Text("Use") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}
