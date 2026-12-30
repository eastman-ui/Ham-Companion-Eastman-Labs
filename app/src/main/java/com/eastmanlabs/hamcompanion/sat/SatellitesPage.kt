package com.eastmanlabs.hamcompanion.sat

import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eastmanlabs.hamcompanion.export.Channel
import com.eastmanlabs.hamcompanion.sdr.mhzText
import com.eastmanlabs.hamcompanion.ui.Group
import com.eastmanlabs.hamcompanion.ui.InfoButton
import com.eastmanlabs.hamcompanion.ui.LargeTitle
import com.eastmanlabs.hamcompanion.ui.OutlinedButton
import com.eastmanlabs.hamcompanion.ui.Tag
import com.eastmanlabs.hamcompanion.ui.TextButton
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Date
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private const val DAY = 86_400_000L
private const val ABOUT = "Experimental: the pass times are worked out on your phone, and haven't been tried with a satellite and a real receiver yet.\n\n" +
    "Shows when ham satellites with FM come over in the next 24 hours, if they get at least 10° above the horizon. Higher is better: 90° is straight overhead.\n\n" +
    "• Listen: an RTL-SDR receiver stays tuned as the satellite's speed shifts its frequency, up to 10 kHz on 70 cm.\n" +
    "• Add to radio: puts the channels in your Radio list. On 70 cm there are five. Start with the first as the satellite rises, and step through them.\n\n" +
    "Transmitting needs a ham license, and FM satellites are shared: keep contacts short.\n\n" +
    "Orbits come from CelesTrak, once a day. They work without internet for about a week. Frequencies come from AMSAT's list of December 17, 2026. " +
    "Satellites are switched on and off, so check amsat.org/status before a pass."

/** "in 3 h 12 min", "in 12 min", "in 0:45". */
internal fun until(ms: Long): String {
    val s = maxOf(0, ms / 1000); val m = (s + 30) / 60
    return if (s < 600) "%d:%02d".format(java.util.Locale.US, s / 60, s % 60) else if (m < 60) "$m min" else "${m / 60} h ${m % 60} min"
}

/** Counts seconds while on screen. */
@Composable
private fun now(): Long {
    var t by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); t = System.currentTimeMillis() } }
    return t
}

