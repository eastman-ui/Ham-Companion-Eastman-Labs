package com.eastmanlabs.hamcompanion.geo

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.asinh
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tan

const val COVERAGE_RADIUS_M = 50 * METERS_PER_MILE
private const val EARTH_M = 6_371_000.0
/** Earth radius with the usual bending of radio waves. */
private const val BENT_EARTH_M = EARTH_M * 4 / 3
private const val BEARINGS = 1080
/** Ground samples per direction; the signal is worked out at every second one. */
private const val SAMPLES = 640

/** What a receiver of a handheld or car radio makes of a signal; [minDbm] is the weakest that still counts. */
enum class Strength(val label: String, val minDbm: Int) {
    VeryStrong("Very strong", -80), Strong("Strong", -93), Fair("Fair", -106), Weak("Weak", -118)
}

/** Null when too weak to hear. */
fun strengthOf(dbm: Double): Strength? = Strength.entries.firstOrNull { dbm >= it.minDbm }

/** Station power and antennas; heights above the ground. "My" is the radio listening. */
data class CoverageSetup(val watts: Double, val gainDbi: Double, val heightM: Double, val myHeightM: Double, val myGainDbi: Double)

/** Loss in dB between two antennas with nothing around them. */
fun freeSpaceLoss(meters: Double, mhz: Double) = 32.45 + 20 * log10(mhz) + 20 * log10(max(meters, 10.0) / 1000)

/** Ground heights within [radiusM] of a station. [height] gives metres above sea level for a place. */
class GroundArea(val lat: Double, val lon: Double, val radiusM: Double, private val height: (lat: Double, lon: Double) -> Double) {
    val stepM = radiusM / SAMPLES

    fun groundAt(la: Double, lo: Double) = height(la, lo)

    /** Heights outward from the station, one row per direction. Worked out once; changing power or antennas reuses it. */
    private val rays: Array<FloatArray> by lazy {
        val la = Math.toRadians(lat); val sinLa = sin(la); val cosLa = cos(la)
        val sinD = DoubleArray(SAMPLES + 1) { sin(it * stepM / EARTH_M) }; val cosD = DoubleArray(SAMPLES + 1) { cos(it * stepM / EARTH_M) }
        Array(BEARINGS) { b ->
            val t = 2 * PI * b / BEARINGS; val sinT = sin(t); val cosT = cos(t)
            FloatArray(SAMPLES + 1) { i ->
                val s = sinLa * cosD[i] + cosLa * sinD[i] * cosT
                height(Math.toDegrees(asin(s)), lon + Math.toDegrees(atan2(sinT * sinD[i] * cosLa, cosD[i] - sinLa * s))).toFloat()
            }
        }
    }

    /** Estimated signal in every direction. Takes a second or so; runs on background threads and can be cancelled. */
    suspend fun coverage(setup: CoverageSetup, mhz: Double): Coverage = withContext(Dispatchers.Default) {
        val sent = 10 * log10(setup.watts * 1000) + setup.gainDbi + setup.myGainDbi
        val free = DoubleArray(SAMPLES / 2 + 1) { freeSpaceLoss(it * 2 * stepM, mhz) }
        val all = rays
        val dbm = coroutineScope {
            all.toList().chunked(60).map { rows ->
                async {
                    rows.map { g ->
                        ensureActive()
                        val r = RadialLoss(g, stepM, mhz)
                        FloatArray(SAMPLES / 2 + 1) { j -> (sent - free[j] - if (j == 0) 0.0 else r.excess(j * 2, setup.heightM, setup.myHeightM)).toFloat() }
                    }
                }
            }.awaitAll().flatten()
        }
        Coverage(lat, lon, radiusM, dbm)
    }
}

/** Estimated signal around a station, in dBm at the listening radio. */
class Coverage internal constructor(val lat: Double, val lon: Double, val radiusM: Double, private val dbm: List<FloatArray>) {
    private val sinLa = sin(Math.toRadians(lat)); private val cosLa = cos(Math.toRadians(lat))
    val north = lat + Math.toDegrees(radiusM / EARTH_M); val south = lat - Math.toDegrees(radiusM / EARTH_M)
    private val halfLon = Math.toDegrees(asin(min(1.0, sin(radiusM / EARTH_M) / cosLa)))
    val east = lon + halfLon; val west = lon - halfLon

