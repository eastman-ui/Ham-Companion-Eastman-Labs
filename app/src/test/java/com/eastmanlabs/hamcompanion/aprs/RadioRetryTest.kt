package com.eastmanlabs.hamcompanion.aprs

import org.junit.Assert.assertEquals
import org.junit.Test

class RadioRetryTest {
    @Test fun miniIsLookedForOftenWhileTheScreenIsOn() {
        assertEquals(listOf(2_000L, 5_000L, 5_000L, 5_000L, 5_000L), (0..4).map { AprsService.radioRetryMs(it, mini = true, screenOn = true) })
        assertEquals(60_000L, AprsService.radioRetryMs(9, mini = true, screenOn = false))
        assertEquals(60_000L, AprsService.radioRetryMs(3, mini = false, screenOn = true))
    }
}
