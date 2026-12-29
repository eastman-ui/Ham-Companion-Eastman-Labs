package com.eastmanlabs.hamcompanion.hf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
class HfConditionsTest {
    private val solar = """<?xml version="1.0" encoding="UTF-8" ?><solar><solardata>
        <updated> 25 Dec 2026 0310 GMT</updated><solarflux>92</solarflux><aindex> 44</aindex><kindex> 3</kindex>
        <xray>B2.7</xray><geomagfield>UNSETTLD</geomagfield><signalnoise>S2-S3</signalnoise>
        <calculatedconditions>
        <band name="80m-40m" time="day">Poor</band><band name="30m-20m" time="day">Good</band>
        <band name="80m-40m" time="night">Fair</band><band name="30m-20m" time="night">Good</band>
        </calculatedconditions></solardata></solar>"""

    @Test fun readsN0nbhRatings() {
        val s = parseSolar(solar)
        assertEquals(92, s.sfi); assertEquals(3, s.kIndex); assertEquals(44, s.aIndex)
        assertEquals("B2.7", s.xray); assertEquals("S2-S3", s.noise); assertEquals("25 Dec 2026 0310 GMT", s.updated)
        assertEquals(listOf(BandCondition("80m-40m", "Poor", "Fair"), BandCondition("30m-20m", "Good", "Good")), s.bands)
    }

    private val kp = """[{"time_tag":"2026-12-25T00:00:00","kp":2.00,"observed":"observed","noaa_scale":null},
        {"time_tag":"2026-12-25T03:00:00","kp":4.33,"observed":"estimated","noaa_scale":null},
        {"time_tag":"2026-12-25T06:00:00","kp":5.67,"observed":"predicted","noaa_scale":"G1"},
        {"time_tag":"2026-12-27T06:00:00","kp":7.00,"observed":"predicted","noaa_scale":"G3"}]"""

    @Test fun kpForecastIsWorstOfNext24Hours() {
        val f = kpPeak(kp, Instant.parse("2026-12-25T01:00:00Z"))!!
        assertEquals(5.67, f, 1e-9) // the G3 two days out is past the 24 h window; observed rows don't count
    }

    private val kc2g = """[
        {"time":"2026-12-25T02:40:00","cs":90.0,"mufd":21.5,"fof2":6.1,"station":{"name":"Point Arguello, CA","latitude":"34.8","longitude":"239.4","code":"PA836"}},
        {"time":"2026-03-19T22:10:05","cs":100.0,"mufd":28.8,"fof2":8.6,"station":{"name":"Stale, CA","latitude":"33.9","longitude":"241.7","code":"ST000"}},
        {"time":"2026-12-25T02:50:00","cs":95.0,"mufd":19.0,"fof2":5.5,"station":{"name":"Austin, TX","latitude":"30.4","longitude":"262.3","code":"AU930"}}]"""

    @Test fun nearestFreshIonosonde() {
        val i = nearestIonosonde(kc2g, 33.80, -118.34, Instant.parse("2026-12-25T03:10:00Z"))!!
        assertEquals("Point Arguello, CA", i.name) // the closer station is months stale, so it's skipped
        assertEquals(21.5, i.mufMhz, 1e-9); assertEquals(6.1, i.fof2Mhz!!, 1e-9)
        assertEquals(30, i.ageMinutes)
    }

    @Test fun noIonosondeWhenAllStale() {
        assertNull(nearestIonosonde(kc2g, 33.8, -118.3, Instant.parse("2027-02-01T00:00:00Z")))
    }

    @Test fun tagsWithNoSpaceBetween() {
        val s = parseSolar("""<solar><solardata><calculatedconditions><band name="30m-20m" time="day">Good</band><band name="30m-20m" time="night">Fair</band></calculatedconditions></solardata></solar>""")
        assertEquals(listOf(BandCondition("30m-20m", "Good", "Fair")), s.bands)
    }

    @Test fun spellsOutShortenedWords() {
        assertEquals("unsettled", geomagText("UNSETTLD"))
        assertEquals("very quiet", geomagText("VR QUIET"))
        assertEquals("minor storm", geomagText("MIN STRM"))
        assertEquals("quiet", geomagText("QUIET"))
    }
}
