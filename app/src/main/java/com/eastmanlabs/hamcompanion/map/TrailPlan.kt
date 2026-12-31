package com.eastmanlabs.hamcompanion.map

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eastmanlabs.hamcompanion.geo.distanceMiles
import com.eastmanlabs.hamcompanion.trip.LatLon
import com.eastmanlabs.hamcompanion.trip.MAX_HIKE_MILES
import com.eastmanlabs.hamcompanion.trip.Place
import com.eastmanlabs.hamcompanion.trip.Route
import com.eastmanlabs.hamcompanion.trip.TrailRouter
import com.eastmanlabs.hamcompanion.trip.TrailTile
import com.eastmanlabs.hamcompanion.trip.TrailWay
import com.eastmanlabs.hamcompanion.trip.Trip
import com.eastmanlabs.hamcompanion.trip.hikeText
import com.eastmanlabs.hamcompanion.trip.tilesFor
import com.eastmanlabs.hamcompanion.ui.GroupRow
import com.eastmanlabs.hamcompanion.ui.InfoButton
import com.eastmanlabs.hamcompanion.ui.TextButton
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/** What planning a hike needs from the phone, so tests can do without. */
interface TrailSource {
    fun has(t: TrailTile): Boolean
    fun saved(): List<Pair<TrailTile, Long>>
    fun delete(t: TrailTile)
    fun size(t: TrailTile): Long
    fun download(t: TrailTile, onBytes: (Long) -> Unit)
    fun route(points: List<LatLon>): TrailWay
    fun stop()
}

internal fun TrailRouter.asSource() = object : TrailSource {
    override fun has(t: TrailTile) = this@asSource.has(t)
    override fun saved() = this@asSource.saved()
    override fun delete(t: TrailTile) = this@asSource.delete(t)
    override fun size(t: TrailTile) = this@asSource.size(t)
    override fun download(t: TrailTile, onBytes: (Long) -> Unit) = this@asSource.download(t, onBytes)
    override fun route(points: List<LatLon>) = this@asSource.route(points)
    override fun stop() = this@asSource.stop()
}

/** A hike being planned by tapping the map. */
@Stable
class TrailPlan(private val source: TrailSource, private val scope: CoroutineScope) {
    /** True while taps on the map add points. */
    var on by mutableStateOf(false); private set
    var points by mutableStateOf<List<LatLon>>(emptyList()); private set
    /** The way through all the [points], or null until it's found. */
    var way by mutableStateOf<TrailWay?>(null); private set
    var busy by mutableStateOf(false); private set
    var problem by mutableStateOf<String?>(null); private set
    /** Squares of trails to download before a way can be found, and their size once known. */
    var missing by mutableStateOf<List<TrailTile>>(emptyList()); private set
    var megabytes by mutableStateOf<Int?>(null); private set
    /** 0 to 1 while they download. */
    var progress by mutableStateOf<Float?>(null); private set
    var saved by mutableStateOf<List<Pair<TrailTile, Long>>>(emptyList()); private set
    /** The saved hike being changed. */
    var editing by mutableStateOf<Trip?>(null); private set
    private var job: Job? = null
    private var loading: Job? = null

    fun start(t: Trip? = null) {
        stopWork(); editing = t; on = true
        points = t?.let { listOf(it.from) + it.stops.map { s -> LatLon(s.lat, s.lon) } }.orEmpty(); find()
    }
    fun close() { stopWork(); on = false; points = emptyList(); editing = null; missing = emptyList(); problem = null }

    fun add(p: LatLon) {
        if (progress != null) return
        val all = points + p
        if (all.zipWithNext { a, b -> distanceMiles(a.lat, a.lon, b.lat, b.lon) }.sum() > MAX_HIKE_MILES) { problem = "That's over ${MAX_HIKE_MILES.toInt()} miles, too far to plan at once."; return }
        points = all; find()
    }
    fun undo() { if (progress == null) { points = points.dropLast(1); find() } }

    private fun stopWork() { source.stop(); job?.cancel(); loading?.cancel(); busy = false; progress = null; way = null }

    private fun find() {
        source.stop(); val before = job; before?.cancel()
        way = null; problem = null; missing = emptyList(); megabytes = null; busy = false
        val pts = points
        if (pts.isEmpty()) return
        busy = true
        job = scope.launch {
            before?.join() // BRouter works on one at a time
            try {
                val need = withContext(Dispatchers.IO) { tilesFor(pts).filterNot(source::has) }
                if (need.isNotEmpty()) {
                    // The points stay on the map, and the way is found once these are here.
                    missing = need; busy = false
                    megabytes = runCatching { withContext(Dispatchers.IO) { need.sumOf(source::size) } }.onFailure { if (it is CancellationException) throw it }.getOrNull()?.let { (it / 1e6).toInt().coerceAtLeast(1) }
                } else if (pts.size > 1) way = withContext(Dispatchers.Default) { source.route(pts) }
            } catch (e: IOException) { problem = e.message }
            busy = false
        }
    }

