package com.eastmanlabs.hamcompanion.sdr

import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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

    private val radio = SdrRadio(ctx.getSharedPreferences("sdr-page", Context.MODE_PRIVATE))
    private fun page(onShips: () -> Unit = {}) = rule.setContent { ReceiverPage(radio, FakeStations(emptyList()), { null }, {}, {}, {}, {}, onShips, {}) }

    @Test fun saysWhatIsTestedAndTakesReports() {
        page()
        rule.onNodeWithText("Experimental: not tried with a real receiver yet").performScrollTo().assertIsDisplayed()
        rule.onNodeWithContentDescription("FT8, Who's on air, experimental").assertExists()
        rule.onNodeWithContentDescription("APRS, Packets, experimental").assertDoesNotExist()
        rule.onNodeWithText("Tell us how it went").performScrollTo().performClick()
        val opened = shadowOf(ctx).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, opened.action)
        assertEquals("https://github.com/eastman-ui/Ham-Companion-Eastman-Labs/issues", opened.dataString)
        rule.onNodeWithContentDescription("About Receiver").performClick()
        rule.onNodeWithText("may not work", substring = true).assertIsDisplayed()
    }

    @Test fun aButtonPicksWhatToListenTo() {
        var ships = 0
        page { ships++ }
        rule.onNodeWithText("Air traffic").performScrollTo().performClick().assertIsSelected()
        assertEquals(122_800_000L, radio.hz)
        rule.onNodeWithText("JS8").performScrollTo().performClick().assertIsSelected()
        rule.onNodeWithText("Air traffic").assertIsNotSelected()
        rule.onNodeWithText("Ships").performScrollTo().performClick()
        assertEquals(1, ships); assertEquals(SdrLink.Off, radio.link)
    }

    @Test fun otherWaysToConnectAreOneTapAway() {
        page()
        rule.onNodeWithText("Connect to network receiver").assertDoesNotExist()
        rule.onNodeWithText("Other ways to connect").performScrollTo().performClick()
        rule.onNodeWithText("Connect to network receiver").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Use the SDR driver app").performScrollTo().assertIsDisplayed()
    }

    @Test fun listeningStartsAtTheTop() {
        page()
        rule.onNodeWithText("Tell us how it went").performScrollTo()
        rule.runOnIdle { radio.link = SdrLink.On }
        rule.onNodeWithText("Type").assertIsDisplayed()
    }

    @Test fun everyModeHasItsOwnButtonAndLightsItUp() {
        assertEquals(SdrBand.entries.toSet(), ListenMode.entries.mapNotNull { it.band }.toSet())
        ListenMode.entries.forEach { it.tune(radio); assertEquals(it, ListenMode.of(radio.hz, radio.mode)) }
    }

    @Test fun packetsShowInWordsWithTheirDistance() {
        rule.setContent { Packets(listOf(HeardPacket("N0CALL-9", "52 mph SE", 144_390_000, 40.0 to -105.0), HeardPacket("W1AW", "On the air", 144_390_000)), 39.0 to -105.0) }
        rule.onNodeWithText("N0CALL-9  69.1 mi N").assertIsDisplayed()
        rule.onNodeWithText("52 mph SE").assertIsDisplayed()
        rule.onNodeWithText("W1AW").assertIsDisplayed()
    }
}
