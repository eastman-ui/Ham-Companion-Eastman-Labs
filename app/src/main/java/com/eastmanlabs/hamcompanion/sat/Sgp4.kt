package com.eastmanlabs.hamcompanion.sat

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

private const val EARTH_KM = 6378.135
private const val J2 = 0.001082616
private const val J4 = -0.00000165597
private const val J3_J2 = -0.00000253881 / J2
private val XKE = 60 / sqrt(EARTH_KM.pow(3) / 398600.8)

/** An orbit as CelesTrak publishes it. Angles in degrees, [motion] in turns a day, [epoch] in milliseconds since 1970 (UTC). */
class Orbit(val name: String, val norad: Int, val epoch: Double, val motion: Double, val eccentricity: Double, val inclination: Double, val node: Double, val perigee: Double, val anomaly: Double, val drag: Double)

/** Position (km) and velocity (km/s) in the frame that doesn't turn with the Earth. */
class SpaceState(val x: Double, val y: Double, val z: Double, val vx: Double, val vy: Double, val vz: Double)

/**
 * SGP4 for low orbits, from Spacetrack Report #3 as revised by Vallado, Crawford, Hujsak and Kelso (2006), with WGS-72 constants,
 * which the published orbits assume. Orbits of 225 minutes or more need another model, see [covers].
 */
class Sgp4(private val o: Orbit) {
    companion object { fun covers(o: Orbit) = 1440 / o.motion < 225 && o.eccentricity in 0.0..0.9 }

    private val e = o.eccentricity; private val incl = Math.toRadians(o.inclination); private val node = Math.toRadians(o.node)
    private val argp = Math.toRadians(o.perigee); private val mean = Math.toRadians(o.anomaly); private val bstar = o.drag
    private val cosi = cos(incl); private val sini = sin(incl); private val cosi2 = cosi * cosi
    private val n: Double; private val a0: Double; private val con41: Double; private val x1mth2 = 1 - cosi2; private val x7thm1 = 7 * cosi2 - 1
    private val simple: Boolean; private val eta: Double
    private val cc1: Double; private val cc4: Double; private val cc5: Double
    private val meanDot: Double; private val argpDot: Double; private val nodeDot: Double
    private val omgcof: Double; private val xmcof: Double; private val nodecf: Double; private val t2cof: Double; private val xlcof: Double; private val aycof: Double
    private val delmo: Double; private val sinmo = sin(mean)
    private var d2 = 0.0; private var d3 = 0.0; private var d4 = 0.0; private var t3cof = 0.0; private var t4cof = 0.0; private var t5cof = 0.0

    init {
        require(covers(o)) { "Not a low orbit" }
        val kozai = o.motion * 2 * PI / 1440; val om2 = 1 - e * e; val rt = sqrt(om2)
        val ak = (XKE / kozai).pow(2.0 / 3); val dd = 0.75 * J2 * (3 * cosi2 - 1) / (rt * om2)
        var del = dd / (ak * ak); val adel = ak * (1 - del * del - del * (1.0 / 3 + 134 * del * del / 81)); del = dd / (adel * adel)
        n = kozai / (1 + del); a0 = (XKE / n).pow(2.0 / 3)
        val po = a0 * om2; val con42 = 1 - 5 * cosi2; con41 = -con42 - 2 * cosi2; val rp = a0 * (1 - e)
        simple = rp < 220 / EARTH_KM + 1
        val height = (rp - 1) * EARTH_KM; val s = if (height < 98) 20.0 else if (height < 156) height - 78 else 78.0
        val s4 = s / EARTH_KM + 1; val q4 = ((120 - s) / EARTH_KM).pow(4)
        val pinv2 = 1 / (po * po); val tsi = 1 / (a0 - s4); eta = a0 * e * tsi
        val eta2 = eta * eta; val eeta = e * eta; val psi2 = abs(1 - eta2); val coef = q4 * tsi.pow(4); val coef1 = coef / psi2.pow(3.5)
        val cc2 = coef1 * n * (a0 * (1 + 1.5 * eta2 + eeta * (4 + eta2)) + 0.375 * J2 * tsi / psi2 * con41 * (8 + 3 * eta2 * (8 + eta2)))
        cc1 = bstar * cc2
        val cc3 = if (e > 1e-4) -2 * coef * tsi * J3_J2 * n * sini / e else 0.0
        cc4 = 2 * n * coef1 * a0 * om2 * (eta * (2 + 0.5 * eta2) + e * (0.5 + 2 * eta2) - J2 * tsi / (a0 * psi2) *
            (-3 * con41 * (1 - 2 * eeta + eta2 * (1.5 - 0.5 * eeta)) + 0.75 * x1mth2 * (2 * eta2 - eeta * (1 + eta2)) * cos(2 * argp)))
        cc5 = 2 * coef1 * a0 * om2 * (1 + 2.75 * (eta2 + eeta) + eeta * eta2)
        val c4 = cosi2 * cosi2; val t1 = 1.5 * J2 * pinv2 * n; val t2 = 0.5 * t1 * J2 * pinv2; val t3 = -0.46875 * J4 * pinv2 * pinv2 * n
        meanDot = n + 0.5 * t1 * rt * con41 + 0.0625 * t2 * rt * (13 - 78 * cosi2 + 137 * c4)
        argpDot = -0.5 * t1 * con42 + 0.0625 * t2 * (7 - 114 * cosi2 + 395 * c4) + t3 * (3 - 36 * cosi2 + 49 * c4)
        val xh = -t1 * cosi; nodeDot = xh + (0.5 * t2 * (4 - 19 * cosi2) + 2 * t3 * (3 - 7 * cosi2)) * cosi
        omgcof = bstar * cc3 * cos(argp); xmcof = if (e > 1e-4) -2.0 / 3 * coef * bstar / eeta else 0.0
        nodecf = 3.5 * om2 * xh * cc1; t2cof = 1.5 * cc1
        xlcof = -0.25 * J3_J2 * sini * (3 + 5 * cosi) / (if (abs(1 + cosi) > 1.5e-12) 1 + cosi else 1.5e-12); aycof = -0.5 * J3_J2 * sini
        delmo = (1 + eta * cos(mean)).pow(3)
        if (!simple) {
            val c2 = cc1 * cc1; d2 = 4 * a0 * tsi * c2; val t = d2 * tsi * cc1 / 3
            d3 = (17 * a0 + s4) * t; d4 = 0.5 * t * a0 * tsi * (221 * a0 + 31 * s4) * cc1
            t3cof = d2 + 2 * c2; t4cof = 0.25 * (3 * d3 + cc1 * (12 * d2 + 10 * c2)); t5cof = 0.2 * (3 * d4 + 12 * cc1 * d3 + 6 * d2 * d2 + 15 * c2 * (2 * d2 + c2))
        }
    }