    fun download() {
        if (progress != null) return
        job?.cancel(); problem = null; progress = 0f; val need = missing
        loading = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val total = need.sumOf(source::size).coerceAtLeast(1); var done = 0L
                    for (t in need) { var last = 0L; source.download(t) { ensureActive(); last = it; progress = ((done + it).toFloat() / total).coerceAtMost(1f) }; done += last }
                }
                progress = null; find()
            } catch (e: CancellationException) { progress = null; throw e } catch (e: Exception) { progress = null; problem = "The download didn't finish (${e.message}). It needs internet." }
        }
    }
    fun stopDownload() { loading?.cancel(); progress = null }

    fun reloadSaved() { scope.launch { saved = withContext(Dispatchers.IO) { source.saved() } } }
    fun delete(t: TrailTile) { scope.launch { withContext(Dispatchers.IO) { source.delete(t) }; reloadSaved(); if (on && points.isNotEmpty()) find() } }

    /** The finished hike, to save. */
    fun trip(name: String): Trip? = way?.let { w ->
        val stops = points.drop(1).mapIndexed { i, p -> Place("Point ${i + 2}", p.lat, p.lon) }
        Trip(name, points.first(), stops.last().name, points.last(), Route(w.points, w.miles, routed = true), stops.dropLast(1), w.hike)
    }
}

/** What the card says about the plan, and whether something's wrong. */
internal fun planStatus(p: TrailPlan): Pair<String, Boolean> {
    p.problem?.let { return it to true }
    val w = p.way
    return when {
        p.progress != null -> "Downloading trails… ${(p.progress!! * 100).toInt()}%" to false
        p.points.isEmpty() -> "Tap the map where you'll start" to false
        p.missing.isNotEmpty() -> "The trails for this area have to be downloaded once" + (p.megabytes?.let { ", $it MB" } ?: "") + ". Then it works without a signal." to false
        p.points.size == 1 -> "Now tap where you're going" to false
        p.busy || w == null -> "Finding a way…" to false
        else -> hikeText(w.miles, w.hike) to false
    }
}

/** A point that's off the way by more than a stone's throw, such as one tapped away from any trail. */
internal fun offNote(w: TrailWay): String? = w.offMiles.withIndex().maxByOrNull { it.value }?.takeIf { it.value > 0.1 }?.let { (i, miles) -> "Point ${i + 1} is %.1f mi from the nearest trail or road.".format(miles) }

@Composable
fun TrailPlanCard(p: TrailPlan, onSave: (Trip) -> Unit, modifier: Modifier = Modifier) {
    var naming by remember { mutableStateOf(false) }
    var data by remember { mutableStateOf(false) }
    val (text, warn) = planStatus(p)
    Column(modifier.fillMaxWidth().background(HamColors.Panel, RoundedCornerShape(12.dp)).border(1.dp, HamColors.Border, RoundedCornerShape(12.dp)).padding(start = 12.dp, bottom = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Plan a hike", Modifier.weight(1f), color = HamColors.Text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            InfoButton("Plan a hike", "Tap the map to drop points. The app finds a way between them on trails, paths and quiet roads, with its distance and climb.\n\n" +
                "Each area's trails are downloaded once, 7 to 65 MB for most of the US. After that it works without a signal. Save the topo map too, so you can see where you are.\n\n" +
                "Trails are from OpenStreetMap, which volunteers keep up. They can be wrong, closed or snowed in, and very hard ones are left out. Climb is an estimate. Carry a map, and don't rely on this alone.")
            IconButton(onClick = p::close) { Icon(Icons.Filled.Close, contentDescription = "Stop planning", tint = HamColors.Text, modifier = Modifier.size(20.dp)) }
        }
        Text(text, Modifier.padding(end = 12.dp), color = if (warn) HamColors.Amber else HamColors.Text, fontSize = 14.sp)
        p.way?.let(::offNote)?.let { Text(it, Modifier.padding(end = 12.dp, top = 2.dp), color = HamColors.Amber, fontSize = 12.sp) }
        p.progress?.let { LinearProgressIndicator({ it }, Modifier.fillMaxWidth().padding(end = 12.dp, top = 8.dp), color = HamColors.Accent, trackColor = HamColors.Raised) }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (p.progress != null) TextButton(onClick = p::stopDownload) { Text("Stop") }
            else {
                if (p.missing.isNotEmpty()) TextButton(onClick = p::download) { Text("Download", color = HamColors.AccentText, fontWeight = FontWeight.SemiBold) }
                if (p.way != null) TextButton(onClick = { naming = true }) { Text("Save", color = HamColors.AccentText, fontWeight = FontWeight.SemiBold) }
                if (p.points.isNotEmpty()) TextButton(onClick = p::undo) { Text("Undo") }
                TextButton(onClick = { p.reloadSaved(); data = true }) { Text("Downloads") }
            }
        }
    }
    if (naming) {
        var name by remember { mutableStateOf(p.editing?.name ?: "My hike") }
        AlertDialog(onDismissRequest = { naming = false }, title = { Text("Save this hike") }, text = { OutlinedTextField(name, { name = it.take(40) }, singleLine = true, label = { Text("Name") }) },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { p.trip(name.trim())?.let(onSave); naming = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { naming = false }) { Text("Cancel") } })
    }
    if (data) AlertDialog(onDismissRequest = { data = false }, title = { Text("Downloaded trails") }, confirmButton = { TextButton(onClick = { data = false }) { Text("Close") } }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text(if (p.saved.isEmpty()) "None yet. Tap the map where you'll hike, then tap Download." else "Remove one and download it again to get newer trails.", color = HamColors.Secondary, fontSize = 13.sp)
            p.saved.forEachIndexed { i, (t, bytes) -> GroupRow(t.label, sub = "%.0f MB".format(bytes / 1e6), first = i == 0, trailing = { TextButton(onClick = { p.delete(t) }) { Text("Remove") } }) }
        }
    })
}
