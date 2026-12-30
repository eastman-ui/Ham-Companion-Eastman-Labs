package com.eastmanlabs.hamcompanion.map

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Height
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.SettingsInputAntenna
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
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
import com.eastmanlabs.hamcompanion.sdr.BalloonFix
import com.eastmanlabs.hamcompanion.sdr.BalloonReceiver
import com.eastmanlabs.hamcompanion.sdr.SdrLink
import com.eastmanlabs.hamcompanion.sdr.UNTESTED
import com.eastmanlabs.hamcompanion.sdr.networkReceiver
import com.eastmanlabs.hamcompanion.sdr.pluggedName
import com.eastmanlabs.hamcompanion.sdr.receiverGain
import com.eastmanlabs.hamcompanion.sdr.startListening
import com.eastmanlabs.hamcompanion.ui.GroupLabel
import com.eastmanlabs.hamcompanion.ui.InfoButton
import com.eastmanlabs.hamcompanion.ui.Tag
import com.eastmanlabs.hamcompanion.ui.TextButton
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import com.eastmanlabs.hamcompanion.ui.theme.Palette
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** The air a balloon is flying through. */
data class AirReading(val celsius: Double?, val humidity: Double?, val hpa: Double?)

/** Where a balloon should come down, when, and its way there. */
data class Landing(val lat: Double, val lon: Double, val at: Long, val path: List<Pair<Double, Double>>)

/** A weather balloon heard on [hz], where it is now and where it has been. [air] and [landing] only come from SondeHub. */
data class Balloon(
    val id: Int, val fix: BalloonFix, val hz: Long, val heardAt: Long, val messages: Int, val path: List<Pair<Double, Double>>, val highest: Double,
    val air: AirReading? = null, val landing: Landing? = null,
) {
    val title: String get() = fix.serial ?: "Weather balloon"
    val falling: Boolean get() = (fix.climb ?: 0.0) < -1
}

/** The balloons heard so far. They stay for hours after the last message, because that is where to look for them. */
class Balloons {
    private class Heard(var b: Balloon, var odd: Int = 0)
    private val all = ArrayList<Heard>(); private var next = 1
    var messages = 0L; private set

    @Synchronized fun countAgain() { messages = 0 }

    @Synchronized fun add(fix: BalloonFix, hz: Long, now: Long) {
        messages++
        val h = all.firstOrNull { it.b.fix.serial != null && it.b.fix.serial == fix.serial } ?: all.firstOrNull { abs(it.b.hz - hz) < 5_000 && (it.b.fix.serial == null || fix.serial == null) && now - it.b.heardAt < 600_000 }
        val old = h?.b
        // One kind has no check over the whole message, so a place it can't have reached doesn't count, unless it stays there.
        val far = old != null && distanceMiles(old.fix.lat, old.fix.lon, fix.lat, fix.lon) > 1 + (now - old.heardAt) / 1000.0 * 0.1
        if (old == null) { all += Heard(Balloon(next++, fix, hz, now, 1, listOf(fix.lat to fix.lon), fix.meters)); return }
        if (far) { if (++h.odd >= 3 || old.messages == 1) { h.b = Balloon(old.id, fix, hz, now, if (old.messages == 1) 1 else old.messages + 1, listOf(fix.lat to fix.lon), fix.meters); h.odd = 0 }; return }
        h.odd = 0
        val last = old.path.last(); val path = if (distanceMiles(last.first, last.second, fix.lat, fix.lon) > 0.1) old.path + (fix.lat to fix.lon) else old.path
        h.b = old.copy(fix = if (fix.serial == null) fix.copy(serial = old.fix.serial, model = old.fix.model) else fix, hz = hz, heardAt = now, messages = old.messages + 1, path = path, highest = maxOf(old.highest, fix.meters))
    }

    /** Those heard at least twice, so that one bad message doesn't put a balloon on the map. */
    @Synchronized fun list(now: Long): List<Balloon> { all.removeAll { now - it.b.heardAt > KEEP }; return all.map { it.b }.filter { it.messages > 1 } }

    private companion object { const val KEEP = 6 * 3_600_000L }
}

/** The balloons layer. Lives with the map's view model, so changing tabs keeps the balloons. */
@Stable
class BalloonState(private val clock: () -> Long = System::currentTimeMillis) {
    var now by mutableLongStateOf(clock()); private set
    var balloons by mutableStateOf<List<Balloon>>(emptyList()); private set
    var selected by mutableStateOf<Int?>(null)
    val shown: Balloon? get() = selected?.let { s -> balloons.firstOrNull { it.id == s } }
    fun heard(l: List<Balloon>) { balloons = l; now = clock() }
    /** Starts over, for when balloons come from somewhere else. */
    fun reset() { balloons = emptyList(); selected = null }
}

