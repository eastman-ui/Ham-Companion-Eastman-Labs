package com.eastmanlabs.hamcompanion.js8

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
        override fun listen(source: Js8Source, hz: Long, stop: () -> Boolean, got: (FloatArray, Int) -> Unit) { while (!stop()) Thread.sleep(5) }
        override fun play(source: Js8Source, sound: FloatArray, stop: () -> Boolean) = Unit
    }
    private val phone = Js8Phone({ FewWords }, quiet)

    @Test fun startsOnlyWhenAsked() {
        val asked = ArrayList<Js8Source>()
        rule.setContent { Js8Content(phone, "K1ABC", null, FewWords, {}, { s, _ -> asked += s }) }
        rule.onNodeWithText("Experimental").assertIsDisplayed(); rule.onNodeWithText(JS8_UNTESTED, substring = true).assertIsDisplayed()
        rule.onNodeWithText("USB sound").performClick(); assertTrue("nothing plugged in", asked.isEmpty())
        rule.onNodeWithText("Microphone").performClick(); assertEquals(listOf(Js8Source.Microphone), asked)
        rule.onNodeWithContentDescription("About JS8").performClick(); rule.onNodeWithText("VOX", substring = true).assertIsDisplayed()
    }

    @Test fun explainsBeforeTheFirstMessage() {
        phone.start(Js8Source.Microphone); rule.setContent { Js8Content(phone, "K1ABC", null, FewWords, {}, { _, _ -> }) }
        rule.onNodeWithText("Send").assertIsNotEnabled(); rule.onNodeWithText("Ask report").assertIsNotEnabled()
        rule.onNodeWithText("Message").performTextInput("hello"); rule.onNodeWithText("Send · ", substring = true).performClick()
        assertNull("not before the warning", phone.sending); rule.onNodeWithText("Cancel").performClick(); assertNull(phone.sending)
        rule.onNodeWithText("CQ").performClick(); rule.onNodeWithText("Send").performClick()
        rule.waitForIdle(); assertEquals("K1ABC: CQ CQ CQ", phone.sending)
        rule.onNodeWithText("Stop sending").performClick(); assertNull(phone.sending); phone.stop()
    }

    @Test fun trusdxNeedsItsCableAndABandAndWarnsFirst() {
        val plugged = object : Js8Sound by quiet { override fun trusdxPlugged() = true }
        val radio = Js8Phone({ FewWords }, plugged); val asked = ArrayList<Pair<Js8Source, Long>>()
        val shown = androidx.compose.runtime.mutableStateOf(phone)
        rule.setContent { androidx.compose.runtime.key(shown.value) { Js8Content(shown.value, "K1ABC", null, FewWords, {}, { s, hz -> asked += s to hz; radio.start(s, hz) }) } }
        rule.onNodeWithText("(tr)uSDX").performClick(); assertTrue("not plugged in", asked.isEmpty())
        shown.value = radio; rule.onNodeWithText("Tap to listen on 7.078 MHz").assertExists()
        rule.onNodeWithText("20").performScrollTo().performClick(); rule.onNodeWithText("(tr)uSDX").performScrollTo().performClick()
        assertEquals(listOf(Js8Source.Trusdx to 14_078_000L), asked); rule.onNodeWithText("(tr)uSDX on 14.078 MHz, upper sideband").assertIsDisplayed()
        rule.onNodeWithText("CQ").performClick(); rule.onNodeWithText("power switch", substring = true).assertIsDisplayed(); assertNull(radio.sending); radio.stop()
    }

    @Test fun needsACallsignToSend() {
        phone.start(Js8Source.Microphone); rule.setContent { Js8Content(phone, "", null, FewWords, {}, { _, _ -> }) }
        rule.onNodeWithText("add your callsign", substring = true).assertIsDisplayed(); rule.onNodeWithText("CQ").assertDoesNotExist(); phone.stop()
    }
}
