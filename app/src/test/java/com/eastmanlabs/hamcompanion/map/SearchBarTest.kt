package com.eastmanlabs.hamcompanion.map

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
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
class SearchBarTest {
    @get:Rule val compose = createComposeRule()

    @Test fun showsTheSearchStepsAndClears() {
        val did = mutableListOf<String>()
        compose.setContent { SearchBar("N0CALL", 0, 12, false, onOpen = { did += "open" }, onClear = { did += "clear" }) { did += "$it" } }
        compose.onNodeWithText("1 of 12").assertIsDisplayed()
        compose.onNodeWithText("N0CALL").performClick()
        compose.onNodeWithContentDescription("Next match").performClick(); compose.onNodeWithContentDescription("Previous match").performClick()
        compose.onNodeWithContentDescription("Clear search").performClick()
        assertEquals(listOf("open", "1", "-1", "clear"), did)
    }

    @Test fun boxCanBeClearedEvenWithoutMatches() {
        var cleared = 0
        compose.setContent { MatchStepperInside(-1, 0, false, { cleared++ }) {} }
        compose.onNodeWithContentDescription("Clear search").performClick(); assertEquals(1, cleared)
    }
}
