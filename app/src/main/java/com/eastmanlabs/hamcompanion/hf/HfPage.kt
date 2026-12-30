package com.eastmanlabs.hamcompanion.hf

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eastmanlabs.hamcompanion.ui.Group
import com.eastmanlabs.hamcompanion.ui.GroupLabel
import com.eastmanlabs.hamcompanion.ui.GroupRow
import com.eastmanlabs.hamcompanion.ui.InfoButton
import com.eastmanlabs.hamcompanion.ui.TextButton
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import kotlinx.coroutines.launch
import java.io.File
import java.time.Instant

private const val STALE_MS = 30 * 60_000L

/** Short line for the More list, from the saved N0NBH reading. */
fun hfSummary(dir: File): String? = HfConditionsStore(dir).cached("solar.xml")?.let { c ->
    runCatching { parseSolar(c.text) }.getOrNull()?.let { s -> listOfNotNull(s.sfi?.let { "SFI $it" }, s.kIndex?.let { "Kp $it" }).joinToString(" · ") }
}

/** HF band ratings (N0NBH), Kp forecast (NOAA SWPC) and the nearest ionosonde (KC2G / GIRO). Needs internet; shows the last reading offline. */
@Composable
fun HfConditionsPage() {
    val ctx = LocalContext.current
    val store = remember { HfConditionsStore(File(ctx.filesDir, "hf")) }
    val scope = rememberCoroutineScope()
    var version by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var here by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var located by remember { mutableStateOf(false) }
    fun refresh() {
        loading = true; status = "Updating…"
        scope.launch {
            val failed = store.refresh()
            status = if (failed.isEmpty()) null else "Couldn't reach ${failed.joinToString()}. Showing the last saved reading."
            loading = false; version++
        }
    }
    LaunchedEffect(Unit) {
        launch { here = com.eastmanlabs.hamcompanion.map.phoneLocation(ctx); located = true }
        val saved = store.cached("solar.xml")?.savedAt ?: 0
        if (System.currentTimeMillis() - saved > STALE_MS) refresh()
    }
    @Suppress("UNUSED_EXPRESSION") version // re-read the saved files after each refresh
    val solarFile = store.cached("solar.xml")
    val solar = solarFile?.let { runCatching { parseSolar(it.text) }.getOrNull() }
    val kp = store.cached("kp.json")?.let { runCatching { kpPeak(it.text, Instant.now()) }.getOrNull() }
    val iono = here?.let { (lat, lon) -> store.cached("iono.json")?.let { runCatching { nearestIonosonde(it.text, lat, lon, Instant.now()) }.getOrNull() } }

    Column {
        GroupLabel("Bands") {
            InfoButton("HF band ratings", "N0NBH's calculated conditions from solar flux and geomagnetic data, for day and night. " +
                "Higher solar flux (SFI) opens the upper bands; a high Kp (geomagnetic storm) makes HF noisy and poor, worst on polar paths.")
            TextButton(onClick = ::refresh, enabled = !loading) { Text("Refresh") }
        }
        Group {
            if (solar == null) GroupRow(if (loading) "Updating…" else "No reading yet. Connect to the internet and tap Refresh.", first = true)
            solar?.bands?.forEachIndexed { i, b ->
                GroupRow(b.bands.replace("m-", "–").replace("m", " m"), sub = "Day ${b.day} · Night ${b.night}", first = i == 0,
                    trailing = { Text(b.day, color = ratingColor(b.day), fontSize = 14.sp) })
            }
        }
        GroupLabel("Space weather")
        Group {
            GroupRow("Solar flux (SFI)", sub = solar?.sfi?.toString() ?: "—", first = true)
            GroupRow("Kp now", sub = listOfNotNull(solar?.kIndex?.toString() ?: "—", solar?.geomag?.let(::geomagText)).joinToString(" · "))
            GroupRow("Kp next 24 h (NOAA)", sub = kp?.let { "Up to %.1f".format(it) + if (it >= 5) " · storm, HF poor" else "" } ?: "—")
            GroupRow("X-ray", sub = solar?.xray ?: "—")
            GroupRow("Noise", sub = solar?.noise ?: "—")
        }
        GroupLabel("Nearest ionosonde") {
            InfoButton("Ionosonde", "A radar that measures the ionosphere. MUF is the highest frequency that will skip about 3000 km; " +
                "foF2 is the highest that reflects straight down, which sets what works for nearby contacts (NVIS). Data: KC2G from GIRO.")
        }
        Group {
            when {
                here == null -> GroupRow(if (located) "Location unavailable (allow location for Ham Companion)" else "Finding your location…", first = true)
                iono == null -> GroupRow("No ionosonde has reported recently", first = true)
                else -> {
                    GroupRow(iono.name, sub = "%.0f mi · %d min ago".format(iono.miles, iono.ageMinutes), first = true)
                    GroupRow("MUF (3000 km)", sub = "%.1f MHz".format(iono.mufMhz))
                    iono.fof2Mhz?.let { GroupRow("foF2 (nearby / NVIS)", sub = "%.1f MHz".format(it)) }
                }
            }
        }
        status?.let { Text(it, color = HamColors.Amber, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp)) }
        Text(listOfNotNull(solar?.updated?.let { "N0NBH $it" }, solarFile?.let { "saved " + java.text.SimpleDateFormat("MMM d h:mm a", java.util.Locale.US).format(java.util.Date(it.savedAt)) })
            .joinToString(" · ") + "\nData: N0NBH (hamqsl.com), NOAA SWPC, KC2G / GIRO.",
            color = HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp, bottom = 24.dp))
    }
}

/** N0NBH shortens these to eight letters: "UNSETTLD" is unsettled, "MIN STRM" a minor storm. */
internal fun geomagText(s: String) = s.trim().lowercase().split(Regex("\\s+")).joinToString(" ") {
    when (it) { "unsettld" -> "unsettled"; "vr" -> "very"; "strm" -> "storm"; "min" -> "minor"; "maj" -> "major"; "sev" -> "severe"; "ext" -> "extreme"; else -> it }
}

private fun ratingColor(r: String) = when (r.lowercase()) { "good" -> HamColors.Green; "fair" -> HamColors.Amber; else -> HamColors.Red }
