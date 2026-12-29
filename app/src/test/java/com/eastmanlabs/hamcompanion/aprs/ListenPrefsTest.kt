package com.eastmanlabs.hamcompanion.aprs

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ListenPrefsTest {
    private val prefs = ListenPrefs(ApplicationProvider.getApplicationContext())

    @Test fun defaults() {
        assertEquals(100, prefs.radiusKm); assertEquals(24, prefs.retentionHours); assertEquals("", prefs.callsign)
        assertFalse(prefs.keepInternetScreenOff); assertTrue(prefs.messageSound)
        assertFalse(prefs.radioOn); assertFalse(prefs.internetOn); assertNull(prefs.radioAddress)
    }

    @Test fun persists() {
        prefs.internetOn = true; prefs.radiusKm = 50
        val again = ListenPrefs(ApplicationProvider.getApplicationContext())
        assertTrue(again.internetOn); assertEquals(50, again.radiusKm)
    }

    @Test fun aprsSsidDefaultsToHandheldAndIsKept() {
        prefs.setCallsign("W1XYZ")
        assertEquals("W1XYZ-7", prefs.aprsCall)
        prefs.aprsSsid = 12
        assertEquals("W1XYZ-12", ListenPrefs(ApplicationProvider.getApplicationContext()).aprsCall)
        assertEquals("W1XYZ", prefs.callsign) // Winlink and the packet terminal still get the bare call
    }

    @Test fun aprsSsidLimits() {
        listOf("1", "7", "15", " 9 ").forEach { assertNull(it, aprsSsidProblem(it, 5)) }
        listOf("", "16", "x", "-1", "0", "5").forEach { assertTrue(it, aprsSsidProblem(it, 5) != null) }
        assertNull(aprsSsidProblem("5", 6))
    }

    @Test fun noCallsignUntilOneIsEntered() {
        assertFalse(prefs.hasCallsign); assertEquals("", prefs.aprsCall) // never a bare "-7"
        listOf("N0CALL", "CALL", "123", "WRAB123").forEach { assertFalse(it, prefs.setCallsign(it)) }
        assertFalse(prefs.hasCallsign)
        assertTrue(prefs.setCallsign("w1aw")); assertEquals("W1AW-7", prefs.aprsCall)
        assertTrue(prefs.setCallsign(" ")); assertFalse(prefs.hasCallsign)
    }

    @Test fun typingAnInvalidCallsignLeavesNothingBehind() {
        listOf("N0CALL", "WRAB123").forEach { whole ->
            (1..whole.length).forEach { prefs.typeCallsign(whole.take(it)) }
            assertEquals(whole, "", prefs.callsign)
        }
        (1..4).forEach { prefs.typeCallsign("W1AW".take(it)) }; assertEquals("W1AW", prefs.callsign)
    }

    @Test fun beaconRefusedWithoutCallsign() = kotlinx.coroutines.test.runTest {
        assertEquals(NO_CALLSIGN, beaconOnce(ApplicationProvider.getApplicationContext(), prefs, 39.0 to -98.0))
        assertEquals(0L, prefs.lastBeaconAt)
    }

    @Test fun rejectsBadCallsign() {
        assertTrue(prefs.setCallsign("w1xyz")); assertEquals("W1XYZ", prefs.callsign)
        assertFalse(prefs.setCallsign("K0 BAD")); assertEquals("W1XYZ", prefs.callsign)
    }
}