/** Keeps [state] showing what [receiver] hears, only while the map is on screen. [again] restarts it. */
@Composable
fun BalloonsListening(state: BalloonState, receiver: BalloonReceiver, again: Int) {
    val ctx = LocalContext.current; val lifecycle = LocalLifecycleOwner.current.lifecycle; val view = LocalView.current; val plugged = pluggedName()
    LaunchedEffect(state, receiver, plugged, again, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            receiver.gain = receiverGain(ctx)
            val stop = startListening(ctx, receiver, if (plugged == null && networkReceiver(ctx) != null) AirFrom.Network else AirFrom.Usb)
            view.keepScreenOn = true
            try { while (true) { state.heard(receiver.list()); delay(1_000) } } finally { stop(); view.keepScreenOn = false }
        }
    }
}

/** Keeps [state] showing what [hub] knows about balloons in [view], only while the map is on screen. */
@Composable
fun BalloonUpdates(state: BalloonState, hub: SondeHub, view: AirView?) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle; val seen by rememberUpdatedState(view)
    LaunchedEffect(state, hub, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            launch { hub.feed.run(hub::message) }
            while (true) { state.heard(hub.list()); hub.step(seen, state.selected); state.heard(hub.list()); delay(1_000) }
        }
    }
}

/** When most weather balloons go up, here: they are launched for 00 and 12 UTC, about an hour early. */
internal fun balloonTimes(now: Long, zone: ZoneId): String {
    val day = Instant.ofEpochMilli(now).atZone(ZoneOffset.UTC).toLocalDate(); val f = DateTimeFormatter.ofPattern("h a", Locale.US)
    return listOf(11, 23).map { day.atTime(it, 0).atZone(ZoneOffset.UTC).withZoneSameInstant(zone) }.sortedBy { it.hour }.joinToString(" and ") { it.format(f) }
}

/** The bar's text, and whether it is a warning. */
internal fun balloonStatus(count: Int, link: SdrLink, error: String?, ready: Boolean, searching: Long?, heardFor: Long, times: String): Pair<String, Boolean> = when {
    error != null || link != SdrLink.On -> listeningStatus(0, 0, link, error, ready, 0)
    searching == null -> (if (count > 1) "Following a balloon, $count heard" else "Following a balloon") to false
    count > 0 -> "Searching. $count heard so far" to false
    heardFor > 60_000 -> "No balloon in range yet. Most go up around $times." to false
    else -> "Searching for balloons…" to false
}

/** The bar's text when balloons come from SondeHub, and whether it is a warning. */
internal fun hubStatus(balloons: List<Balloon>, loaded: Boolean, failed: Boolean, refusedUntil: Long, now: Long, times: String): Pair<String, Boolean> {
    val up = balloons.count { now - it.heardAt < FLYING_MS }; val down = balloons.size - up
    return when {
        refusedUntil > now -> "SondeHub is busy. Trying again in ${spanText((refusedUntil - now) / 1000)}." to true
        failed -> "Can't get balloons. Check internet." to true
        !loaded -> "Loading balloons…" to false
        up == 0 && down == 0 -> "No balloons near here. Most go up around $times." to false
        up == 0 -> "None flying near here now, $down earlier" to false
        else -> "$up flying near here" + (if (down > 0) ", $down earlier" else "") to false
    }
}

/** The closest balloon to go to, flying ones first. */
internal fun nearest(l: List<Balloon>, me: Pair<Double, Double>?, now: Long): Balloon? =
    l.minWithOrNull(compareBy({ now - it.heardAt >= FLYING_MS }, { b -> me?.let { distanceMiles(it.first, it.second, b.fix.lat, b.fix.lon) } ?: -b.heardAt.toDouble() }))

@Composable
private fun SeeIt(b: Balloon, me: Pair<Double, Double>?) =
    Text((me?.let { (la, lo) -> distanceLabel(distanceMiles(la, lo, b.fix.lat, b.fix.lon), bearingCompass(la, lo, b.fix.lat, b.fix.lon)) + ". " } ?: "") + "Tap to see it", color = HamColors.Blue, fontSize = 12.sp)

