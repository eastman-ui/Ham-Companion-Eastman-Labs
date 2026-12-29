package com.eastmanlabs.hamcompanion.trip

import com.eastmanlabs.hamcompanion.geo.distanceMiles
import com.eastmanlabs.hamcompanion.station.Band
import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.StationQueries
import com.eastmanlabs.hamcompanion.station.bandOf
import kotlin.math.ceil
import kotlin.math.cos

data class LatLon(val lat: Double, val lon: Double)

/** A station near the route: [mile] along the route where it is closest, [offMiles] how far off the route. */
data class AlongRoute(val station: Station, val mile: Double, val offMiles: Double)

private fun miles(a: LatLon, b: LatLon) = distanceMiles(a.lat, a.lon, b.lat, b.lon)

/** The route with extra points so no two neighbours are more than [stepMiles] apart. */
fun densify(route: List<LatLon>, stepMiles: Double = 1.0): List<LatLon> {
    if (route.size < 2) return route
    val out = mutableListOf(route.first())
    route.zipWithNext { a, b ->
        val n = ceil(miles(a, b) / stepMiles).toInt().coerceAtLeast(1)
        for (i in 1..n) out += LatLon(a.lat + (b.lat - a.lat) * i / n, a.lon + (b.lon - a.lon) * i / n)
    }
    return out
}

/** Stations within [corridorMiles] of the route, in driving order. */
fun alongRoute(route: List<LatLon>, stations: List<Station>, corridorMiles: Double): List<AlongRoute> {
    val pts = densify(route)
    val at = DoubleArray(pts.size).also { for (i in 1 until pts.size) it[i] = it[i - 1] + miles(pts[i - 1], pts[i]) }
    return stations.distinctBy { it.id }.mapNotNull { s ->
        val here = LatLon(s.lat, s.lon)
        val i = pts.indices.minBy { miles(pts[it], here) }
        val off = miles(pts[i], here)
        if (off <= corridorMiles) AlongRoute(s, at[i], off) else null
    }.sortedBy { it.mile }
}

/** At most [max], keeping them spread along the route: repeatedly drops the one sitting in the most crowded stretch. */
fun thin(list: List<AlongRoute>, max: Int): List<AlongRoute> {
    if (list.size <= max) return list
    if (max < 3) return list.sortedBy { it.offMiles }.take(max).sortedBy { it.mile }
    val l = list.toMutableList()
    while (l.size > max) {
        val i = (1 until l.lastIndex).minWith(compareBy({ l[it + 1].mile - l[it - 1].mile }, { -l[it].offMiles }))
        l.removeAt(i)
    }
    return l
}

/** Analog repeaters in [bands] within [corridorMiles] of the route, driving order, thinned to [max]. */
suspend fun repeatersAlong(q: StationQueries, route: List<LatLon>, corridorMiles: Double, bands: Set<Band>, max: Int): List<AlongRoute> {
    // Query small boxes along the route rather than one huge box, so long trips don't hit the query limit.
    val found = densify(route, stepMiles = corridorMiles.coerceAtLeast(5.0)).flatMap { p ->
        val dLat = corridorMiles * 1.5 / 69.0
        val dLon = dLat / maxOf(0.2, cos(Math.toRadians(p.lat)))
        q.inBox(p.lat - dLat, p.lon - dLon, p.lat + dLat, p.lon + dLon, setOf(StationKind.Repeater), p.lat, p.lon)
    }.filter { it.mode.uppercase() in setOf("FM", "PACKET") && bandOf(it.outputMhz) in bands }
    return thin(alongRoute(route, found, corridorMiles), max)
}
