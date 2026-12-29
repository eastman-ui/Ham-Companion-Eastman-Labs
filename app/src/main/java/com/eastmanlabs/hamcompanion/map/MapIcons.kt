package com.eastmanlabs.hamcompanion.map

import android.graphics.Bitmap
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.SettingsInputAntenna
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.eastmanlabs.hamcompanion.ui.theme.kindColor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorPainter
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.airportType

/** Map marker glyph per station type. */
fun kindIcon(k: StationKind): ImageVector = when (k) {
    StationKind.Repeater -> Icons.Filled.CellTower
    StationKind.WinlinkGateway -> Icons.Filled.Email
    StationKind.AprsDigi -> Icons.Filled.SettingsInputAntenna
    StationKind.AprsIgate -> Icons.Filled.Cloud
    StationKind.AprsHeard -> Icons.Filled.Person
    StationKind.Gmrs -> Icons.Filled.Radio
    StationKind.Airport -> Icons.Filled.Flight
    StationKind.Dmr -> Icons.Filled.Hub
    StationKind.PacketBbs -> Icons.Filled.Forum
}

/** What the map calls each type (legend, station card). */
fun kindLabel(k: StationKind): String = when (k) {
    StationKind.Repeater -> "Repeater"; StationKind.WinlinkGateway -> "Winlink gateway"; StationKind.Gmrs -> "GMRS repeater"
    StationKind.AprsDigi -> "APRS digipeater"; StationKind.AprsIgate -> "APRS iGate"; StationKind.AprsHeard -> "APRS station"
    StationKind.Airport -> "Airport"; StationKind.Dmr -> "DMR repeater"; StationKind.PacketBbs -> "Packet BBS"
}

/** The map marker as a composable, for chips and the legend. */
@Composable
fun KindBadge(k: StationKind, size: Dp = 20.dp) {
    val fill = kindColor(k)
    Box(Modifier.size(size).background(fill, CircleShape), contentAlignment = Alignment.Center) {
        Icon(kindIcon(k), contentDescription = null, tint = if (fill.luminance() > 0.4f) Color.Black else Color.White,
            modifier = Modifier.padding(size * 0.2f))
    }
}

/** Round badge in the type's colour with its glyph, sized [dp] — the map marker image. */
fun markerBitmap(glyph: VectorPainter, fill: Color, ring: Color, density: Density, dp: Float = 26f): Bitmap {
    val px = (dp * density.density).toInt()
    val img = ImageBitmap(px, px)
    CanvasDrawScope().draw(density, LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(img), Size(px.toFloat(), px.toFloat())) {
        drawCircle(ring)
        drawCircle(fill, radius = size.minDimension / 2 - 1.5f * density.density)
        val onFill = if (fill.luminance() > 0.4f) Color.Black else Color.White
        inset(px * 0.22f) { with(glyph) { draw(size, colorFilter = ColorFilter.tint(onFill)) } }
    }
    return img.asAndroidBitmap()
}

private val AIRPORT_ORDER = listOf("ATIS", "AWOS", "ASOS", "TWR", "CTAF", "GND", "UNICOM")
private fun airportRank(s: Station) = AIRPORT_ORDER.indexOf(s.airportType).let { if (it < 0) AIRPORT_ORDER.size else it }

/** Every frequency of one airport, weather first (ATIS/AWOS/ASOS), then tower, CTAF, ground, UNICOM. */
fun airportFrequencies(all: List<Station>, ident: String?): List<Station> =
    all.filter { it.kind == StationKind.Airport && it.callsign == ident }.sortedBy(::airportRank)

/** One entry per airport (its weather frequency stands in), at the place the airport first appears; others untouched. */
fun <T> onePerAirport(items: List<T>, station: (T) -> Station): List<T> {
    val best = items.filter { station(it).kind == StationKind.Airport }.groupBy { station(it).callsign }
        .mapValues { (_, v) -> v.minBy { airportRank(station(it)) } }
    val seen = HashSet<String?>()
    return items.mapNotNull { val s = station(it); if (s.kind != StationKind.Airport) it else if (seen.add(s.callsign)) best[s.callsign] else null }
}

/** How far right and up a station's icon is drawn from its true place when it would cover the "you are here" dot. */
internal const val ASIDE_DP = 22f
private const val BESIDE_ME_MILES = 0.1

/** Ids of the stations at your own location. Only their icons move; the saved places, and distances from them, stay true. */
internal fun besideMe(stations: List<Station>, me: Pair<Double, Double>?): Set<String> =
    if (me == null) emptySet()
    else stations.filter { com.eastmanlabs.hamcompanion.geo.distanceMiles(me.first, me.second, it.lat, it.lon) < BESIDE_ME_MILES }.map { it.id }.toSet()
