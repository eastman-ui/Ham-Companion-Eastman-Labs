package com.eastmanlabs.hamcompanion.trip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class TrailRouterTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun namesTheSquares() {
        val golden = LatLon(39.75, -105.22)
        assertEquals(listOf("W110_N35.rd5"), tilesFor(listOf(golden)).map { it.file })
        assertEquals("both sides of the line", listOf("W110_N35.rd5", "W105_N35.rd5"), tilesFor(listOf(LatLon(39.75, -105.01))).map { it.file })
        assertEquals(4, tilesFor(listOf(LatLon(40.0, -105.0))).size); assertTrue(tilesFor(emptyList()).isEmpty())
        assertEquals("E145_S40.rd5", tilesFor(listOf(LatLon(-37.0, 147.0))).single().file)
        for (t in listOf(TrailTile(35, -110), TrailTile(-40, 145), TrailTile(0, 0))) assertEquals(t, TrailTile.of(t.file))
        assertEquals("35–40° N, 105–110° W", TrailTile(35, -110).label); assertEquals("35–40° S, 145–150° E", TrailTile(-40, 145).label)
        assertEquals(null, TrailTile.of("W110_N35.rd5.part"))
    }

    @Test fun saysWhatWentWrong() {
        assertTrue("point 1." in trailError("from-position not mapped in existing datafile", 3)); assertTrue("point 2." in trailError("via1-position not mapped in existing datafile", 3))
        assertTrue("point 3." in trailError("to-position not mapped in existing datafile", 3)); assertTrue("joined" in trailError("target island detected for section 0", 2))
    }

    /** Needs a real 37 MB file, so it runs only where BROUTER_TILES is a folder with W110_N35.rd5 in it. */
    @Test fun findsARealTrail() {
        val from = System.getenv("BROUTER_TILES")?.let { File(it, "W110_N35.rd5") }
        assumeTrue(from?.exists() == true)
        File(tmp.root, "tiles").mkdirs(); from!!.copyTo(File(tmp.root, "tiles/W110_N35.rd5"))
        val r = TrailRouter(tmp.root) { File("src/main/assets/brouter", it).inputStream() }
        // Up toward Mount Galbraith, outside Golden.
        val t = System.nanoTime(); val a = r.route(listOf(LatLon(39.7740, -105.2539), LatLon(39.7665, -105.2434)))
        println("hike ${a.miles} mi ${a.hike} ${a.points.size} points off ${a.offMiles} in ${(System.nanoTime() - t) / 1_000_000} ms")
        assertTrue(a.miles in 0.7..6.0); assertTrue(a.hike.upFeet in 200..2500); assertTrue(a.offMiles.all { it < 0.3 }); assertTrue(a.points.size > 30)
        val loop = r.route(listOf(LatLon(39.7740, -105.2539), LatLon(39.7665, -105.2434), LatLon(39.7740, -105.2539)))
        assertEquals("a loop ends as high as it starts", loop.hike.upFeet.toDouble(), loop.hike.downFeet.toDouble(), 5.0); assertTrue(loop.miles > a.miles * 1.5)
        println("loop ${loop.miles} ${loop.hike}")
        assertThrows(IOException::class.java) { r.route(listOf(LatLon(41.5, -105.2), LatLon(41.6, -105.2))) }.let { println(it.message) }
    }
}