    /** Null once the orbit has decayed. */
    fun at(ms: Long): SpaceState? = after((ms - o.epoch) / 60_000)

    fun after(t: Double): SpaceState? {
        val meanDf = mean + meanDot * t; val argpDf = argp + argpDot * t; val t2 = t * t
        val nodem = node + nodeDot * t + nodecf * t2
        var mm = meanDf; var argpm = argpDf; var ta = 1 - cc1 * t; var te = bstar * cc4 * t; var tl = t2cof * t2
        if (!simple) {
            val d = omgcof * t + xmcof * ((1 + eta * cos(meanDf)).pow(3) - delmo); mm += d; argpm -= d
            val t3 = t2 * t; val t4 = t3 * t
            ta -= d2 * t2 + d3 * t3 + d4 * t4; te += bstar * cc5 * (sin(mm) - sinmo); tl += t3cof * t3 + t4 * (t4cof + t * t5cof)
        }
        val am = a0 * ta * ta; var em = e - te
        if (em >= 1 || em < -0.001 || am < 0.95) return null
        em = maxOf(em, 1e-6); val nm = XKE / am.pow(1.5); mm += n * tl
        val ax = em * cos(argpm); val f = 1 / (am * (1 - em * em)); val ay = em * sin(argpm) + f * aycof
        val u = (mm + argpm + f * xlcof * ax) % (2 * PI)
        var ea = u; var sinE = 0.0; var cosE = 0.0
        for (i in 0 until 10) {
            sinE = sin(ea); cosE = cos(ea)
            val step = ((u - ay * cosE + ax * sinE - ea) / (1 - cosE * ax - sinE * ay)).coerceIn(-0.95, 0.95); ea += step
            if (abs(step) < 1e-12) break
        }
        val ecose = ax * cosE + ay * sinE; val esine = ax * sinE - ay * cosE; val el2 = ax * ax + ay * ay; val pl = am * (1 - el2)
        if (pl < 0) return null
        val rl = am * (1 - ecose); val rdot = sqrt(am) * esine / rl; val rv = sqrt(pl) / rl; val beta = sqrt(1 - el2); val g = esine / (1 + beta)
        val sinu = am / rl * (sinE - ay - ax * g); val cosu = am / rl * (cosE - ax + ay * g); val sin2u = 2 * cosu * sinu; val cos2u = 1 - 2 * sinu * sinu
        val k1 = 0.5 * J2 / pl; val k2 = k1 / pl
        val r = rl * (1 - 1.5 * k2 * beta * con41) + 0.5 * k1 * x1mth2 * cos2u
        val su = atan2(sinu, cosu) - 0.25 * k2 * x7thm1 * sin2u; val nd = nodem + 1.5 * k2 * cosi * sin2u; val inc = incl + 1.5 * k2 * cosi * sini * cos2u
        val mv = rdot - nm * k1 * x1mth2 * sin2u / XKE; val rvd = rv + nm * k1 * (x1mth2 * cos2u + 1.5 * con41) / XKE
        val ss = sin(su); val cs = cos(su); val sn = sin(nd); val cn = cos(nd); val si = sin(inc); val ci = cos(inc); val xmx = -sn * ci; val xmy = cn * ci
        val ux = xmx * ss + cn * cs; val uy = xmy * ss + sn * cs; val uz = si * ss
        val wx = xmx * cs - cn * ss; val wy = xmy * cs - sn * ss; val wz = si * cs
        if (r < 1) return null
        val v = EARTH_KM * XKE / 60
        return SpaceState(r * ux * EARTH_KM, r * uy * EARTH_KM, r * uz * EARTH_KM, (mv * ux + rvd * wx) * v, (mv * uy + rvd * wy) * v, (mv * uz + rvd * wz) * v)
    }
}
