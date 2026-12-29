package com.eastmanlabs.hamcompanion.geo

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.log10

class CoverageTest {
    private val step = 100.0
    private fun flat(meters: Double, h: (Double) -> Double = { 0.0 }) = FloatArray((meters / step).toInt() + 1) { h(it * step).toFloat() }
    private fun loss(ground: FloatArray, from: Double, to: Double, mhz: Double) = RadialLoss(ground, step, mhz).excess(ground.lastIndex, from, to)

    @Test fun freeSpaceMatchesTheTextbook() {
        assertEquals(96.0, freeSpaceLoss(10_000.0, 150.0), 0.1)
        assertEquals(125.5, freeSpaceLoss(100_000.0, 446.0), 0.2)
    }

    /** Over flat ground loss follows 40 log d - 20 log h1 - 20 log h2, whatever the frequency. */
    @Test fun flatGroundMatchesThePlaneEarthLaw() {
        for ((d, a, b) in listOf(Triple(10_000.0, 30.0, 10.0), Triple(8_000.0, 20.0, 10.0))) {
            val expected = 40 * log10(d) - 20 * log10(a) - 20 * log10(b)
            assertEquals(expected, freeSpaceLoss(d, 150.0) + loss(flat(d), a, b, 150.0), 4.0)
        }
    }

    /** A ridge just touching the line costs 6 dB in theory; the ITU method adds some for rough ground, up to about 13. */
    @Test fun ridgeTouchingTheLineCostsAFewDecibels() {
        fun ridge(top: Double) = loss(flat(20_000.0) { if (it == 10_000.0) top else 0.0 }, 1_000.0, 1_000.0, 446.0)
        val touching = ridge(1_000.0 - 5.9) // the earth bulges 5.9 m there
        assertTrue("$touching", touching in 6.0..13.5)
        assertTrue(ridge(975.0) < touching - 3); assertEquals(0.0, ridge(900.0), 0.5)
    }

    @Test fun highAntennasInTheClearLoseNothing() = assertEquals(0.0, loss(flat(20_000.0), 1_000.0, 1_000.0, 446.0), 0.5)

    @Test fun hillsAndHigherFrequenciesLoseMore() {
        val hill = flat(20_000.0) { if (it in 9_000.0..11_000.0) 300.0 else 0.0 }
        // With a 5 ft antenna flat ground alone costs nearly as much as the hill, so compare higher ones.
        assertTrue(loss(hill, 30.0, 10.0, 146.0) > loss(flat(20_000.0), 30.0, 10.0, 146.0) + 10)
        assertTrue(loss(hill, 30.0, 1.5, 446.0) > loss(hill, 30.0, 1.5, 146.0))
        assertTrue(loss(flat(20_000.0), 30.0, 9.0, 146.0) < loss(flat(20_000.0), 30.0, 1.5, 146.0) - 10)
    }

    private val peak = GroundArea(33.75, -118.3, 40_000.0) { lat, lon ->
        val d = distanceMiles(33.75, -118.3, lat, lon) * METERS_PER_MILE
        // The station stands on a hill; a long wall 10 km to the north hides what lies behind it.
        if (d < 200) 300.0 else if (lat in 33.838..33.848) 700.0 else 0.0
    }
    private val setup = CoverageSetup(watts = 50.0, gainDbi = 6.0, heightM = 10.0, myHeightM = 1.5, myGainDbi = -5.0)

    @Test fun wallsShadeWhatIsBehindThem() = runBlocking {
        val c = peak.coverage(setup, 146.0)
        val north = c.at(33.75 + 0.18, -118.3)!!; val south = c.at(33.75 - 0.18, -118.3)!! // both 20 km away
        assertTrue("$north $south", south > north + 15)
        assertTrue(c.at(33.75 - 0.09, -118.3)!! > south)
        assertNull(c.at(34.75, -118.3)) // past the edge
    }

    @Test fun powerAndGainAddUp() = runBlocking {
        val a = peak.coverage(setup, 146.0).at(33.6, -118.2)!!
        assertEquals(a + 10, peak.coverage(setup.copy(watts = 500.0), 146.0).at(33.6, -118.2)!!, 0.01)
        assertEquals(a + 7, peak.coverage(setup.copy(myGainDbi = 2.0), 146.0).at(33.6, -118.2)!!, 0.01)
    }

    @Test fun strengthsFallIntoNamedLevels() {
        assertEquals(Strength.VeryStrong, strengthOf(-60.0)); assertEquals(Strength.Strong, strengthOf(-90.0))
        assertEquals(Strength.Fair, strengthOf(-100.0)); assertEquals(Strength.Weak, strengthOf(-115.0)); assertNull(strengthOf(-119.0))
    }

    /** The picture is north up, see-through where there's no signal and outside the circle. */
    @Test fun pictureLinesUpWithTheMap() = runBlocking {
        val c = peak.coverage(setup, 146.0)
        val n = 200; val px = c.pixels(n) { when (it) { null -> 0; else -> it.ordinal + 1 } }
        assertEquals(0, px[0])
        assertEquals(1, px[n / 2 * n + n / 2]) // very strong right at the station
        val up = px[(n * 0.2).toInt() * n + n / 2]; val down = px[(n * 0.8).toInt() * n + n / 2]
        assertTrue("$up $down", down != 0 && (up == 0 || up > down))
        assertTrue(c.north > 33.75 && c.south < 33.75 && c.west < -118.3 && c.east > -118.3)
    }
}
