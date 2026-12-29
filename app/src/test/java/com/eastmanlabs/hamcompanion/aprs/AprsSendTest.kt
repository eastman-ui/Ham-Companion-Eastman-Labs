package com.eastmanlabs.hamcompanion.aprs

import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.rpt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AprsSendTest {
    @Test fun messageInfoPadsAddresseeAndAddsId() =
        assertEquals(":W8AK-9   :hello there{12", messageInfo("w8ak-9", "hello there", "12"))

    @Test fun messageChecks() {
        assertNull(messageProblem("W8AK", "hi"))
        assertEquals("Not a callsign", messageProblem("hello world", "hi"))
        assertEquals("Message is empty", messageProblem("W8AK", " "))
        assertEquals("67 characters max", messageProblem("W8AK", "x".repeat(68)))
        assertEquals("Can't contain | ~ {", messageProblem("W8AK", "a{b"))
    }

    @Test fun positionInfoDegreesMinutes() =
        assertEquals("!4142.13N/08349.51W[Ham Companion", positionInfo(41.70217, -83.82517, "Ham Companion"))

    @Test fun frameKeepsTheSsidGivenViaWide() {
        val p = decodeAx25(aprsFrame("N0CALL-12", ":W8AK     :hi{1"))!!
        assertEquals("N0CALL-12", p.source); assertEquals(listOf("WIDE1-1", "WIDE2-1"), p.path.map { it.call })
    }

    @Test fun acksMatchedByStationAndId() {
        val acks = listOf(AprsAck("W8AK-9", "12", 1), AprsAck("N0CALL", "13", 1), AprsAck("W8AK-9", "14", 1, rejected = true))
        assertEquals(setOf("12"), ackedIds(acks, "w8ak-9"))
        assertEquals(setOf("14"), rejectedIds(acks, "W8AK-9"))
    }

    @Test fun nearestDigiHeardOnRadio() {
        fun h(c: String, lat: Double, digi: Boolean, rf: Boolean) = HeardStation(c, null, lat, -83.8, null, null, rf, digi, false, 0)
        val heard = listOf(h("FAR", 42.5, true, true), h("NEAR-IS", 41.71, true, false), h("NEAR", 41.75, true, true), h("CAR", 41.701, false, true))
        assertEquals("NEAR", nearestRfDigi(heard, 41.70, -83.8)?.first?.call)
    }

    @Test fun gatewaysInRadioBandsNearestFirstMarkedHeard() {
        val gws = listOf(
            rpt("W8HF", 7.1, kind = StationKind.WinlinkGateway, lat = 41.71),           // HF: not for UV-Pro
            rpt("K8FAR-10", 145.05, kind = StationKind.WinlinkGateway, lat = 42.4),
            rpt("K8NEAR-10", 145.03, kind = StationKind.WinlinkGateway, lat = 41.75),
            rpt("K8UHF-10", 441.0, kind = StationKind.WinlinkGateway, lat = 41.9),
        )
        val got = recommendGateways(gws, heardCalls = setOf("K8UHF-1"), lat = 41.70, lon = -118.29, max = 8)
        assertEquals(listOf("K8NEAR-10", "K8UHF-10", "K8FAR-10"), got.map { it.station.callsign })
        assertEquals(listOf(false, true, false), got.map { it.heardOnAprs })
    }
    @Test fun winlinkMentionsInComments() {
        listOf("Winlink RMS 145.050", "wl2k gateway", "VARA FM RMS", "WINLINK").forEach { assertEquals(it, true, mentionsWinlink(it)) }
        listOf(null, "", "farms and firms", "Wide area digi", "Winlinkers").forEach { assertEquals("$it", false, mentionsWinlink(it)) }
    }

    @Test fun possibleGatewaysFromApsCommentsNearestFirstSkippingListed() {
        fun h(call: String, lat: Double, comment: String?) = HeardStation(call, "/r", lat, -83.8, comment, null, false, false, false, 0)
        val heard = listOf(
            h("W8FAR-10", 42.5, "Winlink RMS 145.090"),
            h("W8NEAR", 41.75, "wl2k"),
            h("W8LIST-10", 41.71, "Winlink"),   // already in the official list (base call W8LIST)
            h("W8DIGI", 41.72, "fill-in digi"),
            HeardStation("W8NOPOS", "/r", null, null, "Winlink", null, false, false, false, 0),
        )
        val picks = possibleGateways(heard, setOf("W8LIST"), 41.70, -83.8)
        assertEquals(listOf("W8NEAR", "W8FAR-10"), picks.map { it.first.call })
        assertEquals(3.5, picks.first().second, 0.3)
    }

    @Test fun weatherQueryIsDecimalLatLon() {
        // WXBOT accepts "lat/lon" in decimal degrees (also City,ST / ZIP / grid); always '.' decimals whatever the phone's locale.
        val old = java.util.Locale.getDefault()
        java.util.Locale.setDefault(java.util.Locale.GERMANY)
        try {
            assertEquals("41.6528/-83.6500", weatherQuery(41.65281, -83.65))
            assertEquals(":WXBOT    :41.6528/-83.6500{7", messageInfo("WXBOT", weatherQuery(41.65281, -83.65), "7"))
        } finally { java.util.Locale.setDefault(old) }
    }

    @Test fun weatherQueryAddsWhen() {
        assertEquals("33.7501/-118.2802 current", weatherQuery(33.75012, -118.28021, "current"))
        assertEquals("33.7501/-118.2802 tonight", weatherQuery(33.75012, -118.28021, "tonight"))
        assertEquals(listOf("current", "today", "tonight", "tomorrow"), WEATHER_WHEN)
    }

    @Test fun positionNeverShowsSixtyMinutes() {
        assertEquals("!3800.00N/12200.00W[x", positionInfo(37.99995, -121.99995, "x"))
        assertEquals("!0000.00N/00000.00E[x", positionInfo(0.0, 0.0, "x"))
        assertEquals("!9000.00S/18000.00W[x", positionInfo(-90.0, -180.0, "x"))
    }

    @Test fun phoneTypographyBecomesPlainText() {
        assertEquals("I'm \"here\" - ok...", plainAprs("I\u2019m \u201Chere\u201D \u2013 ok\u2026"))
        assertEquals("caf\u00e9", plainAprs("caf\u00e9")) // not guessed at: messageProblem says so
        assertEquals("Can't send emoji or accented letters", messageProblem("W8AK", "caf\u00e9"))
        assertEquals("Can't send emoji or accented letters", messageProblem("W8AK", "ok \uD83D\uDC4D"))
    }

    @Test fun beaconCommentKeepsOnlyWhatAprsCarries() =
        assertEquals("!0000.00N/00000.00E[I'm at caf", beaconInfo(0.0, 0.0, "I\u2019m at caf\u00e9 \uD83D\uDC4D"))
}
