package com.eastmanlabs.hamcompanion.winlink

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class HfSetupTest {
    @get:Rule val compose = createComposeRule()
    private val gateway = HfGateway("W1AW", 7_101_000, 2300, 41.7, -72.7, "00-23")

    @Test fun switchesBetweenTheBuiltInModemAndTheApp() {
        var builtIn by mutableStateOf(true)
        compose.setContent { androidx.compose.foundation.layout.Column { HfSetup(gateway, true, builtIn, true) { builtIn = it } } }
        compose.onNodeWithText("No (tr)uSDX plugged in").assertIsDisplayed()
        compose.onNodeWithText("The app sets this on the radio, upper sideband (USB)").assertIsDisplayed()
        compose.onNodeWithText("XARA app").performClick()
        assertFalse(builtIn)
        compose.onNodeWithText("Get the XARA modem").assertIsDisplayed()
        compose.onNodeWithText("Set the radio to this, upper sideband (USB)").assertIsDisplayed()
        compose.onNodeWithText("Built-in modem").performClick()
        assertTrue(builtIn)
    }

    @Test fun anHfRadioCanBeChosenAndAMissingOneIsReported() {
        compose.setContent { androidx.compose.foundation.layout.Column { HfRigControl(gateway) { _, _ -> null } } }
        compose.onNodeWithText("Read the FT-891").assertDoesNotExist()
        compose.onNodeWithText("FT-891").performClick()
        compose.onNodeWithText("Set it to ${gateway.dialMhz} MHz").assertIsDisplayed()
        compose.onNodeWithText("Read the FT-891").performClick()
        compose.onNodeWithText("No FT-891 found. Turn it on and plug its control cable into the phone.").assertIsDisplayed()
        compose.onNodeWithText("By hand").performClick()
        compose.onNodeWithText("Read the FT-891").assertDoesNotExist()
    }

    @Test fun offersNoChoiceWithoutTheBuiltInModem() {
        compose.setContent { androidx.compose.foundation.layout.Column { HfSetup(gateway, true, false, false) {} } }
        compose.onNodeWithText("Built-in modem").assertDoesNotExist()
        compose.onNodeWithText("Get the XARA modem").assertIsDisplayed()
    }
}
