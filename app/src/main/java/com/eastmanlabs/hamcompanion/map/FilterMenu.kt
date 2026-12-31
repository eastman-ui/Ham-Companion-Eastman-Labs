package com.eastmanlabs.hamcompanion.map

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Landscape
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Emergency
import androidx.compose.material.icons.filled.Park
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Forest
import androidx.compose.material.icons.filled.Hiking
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Terrain
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.DropdownMenu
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eastmanlabs.hamcompanion.station.APRS_KINDS
import com.eastmanlabs.hamcompanion.station.Band
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.VoiceMode
import com.eastmanlabs.hamcompanion.ui.theme.HamColors

/** Menu label → kinds it toggles (APRS covers digis, iGates and heard stations). */
private val TYPES = listOf(
    "Repeaters" to setOf(StationKind.Repeater), "Winlink" to setOf(StationKind.WinlinkGateway),
    "APRS" to APRS_KINDS, "GMRS" to setOf(StationKind.Gmrs), "DMR" to setOf(StationKind.Dmr), "Packet BBS" to setOf(StationKind.PacketBbs), "Airports" to setOf(StationKind.Airport),
)

/**
 * ☰ button that opens the map filters: a tile per station type (with its map icon, so it doubles as the legend), per band,
 * and per map layer that applies. Lit tiles are showing. Stays open while choosing; tap outside to close.
 */
@Composable
fun FilterMenuButton(
    available: Set<StationKind>, kinds: Set<StationKind>, bands: Set<Band>,
    onKinds: (Set<StationKind>) -> Unit, onBand: (Band) -> Unit, modes: Set<VoiceMode> = REPEATER_MODES, onMode: (VoiceMode) -> Unit = {},
    topo: Boolean? = null, onTopo: () -> Unit = {}, hills: Boolean? = null, onHills: () -> Unit = {}, radar: Boolean? = null, onRadar: () -> Unit = {},
    aircraft: Boolean? = null, onAircraft: () -> Unit = {}, ships: Boolean? = null, onShips: () -> Unit = {}, balloons: Boolean? = null, onBalloons: () -> Unit = {}, drones: Boolean? = null, onDrones: () -> Unit = {},
    favorites: Boolean? = null, onFavorites: () -> Unit = {}, parkSpots: Boolean? = null, onParkSpots: () -> Unit = {}, alerts: Boolean? = null, onAlerts: () -> Unit = {}, ares: Boolean? = null, onAres: () -> Unit = {}, usgs: Boolean? = null, onUsgs: () -> Unit = {}, trails: Boolean? = null, onTrails: () -> Unit = {}, land: Boolean? = null, onLand: () -> Unit = {},
) {
    var open by remember { mutableStateOf(false) }
    Box {
        SmallFloatingActionButton(onClick = { open = true }, containerColor = HamColors.Panel) {
            Icon(Icons.Filled.Menu, contentDescription = "Map filters", tint = HamColors.Text)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = HamColors.Panel, shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.width(328.dp).padding(horizontal = 12.dp)) {
                favorites?.let { on ->
                    Grid(listOf(on), 1) { Tile("Favorites only", on, { Icon(Icons.Filled.Star, contentDescription = null, tint = HamColors.Amber, modifier = Modifier.size(22.dp)) }, onFavorites) }
                }
                if (favorites != true) { // these don't apply to favorites
                val every = kinds.containsAll(available)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Heading("Stations", Modifier.weight(1f))
                    Text(if (every) "Hide all" else "Show all", color = HamColors.Blue, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) { onKinds(if (every) emptySet() else available) }.padding(horizontal = 8.dp, vertical = 8.dp))
                }
                Grid(TYPES.filter { (_, k) -> k.any { it in available } }, 2) { (label, k) ->
                    val on = k.any { it in kinds }
                    Tile(label, on, { KindBadge(k.minBy { it.ordinal }, 22.dp) }) { onKinds(if (on) kinds - k else kinds + k.intersect(available)) }
                }
                Heading("Bands", Modifier.padding(top = 6.dp))
                Grid(Band.entries, 3) { b -> Tile(b.label, b in bands) { onBand(b) } }
                if (StationKind.Repeater in kinds) {
                    Heading("Repeater modes", Modifier.padding(top = 6.dp))
                    Grid(REPEATER_MODES.toList(), 3) { m -> Tile(m.label, m in modes) { onMode(m) } }
                }
                }
                val layers = listOfNotNull(
                    radar?.let { Layer("Weather radar", Icons.Filled.Radar, it, onRadar) }, alerts?.let { Layer("Weather alerts", Icons.Filled.Warning, it, onAlerts) }, aircraft?.let { Layer("Aircraft", null, it, onAircraft, MovingKind.Aircraft) },
                    ships?.let { Layer("Ships (SDR)", null, it, onShips, MovingKind.Ship) }, balloons?.let { Layer("Weather balloons", null, it, onBalloons, MovingKind.Balloon) },
                    parkSpots?.let { Layer("Parks on the air", Icons.Filled.Park, it, onParkSpots) }, ares?.let { Layer("ARES stations", Icons.Filled.Emergency, it, onAres) },
                    drones?.let { Layer("Drones", null, it, onDrones, MovingKind.Drone) }, usgs?.let { Layer("USGS topo", Icons.Filled.Terrain, it, onUsgs) }, trails?.let { Layer("Trails", Icons.Filled.Hiking, it, onTrails) }, land?.let { Layer("Public land", Icons.Filled.Forest, it, onLand) }, topo?.let { Layer("Imported maps", Icons.Filled.Map, it, onTopo) }, hills?.let { Layer("Shaded hills", Icons.Filled.Landscape, it, onHills) })
                if (layers.isNotEmpty()) {
                    Heading("Map layers", Modifier.padding(top = 6.dp))
                    Grid(layers, 2) { l -> Tile(l.label, l.on, {
                        l.moving?.let { MovingIcon(it, 22.dp) } ?: Icon(l.icon!!, contentDescription = null, tint = if (l.on) HamColors.Text else HamColors.Secondary, modifier = Modifier.size(22.dp))
                    }, l.onToggle) }
                }
            }
        }
    }
}

