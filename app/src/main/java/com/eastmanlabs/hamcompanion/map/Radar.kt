package com.eastmanlabs.hamcompanion.map

import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.eastmanlabs.hamcompanion.ui.InfoButton
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.DateFormat
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Date

// NEXRAD composite of the lower 48 states from the Iowa Environmental Mesonet (Iowa State University): public domain, no key.
private const val IEM = "https://mesonet.agron.iastate.edu"
private const val LATEST_URL = "$IEM/data/gis/images/4326/USCOMP/n0q_0.json"
private const val STEP_MS = 5 * 60_000L
private const val FRAMES = 12
private const val REFRESH_MS = 2 * 60_000L
private const val TICK_MS = 60_000L
/** A new picture comes every 5 minutes and takes a few to arrive; past this something is wrong. */
private const val OLD_MIN = 20
/** A remembered picture older than this isn't worth showing. */
private const val KEEP_MS = 6 * 3_600_000L

/** The pictures are about 500 m a pixel: closer zooms stretch these tiles instead of fetching more. */
const val RADAR_MAX_ZOOM = 8f

/** The radar's own colors every 5 dBZ from 10 (light) to 65 (hail). */
private val RAMP = listOf(0xFF4568A6, 0xFF60B4D4, 0xFF43D67E, 0xFF0EB314, 0xFF0B840E, 0xFF327308, 0xFFFFE200, 0xFFFFAC00, 0xFFF80000, 0xFFAA0000, 0xFFFFEAFF, 0xFFF960FA).map { Color(it) }

/** When the newest picture was taken, from IEM's description of it. */
internal fun parseRadarTime(json: String): Long = Instant.parse(JSONObject(json).getJSONObject("meta").getString("valid")).toEpochMilli()

/** The last 55 minutes of pictures, oldest first. */
internal fun radarFrames(latest: Long): List<Long> = (FRAMES - 1 downTo 0).map { latest - it * STEP_MS }

private val STAMP = DateTimeFormatter.ofPattern("yyyyMMddHHmm").withZone(ZoneOffset.UTC)

/** Tiles of the picture taken at [time]. Naming the time keeps the map and the clock beside it in step. */
internal fun radarTiles(time: Long) = "$IEM/cache/tile.py/1.0.0/ridge::USCOMP-N0Q-${STAMP.format(Instant.ofEpochMilli(time))}/{z}/{x}/{y}.png"

private fun fetchRadarTime(): Long {
    val c = URL(LATEST_URL).openConnection() as HttpURLConnection
    c.connectTimeout = 10_000; c.readTimeout = 10_000
    try {
        if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
        return parseRadarTime(c.inputStream.bufferedReader().use { it.readText() })
    } finally { c.disconnect() }
}

/** The radar on the map: which picture is newest, whether the loop is playing, and which picture is showing. */
@Stable
class RadarState(private val prefs: SharedPreferences, private val clock: () -> Long = System::currentTimeMillis, private val fetch: () -> Long = ::fetchRadarTime) {
    var now by mutableLongStateOf(clock()); private set
    var latest by mutableStateOf(prefs.getLong("radarTime", 0).takeIf { clock() - it < KEEP_MS }); private set
    /** The last check for a newer picture failed. */
    var failed by mutableStateOf(false); private set
    var playing by mutableStateOf(false)
    /** The loop's pictures are still being fetched. */
    var loading by mutableStateOf(false)
    /** The picture of the loop on screen; null shows the newest. */
    var frame by mutableStateOf<Long?>(null)
    private var checkedAt = 0L

    /** Moves the clock on, and looks for a newer picture when it's time to. */
    suspend fun tick() {
        now = clock()
        if (!failed && now - checkedAt < REFRESH_MS) return
        try {
            val t = withContext(Dispatchers.IO) { fetch() }
            latest = t; failed = false; checkedAt = now
            prefs.edit().putLong("radarTime", t).apply()
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { failed = true; playing = false }
    }
}

/** Keeps [radar] current while the map is on screen. */
@Composable
fun RadarUpdates(radar: RadarState) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(radar, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            try { while (true) { radar.tick(); delay(TICK_MS) } } finally { radar.playing = false }
        }
    }
}

/** What to say about the picture on screen, and whether it's a warning. */
internal fun radarStatus(shown: Long?, playing: Boolean, failed: Boolean, now: Long): Pair<String, Boolean> {
    if (shown == null) return if (failed) "No radar. It needs internet." to true else "Loading radar…" to false
    val min = ((now - shown) / 60_000).coerceAtLeast(0)
    val at = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(shown))
    val ago = if (min < 60) "$min min ago" else "${min / 60} h ${min % 60} min ago"
    return if (!playing && min > OLD_MIN) "Old radar: $at, $ago" to true else "$at · $ago" to false
}

/** Play button, time of the picture, color key and credit. */
@Composable
fun RadarBar(radar: RadarState, modifier: Modifier = Modifier) {
    val (text, warn) = radarStatus(radar.frame ?: radar.latest, radar.playing, radar.failed, radar.now)
    Row(modifier.widthIn(max = 290.dp).background(HamColors.Panel, RoundedCornerShape(16.dp)).border(1.dp, HamColors.Border, RoundedCornerShape(16.dp))
        .padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { radar.playing = !radar.playing }, enabled = radar.playing || (radar.latest != null && !radar.failed)) {
            when {
                radar.playing && radar.loading -> CircularProgressIndicator(Modifier.size(20.dp).semantics { contentDescription = "Loading the radar loop" }, strokeWidth = 2.dp)
                radar.playing -> Icon(Icons.Filled.Close, contentDescription = "Stop the radar loop", tint = HamColors.Text)
                else -> Icon(Icons.Filled.PlayArrow, contentDescription = "Play the last 55 minutes of radar", tint = if (radar.failed || radar.latest == null) HamColors.Border else HamColors.Text)
            }
        }
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(text, color = if (warn) HamColors.Amber else HamColors.Text, fontSize = 13.sp)
            if (radar.failed && radar.latest != null) Text("Can't get newer radar. Check internet.", color = HamColors.Amber, fontSize = 11.sp)
            Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Light", color = HamColors.Secondary, fontSize = 10.sp)
                Row(Modifier.weight(1f).padding(horizontal = 6.dp)) { RAMP.forEach { Box(Modifier.weight(1f).height(6.dp).background(it)) } }
                Text("Heavy", color = HamColors.Secondary, fontSize = 10.sp)
            }
            Text("NEXRAD · Iowa State Univ. (IEM)", Modifier.fillMaxWidth(), color = HamColors.Secondary, fontSize = 10.sp)
        }
        InfoButton("Weather radar", "Rain and snow seen by the National Weather Service's radars, as a picture every 5 minutes. It covers the lower 48 states and needs internet. " +
            "Play shows the last 55 minutes, and uses more data.\n\nRadar can miss low rain behind mountains or far from a radar, and it is always a few minutes old. " +
            "Don't use it to decide whether you're safe from a storm: follow official warnings.")
    }
}
