package com.eastmanlabs.hamcompanion.sdr

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.eastmanlabs.hamcompanion.callsign.CallLogEntry
import com.eastmanlabs.hamcompanion.callsign.ContactMapView
import com.eastmanlabs.hamcompanion.callsign.ContactsMap
import com.eastmanlabs.hamcompanion.callsign.distanceText
import com.eastmanlabs.hamcompanion.callsign.miles
import com.eastmanlabs.hamcompanion.geo.maidenhead
import com.eastmanlabs.hamcompanion.ui.InfoButton
import com.eastmanlabs.hamcompanion.ui.OutlinedButton
import com.eastmanlabs.hamcompanion.ui.Segmented
import com.eastmanlabs.hamcompanion.ui.Tag
import com.eastmanlabs.hamcompanion.ui.TextButton
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val FT8_ABOUT = "$UNTESTED So far it has only run with recordings and simulated signals.\n\n" +
    "FT8 is a digital mode for making contacts with very weak signals. Everyone sends in turns of 15 seconds, and this shows what was heard after each turn.\n\n" +
    "• 10 m is best in daylight. 6 m opens now and then, mostly in summer. Shorter VHF antennas hear little on 10 m: try a long wire or a 10 m antenna, outdoors if you can.\n" +
    "• The phone's clock must be right to about a second. Phones set to automatic time are.\n" +
    "• A cheap receiver may need frequency correction, under Receiver settings.\n\n" +
    "The number in dB is how strong a station is: −20 is barely there and +10 is strong. Distances are to the middle of the grid square a station gave. Listening only: nothing is sent."

/** A station as a contact, which is what the contacts map draws. */
internal fun Ft8Station.asContact(me: Pair<Double, Double>?) =
    CallLogEntry(0, call, null, at, me?.let { maidenhead(it.first, it.second) }, null, null, "", theirGrid = grid)

/** "FN42 · 1,650 mi NE" */
internal fun Ft8Station.whereText(me: Pair<Double, Double>?): String? = listOfNotNull(grid, asContact(me).distanceText()).joinToString(" · ").ifEmpty { null }

/** What to say above the stations. */
internal fun ft8Status(turns: Int, last: Int, stations: Int): String = when {
    turns == 0 -> "Listening. The first messages show after a full 15-second turn."
    stations == 0 -> if (turns < 4) "Nothing yet. Listening again." else "Nothing after $turns turns. The band may be quiet, or the antenna too small for it."
    else -> "$stations station${if (stations == 1) "" else "s"} heard · $last message${if (last == 1) "" else "s"} in the last turn"
}

private fun dbText(db: Int) = (if (db < 0) "−" else "+") + Math.abs(db) + " dB"

@Composable
private fun StationRow(s: Ft8Station, me: Pair<Double, Double>?, time: String? = null) = Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(s.call, color = HamColors.Green, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text(s.whereText(me).orEmpty(), color = HamColors.Text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 8.dp))
        Text(dbText(s.db), color = HamColors.Secondary, fontSize = 13.sp, maxLines = 1)
    }
    Text(listOfNotNull(time, s.text).joinToString("  "), color = HamColors.Secondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** The stations heard last, on the receiver page. */
@Composable
internal fun Ft8Panel(radio: SdrRadio, me: Pair<Double, Double>?) {
    var all by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(12.dp)).background(HamColors.Panel).padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(ft8Status(radio.ft8Turns, radio.ft8Last, radio.ft8.size), color = HamColors.Secondary, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Tag("Experimental", HamColors.Amber)
            InfoButton("FT8", FT8_ABOUT)
        }
        Segmented(FT8_DIALS.map { it.first }, FT8_DIALS.indexOfFirst { it.second == radio.hz }, { radio.tune(FT8_DIALS[it].second, SdrMode.Ssb) }, Modifier.padding(vertical = 6.dp))
        radio.ft8.take(5).forEach { StationRow(it, me) }
        if (radio.ft8.isNotEmpty()) OutlinedButton(onClick = { all = true }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) { Text("All stations and map") }
    }
    if (all) Ft8Stations(radio.ft8, me, onDismiss = { all = false })
}

/** Every station heard since tuning here, as a map or a list. */
@Composable
internal fun Ft8Stations(stations: List<Ft8Station>, me: Pair<Double, Double>?, onDismiss: () -> Unit, map: ContactsMap = { c, tap -> ContactMapView(c, tap, follow = false) }) {
    var view by rememberSaveable { mutableIntStateOf(0) }
    var tapped by rememberSaveable { mutableStateOf<String?>(null) }
    val time = remember { SimpleDateFormat("h:mm:ss", Locale.US) }
    val placed = remember(stations, me) { stations.filter { it.grid != null }.map { it.asContact(me) } }
    val far = remember(placed) { placed.filter { it.miles != null }.maxByOrNull { it.miles!! } }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(HamColors.Background).safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("FT8 stations", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = HamColors.Text)
                        Tag("Experimental", HamColors.Amber)
                    }
                    Text(listOfNotNull("${stations.size} heard", far?.let { "farthest ${it.call}, ${it.distanceText()}" }).joinToString(" · "), color = HamColors.Secondary, fontSize = 13.sp)
                }
                TextButton(onClick = onDismiss) { Text("Close") }
            }
            Segmented(listOf("Map", "List"), view, { view = it }, Modifier.padding(horizontal = 16.dp))
            if (view == 0) {
                Box(Modifier.fillMaxWidth().weight(1f).padding(top = 8.dp)) { map(placed) { tapped = it } }
                val here = stations.filter { it.grid != null && it.grid.equals(tapped, ignoreCase = true) }
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    here.take(3).forEach { StationRow(it, me, time.format(Date(it.at))) }
                    if (here.isEmpty()) Text("Tap a dot to see the station. Stations show once they have sent their grid square.", color = HamColors.Secondary, fontSize = 13.sp)
                    else if (here.size > 3) Text("${here.size - 3} more in ${here[0].grid}. See the list.", color = HamColors.Secondary, fontSize = 13.sp)
                }
            } else LazyColumn(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 16.dp, vertical = 8.dp)) { items(stations, key = { it.call }) { StationRow(it, me, time.format(Date(it.at))) } }
        }
    }
}
