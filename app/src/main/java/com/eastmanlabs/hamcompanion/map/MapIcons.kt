package com.eastmanlabs.hamcompanion.map

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.FlightTakeoff
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.SettingsInputAntenna
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorPainter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.eastmanlabs.hamcompanion.station.APRS_KINDS
import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.airportType
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import com.eastmanlabs.hamcompanion.ui.theme.kindColor
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** The land colour of the base map ([MAP_STYLE_URL]) that icons sit on, in every theme. */
val MAP_BLACK = Color(0xFF0C0C0C)

/** Map marker glyph per station type. */
fun kindIcon(k: StationKind): ImageVector = when (k) {
    StationKind.Repeater -> Icons.Filled.CellTower
    StationKind.WinlinkGateway -> Icons.Filled.Email
    StationKind.AprsDigi -> Icons.Filled.SettingsInputAntenna
    StationKind.AprsIgate -> Icons.Filled.Public // the internet; a cloud reads as weather
    StationKind.AprsHeard -> Icons.Filled.Person
    StationKind.Gmrs -> Icons.Filled.Radio
    StationKind.Airport -> Icons.Filled.FlightTakeoff // not the top view that aircraft use
    StationKind.Dmr -> Icons.Filled.Hub
    StationKind.PacketBbs -> Icons.Filled.Forum
}

/** What the map calls each type (legend, station card). */
fun kindLabel(k: StationKind): String = when (k) {
    StationKind.Repeater -> "Repeater"; StationKind.WinlinkGateway -> "Winlink gateway"; StationKind.Gmrs -> "GMRS repeater"
    StationKind.AprsDigi -> "APRS digipeater"; StationKind.AprsIgate -> "APRS iGate"; StationKind.AprsHeard -> "APRS station"
    StationKind.Airport -> "Airport"; StationKind.Dmr -> "DMR repeater"; StationKind.PacketBbs -> "Packet BBS"
}

/** The map marker as a composable, for menus and Settings: the very picture the map draws. */
@Composable
fun KindBadge(k: StationKind, size: Dp = 20.dp, fill: Color = kindColor(k)) {
    val glyph = rememberVectorPainter(kindIcon(k))
    Picture(size) { markerBitmap(k, glyph, fill, HamColors.onMap.background, this, size.value) }
}

/** The map layers that move. They have no badge, only a two-tone shape, so they stand apart from the fixed stations. */
enum class MovingKind { Aircraft, Ship, Balloon, Drone }

/** One of the moving layers' icons as the map draws it, for menus and Settings. */
@Composable
fun MovingIcon(k: MovingKind, size: Dp = 24.dp) = Picture(size) {
    val ink = HamColors.onMap
    fun fit(dp: Float) = Density(density * size.value / dp)
    when (k) {
        MovingKind.Aircraft -> planeBitmap(HamColors.movingIcons.aircraft, ink.background, fit(26f))
        MovingKind.Ship -> shipBitmap(ShipIcon.ShipHull, ink, fit(24f))
        MovingKind.Balloon -> balloonBitmap(false, ink, fit(28f))
        MovingKind.Drone -> droneBitmap(false, ink, fit(26f))
    }
}

/** Shows a map picture, made only once it is drawn and again when its colours change. */
@Composable
private fun Picture(size: Dp, make: Density.() -> Bitmap) =
    Spacer(Modifier.size(size).drawWithCache { val img = make(this).asImageBitmap(); onDrawBehind { drawImage(img) } })

/** The glyph's colour on a badge: whichever of black and white reads better. */
internal fun onBadge(fill: Color) = if (fill.luminance() > 0.179f) Color.Black else Color.White

/** The far side of a moving icon, a step darker than [fill]. */
internal fun shade(fill: Color) = lerp(fill, Color.Black, 0.22f)

/** Badge outline in a 26-unit square: circles for voice repeaters, squares for mail, hexagons for APRS, a diamond for airports. */
private fun badgeShape(k: StationKind) = Path().apply {
    fun corners(n: Int, r: Float) { repeat(n) { i -> val a = 2 * PI * i / n; val x = 13 + r * sin(a).toFloat(); val y = 13 - r * cos(a).toFloat(); if (i == 0) moveTo(x, y) else lineTo(x, y) }; close() }
    when (k) {
        StationKind.Repeater, StationKind.Gmrs, StationKind.Dmr -> addOval(Rect(Offset(13f, 13f), 9.5f))
        StationKind.WinlinkGateway, StationKind.PacketBbs -> addRect(Rect(Offset(13f, 13f), 8f))
        in APRS_KINDS -> corners(6, 9.8f)
        else -> corners(4, 10.4f)
    }
}

/** Draws a [dp]-sized picture laid out in [units]. */
internal fun mapPicture(units: Float, density: Density, dp: Float = units, block: DrawScope.() -> Unit): Bitmap {
    val px = (dp * density.density).toInt().coerceAtLeast(1); val img = ImageBitmap(px, px)
    CanvasDrawScope().draw(density, LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(img), Size(px.toFloat(), px.toFloat())) {
        scale(px / units, Offset.Zero) { block() }
    }
    return img.asAndroidBitmap()
}

/** Badge in the type's colour and shape with its glyph, sized [dp], with a dark [edge]: the map marker image. */
fun markerBitmap(kind: StationKind, glyph: VectorPainter, fill: Color, edge: Color, density: Density, dp: Float = 26f): Bitmap = mapPicture(26f, density, dp) {
    val shape = badgeShape(kind); val light = Brush.verticalGradient(listOf(lerp(fill, Color.White, 0.25f), fill), 2f, 16f)
    // Round joins soften the corners of every shape alike.
    drawPath(shape, edge, style = Stroke(7f, join = StrokeJoin.Round))
    drawPath(shape, light, style = Stroke(4f, join = StrokeJoin.Round)); drawPath(shape, light)
    // Drawn at its true size in pixels: enlarging a painter blurs it.
    val s = size.width / 26; val g = s * when (kind) { StationKind.Airport -> 14f; in APRS_KINDS -> 14.5f; else -> 15.5f }
    scale(1 / s, Offset.Zero) { translate(13 * s - g / 2, 13 * s - g / 2) { with(glyph) { draw(Size(g, g), colorFilter = ColorFilter.tint(onBadge(fill))) } } }
}

/** A moving thing's body: dark edge, then [fill] with its right half in [far], like a folded paper model. */
internal fun DrawScope.movingShape(shape: Path, fill: Color, edge: Color, middle: Float, far: Color = shade(fill)) {
    drawPath(shape, edge, style = Stroke(3f, join = StrokeJoin.Round)); drawPath(shape, fill)
    clipRect(left = middle, right = 2 * middle, bottom = 2 * middle) { drawPath(shape, far) }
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
