package com.eastmanlabs.hamcompanion.map

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eastmanlabs.hamcompanion.station.APRS_KINDS
import com.eastmanlabs.hamcompanion.station.Band
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.ui.theme.HamColors

/** Menu label → kinds it toggles (APRS covers digis, iGates and heard stations). */
private val TYPES = listOf(
    "Repeaters" to setOf(StationKind.Repeater), "Winlink" to setOf(StationKind.WinlinkGateway),
    "APRS" to APRS_KINDS, "GMRS" to setOf(StationKind.Gmrs), "DMR" to setOf(StationKind.Dmr), "Packet BBS" to setOf(StationKind.PacketBbs), "Airports" to setOf(StationKind.Airport),
)

/**
 * ☰ button that opens the map filters: a checkbox per station type (with its map icon, so it doubles as the legend),
 * per band, then Weather radar, Aircraft, Ships, Weather balloons, Drones, Topo, Shaded hills and Clear trip when they apply. Stays open while ticking; tap outside to close.
 */
@Composable
fun FilterMenuButton(
    available: Set<StationKind>, kinds: Set<StationKind>, bands: Set<Band>,
    onKinds: (Set<StationKind>) -> Unit, onBand: (Band) -> Unit,
    topo: Boolean? = null, onTopo: () -> Unit = {}, hills: Boolean? = null, onHills: () -> Unit = {}, radar: Boolean? = null, onRadar: () -> Unit = {},
    aircraft: Boolean? = null, onAircraft: () -> Unit = {}, ships: Boolean? = null, onShips: () -> Unit = {}, balloons: Boolean? = null, onBalloons: () -> Unit = {}, drones: Boolean? = null, onDrones: () -> Unit = {}, onClearTrip: (() -> Unit)? = null,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        SmallFloatingActionButton(onClick = { open = true }, containerColor = HamColors.Panel) {
            Icon(Icons.Filled.Menu, contentDescription = "Map filters", tint = HamColors.Text)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = HamColors.Panel) {
            Heading("Stations")
            TYPES.filter { (_, k) -> k.any { it in available } }.forEach { (label, k) ->
                val on = k.any { it in kinds }
                CheckItem(label, on, badge = k.minBy { it.ordinal }) { onKinds(if (on) kinds - k else kinds + k.intersect(available)) }
            }
            HorizontalDivider(color = HamColors.Border)
            Heading("Bands")
            Band.entries.forEach { b -> CheckItem(b.label, b in bands) { onBand(b) } }
            if (radar != null || aircraft != null || ships != null || balloons != null || drones != null || topo != null || hills != null || onClearTrip != null) {
                HorizontalDivider(color = HamColors.Border)
                Heading("Map")
                radar?.let { CheckItem("Weather radar", it, onToggle = onRadar) }
                aircraft?.let { CheckItem("Aircraft", it, onToggle = onAircraft) }
                ships?.let { CheckItem("Ships (SDR)", it, onToggle = onShips) }
                balloons?.let { CheckItem("Weather balloons", it, onToggle = onBalloons) }
                drones?.let { CheckItem("Drones", it, onToggle = onDrones) }
                topo?.let { CheckItem("Topo map", it, onToggle = onTopo) }
                hills?.let { CheckItem("Shaded hills", it, onToggle = onHills) }
                onClearTrip?.let { DropdownMenuItem(text = { Text("Clear trip") }, onClick = { it(); open = false }) }
            }
        }
    }
}

@Composable
private fun Heading(text: String) =
    Text(text.uppercase(), color = HamColors.Secondary, fontSize = 11.sp, letterSpacing = 1.sp,
        modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 2.dp))

@Composable
private fun CheckItem(label: String, on: Boolean, badge: StationKind? = null, onToggle: () -> Unit) {
    Row(Modifier.toggleable(value = on, role = Role.Checkbox, onValueChange = { onToggle() }).padding(end = 16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = on, onCheckedChange = null, modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp))
        badge?.let { KindBadge(it); Spacer(Modifier.width(8.dp)) }
        Text(label, fontSize = 15.sp)
    }
}