/** Listen → Satellites. */
@Composable
fun SatellitesPage(location: () -> Pair<Double, Double>?, store: OrbitStore = OrbitStore(LocalContext.current.applicationContext), onListen: (SatFollow) -> Unit, onAdd: (List<Channel>) -> Unit) {
    val keep = remember { store }; val scope = rememberCoroutineScope(); val me = location(); val now = now()
    var orbits by remember { mutableStateOf<List<Orbit>?>(null) }
    var version by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var only by rememberSaveable { mutableStateOf<String?>(null) }
    var passes by remember { mutableStateOf<List<SatPass>?>(null) }
    var open by remember { mutableStateOf<SatPass?>(null) }
    suspend fun update() {
        loading = true; problem = null
        try { withContext(Dispatchers.IO) { keep.update(System.currentTimeMillis()) }; version++ }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { problem = "Couldn't get new orbits from CelesTrak. The app can ask again in 2 hours." }
        finally { loading = false }
    }
    LaunchedEffect(version) { orbits = withContext(Dispatchers.IO) { try { keep.load() } catch (_: Exception) { emptyList() } } }
    LaunchedEffect(Unit) { val t = System.currentTimeMillis(); if (keep.isOld(t) && keep.mayAsk(t)) update() }
    // Worked out again now and then, so passes further ahead come in.
    LaunchedEffect(orbits, me, now / 600_000) {
        val o = orbits ?: return@LaunchedEffect; val at = me ?: return@LaunchedEffect
        passes = withContext(Dispatchers.Default) { passesOver(o, Sky(at.first, at.second), System.currentTimeMillis()) }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        LargeTitle("Satellites") { Tag("Experimental", HamColors.Amber); InfoButton("Satellites", ABOUT) }
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())) {
            val o = orbits; val all = passes?.filter { it.pass.set > now }
            problem?.let { Text(it, color = HamColors.Amber, fontSize = 13.sp, modifier = Modifier.padding(bottom = 6.dp)) }
            if (me == null) { Text("Open the Map tab once to get your location. It stays on the phone.", color = HamColors.Amber, fontSize = 14.sp); return@Column }
            if (o != null && o.isEmpty()) {
                Text(if (loading) "Getting orbits from CelesTrak…" else "No orbits yet. They need internet the first time.", color = HamColors.Secondary, fontSize = 14.sp)
                if (!loading) OutlinedButton(onClick = { scope.launch { update() } }, enabled = keep.mayAsk(now), modifier = Modifier.padding(top = 8.dp)) { Text("Get orbits") }
                return@Column
            }
            if (all == null) { Text("Working out the passes…", color = HamColors.Secondary, fontSize = 14.sp); return@Column }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(only == null, { only = null }, { Text("All") })
                all.map { it.sat.name }.distinct().sortedBy { n -> SATELLITES.indexOfFirst { it.name == n } }.forEach { n -> FilterChip(only == n, { only = if (only == n) null else n }, { Text(n) }) }
            }
            val shown = all.filter { only == null || it.sat.name == only }
            if (shown.isEmpty()) Text("No good passes in the next 24 hours.", color = HamColors.Secondary, fontSize = 14.sp, modifier = Modifier.padding(vertical = 8.dp))
            else Group { shown.forEachIndexed { i, p -> if (i > 0) HorizontalDivider(color = HamColors.Border); PassRow(p, me, now) { open = p } } }
            val age = now - keep.updated
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
                Text(if (loading) "Getting new orbits…" else "Orbits from CelesTrak, ${if (age < 2 * 3_600_000L) "just updated" else if (age < DAY) "${age / 3_600_000} hours old" else "${age / DAY} days old"}" + if (age > 7 * DAY) ". Times may be off by minutes" else "",
                    color = if (age > 7 * DAY) HamColors.Amber else HamColors.Secondary, fontSize = 12.sp, modifier = Modifier.weight(1f))
                if (!loading && keep.mayAsk(now)) TextButton(onClick = { scope.launch { update() } }) { Text("Update") }
            }
        }
    }
    open?.let { p -> if (me != null) PassDialog(p, Sky(me.first, me.second), now, onListen, onAdd) { open = null } }
}

@Composable
private fun clock(ms: Long) = DateFormat.getTimeFormat(LocalContext.current).format(Date(ms))

@Composable
private fun PassRow(p: SatPass, me: Pair<Double, Double>, now: Long, onClick: () -> Unit) {
    val up = now >= p.pass.rise; val look = if (up) Sky(me.first, me.second).look(p.orbit, now) else null
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(p.sat.name, color = HamColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(if (look != null) "${look.elevation.roundToInt()}° up in the ${wind(look.azimuth)}, sets in ${until(p.pass.set - now)}"
                else "${wind(p.pass.from)} to ${wind(p.pass.to)}, up to ${p.pass.highest.roundToInt()}° high", color = if (up) HamColors.Green else HamColors.Secondary, fontSize = 13.sp)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(if (up) "Up now" else clock(p.pass.rise), color = if (up) HamColors.Green else HamColors.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            if (!up) Text("in ${until(p.pass.rise - now)}", color = HamColors.Secondary, fontSize = 12.sp)
        }
    }
}

@Composable
private fun PassDialog(p: SatPass, sky: Sky, now: Long, onListen: (SatFollow) -> Unit, onAdd: (List<Channel>) -> Unit, onDone: () -> Unit) =
    AlertDialog(onDismissRequest = onDone, title = { Text(p.sat.name) }, confirmButton = { TextButton(onClick = onDone) { Text("Close") } }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SkyTrack(p, sky, now)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                for ((label, at, sub) in listOf(Triple("Rises", p.pass.rise, wind(p.pass.from)), Triple("Highest", p.pass.top, "${p.pass.highest.roundToInt()}°"), Triple("Sets", p.pass.set, wind(p.pass.to))))
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(label, color = HamColors.Secondary, fontSize = 12.sp); Text(clock(at), color = HamColors.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold); Text(sub, color = HamColors.Secondary, fontSize = 12.sp)
                    }
            }
            Text(p.sat.about, color = HamColors.Text, fontSize = 13.sp)
            p.sat.uses.forEach { u ->
                HorizontalDivider(color = HamColors.Border)
                Text(u.label, color = HamColors.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text("Receive ${mhzText(u.down)} MHz" + (u.up?.let { "\nTransmit ${mhzText(it)} MHz" + (u.tone?.let { t -> ", tone $t Hz" } ?: "") } ?: ""), color = HamColors.Secondary, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onListen(SatFollow(p.sat, u, p.orbit, sky)) }) { Text("Listen", maxLines = 1) }
                    val l = satelliteChannels(u); TextButton(onClick = { onAdd(l) }) { Text(if (l.size == 1) "Add to radio" else "Add ${l.size} to radio", maxLines = 1) }
                }
            }
        }
    })

