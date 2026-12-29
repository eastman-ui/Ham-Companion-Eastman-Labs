package com.eastmanlabs.hamcompanion.map

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.eastmanlabs.hamcompanion.sdr.AirFrom
import com.eastmanlabs.hamcompanion.sdr.AirReceiver
import com.eastmanlabs.hamcompanion.sdr.UNTESTED
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AircraftFromTest {
    @get:Rule val rule = createComposeRule()

    @Test fun ownReceiverIsMarkedExperimental() {
        val picked = mutableListOf<AirFrom>()
        rule.setContent { ListeningBar(AircraftState(), AirReceiver(), AirFrom.Usb, null, null, onFrom = { picked += it }, onAgain = {}) }
        rule.onNodeWithText("Your receiver · 1090 MHz · experimental").assertIsDisplayed()
        rule.onNodeWithContentDescription("About Aircraft from your receiver").performClick()
        rule.onNodeWithText(UNTESTED, substring = true).assertIsDisplayed()
        rule.onNodeWithText("OK").performClick()
        rule.onNodeWithContentDescription("Where aircraft come from").performClick()
        rule.onNodeWithText("Experimental").assertIsDisplayed() // only one row: no network receiver is set up here
        rule.onNodeWithText("Internet (adsb.lol)").performClick()
        assertEquals(listOf(AirFrom.Internet), picked)
    }
}
