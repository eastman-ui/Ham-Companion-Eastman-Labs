package com.eastmanlabs.hamcompanion.map

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.eastmanlabs.hamcompanion.sdr.AirBand
import com.eastmanlabs.hamcompanion.sdr.AirFrom
import com.eastmanlabs.hamcompanion.sdr.AirReceiver
import com.eastmanlabs.hamcompanion.sdr.TRIED
import org.junit.Assert.assertEquals
import org.junit.Rule
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AircraftFromTest {
    @get:Rule val rule = createComposeRule()

    @Test fun only978IsMarkedExperimental() {
        val picked = mutableListOf<AirFrom>(); var band by mutableStateOf(AirBand.Mhz1090)
        rule.setContent { ListeningBar(AircraftState(), AirReceiver(), AirFrom.Usb, band, null, null, onFrom = { picked += it }, onBand = { band = it }, onAgain = {}) }
        rule.onNodeWithText("1090 MHz").assertIsDisplayed()
        rule.onNodeWithContentDescription("About Aircraft from your receiver").performClick()
        rule.onNodeWithText(TRIED, substring = true).assertIsDisplayed()
        rule.onNodeWithText("OK").performClick()
        rule.onNodeWithContentDescription("Where aircraft come from").performClick()
        rule.onAllNodesWithText("Experimental").assertCountEquals(2) // 978 MHz and both; no network receiver is set up here
        rule.onNodeWithText("Both, taking turns").performScrollTo().performClick()
        rule.onNodeWithText("1090 + 978 MHz · experimental").assertIsDisplayed()
        rule.onNodeWithContentDescription("Where aircraft come from").performClick()
        rule.onNodeWithText("Internet (adsb.lol)").performScrollTo().performClick()
        assertEquals(listOf(AirFrom.Internet), picked)
    }
}
