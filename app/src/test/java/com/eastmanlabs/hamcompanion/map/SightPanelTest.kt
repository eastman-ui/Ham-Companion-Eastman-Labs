package com.eastmanlabs.hamcompanion.map

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.performTextReplacement
import com.eastmanlabs.hamcompanion.geo.GroundPath
import com.eastmanlabs.hamcompanion.geo.GroundPoint
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.rpt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SightPanelTest {
    @get:Rule val compose = createComposeRule()
    private val ni6bb = rpt("NI6BB", 146.88, lat = 33.74)
    private val hill = GroundPath((0..200).map { GroundPoint(it * 100.0, 33.7, -118.3, if (it == 80) 500.0 else 0.0) })

    @Test fun showsVerdictAndPassesNewHeights() {
        var mine = 5; var theirs = 30; var back = false
        compose.setContent { Column(Modifier.verticalScroll(rememberScrollState())) { SightPanel(SightView(ni6bb, hill), hill.sight(2.0, 9.0, 146.88), 5, 30, { mine = it }, { theirs = it }, { back = true }) } } // scrolls, like the card on the map
        compose.onNodeWithText("Blocked by terrain").assertIsDisplayed()
        compose.onNodeWithText("Touch the side view to read a spot").assertExists()
        compose.onNodeWithContentDescription("Side view", substring = true).performScrollTo().performClick() // the middle of the path
        compose.onNodeWithText("6.2 mi:", substring = true).assertExists()
        compose.onNodeWithText("Their antenna (ft)").performTextReplacement("120")
        compose.onNodeWithText("Your antenna (ft)").performTextReplacement("0") // not a usable height: keep the last one
        assertEquals(120, theirs); assertEquals(5, mine)
        compose.onNodeWithText("Back to station").performScrollTo().performClick()
        assertTrue(back)
    }

    @Test fun showsLoadingThenError() {
        compose.setContent { SightPanel(SightView(ni6bb, error = "No internet"), null, 5, 30, {}, {}, {}) }
        compose.onNodeWithText("No internet").assertIsDisplayed()
    }

    @Test fun heightsAreRememberedPerStation() {
        val h = SightHeights(RuntimeEnvironment.getApplication().getSharedPreferences("t", 0))
        val other = rpt("K6CHE", 449.78, lat = 33.9)
        h.set(ni6bb, 120)
        assertEquals(120, h.of(ni6bb)); assertEquals(30, h.of(other))
        assertEquals(6, h.of(rpt("W6ABC-9", 144.39, kind = StationKind.AprsHeard)))
    }

    @Test fun hfStationsHaveNoLineOfSight() {
        assertTrue(canCheckSight(ni6bb)); assertFalse(canCheckSight(rpt("K6HF", 7.1)))
    }
}
