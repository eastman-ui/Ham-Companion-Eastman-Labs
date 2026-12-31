package com.eastmanlabs.hamcompanion.map

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.eastmanlabs.hamcompanion.station.APRS_KINDS
import com.eastmanlabs.hamcompanion.station.AVAILABLE_KINDS
import com.eastmanlabs.hamcompanion.station.Band
import com.eastmanlabs.hamcompanion.station.StationKind
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FilterMenuTest {
    @get:Rule val compose = createComposeRule()

    @Test fun checkboxesToggleTypesAndBandsAndMenuStaysOpen() {
        var kinds by mutableStateOf(AVAILABLE_KINDS - StationKind.Airport)
        var bands by mutableStateOf(Band.entries.toSet())
        compose.setContent {
            FilterMenuButton(AVAILABLE_KINDS, kinds, bands, onKinds = { kinds = it }, onBand = { b -> bands = if (b in bands) bands - b else bands + b })
        }
        compose.onNodeWithContentDescription("Map filters").performClick()
        compose.onNodeWithText("Airports").assertIsOff().performClick()
        compose.onNodeWithText("Airports").assertIsOn() // still open after a tick
        assert(StationKind.Airport in kinds)
        compose.onNodeWithText("APRS").performClick()
        assertEquals(emptySet<StationKind>(), kinds.intersect(APRS_KINDS))
        compose.onNodeWithText("70 cm").performScrollTo().performClick()
        assert(Band.SeventyCm !in bands)
    }

    @Test fun radarIsSwitchedFromTheMenu() {
        var on by mutableStateOf(false)
        compose.setContent { FilterMenuButton(AVAILABLE_KINDS, AVAILABLE_KINDS, Band.entries.toSet(), {}, {}, radar = on, onRadar = { on = !on }) }
        compose.onNodeWithContentDescription("Map filters").performClick()
        compose.onNodeWithText("Weather radar").performScrollTo().assertIsOff().performClick()
        compose.onNodeWithText("Weather radar").assertIsOn()
    }

    @Test fun favoritesOnlyHidesTheFiltersThatDontApply() {
        var on by mutableStateOf(false)
        compose.setContent { FilterMenuButton(AVAILABLE_KINDS, AVAILABLE_KINDS, Band.entries.toSet(), {}, {}, favorites = on, onFavorites = { on = !on }) }
        compose.onNodeWithContentDescription("Map filters").performClick()
        compose.onNodeWithText("Airports").assertExists()
        compose.onNodeWithText("Favorites only").assertIsOff().performClick()
        compose.onNodeWithText("Favorites only").assertIsOn()
        compose.onNodeWithText("Airports").assertDoesNotExist()
    }

    @Test fun allStationsAtOnce() {
        var kinds by mutableStateOf(AVAILABLE_KINDS - StationKind.Airport)
        compose.setContent { FilterMenuButton(AVAILABLE_KINDS, kinds, Band.entries.toSet(), { kinds = it }, {}) }
        compose.onNodeWithContentDescription("Map filters").performClick()
        compose.onNodeWithText("Show all").performClick(); assertEquals(AVAILABLE_KINDS, kinds)
        compose.onNodeWithText("Hide all").performClick(); assertEquals(emptySet<StationKind>(), kinds)
    }
}
