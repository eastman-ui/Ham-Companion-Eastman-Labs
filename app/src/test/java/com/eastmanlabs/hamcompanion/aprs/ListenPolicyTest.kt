package com.eastmanlabs.hamcompanion.aprs

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ListenPolicyTest {
    @Test fun serviceRunsIfEitherOn() {
        assertTrue(ListenPolicy.shouldRunService(true, false)); assertTrue(ListenPolicy.shouldRunService(false, true)); assertTrue(ListenPolicy.shouldRunService(false, false, true))
        assertFalse(ListenPolicy.shouldRunService(false, false))
    }
    @Test fun internetPausesWhenScreenOffByDefault() {
        assertTrue(ListenPolicy.internetActive(internetOn = true, screenOn = true, keepScreenOff = false))
        assertFalse(ListenPolicy.internetActive(internetOn = true, screenOn = false, keepScreenOff = false))
        assertTrue(ListenPolicy.internetActive(internetOn = true, screenOn = false, keepScreenOff = true))
        assertFalse(ListenPolicy.internetActive(internetOn = false, screenOn = true, keepScreenOff = true))
    }
    @Test fun quietAfterTenMinutes() {
        val min = 60_000L
        assertFalse(ListenPolicy.radioQuiet(true, null, connectedAt = 0, now = 9 * min))
        assertTrue(ListenPolicy.radioQuiet(true, null, connectedAt = 0, now = 11 * min))
        assertFalse(ListenPolicy.radioQuiet(true, lastFrameAt = 10 * min, connectedAt = 0, now = 11 * min))
        assertTrue(ListenPolicy.radioQuiet(true, lastFrameAt = 0, connectedAt = 0, now = 11 * min))
        assertFalse(ListenPolicy.radioQuiet(false, null, connectedAt = 0, now = 60 * min))
    }
}
