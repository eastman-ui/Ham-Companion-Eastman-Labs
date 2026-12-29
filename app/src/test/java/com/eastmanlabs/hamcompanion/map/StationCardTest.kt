package com.eastmanlabs.hamcompanion.map

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.eastmanlabs.hamcompanion.geo.Nearby
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.rpt
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class StationCardTest {
    @get:Rule val rule = createComposeRule()

    @Test fun buttonsStayInViewUnderLongNotes() {
        val done = mutableListOf<String>()
        val s = rpt("W1XYZ", 146.94).copy(notes = "Linked. ".repeat(300))
        rule.setContent { Box(Modifier.height(300.dp)) { StationCard(Nearby(s, 3.0, "N"), emptyList(), { _, _ -> }, { done += "add" }, { done += "sight" }, { done += "coverage" }) } }
        listOf("+ Radio", "Line of sight", "Coverage").forEach { rule.onNodeWithText(it).assertIsDisplayed().performClick() }
        assertEquals(listOf("add", "sight", "coverage"), done)
    }

    @Test fun othersAtTheSameSpotCanBeOpened() {
        val opened = mutableListOf<String>()
        val s = rpt("K6CHE", 1286.3)
        val others = listOf(224.5, 449.78, 927.1, 1282.6).map { rpt("K6CHE", it) }
        rule.setContent { StationCard(Nearby(s, 3.0, "N"), emptyList(), { _, _ -> }, {}, {}, {}, others) { opened += freqLabel(it.outputMhz) } }
        rule.onNodeWithText("449.780 MHz").performClick()
        rule.onNodeWithText("1282.600 MHz").assertDoesNotExist()
        rule.onNodeWithText("Show all 4").performClick()
        rule.onNodeWithText("1282.600 MHz").performClick()
        assertEquals(listOf("449.780 MHz", "1282.600 MHz"), opened)
    }

    @Test fun heardStationOffersMessages() {
        val sent = mutableListOf<String>()
        val s = rpt("W1XYZ-9", 144.39).copy(kind = StationKind.AprsHeard)
        rule.setContent { StationCard(Nearby(s, 3.0, "N"), emptyList(), { via, call -> sent += "$via $call" }, {}, {}, {}) }
        rule.onNodeWithText("APRS message").performClick(); rule.onNodeWithText("Winlink email").performClick()
        rule.onNodeWithText("+ Radio").assertDoesNotExist()
        assertEquals(listOf("aprs W1XYZ-9", "winlink W1XYZ-9"), sent)
    }
}
