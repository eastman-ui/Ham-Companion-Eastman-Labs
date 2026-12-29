package com.eastmanlabs.hamcompanion.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class KitTest {
    @Test fun signalBarsFromDbm() {
        // Cut points follow signalLabel: Strong >= -70, OK >= -85, else Weak.
        assertEquals(0, signalBarCount(null))
        assertEquals(4, signalBarCount(-50))
        assertEquals(3, signalBarCount(-65))
        assertEquals(2, signalBarCount(-75))
        assertEquals(2, signalBarCount(-85))
        assertEquals(1, signalBarCount(-95))
    }

    // The Map tab passes top = 0.dp; negative padding crashed the app on open (0.9.33).
    @Test fun sectionLabelTopNeverNegative() {
        assertEquals(0f, sectionLabelTop(androidx.compose.ui.unit.Dp(0f)).value, 0f)
        assertEquals(14f, sectionLabelTop(androidx.compose.ui.unit.Dp(18f)).value, 0f)
    }
}
