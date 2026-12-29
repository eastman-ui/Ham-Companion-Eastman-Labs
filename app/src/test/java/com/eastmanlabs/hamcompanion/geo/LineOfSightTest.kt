package com.eastmanlabs.hamcompanion.geo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class LineOfSightTest {
    /** A straight path of [km] kilometres with a sample every 100 m; [ground] gives metres above sea level at metres from the start. */
    private fun path(km: Int, ground: (Double) -> Double) = GroundPath((0..km * 10).map { i ->
        val d = i * 100.0
        GroundPoint(d, 33.0, -118.0 + d / 100_000, ground(d))
    })

    @Test fun highAntennasOverFlatGroundAreClear() {
        val p = path(10) { 0.0 }.sight(100.0, 100.0, 146.0)
        assertEquals(Clearance.Clear, p.verdict)
        assertNull(p.worst)
        assertEquals(1, p.runs().size)
    }

    @Test fun hillAboveTheLineBlocks() {
        val p = path(20) { if (it == 8_000.0) 500.0 else 0.0 }.sight(100.0, 100.0, 146.0)
        assertEquals(Clearance.Blocked, p.verdict)
        assertEquals(8_000.0, p.worst!!.meters, 0.1)
        // 400 m above the line, plus about 5.7 m of earth curve at 8 km / 12 km.
        assertEquals(405.7, -p.worst!!.margin, 0.5)
        assertEquals(listOf(Clearance.Clear, Clearance.Blocked, Clearance.Clear), p.runs().map { it.first }.filter { it != Clearance.Tight })
    }

    @Test fun hillJustUnderTheLineIsTight() {
        // 0.6 of the first Fresnel zone halfway along 20 km at 146 MHz is about 61 m.
        val p = path(20) { if (it == 10_000.0) 260.0 else 0.0 }.sight(300.0, 300.0, 146.0)
        assertEquals(Clearance.Tight, p.verdict)
        assertEquals(10_000.0, p.worst!!.meters, 0.1)
        // A shorter wavelength needs less room: about 35 m at 446 MHz, still tight; a lower hill then clears.
        assertEquals(Clearance.Clear, path(20) { if (it == 10_000.0) 250.0 else 0.0 }.sight(300.0, 300.0, 446.0).verdict)
        assertEquals(Clearance.Tight, path(20) { if (it == 10_000.0) 250.0 else 0.0 }.sight(300.0, 300.0, 146.0).verdict)
    }

    @Test fun earthCurveBlocksLongFlatPaths() {
        assertEquals(Clearance.Blocked, path(100) { 0.0 }.sight(30.0, 30.0, 146.0).verdict)
    }

    @Test fun groundNextToAHandheldDoesNotMakeEveryPathTight() {
        // Handheld at 1.5 m looking up at a mountain-top repeater.
        val p = path(30) { if (it >= 29_900) 900.0 else 0.0 }.sight(1.5, 10.0, 146.0)
        assertEquals(Clearance.Clear, p.verdict)
    }

    @Test fun runsShareTheirEndsSoTheMapLineHasNoGaps() {
        val runs = path(20) { if (it == 8_000.0) 500.0 else 0.0 }.sight(100.0, 100.0, 146.0).runs()
        runs.zipWithNext { a, b -> assertEquals(a.second.last(), b.second.first()) }
        assertTrue(runs.all { it.second.size >= 2 })
    }

    @Test fun verdictSaysWhereAndHowMuchInMilesAndFeet() {
        val blocked = path(20) { if (it == 8_000.0) 500.0 else 0.0 }.sight(100.0, 100.0, 146.0)
        assertEquals("Ground 5.0 mi from you is 1,331 ft above the straight line.", verdictDetail(blocked))
        assertEquals("Nothing in the way, going by ground height alone.", verdictDetail(path(10) { 0.0 }.sight(100.0, 100.0, 146.0)))
    }

    @Test fun midpointIsOnTheGreatCircle() {
        val (lat, lon) = along(33.0 to -118.0, 35.0 to -116.0, 0.5)
        val a = distanceMiles(33.0, -118.0, lat, lon); val b = distanceMiles(lat, lon, 35.0, -116.0)
        assertTrue(abs(a - b) < 0.01)
        assertEquals(distanceMiles(33.0, -118.0, 35.0, -116.0), a + b, 0.01)
    }

    private fun ground(vararg m: Int) = m.mapIndexed { i, g -> GroundPoint(i * 32.0, 33.0, -118.0, g.toDouble()) }

    @Test fun needlesOnFlatGroundAreDropped() {
        // Long Beach harbor: the height data claims 300 m towers in the water, some of them side by side.
        val out = withoutNeedles(ground(2, 3, 1, 0, 2, 3, 1, 1, 6, 10, 98, 305, 112, 7, 4, 85, 6, 2, 1, 0, 0, 2, 1, 3, 2))
        assertTrue(out.map { it.ground }.toString(), out.all { it.ground <= 11 })
        assertEquals(25, out.size)
    }

    @Test fun realRidgesAreKept() {
        listOf(
            ground(1596, 1602, 1636, 1693, 1738, 1772, 1805, 1838, 1873, 1908, 1945, 1968, 1933, 1818, 1714, 1670, 1654, 1633, 1598, 1567, 1553), // Yosemite
            ground(1627, 1649, 1672, 1698, 1723, 1745, 1768, 1793, 1817, 1840, 1854, 1843, 1821, 1801, 1776, 1752, 1742, 1753, 1768, 1786, 1800), // San Gabriels
            ground(290, 278, 270, 261, 250, 239, 234, 247, 270, 282, 283, 280, 273, 259, 244, 240, 245, 247, 245, 244, 240), // Palos Verdes
            ground(0, 0, 0, 0, 0, 0, 0, 0, 0, 22, 44, 66, 88, 66, 44, 22, 0, 0, 0, 0, 0, 0, 0, 0, 0), // a steep hill on a plain
            ground(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 22, 44, 22, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0), // a small one
        ).forEach { assertEquals(it, withoutNeedles(it)) }
    }
}