    /** Null past the edge. */
    fun at(la: Double, lo: Double): Double? {
        val dLo = Math.toRadians(lo - lon); val sinB = sin(Math.toRadians(la)); val cosB = cos(Math.toRadians(la))
        val x = cosLa * sinB - sinLa * cosB * cos(dLo); val y = sin(dLo) * cosB
        val m = EARTH_M * atan2(sqrt(x * x + y * y), sinLa * sinB + cosLa * cosB * cos(dLo))
        if (m > radiusM) return null
        val row = dbm[(atan2(y, x) / (2 * PI) * BEARINGS).roundToInt().mod(BEARINGS)]
        return row[(m / radiusM * (row.size - 1)).roundToInt()].toDouble()
    }

    /** A north-up picture, [n] by [n], filling [south]..[north] and [west]..[east] the way web maps are drawn. */
    fun pixels(n: Int, color: (Strength?) -> Int): IntArray {
        val top = asinh(tan(Math.toRadians(north))); val bottom = asinh(tan(Math.toRadians(south)))
        val colors = Strength.entries.map(color); val none = color(null)
        val out = IntArray(n * n)
        for (y in 0 until n) {
            val la = Math.toDegrees(atan(sinh(top + (bottom - top) * (y + 0.5) / n)))
            for (x in 0 until n) out[y * n + x] = at(la, west + (east - west) * (x + 0.5) / n)?.let(::strengthOf)?.let { colors[it.ordinal] } ?: none
        }
        return out
    }
}

/**
 * Loss caused by the ground along one line of heights [g] (metres above sea level, [step] metres apart), on top of [freeSpaceLoss].
 * Follows ITU-R P.526 "delta-Bullington": hills as one equivalent edge, corrected for how a signal hugs a smooth earth.
 */
internal class RadialLoss(private val g: FloatArray, private val step: Double, private val mhz: Double) {
    private val wave = 299.792458 / mhz
    private val inv = DoubleArray(g.size) { if (it == 0) 0.0 else 1 / sqrt(it * step) }
    // Running sums for the straight line that fits the ground best (ITU-R P.1812, attachment 1).
    private val v1 = DoubleArray(g.size); private val v2 = DoubleArray(g.size)
    init {
        for (i in 1 until g.size) {
            val d = i * step; val e = d - step
            v1[i] = v1[i - 1] + step * (g[i] + g[i - 1])
            v2[i] = v2[i - 1] + step * (g[i] * (2 * d + e) + g[i - 1] * (d + 2 * e))
        }
    }

    /** Extra loss in dB at sample [n], with antennas [fromM] and [toM] metres above the ground. */
    fun excess(n: Int, fromM: Double, toM: Double): Double {
        val d = n * step
        val hts = g[0] + fromM; val hrs = g[n] + toM
        // Where the smooth ground lies at both ends, pushed down when hills stick out above the line.
        var stand = 0.0; var up = 0.0; var back = 0.0
        for (i in 1 until n) {
            val di = i * step; val rest = d - di
            val h = g[i] - (hts * rest + hrs * di) / d
            if (h > stand) stand = h
            if (h / di > up) up = h / di
            if (h / rest > back) back = h / rest
        }
        var st = (2 * v1[n] * d - v2[n]) / (d * d); var sr = (v2[n] - v1[n] * d) / (d * d)
        if (stand > 0) { st -= stand * up / (up + back); sr -= stand * back / (up + back) }
        val hte = hts - min(st, g[0].toDouble()); val hre = hrs - min(sr, g[n].toDouble())
        return bullington(n, hts, hrs, g) + max(0.0, smoothEarth(d, hte, hre) - bullington(n, hte, hre, null))
    }