/** Shows [moving]'s map icon if it has one, else [icon]. */
private class Layer(val label: String, val icon: ImageVector?, val on: Boolean, val onToggle: () -> Unit, val moving: MovingKind? = null)

@Composable
private fun Heading(text: String, modifier: Modifier = Modifier) =
    Text(text.uppercase(), color = HamColors.Secondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp, modifier = modifier.padding(start = 2.dp, top = 2.dp, bottom = 4.dp))

/** Rows of [across] equal tiles. */
@Composable
private fun <T> Grid(items: List<T>, across: Int, tile: @Composable RowScope.(T) -> Unit) = items.chunked(across).forEach { row ->
    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp).height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        row.forEach { tile(it) }
        repeat(across - row.size) { Spacer(Modifier.weight(1f)) }
    }
}

/** Lit with a tick when [on], so it doesn't depend on color alone. */
@Composable
private fun RowScope.Tile(label: String, on: Boolean, icon: (@Composable () -> Unit)? = null, onToggle: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Row(Modifier.weight(1f).fillMaxHeight().heightIn(min = 44.dp).clip(shape).background(if (on) HamColors.Raised else HamColors.Panel).border(1.dp, if (on) HamColors.Secondary else HamColors.Border, shape)
        .toggleable(value = on, role = Role.Checkbox, onValueChange = { onToggle() }).padding(horizontal = 9.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        icon?.let { Box(Modifier.alpha(if (on) 1f else 0.55f)) { it() }; Spacer(Modifier.width(8.dp)) }
        Text(label, color = if (on) HamColors.Text else HamColors.Secondary, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.weight(1f))
        if (on) Icon(Icons.Filled.Check, contentDescription = null, tint = HamColors.Text, modifier = Modifier.size(14.dp))
    }
}
