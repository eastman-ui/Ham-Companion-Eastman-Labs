package com.eastmanlabs.hamcompanion.aprs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AprsBeaconTest {
    private val min = 60_000L

    @Test fun intervalsStartAtTenMinutes() = assertEquals(listOf(0, 10, 20, 30, 60), BEACON_INTERVALS)

    @Test fun dueOnlyWhenOnAndIntervalPassed() {
        assertFalse(beaconDue(lastAt = 0, minutes = 0, now = 100 * min))      // off
        assertTrue(beaconDue(lastAt = 0, minutes = 10, now = 10 * min))       // never sent → due
        assertFalse(beaconDue(lastAt = 5 * min, minutes = 10, now = 14 * min))
        assertTrue(beaconDue(lastAt = 5 * min, minutes = 10, now = 15 * min))
    }

    @Test fun beaconIsPositionWithComment() =
        assertEquals("!4142.13N/08349.51W[Ham Companion", beaconInfo(41.70217, -83.82517, " Ham Companion "))

    @Test fun blankCommentFallsBack() =
        assertEquals("!4142.13N/08349.51W[Ham Companion", beaconInfo(41.70217, -83.82517, ""))

    @Test fun autoBeaconOnlyOnAprsFrequency() {
        assertEquals(null, beaconFrequencyProblem(144.39))
        assertEquals("Auto beacon skipped: radio is on 145.050, not 144.390", beaconFrequencyProblem(145.05))
        assertEquals("Auto beacon skipped: couldn't read the radio's frequency", beaconFrequencyProblem(null))
        assertTrue(beaconFrequencyProblem(null, canRead = false)!!.contains("can't read this radio"))
    }
}
