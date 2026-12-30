package com.eastmanlabs.hamcompanion.js8

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class Js8PageTest {
    @get:Rule val rule = createComposeRule()
    private val quiet = object : Js8Sound {
        override fun usbName(): String? = null
        override fun listen(usb: Boolean, stop: () -> Boolean, got: (FloatArray, Int) -> Unit) { while (!stop()) Thread.sleep(5) }
        override fun play(usb: Boolean, sound: FloatArray, stop: () -> Boolean) = Unit
    }
    private val phone = Js8Phone({ FewWords }, quiet)

    @Test fun startsOnlyWhenAsked() {
        val asked = ArrayList<Boolean>()
        rule.setContent { Js8Content(phone, "K1ABC", null, FewWords, {}, { asked += it }) }
        rule.onNodeWithText("Experimental").assertIsDisplayed(); rule.onNodeWithText(JS8_UNTESTED, substring = true).assertIsDisplayed()
        rule.onNodeWithText("USB sound").performClick(); assertTrue("nothing plugged in", asked.isEmpty())
        rule.onNodeWithText("Microphone").performClick(); assertEquals(listOf(false), asked)
        rule.onNodeWithContentDescription("About JS8").performClick(); rule.onNodeWithText("VOX", substring = true).assertIsDisplayed()
    }

    @Test fun explainsBeforeTheFirstMessage() {
        phone.start(false); rule.setContent { Js8Content(phone, "K1ABC", null, FewWords, {}, {}) }
        rule.onNodeWithText("Send").assertIsNotEnabled(); rule.onNodeWithText("Ask report").assertIsNotEnabled()
        rule.onNodeWithText("Message").performTextInput("hello"); rule.onNodeWithText("Send · ", substring = true).performClick()
        assertNull("not before the warning", phone.sending); rule.onNodeWithText("Cancel").performClick(); assertNull(phone.sending)
        rule.onNodeWithText("CQ").performClick(); rule.onNodeWithText("Send").performClick()
        rule.waitForIdle(); assertEquals("K1ABC: CQ CQ CQ", phone.sending)
        rule.onNodeWithText("Stop sending").performClick(); assertNull(phone.sending); phone.stop()
    }

    @Test fun needsACallsignToSend() {
        phone.start(false); rule.setContent { Js8Content(phone, "", null, FewWords, {}, {}) }
        rule.onNodeWithText("add your callsign", substring = true).assertIsDisplayed(); rule.onNodeWithText("CQ").assertDoesNotExist(); phone.stop()
    }
}
