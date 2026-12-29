package com.eastmanlabs.hamcompanion.geo

import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

const val METERS_PER_FOOT = 0.3048
const val METERS_PER_MILE = 1609.344
/** Radio waves bend slightly around the earth, so it is treated as 4/3 its real size. */
private const val RADIO_EARTH_RADIUS_M = 6_371_000.0 * 4 / 3
/** Share of the first Fresnel zone that has to be free for a path to count as clear. */
private const val ZONE_SHARE = 0.6

/** Ground height ([ground], metres above sea level) at [meters] from the start of a path. */
data class GroundPoint(val meters: Double, val lat: Double, val lon: Double, val ground: Double)

/** Ordered from good to bad. */
enum class Clearance { Clear, Tight, Blocked }

/** [ground] includes the earth's curve, so the line of sight is straight; [zone] is the free room wanted below it. All in metres. */
data class SightPoint(val meters: Double, val lat: Double, val lon: Double, val ground: Double, val sight: Double, val zone: Double, val clearance: Clearance) {
    /** Room between the ground and the line; negative when the ground is higher. */
    val margin get() = sight - ground
}

data class SightPath(val points: List<SightPoint>) {
    val verdict = points.maxOf { it.clearance }
    /** Where the ground is most in the way; null on a clear path. */
    val worst: SightPoint? = when (verdict) {
        Clearance.Clear -> null
        Clearance.Tight -> points.filter { it.clearance == Clearance.Tight }.minBy { it.margin - it.zone }
        Clearance.Blocked -> points.minBy { it.margin }
    }

    /** Stretches of equal clearance; neighbours share a point so a line drawn from them has no gaps. */
    fun runs(): List<Pair<Clearance, List<SightPoint>>> {
        val out = mutableListOf<Pair<Clearance, MutableList<SightPoint>>>()
        points.zipWithNext { a, b ->
            val c = maxOf(a.clearance, b.clearance)
            if (out.lastOrNull()?.first != c) out += c to mutableListOf(a)
            out.last().second += b
        }
        return out
    }
}

data class GroundPath(val points: List<GroundPoint>) {
    val meters get() = points.last().meters

    /** The path between antennas [fromM] and [toM] metres above the ground at each end. */
    fun sight(fromM: Double, toM: Double, mhz: Double): SightPath {
        val a = points.first().ground + fromM; val b = points.last().ground + toM
        val wave = 299.792458 / mhz
        // The ground right next to a low antenna is always inside the zone; only judge the zone away from both ends.
        val skip = min(2_000.0, meters * 0.1)
        return SightPath(points.map { p ->
            val rest = meters - p.meters
            val sight = a + (b - a) * p.meters / meters
            val ground = p.ground + p.meters * rest / (2 * RADIO_EARTH_RADIUS_M)
            val zone = ZONE_SHARE * sqrt(wave * p.meters * rest / meters)
            SightPoint(p.meters, p.lat, p.lon, ground, sight, zone, when {
                ground > sight -> Clearance.Blocked
                sight - ground < zone && p.meters >= skip && rest >= skip -> Clearance.Tight
                else -> Clearance.Clear
            })
        })
    }
}

/**
 * Drops needles: spots far above flat ground on both sides, at most about 150 m wide. The public height data has errors like that
 * (300 m "towers" in Long Beach harbor) and some bridges and buildings; none of them stop a signal the way a hill does.
 * A ridge keeps falling away for hundreds of metres, so the ground beside it isn't flat and it stays. So does a small hill with natural slopes.
 */
internal fun withoutNeedles(points: List<GroundPoint>): List<GroundPoint> {
    var now = points
    repeat(4) { val next = dropNeedles(now); if (next == now) return now; now = next } // needles side by side hide each other at first
    return now
}

private fun dropNeedles(points: List<GroundPoint>): List<GroundPoint> {
    var from = 0; var to = 0
    return points.mapIndexed { i, p ->
        while (points[from].meters < p.meters - 250) from++
        while (to < points.lastIndex && points[to + 1].meters <= p.meters + 250) to++
        val left = (from..i).filter { p.meters - points[it].meters >= 75 }.map { points[it].ground }
        val right = (i..to).filter { points[it].meters - p.meters >= 75 }.map { points[it].ground }
        if (left.isEmpty() || right.isEmpty()) return@mapIndexed p
        val base = maxOf(left.sorted()[left.size / 2], right.sorted()[right.size / 2])
        val height = p.ground - base
        val around = (left + right).sorted()
        val uneven = around[around.size * 3 / 4] - around[around.size / 4]
        val narrow = maxOf(left.takeLast(2).min(), right.take(2).min()) - base <= height / 4 // already back down right beside it
        // Natural slopes are rarely steeper than about 40 degrees.
        val steep = (maxOf(from, i - 4) until minOf(to, i + 4)).any { abs(points[it + 1].ground - points[it].ground) > 0.8 * (points[it + 1].meters - points[it].meters) }
        if (height > 15 && uneven < height / 8 && narrow && steep) p.copy(ground = base) else p
    }
}

fun feetLabel(meters: Double) = String.format(Locale.US, "%,.0f ft", meters / METERS_PER_FOOT)
fun milesLabel(meters: Double) = String.format(Locale.US, "%.1f mi", meters / METERS_PER_MILE)

fun verdictDetail(p: SightPath): String {
    val w = p.worst ?: return "Nothing in the way, going by ground height alone."
    val where = "Ground ${milesLabel(w.meters)} from you is"
    return if (p.verdict == Clearance.Blocked) "$where ${feetLabel(-w.margin)} above the straight line."
    else "$where only ${feetLabel(w.margin)} below the straight line; ${feetLabel(w.zone)} is better."
}

/** The point [t] (0..1) of the way along the shortest route from [from] to [to]. */
fun along(from: Pair<Double, Double>, to: Pair<Double, Double>, t: Double): Pair<Double, Double> {
    val la1 = Math.toRadians(from.first); val lo1 = Math.toRadians(from.second)
    val la2 = Math.toRadians(to.first); val lo2 = Math.toRadians(to.second)
    val d = distanceMiles(from.first, from.second, to.first, to.second) / 3958.8
    if (d == 0.0) return from
    val a = sin((1 - t) * d) / sin(d); val b = sin(t * d) / sin(d)
    val x = a * cos(la1) * cos(lo1) + b * cos(la2) * cos(lo2)
    val y = a * cos(la1) * sin(lo1) + b * cos(la2) * sin(lo2)
    val z = a * sin(la1) + b * sin(la2)
    return Math.toDegrees(atan2(z, sqrt(x * x + y * y))) to Math.toDegrees(atan2(y, x))
}
