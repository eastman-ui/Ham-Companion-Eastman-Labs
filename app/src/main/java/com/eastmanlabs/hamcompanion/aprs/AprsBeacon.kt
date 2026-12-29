package com.eastmanlabs.hamcompanion.aprs

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import com.eastmanlabs.hamcompanion.ui.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.eastmanlabs.hamcompanion.radio.Radio
import com.eastmanlabs.hamcompanion.radio.sendNow
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/** Auto-beacon choices in minutes; 0 = off. 10 min minimum keeps a handheld polite on a shared channel. */
val BEACON_INTERVALS = listOf(0, 10, 20, 30, 60)
private const val DEFAULT_COMMENT = "Ham Companion"

fun beaconDue(lastAt: Long, minutes: Int, now: Long) = minutes > 0 && now - lastAt >= minutes * 60_000L

fun beaconInfo(lat: Double, lon: Double, comment: String) = positionInfo(lat, lon, plainAprs(comment).filter { it.code in 32..126 }.trim().ifEmpty { DEFAULT_COMMENT })

/** Sends one position beacon now; returns an error to show, or null when the radio accepted it. */
suspend fun beaconOnce(ctx: Context, prefs: ListenPrefs, here: Pair<Double, Double>): String? {
    if (!prefs.hasCallsign) return NO_CALLSIGN
    val err = sendNow(Radio.aprsLink(ctx), Radio.aprsAddress(ctx), aprsFrame(prefs.aprsCall, beaconInfo(here.first, here.second, prefs.beaconComment)),
        keepOpen = prefs.radioOn)
    if (err == null) prefs.lastBeaconAt = System.currentTimeMillis()
    return err
}

/**
 * Beacon now, and the auto-beacon interval. The dialog shows the exact packet; picking an interval is the
 * person's consent to repeat that packet (with their current position) until they set it to Off.
 */
@Composable
fun BeaconDialog(prefs: ListenPrefs, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val here by lastLocation.collectAsStateWithLifecycle()
    var comment by remember { mutableStateOf(prefs.beaconComment) }
    var minutes by remember { mutableStateOf(prefs.beaconMinutes) }
    var status by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    val packet = here?.takeIf { prefs.hasCallsign }?.let { (lat, lon) -> "${prefs.aprsCall}>APZHC0,WIDE1-1,WIDE2-1:${beaconInfo(lat, lon, comment)}" }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Beacon") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(comment, { comment = plainAprs(it).take(40); prefs.beaconComment = comment }, Modifier.fillMaxWidth(),
                    singleLine = true, label = { Text("Comment") })
                Text(packet ?: if (!prefs.hasCallsign) NO_CALLSIGN else "Position unknown — open the Map tab first.", fontSize = 12.sp,
                    color = if (packet != null) HamColors.Text else HamColors.Amber)
                Text("Auto beacon", fontSize = 14.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    BEACON_INTERVALS.forEach { m ->
                        FilterChip(selected = minutes == m, onClick = { minutes = m; prefs.beaconMinutes = m },
                            label = { Text(if (m == 0) "Off" else "$m min", fontSize = 12.sp) })
                    }
                }
                if (minutes > 0) Text(
                    if (prefs.radioOn) "Sends this packet with your current position every $minutes min while Radio listening is on — only when the radio is on 144.390, so it never beacons on a Winlink or repeater channel."
                    else "Turn on Radio listening for auto beacon to run.",
                    color = if (prefs.radioOn) HamColors.Secondary else HamColors.Amber, fontSize = 12.sp)
                prefs.lastBeaconAt.takeIf { it > 0 }?.let {
                    Text("Last beacon ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(it))}", color = HamColors.Secondary, fontSize = 12.sp)
                }
                if (minutes > 0) prefs.beaconNote?.let { Text(it, color = HamColors.Amber, fontSize = 12.sp) }
                status?.let { Text(it, color = HamColors.Amber, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            Button(enabled = packet != null && !sending, onClick = {
                sending = true
                scope.launch { status = beaconOnce(ctx, prefs, here!!) ?: "Beacon sent."; sending = false }
            }) { Text("Beacon now") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/** Auto beacon goes out only on the APRS frequency: the radio may have been retuned (e.g. to a Winlink gateway). */
fun beaconFrequencyProblem(rxMhz: Double?, canRead: Boolean = true): String? = when {
    !canRead -> "Auto beacon skipped: the app can't read this radio's frequency, so it can't be sure it's on APRS"
    rxMhz == null -> "Auto beacon skipped: couldn't read the radio's frequency"
    kotlin.math.abs(rxMhz - APRS_FREQ_MHZ) < 0.0005 -> null
    else -> String.format(java.util.Locale.US, "Auto beacon skipped: radio is on %.3f, not %.3f", rxMhz, APRS_FREQ_MHZ)
}