    private fun bullington(n: Int, hts: Double, hrs: Double, ground: FloatArray?): Double {
        if (n < 2) return 0.0
        val d = n * step; val c = sqrt(2 * d / wave)
        var fromT = Double.NEGATIVE_INFINITY; var fromR = Double.NEGATIVE_INFINITY; var v = Double.NEGATIVE_INFINITY
        for (i in 1 until n) {
            val di = i * step; val rest = d - di
            val h = (ground?.get(i)?.toDouble() ?: 0.0) + di * rest / (2 * BENT_EARTH_M)
            fromT = max(fromT, (h - hts) / di); fromR = max(fromR, (h - hrs) / rest)
            v = max(v, (h - (hts * rest + hrs * di) / d) * c * inv[i] * inv[n - i])
        }
        if (fromT >= (hrs - hts) / d) { // out of sight: one edge where the two horizon lines meet
            val at = ((hrs - hts + fromR * d) / (fromT + fromR)).coerceIn(step / 2, d - step / 2)
            v = (hts + fromT * at - (hts * (d - at) + hrs * at) / d) * sqrt(2 * d / (wave * at * (d - at)))
        }
        val edge = edgeLoss(v)
        return edge + (1 - exp(-edge / 6)) * (10 + 0.02 * d / 1000)
    }

    private fun edgeLoss(v: Double) = if (v <= -0.78) 0.0 else 6.9 + 20 * log10(sqrt((v - 0.1).pow(2) + 1) + v - 0.1)

    /** Loss around a smooth round earth (P.526 section 3.2). */
    private fun smoothEarth(d: Double, hte: Double, hre: Double): Double {
        if (d >= sqrt(2 * BENT_EARTH_M) * (sqrt(hte) + sqrt(hre))) return max(0.0, firstTerm(d, hte, hre, BENT_EARTH_M))
        val c = (hte - hre) / (hte + hre); val m = d * d / (4 * BENT_EARTH_M * (hte + hre))
        val b = 2 * sqrt((m + 1) / (3 * m)) * cos(PI / 3 + acos((3 * c / 2 * sqrt(3 * m / (m + 1).pow(3))).coerceIn(-1.0, 1.0)) / 3)
        val d1 = d / 2 * (1 + b); val d2 = d - d1
        val room = ((hte - d1 * d1 / (2 * BENT_EARTH_M)) * d2 + (hre - d2 * d2 / (2 * BENT_EARTH_M)) * d1) / d
        val wanted = 0.552 * sqrt(d1 * d2 * wave / d)
        if (room > wanted) return 0.0
        val loss = firstTerm(d, hte, hre, 0.5 * (d / (sqrt(hte) + sqrt(hre))).pow(2))
        return if (loss <= 0) 0.0 else (1 - room / wanted) * loss
    }

    private fun firstTerm(d: Double, hte: Double, hre: Double, earthM: Double): Double {
        val ghz = mhz / 1000; val ae = earthM / 1000
        val sigma = (18 * 0.003 / ghz).pow(2) // average land; vertical antennas
        val k = 0.036 * (ae * ghz).pow(-1.0 / 3) * ((22.0 - 1).pow(2) + sigma).pow(-0.25) * sqrt(22.0 * 22 + sigma)
        val k2 = k * k
        val beta = (1 + 1.6 * k2 + 0.67 * k2 * k2) / (1 + 4.5 * k2 + 1.53 * k2 * k2)
        val x = 21.88 * beta * (ghz / (ae * ae)).pow(1.0 / 3) * d / 1000
        val y = 0.9575 * beta * (ghz * ghz / ae).pow(1.0 / 3)
        val f = if (x >= 1.6) 11 + 10 * log10(x) - 17.6 * x else -20 * log10(x) - 5.6488 * x.pow(1.425)
        fun gain(h: Double): Double {
            val b = beta * y * h
            val v = if (b > 2) 17.6 * sqrt(b - 1.1) - 5 * log10(b - 1.1) - 8 else 20 * log10(b + 0.1 * b * b * b)
            return max(v, 2 + 20 * log10(k))
        }
        return -f - gain(hte) - gain(hre)
    }
}
