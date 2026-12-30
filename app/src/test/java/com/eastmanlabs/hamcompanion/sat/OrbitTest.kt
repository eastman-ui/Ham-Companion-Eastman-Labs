package com.eastmanlabs.hamcompanion.sat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class OrbitTest {
    // The first case of the published SGP4 check values (Vallado and others, 2006).
    private val vanguard = Orbit("VANGUARD 1", 5, 962_132_990_383.0, 10.82419157, 0.1859667, 34.2682, 348.7242, 331.7664, 19.3264, 0.28098e-4)

    @Test fun matchesThePublishedValues() {
        val s = Sgp4(vanguard)
        for ((t, want) in listOf(
            0.0 to listOf(7022.46529266, -1400.08296755, 0.03995155, 1.893841015, 6.405893759, 4.534807250),
            360.0 to listOf(-7154.03120202, -3783.17682504, -3536.19412294, 4.741887409, -4.151817765, -2.093935425),
            720.0 to listOf(-7134.59340119, 6531.68641334, 3260.27186483, -4.113793027, -2.911922039, -2.557327851))) {
            val g = s.after(t)!!; val got = listOf(g.x, g.y, g.z, g.vx, g.vy, g.vz)
            got.zip(want).forEachIndexed { i, (a, b) -> assertEquals("minute $t value $i", b, a, if (i < 3) 1e-4 else 1e-7) }
        }
    }

    @Test fun highOrbitsAreLeftOut() = assertFalse(Sgp4.covers(Orbit("GEO", 1, 0.0, 1.0027, 0.0001, 0.1, 0.0, 0.0, 0.0, 0.0)))

    // An orbit like the space station's, with made-up angles.
    private val start = 1_800_000_000_000L
    private val iss = Sgp4(Orbit("TEST", 2, start.toDouble(), 15.5, 0.0006, 51.63, 100.0, 90.0, 10.0, 1e-4))
    private val sky = Sky(39.0, -98.0, 400.0)

    @Test fun passesStartAndEndAtTheHorizon() {
        val day = sky.passes(iss, start, start + 86_400_000)
        assertTrue("${day.size}", day.size in 4..7)
        for (p in day) {
            assertEquals(0.0, sky.look(iss, p.rise)!!.elevation, 0.1); assertEquals(0.0, sky.look(iss, p.set)!!.elevation, 0.1)
            assertTrue(p.set - p.rise in 30_000..12 * 60_000L); assertTrue(p.top in p.rise..p.set)
            for (t in p.rise..p.set step 5_000) assertTrue(sky.look(iss, t)!!.elevation <= p.highest + 0.01)
            // Coming closer until the top, going away after it.
            assertTrue(sky.look(iss, p.rise)!!.shift(437_800_000) > 0); assertTrue(sky.look(iss, p.set)!!.shift(437_800_000) < 0)
        }
        // Nothing is missed between them.
        for (t in start..start + 86_400_000 step 20_000) if (sky.look(iss, t)!!.elevation > 0.1) assertTrue(day.any { t in it.rise - 1000..it.set + 1000 })
    }

    @Test fun aPassGoingOnNowIsFound() {
        val first = sky.passes(iss, start, start + 86_400_000).maxBy { it.highest }
        val again = sky.passes(iss, first.top, first.top + 60_000).single()
        assertEquals(first.rise.toDouble(), again.rise.toDouble(), 1500.0); assertEquals(first.set.toDouble(), again.set.toDouble(), 1500.0)
    }

    @Test fun speedMatchesTheChangeInDistance() {
        for (t in start..start + 6_000_000 step 300_000) {
            val a = sky.look(iss, t - 500)!!.km; val b = sky.look(iss, t + 500)!!.km
            assertEquals(b - a, sky.look(iss, t)!!.away, 1e-3)
        }
        val most = (start..start + 86_400_000 step 30_000).mapNotNull { sky.look(iss, it) }.filter { it.elevation > 0 }.maxOf { abs(it.shift(437_800_000)) }
        assertTrue("$most", most in 8_500..10_800)
    }

    @Test fun heightIsRight() { val s = iss.at(start + 1_000_000)!!; assertNotNull(s); assertEquals(6_790.0, sqrt(s.x * s.x + s.y * s.y + s.z * s.z), 40.0) }
}