@Composable
private fun BarFrame(modifier: Modifier, see: Balloon?, onSee: (Balloon) -> Unit, own: Boolean, onOwn: (Boolean) -> Unit, content: @Composable RowScope.() -> Unit) {
    var picking by remember { mutableStateOf(false) }
    Row(modifier.widthIn(max = 290.dp).background(HamColors.Panel, RoundedCornerShape(16.dp)).border(1.dp, HamColors.Border, RoundedCornerShape(16.dp))
        .then(if (see != null) Modifier.clickable(onClickLabel = "Show the balloon") { onSee(see) } else Modifier).padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { picking = true }) { Icon(Icons.Filled.SettingsInputAntenna, contentDescription = "Where balloons come from", tint = HamColors.Text) }
        content()
    }
    if (picking) AlertDialog(onDismissRequest = { picking = false }, title = { Text("Weather balloons") }, confirmButton = { TextButton(onClick = { picking = false }) { Text("Close") } }, text = {
        Column {
            GroupLabel("Where from")
            for (mine in listOf(false, true)) Row(Modifier.fillMaxWidth().clickable { onOwn(mine); picking = false }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = mine == own, onClick = { onOwn(mine); picking = false })
                Text(if (mine) "My receiver" else "Internet (SondeHub)", color = HamColors.Text, modifier = Modifier.weight(1f))
                if (mine) Tag("Experimental", HamColors.Amber)
            }
        }
    })
}

/** The bar when balloons come from SondeHub. */
@Composable
fun HubBar(state: BalloonState, hub: SondeHub, me: Pair<Double, Double>?, modifier: Modifier = Modifier, onSee: (Balloon) -> Unit, onOwn: (Boolean) -> Unit) {
    val times = balloonTimes(state.now, ZoneId.systemDefault()); val (text, warn) = hubStatus(state.balloons, hub.loaded, hub.failed, hub.refusedUntil, state.now, times); val see = nearest(state.balloons, me, state.now)
    BarFrame(modifier, see, onSee, false, onOwn) {
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(text, color = if (warn) HamColors.Amber else HamColors.Text, fontSize = 13.sp)
            see?.let { SeeIt(it, me) }
            Text("SondeHub contributors · CC BY-SA 2.0", color = HamColors.Secondary, fontSize = 10.sp)
        }
        InfoButton("Weather balloons", "Weather services send up balloons twice a day, around $times here. Volunteers' receivers hear them and share them on SondeHub. It needs internet, and shows balloons from the last 3 hours within about 500 miles of the middle of the map.\n\n" +
            "Tap a balloon for the temperature, humidity, air pressure and wind where it is. Not every kind sends all of them. The dashed line leads to where SondeHub expects it to land; it comes within a minute or two, and can be miles off.\n\n" +
            "The balloon you tap updates many times a minute and uses more data; the others update about once a minute.\n\nIf you look for one that landed, stay off roads, power lines, roofs and private land.")
    }
}

@Composable
fun BalloonsBar(state: BalloonState, receiver: BalloonReceiver, me: Pair<Double, Double>?, modifier: Modifier = Modifier, onSee: (Balloon) -> Unit, onOwn: (Boolean) -> Unit, onAgain: () -> Unit) {
    val ready = pluggedName() != null || networkReceiver(LocalContext.current) != null; val times = balloonTimes(state.now, ZoneId.systemDefault()); val searching = receiver.searching
    val (text, warn) = balloonStatus(state.balloons.size, receiver.link, receiver.error, ready, searching, receiver.since?.let { state.now - it } ?: 0, times)
    val last = state.balloons.maxByOrNull { it.heardAt }
    BarFrame(modifier, last, onSee, true, onOwn) {
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(text, color = if (warn) HamColors.Amber else HamColors.Text, fontSize = 13.sp)
            last?.let { SeeIt(it, me) }
            if (receiver.link == SdrLink.On) Text(searching?.let { String.format(Locale.US, "Now at %.1f MHz", it / 1e6) } ?: String.format(Locale.US, "%,d messages", receiver.messages), color = HamColors.Secondary, fontSize = 11.sp)
            Text("403 MHz · experimental", color = HamColors.Secondary, fontSize = 10.sp)
        }
        if (receiver.error != null) TextButton(onClick = onAgain) { Text("Retry") }
        else {
            if (receiver.link == SdrLink.On && searching == null) TextButton(onClick = receiver::others) { Text("Next") }
            InfoButton("Weather balloons", "$UNTESTED\n\nWeather services send up balloons twice a day, around $times here. Each carries a small transmitter that sends its position, which your RTL-SDR receiver can hear with no internet.\n\n" +
                "The app searches 400 to 406 MHz, which takes up to half a minute, then follows the first balloon it hears. Tap the bar to go to it, or Next to look for others. It listens only while the map is open.\n\n" +
                "It reads the Vaisala RS41 and the GRAW DFM-09 and DFM-17. Some US stations fly another kind, the iMet-4, which it can't read yet. High up, one can be heard over 100 miles away. It rises for about 90 minutes, bursts near 100,000 feet and comes down by parachute.\n\n" +
                "The mark stays for 6 hours where a balloon was last heard. It lands farther on, often several miles, because the signal is lost before the ground. Heights can be 100 feet off. To look for one, stay off roads, power lines, roofs and private land.")
        }
    }
}

