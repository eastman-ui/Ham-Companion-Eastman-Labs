package com.eastmanlabs.hamcompanion.geo

import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.hasLocation
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

private const val EARTH_RADIUS_MI = 3958.8

fun distanceMiles(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val dLat = Math.toRadians(lat2 - lat1); val dLon = Math.toRadians(lon2 - lon1)
    val a = sin(dLat / 2).let { it * it } +
        cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).let { it * it }
    return 2 * EARTH_RADIUS_MI * atan2(sqrt(a), sqrt(1 - a))
}

private val COMPASS = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")

fun bearingCompass(lat1: Double, lon1: Double, lat2: Double, lon2: Double): String {
    val p1 = Math.toRadians(lat1); val p2 = Math.toRadians(lat2); val dl = Math.toRadians(lon2 - lon1)
    val deg = (Math.toDegrees(atan2(sin(dl) * cos(p2), cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl))) + 360) % 360
    return compassOf(deg)
}

/** 8-point compass name for a bearing in degrees. */
fun compassOf(deg: Double): String = COMPASS[(((deg % 360) + 360) % 360 / 45).roundToInt() % 8]

data class Nearby(val station: Station, val miles: Double?, val compass: String?)

fun nearest(stations: List<Station>, lat: Double?, lon: Double?, limit: Int = 50): List<Nearby> {
    if (lat == null || lon == null) return stations.take(limit).map { Nearby(it, null, null) }
    return stations
        .map { if (it.hasLocation) Nearby(it, distanceMiles(lat, lon, it.lat, it.lon), bearingCompass(lat, lon, it.lat, it.lon)) else Nearby(it, null, null) }
        .sortedBy { it.miles ?: Double.MAX_VALUE }
        .take(limit)
}
