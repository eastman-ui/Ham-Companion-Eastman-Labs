package com.eastmanlabs.hamcompanion.station

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MyRepeatersScreenTest {
    @get:Rule val rule = createComposeRule()
    // Never closed: the screen is still up when the test ends and may be reloading its list. It only lives in memory.
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), StationDb::class.java).allowMainThreadQueries().build()
    private fun mine() = runBlocking { db.stations().mine() }

    @Test fun locationComesFromAPinOnTheMap() {
        rule.setContent { Column(Modifier.verticalScroll(rememberScrollState())) { MyRepeatersPage(StationRepository(db.stations()), { null }, {},
            pinMap = { _, _, tap -> androidx.compose.material3.TextButton(onClick = { tap(39.5 to -119.8) }) { androidx.compose.material3.Text("fake map") } }) } }
        rule.onNodeWithText("Type it in").performClick()
        rule.onNodeWithText("Output MHz (you listen)").performTextInput("146.880")
        rule.onNodeWithText("Latitude").assertDoesNotExist()
        rule.onNodeWithText("Pick on map").performScrollTo().performClick()
        rule.onNodeWithText("Use this spot").assertIsNotEnabled() // nothing pinned yet
        rule.onNodeWithText("fake map").performClick()
        rule.onNodeWithText("Use this spot").performClick()
        rule.onNodeWithText("Location 39.5, -119.8").assertExists()
        rule.onNodeWithText("Save").performScrollTo().performClick()
        rule.waitUntil(5000) { mine().isNotEmpty() }
        assertEquals(39.5 to -119.8, mine().single().let { it.lat to it.lon })
    }

    @Test fun typeInSaveEditAndRemove() {
        rule.setContent { Column(Modifier.verticalScroll(rememberScrollState())) { MyRepeatersPage(StationRepository(db.stations()), { 33.74 to -118.28 }, {}) } }
        rule.onNodeWithText("Type it in").performClick()
        rule.onNodeWithText("Save").performScrollTo().performClick()
        rule.onNodeWithText("Enter the output frequency in MHz, like 146.880").assertExists()
        rule.onNodeWithText("Callsign").performScrollTo().performTextInput("ni6bb")
        rule.onNodeWithText("Output MHz (you listen)").performTextInput("146.880")
        rule.onNodeWithText("-0.6").assertExists() // usual offset suggested
        rule.onNodeWithText("Tone to send").performTextInput("88.5")
        rule.onNodeWithText("Middle of map").performScrollTo().performClick()
        rule.onNodeWithText("Save").performScrollTo().performClick()
        rule.waitUntil(5000) { mine().isNotEmpty() }
        val s = mine().single()
        assertEquals("NI6BB", s.callsign); assertEquals(146.28, s.inputMhz, 1e-9); assertEquals(Tone.Ctcss(88.5), s.txTone); assertEquals(33.74, s.lat, 1e-9)

        rule.waitForIdle()
        rule.onNodeWithText("NI6BB · 146.880 MHz").performScrollTo().assertIsDisplayed().performClick()
        rule.onNodeWithText("Remove this repeater").performScrollTo().performClick()
        rule.waitUntil(5000) { mine().isEmpty() }
    }
}