/** The path over the sky, seen from below with north at the top: the edge is the horizon, the middle is overhead. */
@Composable
private fun SkyTrack(p: SatPass, sky: Sky, now: Long) {
    val track = remember(p) { (0..60).mapNotNull { sky.look(p.orbit, p.pass.rise + (p.pass.set - p.pass.rise) * it / 60) } }
    val here = if (now in p.pass.rise..p.pass.set) sky.look(p.orbit, now) else null
    val line = HamColors.Border; val path = HamColors.Accent; val dot = HamColors.Green; val writer = rememberTextMeasurer(); val style = TextStyle(color = HamColors.Secondary, fontSize = 12.sp)
    Canvas(Modifier.fillMaxWidth().height(190.dp).semantics { contentDescription = "Path over the sky from ${wind(p.pass.from)} to ${wind(p.pass.to)}, ${p.pass.highest.roundToInt()} degrees at the highest" }) {
        val c = Offset(size.width / 2, size.height / 2); val r = size.height / 2 - 18.dp.toPx()
        fun at(l: Look): Offset { val d = r * ((90 - l.elevation) / 90).coerceIn(0.0, 1.0); val a = Math.toRadians(l.azimuth); return Offset(c.x + (d * sin(a)).toFloat(), c.y - (d * cos(a)).toFloat()) }
        for (k in 1..3) drawCircle(line, r * k / 3, c, style = Stroke(1.dp.toPx()))
        drawLine(line, c - Offset(r, 0f), c + Offset(r, 0f)); drawLine(line, c - Offset(0f, r), c + Offset(0f, r))
        for ((name, x, y) in listOf(Triple("N", 0f, -1f), Triple("E", 1f, 0f), Triple("S", 0f, 1f), Triple("W", -1f, 0f))) {
            val t = writer.measure(name, style); val m = c + Offset(x, y) * (r + 9.dp.toPx()); drawText(t, topLeft = Offset(m.x - t.size.width / 2, m.y - t.size.height / 2))
        }
        if (track.isNotEmpty()) {
            drawPath(Path().apply { track.forEachIndexed { i, l -> at(l).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } } }, path, style = Stroke(3.dp.toPx()))
            drawCircle(path, 5.dp.toPx(), at(track.first()))
        }
        here?.let { drawCircle(dot, 7.dp.toPx(), at(it)) }
    }
}

/** On the Receiver page while it follows a satellite. */
@Composable
internal fun FollowCard(f: SatFollow, listening: Boolean, onStop: () -> Unit) {
    val now = now(); val look = f.look(now); val pass = remember(f, now / 30_000) { f.next(now) }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp).clip(RoundedCornerShape(12.dp)).background(HamColors.Panel).padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(f.title, color = HamColors.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            TextButton(onClick = onStop) { Text("Stop following") }
        }
        val up = look != null && look.elevation > 0
        Text(when {
            look == null || pass == null -> "No pass in the next 2 days"
            up -> "${look.elevation.roundToInt()}° up in the ${wind(look.azimuth)}, sets in ${until(pass.set - now)}"
            else -> "Below the horizon. Rises in the ${wind(pass.from)} in ${until(pass.rise - now)}, up to ${pass.highest.roundToInt()}° high"
        }, color = if (up) HamColors.Green else HamColors.Secondary, fontSize = 13.sp)
        if (look != null) Text(if (listening) "Tuned ${kHz(look.shift(f.use.down))} for its speed" else "Connect a receiver below. It follows the frequency by itself.", color = HamColors.Secondary, fontSize = 13.sp)
    }
}

internal fun kHz(hz: Int) = "%+.1f kHz".format(java.util.Locale.US, hz / 1000.0).replace('-', '−')
