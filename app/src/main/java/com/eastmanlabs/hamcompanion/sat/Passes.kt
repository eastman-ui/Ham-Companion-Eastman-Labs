package com.eastmanlabs.hamcompanion.sat

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

private const val LIGHT_KM_S = 299_792.458
private const val EARTH_TURN = 7.292115146706979e-5 // radians a second

/** Where to look: degrees above the horizon, degrees from north, distance, and how fast that grows (km/s). */
class Look(val elevation: Double, val azimuth: Double, val km: Double, val away: Double) {
    /** How far from [hz] a signal sent on [hz] arrives. */
    fun shift(hz: Long): Int = (-away / LIGHT_KM_S * hz).roundToInt()
}

/** One time over the horizon. A satellite already up has [rise] in the past. */
class Pass(val rise: Long, val top: Long, val set: Long, val highest: Double, val from: Double, val to: Double)

/** Angle of Greenwich from the fixed frame's x axis, in radians. */
internal fun greenwich(ms: Long): Double {
    val t = (ms / 86_400_000.0 + 2_440_587.5 - 2_451_545.0) / 36_525
    val s = 67_310.54841 + (876_600.0 * 3600 + 8_640_184.812866) * t + 0.093104 * t * t - 6.2e-6 * t * t * t
    return (s % 86_400) / 86_400 * 2 * PI
}

/** A place on the ground, for looking at satellites from. */
class Sky(lat: Double, lon: Double, meters: Double = 0.0) {
    private val la = Math.toRadians(lat); private val lo = Math.toRadians(lon)
    private val x: Double; private val z: Double
    init {
        val e2 = 0.00669437999014; val c = 6378.137 / sqrt(1 - e2 * sin(la) * sin(la)); val h = meters / 1000
        x = (c + h) * cos(la); z = (c * (1 - e2) + h) * sin(la)
    }

    fun look(orbit: Sgp4, ms: Long): Look? {
        val s = orbit.at(ms) ?: return null
        val th = greenwich(ms) + lo; val c = cos(th); val d = sin(th)
        val dx = s.x - x * c; val dy = s.y - x * d; val dz = s.z - z
        val km = sqrt(dx * dx + dy * dy + dz * dz)
        val away = (dx * (s.vx + EARTH_TURN * x * d) + dy * (s.vy - EARTH_TURN * x * c) + dz * s.vz) / km
        val east = -d * dx + c * dy; val out = c * dx + d * dy
        val north = -sin(la) * out + cos(la) * dz; val up = cos(la) * out + sin(la) * dz
        return Look(Math.toDegrees(asin(up / km)), (Math.toDegrees(atan2(east, north)) + 360) % 360, km, away)
    }

    private fun height(o: Sgp4, ms: Long) = look(o, ms)?.elevation ?: -90.0

    /** Passes that end after [from] and start before [until]. One that never rises or sets gives none. */
    fun passes(o: Sgp4, from: Long, until: Long): List<Pass> {
        val found = ArrayList<Pass>()
        // Starting under the horizon: a pass going on now began up to about half an hour ago.
        var t = from; val limit = from - 45 * 60_000
        while (height(o, t) > 0) { t -= STEP; if (t < limit) return emptyList() }
        while (t < until) {
            val next = t + STEP
            if (height(o, next) <= 0 && !(peak(o, t, next).let { height(o, it) > 0 })) { t = next; continue }
            // A pass shorter than a step has its top inside it.
            val up = if (height(o, next) > 0) next else peak(o, t, next)
            var down = up + STEP; while (height(o, down) > 0) { down += STEP; if (down - up > 60 * 60_000) return found }
            val rise = cross(o, t, up); val set = cross(o, down, maxOf(up, down - STEP))
            var best = rise; var at = rise; while (at < set) { if (height(o, at) > height(o, best)) best = at; at += STEP / 2 }
            val top = peak(o, maxOf(rise, best - STEP / 2), minOf(set, best + STEP / 2))
            if (set > from && rise < until) found += Pass(rise, top, set, height(o, top), look(o, rise)!!.azimuth, look(o, set)!!.azimuth)
            t = maxOf(down, set)
        }
        return found
    }

    /** Between [low], under the horizon, and [high], above it. */
    private fun cross(o: Sgp4, low: Long, high: Long): Long {
        var a = low; var b = high
        while (kotlin.math.abs(b - a) > 500) { val m = (a + b) / 2; if (height(o, m) > 0) b = m else a = m }
        return b
    }

    private fun peak(o: Sgp4, from: Long, to: Long): Long {
        var a = from; var b = to
        while (b - a > 500) { val p = a + (b - a) / 3; val q = b - (b - a) / 3; if (height(o, p) < height(o, q)) a = p else b = q }
        return (a + b) / 2
    }

    private companion object { const val STEP = 60_000L }
}
