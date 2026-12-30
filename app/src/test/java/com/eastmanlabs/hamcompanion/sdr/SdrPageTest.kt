package com.eastmanlabs.hamcompanion.sdr

import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.eastmanlabs.hamcompanion.map.FakeStations
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class SdrPageTest {
    @get:Rule val rule = createComposeRule()
    private val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()

    @Test fun saysWhatIsTestedAndTakesReports() {
        rule.setContent { ReceiverPage(SdrRadio(ctx.getSharedPreferences("sdr-page", Context.MODE_PRIVATE)), FakeStations(emptyList()), { null }, {}, {}, {}, {}, {}) }
        rule.onNodeWithText("Experimental").assertIsDisplayed()
        rule.onNodeWithText(RECEIVER_TESTED).assertIsDisplayed()
        rule.onNodeWithText("Tried it? Tell us how it went").performClick()
        val opened = shadowOf(ctx).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, opened.action)
        assertEquals("https://github.com/eastman-ui/Ham-Companion-Eastman-Labs/issues", opened.dataString)
        rule.onNodeWithContentDescription("About Receiver").performClick()
        rule.onNodeWithText("may not work", substring = true).assertIsDisplayed()
    }
}
