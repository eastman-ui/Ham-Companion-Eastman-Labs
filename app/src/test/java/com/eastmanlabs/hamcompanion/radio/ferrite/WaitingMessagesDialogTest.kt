package com.eastmanlabs.hamcompanion.radio.ferrite

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WaitingMessagesDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test fun showsTheMessageAndEachChoice() {
        val got = mutableListOf<WaitingChoice>()
        var list by mutableStateOf(listOf(WaitingMessage("W6CX", "TEST")))
        compose.setContent { WaitingMessagesDialog(list) { got += it } }
        compose.onNodeWithText("To W6CX: TEST").assertIsDisplayed()
        listOf("Stop sending", "Continue anyway", "Cancel").forEach { compose.onNodeWithText(it).performClick() }
        assertEquals(listOf(WaitingChoice.Stop, WaitingChoice.Continue, WaitingChoice.Cancel), got)
        list = emptyList() // the check failed: nothing known to stop
        compose.onNodeWithText("Couldn't check for waiting messages").assertIsDisplayed()
        compose.onNodeWithText("Stop sending").assertDoesNotExist()
    }
}
