package com.eastmanlabs.hamcompanion.trip

import com.eastmanlabs.hamcompanion.geo.distanceMiles
import com.eastmanlabs.hamcompanion.station.APRS_KINDS
import com.eastmanlabs.hamcompanion.station.Band
import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.StationQueries
import com.eastmanlabs.hamcompanion.station.VoiceMode
import com.eastmanlabs.hamcompanion.station.airportType
import com.eastmanlabs.hamcompanion.station.bandOf
import com.eastmanlabs.hamcompanion.station.dmrChannels
import com.eastmanlabs.hamcompanion.station.voiceModes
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
    if (max <= 0) return emptyList()
    if (max < 3) return list.sortedBy { it.offMiles }.take(max).sortedBy { it.mile }
    val l = list.toMutableList()
    while (l.size > max) {
        val i = (1 until l.lastIndex).minWith(compareBy({ l[it + 1].mile - l[it - 1].mile }, { -l[it].offMiles }))
        l.removeAt(i)
    }
    return l
}

/** What a trip can look for. Stations of one kind share [kinds]; repeaters are told apart by what they carry. */
enum class TripKind(val label: String, val kinds: Set<StationKind>) {
    Fm("FM repeaters", setOf(StationKind.Repeater)),
    Digital("Digital repeaters", setOf(StationKind.Repeater)),
    Dmr("DMR", setOf(StationKind.Dmr)),
    Gmrs("GMRS repeaters", setOf(StationKind.Gmrs)),
    Winlink("Winlink", setOf(StationKind.WinlinkGateway)),
    Packet("Packet BBS", setOf(StationKind.PacketBbs)),
    Aprs("APRS", setOf(StationKind.AprsDigi, StationKind.AprsIgate)),
    Airport("Airports", setOf(StationKind.Airport));

    /** GMRS, airports and APRS have only one band each. */
    val hasBands get() = this != Gmrs && this != Airport && this != Aprs
}

private val ANALOG = setOf("FM", "PACKET")

private fun TripKind.takes(s: Station): Boolean = s.kind in kinds && when (this) {
    TripKind.Fm -> s.mode.uppercase() in ANALOG
    TripKind.Digital -> (s.voiceModes - VoiceMode.Fm).isNotEmpty()
    else -> true
}

/** An airport's most useful frequency on the road: its weather, then where pilots talk. */
private val AIRPORT_FIRST = listOf("ATIS", "AWOS", "ASOS", "CTAF", "UNICOM", "TWR", "GND")

private fun onePerAirport(list: List<Station>): List<Station> {
    val (airports, rest) = list.partition { it.kind == StationKind.Airport }
    return rest + airports.groupBy { it.callsign }.values.map { f -> f.minBy { s -> AIRPORT_FIRST.indexOf(s.airportType).let { if (it < 0) AIRPORT_FIRST.size else it } } }
}

/** Splits [max] fairly between [lists], so a common kind can't push out a rare one; what a short list leaves goes to the others. */
internal fun shares(lists: List<Int>, max: Int): List<Int> {
    val out = IntArray(lists.size)
    var left = max
    lists.indices.sortedBy { lists[it] }.forEachIndexed { i, k -> out[k] = minOf(lists[k], left / (lists.size - i)); left -= out[k] }
    return out.toList()
}

/** Stations of [kinds] within [corridorMiles] of the route, driving order, thinned to [max]. [bands] only counts for kinds that have several. */
suspend fun stationsAlong(q: StationQueries, route: List<LatLon>, corridorMiles: Double, kinds: Set<TripKind>, bands: Set<Band>, max: Int): List<AlongRoute> {
    if (kinds.isEmpty()) return emptyList()
    val wanted = kinds.flatMapTo(mutableSetOf()) { it.kinds }
    // Query small boxes along the route rather than one huge box, so long trips don't hit the query limit.
    val found = densify(route, stepMiles = corridorMiles.coerceAtLeast(5.0)).flatMap { p ->
        val dLat = corridorMiles * 1.5 / 69.0
        val dLon = dLat / maxOf(0.2, cos(Math.toRadians(p.lat)))
        q.inBox(p.lat - dLat, p.lon - dLon, p.lat + dLat, p.lon + dLon, wanted, p.lat, p.lon)
    }.distinctBy { it.id }
    // A repeater with both FM and a digital mode counts once, for the first kind that takes it.
    val byKind = onePerAirport(found).groupBy { s -> TripKind.entries.firstOrNull { it in kinds && it.takes(s) && (!it.hasBands || bandOf(s.outputMhz) in bands) } }
        .filterKeys { it != null }.values.map { alongRoute(route, it, corridorMiles) }
    return byKind.zip(shares(byKind.map { it.size }, max)).flatMap { (l, n) -> thin(l, n) }.sortedBy { it.mile }
}

/**
 * The channels [picks] make for a radio: one per DMR talkgroup, and none for APRS (every station shares one frequency)
 * or for a mode no supported radio can hold, such as D-STAR.
 */
fun tripChannels(picks: List<AlongRoute>): List<Station> = picks.map { it.station }.flatMap { s ->
    when {
        s.kind == StationKind.Dmr -> dmrChannels(s)
        s.kind in APRS_KINDS -> emptyList()
        s.mode.uppercase() in ANALOG || s.kind == StationKind.Airport -> listOf(s)
        else -> emptyList()
    }
}