private const val FEET = 3.28084

/** One measurement on the card: what it is, its value, and a few words more. */
internal data class Reading(val label: String, val value: String, val more: String? = null)

private fun minus(s: String) = s.replace('-', '\u2212')

/** What the balloon is doing: its height, and the wind, which it drifts with. */
internal fun flightReadings(b: Balloon): List<Reading> {
    val f = b.fix; val climb = f.climb; val rate = (abs(climb ?: 0.0) * FEET * 60 / 10).roundToInt() * 10
    return listOfNotNull(
        Reading("Height", String.format(Locale.US, "%,d ft", (f.meters * FEET).roundToInt()), when { climb == null -> null; abs(climb) <= 1 -> "level"; else -> String.format(Locale.US, "%s %,d ft a minute", if (b.falling) "falling" else "rising", rate) }),
        f.speed?.let { s -> f.course?.let { c -> Reading("Wind", "${(s * 2.23694).roundToInt()} mph", "from the ${compassOf((c + 180) % 360)}") } })
}

/** The air it is in. Not every kind sends all of it. */
internal fun airReadings(a: AirReading?): List<Reading> = listOfNotNull(
    a?.celsius?.let { Reading("Temperature", minus("${(it * 9 / 5 + 32).roundToInt()} °F"), minus("${it.roundToInt()} °C")) },
    a?.humidity?.let { Reading("Humidity", "${it.roundToInt()}%") }, a?.hpa?.let { Reading("Pressure", "${it.roundToInt()} hPa") })

/** Where it should land, or should have landed: when, and where. */
internal fun landingText(l: Landing, me: Pair<Double, Double>?, now: Long, zone: ZoneId): Pair<String, String> =
    (if (l.at > now) "Should land around " else "Should have landed around ") + Instant.ofEpochMilli(l.at).atZone(zone).format(DateTimeFormatter.ofPattern("h:mm a", Locale.US)) to
        (me?.let { (la, lo) -> "${distanceLabel(distanceMiles(la, lo, l.lat, l.lon), bearingCompass(la, lo, l.lat, l.lon))} of you · " } ?: "") + String.format(Locale.US, "%.3f, %.3f", l.lat, l.lon)

/** The plain lines at the bottom of the card. */
internal fun balloonLines(b: Balloon, me: Pair<Double, Double>?, now: Long): List<String> {
    val f = b.fix; val old = ((now - b.heardAt) / 1000).coerceAtLeast(0)
    return listOfNotNull(
        "Burst near ${String.format(Locale.US, "%,d", (b.highest * FEET / 1000).roundToInt() * 1000)} ft".takeIf { b.falling && b.highest > f.meters + 500 },
        "Signal lost on the way down. It landed farther on.".takeIf { b.landing == null && b.falling && old > 60 },
        me?.let { (la, lo) -> "${distanceLabel(distanceMiles(la, lo, f.lat, f.lon), bearingCompass(la, lo, f.lat, f.lon))} of you" },
        String.format(Locale.US, "%.5f, %.5f · %s ago", f.lat, f.lon, spanText(old)))
}

@Composable
private fun RowScope.ReadingTile(r: Reading, icon: ImageVector, tint: Color = HamColors.Secondary, turn: Float = 0f) =
    Column(Modifier.weight(1f).fillMaxHeight().background(HamColors.Raised, RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 8.dp).semantics(mergeDescendants = true) {}) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(14.dp).rotate(turn))
            Text(r.label, color = HamColors.Secondary, fontSize = 11.sp, lineHeight = 14.sp, modifier = Modifier.padding(start = 4.dp))
        }
        Text(r.value, color = HamColors.Text, fontWeight = FontWeight.Bold, fontSize = 19.sp, lineHeight = 24.sp)
        r.more?.let { Text(it, color = HamColors.Secondary, fontSize = 12.sp, lineHeight = 15.sp) }
    }

