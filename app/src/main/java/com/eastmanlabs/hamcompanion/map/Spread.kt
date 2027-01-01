package com.eastmanlabs.hamcompanion.map

import com.eastmanlabs.hamcompanion.station.Station
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tan

/** How far apart icons are kept, in dp: an icon is about 28 wide. */
private const val APART_DP = 32.0
/** The farthest an icon is moved from its true place, so it still points at it. */
private const val MAX_SHIFT_DP = 40.0
private const val ROUNDS = 40

/** How far right and down an icon is drawn from its true place, in dp. */
data class Shift(val x: Float, val y: Float)

/**
 * Moves apart the icons that would cover each other, or the "you are here" dot, at this [zoom]. Only the icons move: the saved places,
 * and distances from them, stay true. Stations missing from the answer aren't moved.
 */
// ponytail: compares every pair, fine for the few hundred stations drawn; ignores a rotated map, where the gaps come out a little uneven.
internal fun spreadIcons(stations: List<Station>, me: Pair<Double, Double>?, zoom: Double): Map<String, Shift> {
    val scale = 512 * 2.0.pow(zoom)
    fun at(lat: Double, lon: Double): Pair<Double, Double> {
        val y = ln(tan(PI / 4 + Math.toRadians(lat.coerceIn(-85.0, 85.0)) / 2))
        return (lon + 180) / 360 * scale to (1 - y / PI) / 2 * scale
    }
    // Always in the same order, so icons don't trade places when the list is refreshed.
    val all = stations.sortedBy { it.id }; val n = all.size
    val home = all.map { at(it.lat, it.lon) }
    val x = DoubleArray(n) { home[it].first }; val y = DoubleArray(n) { home[it].second }
    val dot = me?.let { at(it.first, it.second) }
    for (round in 1..ROUNDS) {
        var moved = false
        for (i in 0 until n) {
            dot?.let { (mx, my) ->
                val dx = x[i] - mx; val dy = y[i] - my; val d = hypot(dx, dy)
                if (d < APART_DP - 0.5) {
                    moved = true
                    // From the very same place, up and to the right.
                    if (d < 0.01) { x[i] += APART_DP * 0.7; y[i] -= APART_DP * 0.7 } else { x[i] += dx / d * (APART_DP - d); y[i] += dy / d * (APART_DP - d) }
                }
            }
            for (j in i + 1 until n) {
                var dx = x[j] - x[i]; if (dx > APART_DP || dx < -APART_DP) continue
                var dy = y[j] - y[i]; var d = hypot(dx, dy)
                if (d >= APART_DP - 0.5) continue
                moved = true
                val push = (APART_DP - d) / 2
                // At the same spot there's no direction to push in, so each pair gets its own; the first is side by side.
                if (d < 0.01) { val a = (j - i - 1) * 2.4; dx = cos(a); dy = sin(a); d = 1.0 }
                x[i] -= dx / d * push; y[i] -= dy / d * push; x[j] += dx / d * push; y[j] += dy / d * push
            }
        }
        for (i in 0 until n) {
            val dx = x[i] - home[i].first; val dy = y[i] - home[i].second; val d = hypot(dx, dy)
            if (d > MAX_SHIFT_DP) { x[i] = home[i].first + dx / d * MAX_SHIFT_DP; y[i] = home[i].second + dy / d * MAX_SHIFT_DP }
        }
        if (!moved) break
    }
    return all.indices.mapNotNull { i ->
        val dx = x[i] - home[i].first; val dy = y[i] - home[i].second
        if (hypot(dx, dy) < 0.5) null else all[i].id to Shift(dx.toFloat(), dy.toFloat())
    }.toMap()
}
