package com.eastmanlabs.hamcompanion.aprs

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.eastmanlabs.hamcompanion.sdr.UNTESTED
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SdrLineTest {
    @get:Rule val rule = createComposeRule()

    @Test fun marksTheReceiverExperimental() {
        rule.setContent { SdrLine("SDR on 144.390 MHz · 1,234 packets heard") }
        rule.onNodeWithText("SDR on 144.390 MHz · 1,234 packets heard").assertIsDisplayed()
        rule.onNodeWithText("Experimental").assertIsDisplayed()
        rule.onNodeWithContentDescription("About APRS from your SDR receiver").performClick()
        rule.onNodeWithText(UNTESTED, substring = true).assertIsDisplayed()
    }
}
