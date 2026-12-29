package com.eastmanlabs.hamcompanion.sdr

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class Ft8ScreenTest {
    @get:Rule val rule = createComposeRule()

    @Test fun panelIsMarkedExperimental() {
        val prefs = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("ft8-page", Context.MODE_PRIVATE)
        rule.setContent { Ft8Panel(SdrRadio(prefs), null) }
        rule.onNodeWithText("Experimental").assertIsDisplayed()
        rule.onNodeWithContentDescription("About FT8").performClick()
        rule.onNodeWithText(UNTESTED, substring = true).assertIsDisplayed()
    }

    @Test fun stationListIsMarkedExperimental() {
        rule.setContent { Ft8Stations(emptyList(), null, onDismiss = {}, map = { _, _ -> }) }
        rule.onNodeWithText("Experimental").assertIsDisplayed()
    }
}
