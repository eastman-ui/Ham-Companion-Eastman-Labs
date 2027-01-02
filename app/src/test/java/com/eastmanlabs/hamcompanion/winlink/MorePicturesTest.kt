package com.eastmanlabs.hamcompanion.winlink

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.time.Instant

class MorePicturesTest {
    private val nws = "INQUIRY - https://tgftp.nws.noaa.gov/fax/"
    private val goes = "INQUIRY - https://cdn.star.nesdis.noaa.gov/"
    private fun sample() = javaClass.getResourceAsStream("/fax/PYFE87.TIF")!!.readBytes()

    private fun near(x: Int, y: Int, subject: String, lat: Double, lon: Double, w: Int, h: Int) {
        val p = moreWeatherPicture(subject)!!; assertTrue("$subject size", p.known(w, h)); val (px, py) = p.spot(lat, lon)!!
        assertEquals("$subject x", x.toDouble(), px * w, 4.0); assertEquals("$subject y", y.toDouble(), py * h, 4.0)
    }

    /** NOAA's own chart, compared with what another program reads from it. */
    @Test fun readsARealFaxChart() {
        val p = faxPicture(sample())!!; assertEquals(1200, p.width); assertEquals(880, p.height)
        val hash = MessageDigest.getInstance("SHA-256").digest(ByteArray(p.dark.size) { if (p.dark[it]) 1 else 0 }).joinToString("") { "%02x".format(it) }
        assertEquals("f2d544d8b27d7b071f31fe3cc7642c92c04329486a97979f0827cf0a3561882b", hash)
    }

    @Test fun damagedOrOtherFilesNeverCrash() {
        assertNull(faxPicture(ByteArray(0))); assertNull(faxPicture("not a picture".toByteArray())); assertNull(faxPicture(byteArrayOf(73, 73, 42, 0, -1, -1, -1, 127)))
        val good = sample(); val random = java.util.Random(7)
        repeat(60) { val bad = good.copyOf(); repeat(40) { bad[random.nextInt(bad.size)] = random.nextInt().toByte() }; faxPicture(bad) }
        faxPicture(good.copyOf(good.size / 2))
    }

    /** One line of 8: 3 white, 2 black, 3 white. */
    @Test fun readsOneLineAtATimeFax() {
        fun le(vararg v: Pair<Int, Int>) = v.flatMap { (n, size) -> (0 until size).map { (n shr (8 * it)).toByte() } }
        // End of line, then the codes 1000, 11 and 1000.
        val line = listOf(0b00000000, 0b00011000, 0b11100000).map { it.toByte() }
        val tags = listOf(256 to 8, 257 to 1, 258 to 1, 259 to 3, 262 to 0, 273 to 8, 279 to 3)
        val file = le(0x4949 to 2, 42 to 2, 12 to 4) + line + 0 + le(tags.size to 2) + tags.flatMap { (t, v) -> le(t to 2, 4 to 2, 1 to 4, v to 4) }
        assertArrayEquals(booleanArrayOf(false, false, false, true, true, false, false, false), faxPicture(file.toByteArray())!!.dark)
    }

    @Test fun turns() {
        val p = FaxPicture(3, 1, booleanArrayOf(true, false, false))
        assertArrayEquals(booleanArrayOf(true, false, false), p.turned(true).dark); assertArrayEquals(booleanArrayOf(false, false, true), p.turned(false).dark)
        assertEquals(1, p.turned(true).width)
    }

    /** Pixels read off the pictures as they came. */
    @Test fun marksPlacesOnSatellitePictures() {
        near(356, 217, goes + "GOES17/ABI/SECTOR/wus/13/500x500.jpg", 42.0, -120.0, 500, 500) // corner of California, Oregon and Nevada
        near(466, 401, goes + "GOES17/ABI/SECTOR/wus/02/500x500.jpg", 32.534, -117.12, 500, 500) // the coast at the Mexican border
        near(114, 148, goes + "GOES16/ABI/SECTOR/eus/GEOCOLOR/500x500.jpg", 39.72, -80.52, 500, 500) // corner of Pennsylvania
        near(148, 177, goes + "GOES16/ABI/SECTOR/cam/15/500x500.jpg", 17.815, -89.15, 500, 500) // corner of Belize
        near(253, 221, goes + "GOES17/ABI/SECTOR/tpw/GEOCOLOR/900x540.jpg", 18.91, -155.68, 900, 540) // south end of Hawaii
        near(444, 285, goes + "GOES17/ABI/SECTOR/ak/02/1000x1000.jpg", 71.39, -156.48, 1000, 1000) // Point Barrow
        near(222, 142, goes + "GOES18/ABI/SECTOR/ak/GEOCOLOR/500x500.jpg", 71.39, -156.48, 500, 500)
        near(831, 316, goes + "GOES17/ABI/SECTOR/np/GEOCOLOR/900x540.jpg", 42.0, -120.0, 900, 540)
        assertNull(moreWeatherPicture(goes + "GOES17/ABI/SECTOR/wus/13/500x500.jpg")!!.spot(40.7, -74.0))
    }

    @Test fun marksPlacesOnCharts() {
        near(919, 640, nws + "PWAE10.TIF", 40.0, -40.0, 1728, 1100); near(1650, 834, nws + "PJBI10.TIF", 30.0, -120.0, 1728, 1100)
        near(1319, 1023, nws + "PYBA90.gif", 40.0, -120.0, 1440, 1728); near(1047, 467, nws + "PJEA11.TIF", 20.0, -60.0, 1728, 1100)
        near(565, 430, nws + "PWFE10.TIF", 20.0, -120.0, 1728, 1100); near(861, 263, nws + "PYFE87.TIF", 25.0, -145.3, 1200, 880)
        // These come on their side. 50 west crosses the equator at 531, 476 as it came.
        near(476, 1197, nws + "PYEA11.TIF", 0.0, -50.0, 1536, 1728); assertEquals(3, moreWeatherPicture(nws + "PYEA11.TIF")!!.turn)
        assertEquals("North Pacific", moreWeatherPicture(nws + "PWBI10.TIF")!!.place); assertNull(moreWeatherPicture(nws + "PYAA20.TIF"))
    }

    @Test fun listsNearbyAreasFirst() {
        val coast = morePictures(37.8 to -122.4); assertEquals(70, coast.sumOf { it.items.size }); assertEquals(70, coast.flatMap { it.items }.distinctBy { it.line }.size)
        assertEquals(Area.Satellite, coast.first().area); assertEquals(Area.Hurricanes, coast.last().area); assertEquals(Area.NorthPacific, coast[1].area)
        assertEquals(Area.NorthAtlantic, morePictures(42.0 to -50.0)[1].area); assertEquals(7, morePictures(null).size)
        // Winlink's reply to each one is recognized.
        coast.flatMap { it.items }.filter { it.line.endsWith(".TIF") }.forEach { assertNotNull(it.line, moreWeatherPicture(nws + it.line)) }
    }

    @Test fun asksForTheNewestPictureOfAsia() {
        fun at(t: String) = asiaLine(Instant.parse("2027-01-02T$t:00Z").toEpochMilli())
        assertEquals("AUSIR00.JPG", at("05:40")); assertEquals("AUSIR00.JPG", at("06:30")); assertEquals("AUSIR06.JPG", at("06:50")); assertEquals("AUSIR18.JPG", at("00:20"))
    }
}
