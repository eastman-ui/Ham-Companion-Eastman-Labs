package com.eastmanlabs.hamcompanion.weather

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eastmanlabs.hamcompanion.geo.bearingCompass
import com.eastmanlabs.hamcompanion.geo.distanceMiles
import com.eastmanlabs.hamcompanion.map.Reading
import com.eastmanlabs.hamcompanion.map.ReadingTile
import com.eastmanlabs.hamcompanion.map.Tiles
import com.eastmanlabs.hamcompanion.station.USER_AGENT
import com.eastmanlabs.hamcompanion.ui.GroupLabel
import com.eastmanlabs.hamcompanion.ui.GroupRow
import com.eastmanlabs.hamcompanion.ui.OutlinedButton
import com.eastmanlabs.hamcompanion.ui.TextButton
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.roundToInt

/** The airport's code as the weather service knows it: "lax" is KLAX. Null when it can't be one. */
internal fun airportCode(typed: String): String? = typed.trim().uppercase().let { if (it.length == 3) "K$it" else it }.takeIf { it.matches(Regex("[A-Z][A-Z0-9]{3}")) }

class AirportReport(val name: String, val raw: String)

class NearAirport(val code: String, val name: String, val miles: Double, val way: String)

/** Airport reports from the US National Weather Service, which has them for the whole world. */
class MetarSource(private val now: () -> Long = System::currentTimeMillis, private val get: (String) -> String? = ::fetch) {
    private val kept = HashMap<String, Pair<Long, AirportReport?>>()

    /** The newest report, or null when this airport sends none. Throws [IOException]. Asked again within 5 minutes, it gives the same one. */
    fun report(code: String): AirportReport? {
        require(code.matches(Regex("[A-Z][A-Z0-9]{3}")))
        synchronized(kept) { kept[code]?.takeIf { now() - it.first in 0..300_000 }?.let { return it.second } }
        val r = reports("ids=$code").firstOrNull()?.let { read(code, it) }
        synchronized(kept) { kept[code] = now() to r }
        return r
    }

    /**
     * The nearest airports that have a report now, closest first. Many small ones never send any. Their reports are kept, so opening one doesn't ask again.
     * Asks for an area around [lat] and [lon] rounded to a tenth of a degree, about 7 miles, not for the exact place.
     */
    fun near(lat: Double, lon: Double, most: Int = 4): List<NearAirport> {
        fun round(v: Double) = (v * 10).roundToInt() / 10.0
        val la = round(lat); val lo = round(lon); var found = emptyList<NearAirport>()
        // Out in the country the next one can be far.
        for (reach in listOf(1.0, 4.0)) {
            val area = listOf(maxOf(la - reach, -90.0), maxOf(lo - reach, -180.0), minOf(la + reach, 90.0), minOf(lo + reach, 180.0)).joinToString(",") { String.format(Locale.US, "%.1f", it) }
            found = reports("bbox=$area").mapNotNull { o ->
                val code = airportCode(o.optString("icaoId")) ?: return@mapNotNull null; val r = read(code, o) ?: return@mapNotNull null
                val a = o.optDouble("lat"); val b = o.optDouble("lon"); if (a.isNaN() || b.isNaN()) return@mapNotNull null
                synchronized(kept) { kept[code] = now() to r }
                NearAirport(code, r.name.substringBefore(','), distanceMiles(lat, lon, a, b), bearingCompass(lat, lon, a, b))
            }.distinctBy { it.code }.sortedBy { it.miles }.take(most)
            if (found.size >= most) break
        }
        return found
    }

    private fun reports(query: String): List<JSONObject> = get(query)?.let { text ->
        try { JSONArray(text).let { a -> (0 until a.length()).mapNotNull(a::optJSONObject) } } catch (e: org.json.JSONException) { throw IOException(e) }
    }.orEmpty()
    private fun read(code: String, o: JSONObject) = o.optString("rawOb").takeIf { it.isNotEmpty() }?.let { AirportReport(o.optString("name").ifEmpty { code }, it) }

    companion object { val shared = MetarSource() }
}

private fun fetch(query: String): String? {
    val c = URL("https://aviationweather.gov/api/data/metar?$query&format=json").openConnection() as HttpURLConnection
    try {
        c.connectTimeout = 10_000; c.readTimeout = 15_000; c.setRequestProperty("User-Agent", USER_AGENT)
        return when (c.responseCode) { 200 -> c.inputStream.bufferedReader().use { it.readText() }; 204 -> null; else -> throw IOException("Answered ${c.responseCode}") }
    } finally { c.disconnect() }
}

/** Type an airport, get its weather. Uses the internet and needs no callsign: nothing is transmitted. */
@Composable
fun AirportWeather(here: Pair<Double, Double>? = null, source: MetarSource = MetarSource.shared) {
    var typed by rememberSaveable { mutableStateOf("") }; var asked by rememberSaveable { mutableStateOf<String?>(null) }
    val code = airportCode(typed)
    var near by remember { mutableStateOf<List<NearAirport>?>(null) }
    LaunchedEffect(here != null) {
        val (la, lo) = here ?: return@LaunchedEffect
        // Without these the code can still be typed.
        near = try { withContext(Dispatchers.IO) { source.near(la, lo) } } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
    }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(typed, { typed = it.take(4).uppercase() }, singleLine = true, label = { Text("Airport code") }, placeholder = { Text("KLAX") }, modifier = Modifier.weight(1f),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { code?.let { asked = it } }))
            OutlinedButton(onClick = { asked = code }, enabled = code != null) { Text("Get", maxLines = 1) }
        }
        val a = asked
        if (a == null && here != null) {
            GroupLabel("Nearest to you")
            val l = near
            if (l == null) Text("Looking…", color = HamColors.Secondary, fontSize = 13.sp)
            else if (l.isEmpty()) Text("None found. Type a code instead.", color = HamColors.Secondary, fontSize = 13.sp)
            else Column { l.forEachIndexed { i, n -> GroupRow(n.name, sub = "${n.code} · ${n.miles.roundToInt()} mi ${n.way}", onClick = { typed = n.code; asked = n.code }, first = i == 0) } }
        }
        if (a == null) Text("The 4-letter code works anywhere in the world, like EGLL for London Heathrow. For most US airports, 3 letters are enough.", color = HamColors.Secondary, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
        else {
            if (here != null) TextButton(onClick = { asked = null; typed = "" }) { Text("Nearest airports") }
            AirportReportView(a, source)
        }
    }
}

