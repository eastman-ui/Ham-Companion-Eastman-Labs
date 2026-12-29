package com.eastmanlabs.hamcompanion.staging

import com.eastmanlabs.hamcompanion.geo.distanceMiles
import com.eastmanlabs.hamcompanion.station.Band
import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.StationQueries
import com.eastmanlabs.hamcompanion.station.bandOf

/** Analog repeaters in [bands] within [miles] of the point, nearest first, at most [max]. */
suspend fun repeatersNear(q: StationQueries, lat: Double, lon: Double, miles: Double, bands: Set<Band>, max: Int): List<Station> =
    stationsNear(q, lat, lon, miles, setOf(StationKind.Repeater), bands, max)

/**
 * Stations of [kinds] within [miles], nearest first, at most [max] channels. GMRS repeaters ignore [bands].
 * A DMR repeater becomes one channel per talkgroup and slot ([dmrChannels]).
 */
suspend fun stationsNear(q: StationQueries, lat: Double, lon: Double, miles: Double, kinds: Set<StationKind>, bands: Set<Band>, max: Int): List<Station> {
    val dLat = miles / 69.0
    val dLon = dLat / maxOf(0.2, kotlin.math.cos(Math.toRadians(lat)))
    return q.inBox(lat - dLat, lon - dLon, lat + dLat, lon + dLon, kinds, lat, lon)
        .filter { if (it.kind == StationKind.Airport) it.mode.equals("AM", true)
            else if (it.kind == StationKind.Dmr) bandOf(it.outputMhz) in bands
            else if (it.kind == StationKind.PacketBbs) it.mode == "PACKET" && bandOf(it.outputMhz) in bands
            else it.mode.uppercase() in setOf("FM", "PACKET") && (it.kind == StationKind.Gmrs || bandOf(it.outputMhz) in bands) }
        .map { it to distanceMiles(lat, lon, it.lat, it.lon) }
        .filter { it.second <= miles }
        .sortedBy { it.second }
        .flatMap { (s, _) -> if (s.kind == StationKind.Dmr) com.eastmanlabs.hamcompanion.station.dmrChannels(s) else listOf(s) }
        .take(max)
}
