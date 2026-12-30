package com.eastmanlabs.hamcompanion.map

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import com.eastmanlabs.hamcompanion.drone.Drone
import com.eastmanlabs.hamcompanion.drone.DroneId
import com.eastmanlabs.hamcompanion.drone.DronePilot
import com.eastmanlabs.hamcompanion.drone.DroneSpot
import com.eastmanlabs.hamcompanion.station.AVAILABLE_KINDS
import com.eastmanlabs.hamcompanion.station.Band
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class DronesTest {
    @get:Rule val rule = createComposeRule()
    private val spot = DroneSpot(39.75, -104.99, 2, 1672.5, 61.0, false, 12.25, -1.5, 215)
    private val drone = Drone("X1", DroneId("X1", true, 2), spot, "Roof survey", DronePilot(39.74, -104.99, true), 95_000, emptyList())

    @Test fun cardSaysWhatItDoes() {
        assertEquals("Multirotor or helicopter · \u201CRoof survey\u201D", droneAbout(drone))
        assertEquals(listOf(Reading("Height", "200 ft", "descending"), Reading("Speed", "27 mph", "heading SW"), Reading("From you", "0.7 mi", "to the N")), droneReadings(drone, 39.74 to -104.99))
        assertEquals(Reading("From you", "360 ft", "to the N"), droneReadings(drone, 39.749 to -104.99).last())
        assertEquals(listOf(Reading("Height", "Landed")), droneReadings(drone.copy(spot = spot.copy(status = 1, speed = 0.0)), null))
        assertEquals(listOf(Reading("Altitude", "5,487 ft", "above sea level"), Reading("Speed", "Hovering")), droneReadings(drone.copy(spot = spot.copy(height = null, climb = 0.0, speed = 0.0)), null))
        assertEquals("Emergency", droneAlert(drone.copy(spot = spot.copy(status = 3)))); assertEquals(null, droneAlert(drone)); assertEquals(52, droneBitmap(true, HamColors.onMap, Density(2f)).width)
    }

    @Test fun cardShowsPilotAndAge() {
        rule.setContent { DroneCard(drone, 39.74 to -104.97, 100_000) }
        rule.onNodeWithText("Pilot 1.1 mi W of you").assertIsDisplayed(); rule.onNodeWithText("5 s ago").assertIsDisplayed(); rule.onNodeWithText("200 ft", substring = true).assertIsDisplayed()
    }

    @Test fun saysWhatItNeeds() {
        assertEquals("Turn on Bluetooth and Wi-Fi" to true, droneStatus(0, true, false, false)); assertEquals("Listening for drones…" to false, droneStatus(0, true, true, false))
        assertEquals("1 drone heard" to false, droneStatus(1, true, true, true)); assertTrue(droneStatus(3, false, true, true).second)
    }

    @Test fun barIsMarkedExperimental() {
        rule.setContent { DronesBar(DroneState()) }
        rule.onNodeWithText("Bluetooth + Wi-Fi · experimental").assertIsDisplayed()
        rule.onNodeWithContentDescription("About Drones").performClick(); rule.onNodeWithText(DRONES_UNTESTED, substring = true).assertIsDisplayed()
    }

    @Test fun switchedFromTheMenu() {
        var on = false
        rule.setContent { FilterMenuButton(AVAILABLE_KINDS, AVAILABLE_KINDS, Band.entries.toSet(), {}, {}, drones = on, onDrones = { on = true }) }
        rule.onNodeWithContentDescription("Map filters").performClick(); rule.onNodeWithText("Drones").performScrollTo().performClick(); assertTrue(on)
    }
}