/** Loads and shows the newest report of [code]. */
@Composable
fun AirportReportView(code: String, source: MetarSource = MetarSource.shared, title: Boolean = true) {
    var report by remember(code) { mutableStateOf<AirportReport?>(null) }; var status by remember(code) { mutableStateOf<String?>("Getting the weather…") }; var again by remember(code) { mutableIntStateOf(0) }
    LaunchedEffect(code, again) {
        status = "Getting the weather…"
        try { report = withContext(Dispatchers.IO) { source.report(code) }; status = if (report == null) "$code has no weather report. Smaller airports often don't send one." else null }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { status = "Couldn't get the weather. Check the internet connection." }
    }
    status?.let {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(it, color = HamColors.Secondary, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp).weight(1f))
            if (it.startsWith("Couldn't")) TextButton(onClick = { again++ }) { Text("Retry") }
        }
    }
    report?.let { r ->
        val m = remember(r) { parseMetar(r.raw) }
        if (m == null) Text(r.raw, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp)) else MetarView(m, if (title) r.name else null)
    }
}

private fun wind(m: Metar): Reading? = m.windMph?.let { s ->
    val gust = m.gustMph?.let { "gusts to ${it.roundToInt()}" }
    if (s < 0.5 && gust == null) Reading("Wind", "Calm")
    else Reading("Wind", "${s.roundToInt()} mph", listOfNotNull(m.windFrom?.let { "from the ${compassWord(it)}" } ?: "changing direction", gust).joinToString(", "))
}

/** A report in plain words. */
@Composable
fun MetarView(m: Metar, title: String? = null) = Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
    title?.let { Text(it, color = HamColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp) }
    m.headline?.let { Text(it, color = HamColors.Text, fontWeight = FontWeight.Bold, fontSize = 20.sp, lineHeight = 25.sp) }
    Text("${m.station} · reported ${DateUtils.getRelativeTimeSpanString(m.at.toEpochMilli(), maxOf(System.currentTimeMillis(), m.at.toEpochMilli()), DateUtils.MINUTE_IN_MILLIS).toString().replaceFirstChar { it.lowercase() }}", color = HamColors.Secondary, fontSize = 12.sp)
    val temp = m.celsius?.let { Reading("Temperature", "${fahrenheit(it)} °F".replace('-', '−'), "${it.roundToInt()} °C".replace('-', '−')) }
    Tiles {
        temp?.let { ReadingTile(it, Icons.Filled.Thermostat, if (m.celsius <= 0) HamColors.Blue else HamColors.Amber) }
        // The arrow points where it blows to.
        wind(m)?.let { ReadingTile(it, if (m.windFrom == null) Icons.Filled.Air else Icons.Filled.Navigation, HamColors.Blue, (m.windFrom ?: 0) + if (m.windFrom == null) 0f else 180f) }
    }
    val low = listOfNotNull(m.humidity?.let { Reading("Humidity", "$it%") to Icons.Filled.WaterDrop }, m.inches?.let { Reading("Pressure", String.format(Locale.US, "%.2f in", it), "${(it * 33.8639).roundToInt()} hPa") to Icons.Filled.Speed })
    if (low.isNotEmpty()) Tiles { low.forEach { (r, icon) -> ReadingTile(r, icon, if (r.label == "Humidity") HamColors.Blue else HamColors.Secondary) } }
    val rows = listOfNotNull(
        m.visibility?.let { "Visibility" to it }, m.sky.takeIf { it.isNotEmpty() }?.let { "Sky" to it.joinToString("\n") { s -> s.replaceFirstChar { c -> c.uppercase() } } },
        m.dewCelsius?.let { "Dew point" to "${fahrenheit(it)} °F".replace('-', '−') }, m.windVaries?.let { "Wind swings" to it.replaceFirstChar { c -> c.uppercase() } }, m.category?.let { "Flying" to it }) + m.more +
        if (m.unknown.isEmpty()) emptyList() else listOf("Not translated" to m.unknown.joinToString(" "))
    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        rows.forEach { (label, words) -> Row { Text(label, color = HamColors.Secondary, fontSize = 13.sp, lineHeight = 17.sp, modifier = Modifier.width(116.dp)); Text(words, color = HamColors.Text, fontSize = 13.sp, lineHeight = 17.sp, modifier = Modifier.weight(1f)) } }
    }
    var raw by remember(m) { mutableStateOf(false) }
    TextButton(onClick = { raw = !raw }) { Text(if (raw) "Hide original" else "View original") }
    if (raw) Text(m.raw, fontFamily = FontFamily.Monospace, color = HamColors.Secondary, fontSize = 12.sp)
}