@Composable
private fun Tiles(content: @Composable RowScope.() -> Unit) = Row(Modifier.padding(top = 8.dp).fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp), content = content)

/** [onMore] opens its page on SondeHub, for a balloon that came from there. */
@Composable
internal fun BalloonCard(b: Balloon, me: Pair<Double, Double>?, now: Long, onMore: (() -> Unit)? = null) = Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
    Column(Modifier.padding(end = 32.dp)) {
        Text(b.title, color = HamColors.Text, fontWeight = FontWeight.Bold, fontSize = 18.sp, lineHeight = 22.sp)
        Text(b.fix.model + if (b.hz > 0) String.format(Locale.US, " · %.2f MHz", (b.hz / 10_000.0).roundToLong() / 100.0) else "", color = HamColors.Secondary, fontSize = 13.sp, lineHeight = 17.sp)
    }
    Tiles {
        for (r in flightReadings(b)) when (r.label) {
            "Wind" -> ReadingTile(r, Icons.Filled.Navigation, HamColors.Blue, b.fix.course!!.toFloat()) // points where it blows to
            else -> ReadingTile(r, if (b.falling) Icons.Filled.ArrowDownward else if ((b.fix.climb ?: 0.0) > 1) Icons.Filled.ArrowUpward else Icons.Filled.Height)
        }
    }
    val air = airReadings(b.air)
    if (air.isNotEmpty()) Tiles {
        for (r in air) when (r.label) {
            "Temperature" -> ReadingTile(r, Icons.Filled.Thermostat, if (b.air!!.celsius!! <= 0) HamColors.Blue else HamColors.Amber)
            "Humidity" -> ReadingTile(r, Icons.Filled.WaterDrop, HamColors.Blue)
            else -> ReadingTile(r, Icons.Filled.Speed)
        }
    }
    b.landing?.let { landingText(it, me, now, ZoneId.systemDefault()) }?.let { (time, place) ->
        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Flag, contentDescription = null, tint = HamColors.Amber, modifier = Modifier.size(20.dp))
            Column(Modifier.padding(start = 8.dp)) {
                Text(time, color = HamColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 18.sp)
                Text(place, color = HamColors.Secondary, fontSize = 12.sp, lineHeight = 16.sp)
            }
        }
    }
    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { balloonLines(b, me, now).forEach { Text(it, color = HamColors.Secondary, fontSize = 12.sp, lineHeight = 16.sp) } }
        onMore?.let { TextButton(onClick = it) { Text("SondeHub") } }
    }
}

/** A balloon, or a parachute when [falling], with a dark edge so it shows on any background. */
internal fun balloonBitmap(falling: Boolean, ink: Palette, density: Density): Bitmap {
    val px = (28 * density.density).toInt(); val img = ImageBitmap(px, px); val u = px / 28f
    val top = Path().apply { if (falling) { arcTo(Rect(4 * u, 4 * u, 24 * u, 24 * u), 180f, 180f, true); close() } else addOval(Rect(7 * u, 2 * u, 21 * u, 18 * u)) }
    val lines = Path().apply { if (falling) { moveTo(5 * u, 14 * u); lineTo(14 * u, 24 * u); lineTo(23 * u, 14 * u) } else { moveTo(14 * u, 18 * u); lineTo(14 * u, 23 * u) } }
    val box = Path().apply { addRect(Rect(12 * u, 22 * u, 16 * u, 26 * u)) }
    CanvasDrawScope().draw(density, LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(img), Size(px.toFloat(), px.toFloat())) {
        for (p in listOf(top, lines, box)) drawPath(p, ink.background, style = Stroke(4 * u, join = StrokeJoin.Round))
        drawPath(lines, ink.text, style = Stroke(1.5f * u)); drawPath(top, if (falling) ink.amber else ink.text); drawPath(box, ink.amber)
    }
    return img.asAndroidBitmap()
}

/** Turns on balloons from the user's own receiver, so the map opens showing them. What else uses the receiver gives way. */
fun showOwnBalloons(ctx: Context) {
    val p = ctx.getSharedPreferences("map", Context.MODE_PRIVATE)
    p.edit { putBoolean("showBalloons", true); putBoolean("ownBalloons", true); putBoolean("showShips", false); if (p.getString("aircraftFrom", null) !in listOf(null, AirFrom.Internet.name)) putBoolean("showAircraft", false) }
}
