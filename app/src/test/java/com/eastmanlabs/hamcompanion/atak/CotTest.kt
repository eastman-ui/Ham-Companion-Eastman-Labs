package com.eastmanlabs.hamcompanion.atak

import com.eastmanlabs.hamcompanion.aprs.HeardStation
import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.Tone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class CotTest {
    @Test fun heardStationBecomesCot() {
        val xml = heardCot(HeardStation("N0CALL-9", "/>", 33.74, -118.29, "mobile", null, true, false, false, 1), 1_700_000_000_000)!!
        assertTrue(xml.contains("uid=\"HAMCOMPANION.APRS.N0CALL-9\""))
        assertTrue(xml.contains("lat=\"33.74\""))
        assertTrue(xml.contains("lon=\"-118.29\""))
        assertTrue(xml.contains("callsign=\"N0CALL-9\""))
        assertTrue(xml.contains("mobile"))
        assertTrue(xml.contains("usericon iconsetpath=\"$APRS_ICONSET/Primary/P062.png\""))
        assertTrue(xml.contains("type=\"a-u-G\""))
    }

    @Test fun aprsSymbolPathsMatchTheIconPack() {
        assertEquals("$APRS_ICONSET/Primary/P062.png", iconPath("/>"))
        assertEquals("$APRS_ICONSET/Alternate/A035.png", iconPath("\\#"))
        assertEquals("$APRS_ICONSET/Overlay/O038I.png", iconPath("I&"))
        assertEquals(null, iconPath(null))
    }

    @Test fun heardStationWithoutPositionIsSkipped() {
        assertNull(heardCot(HeardStation("N0CALL", null, null, null, null, null, true, false, false, 1), 1))
    }

    @Test fun repeaterRemarksEscapeXml() {
        val s = Station("r1", StationKind.Repeater, "W6TRW", 147.36, 146.76, Tone.Ctcss(100.0), Tone.None, "FM",
            33.8, -118.3, "Torrance", "A & B <net>", "test", LocalDate.parse("2026-12-20"))
        val xml = repeaterCot(s, 1_700_000_000_000)!!
        assertTrue(xml.contains("uid=\"HAMCOMPANION.RPT.r1\""))
        assertTrue(xml.contains("147.36 MHz") || xml.contains("147.360"))
        assertTrue(xml.contains("A &amp; B &lt;net&gt;"))
        assertFalse(xml.contains("A & B"))
    }

    @Test fun xmlAttributeEscapesQuotes() {
        val xml = cotEvent("id\"x", "a-f-G", "CALL", 1.0, 2.0, "ok", 0, 1000)
        assertTrue(xml.contains("uid=\"id&quot;x\""))
        assertEquals(ATAK_PORT, 6969)
    }
}
