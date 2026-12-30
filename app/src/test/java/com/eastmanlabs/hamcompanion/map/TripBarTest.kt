package com.eastmanlabs.hamcompanion.map

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.eastmanlabs.hamcompanion.station.rpt
import com.eastmanlabs.hamcompanion.trip.LatLon
import com.eastmanlabs.hamcompanion.trip.Route
import com.eastmanlabs.hamcompanion.trip.Trip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TripBarTest {
    @get:Rule val compose = createComposeRule()

    @Test fun saysWhichTripOpensItAndClearsIt() {
        val vm = MapViewModel(FakeStations(emptyList()), emptySet()); var opened = 0
        val a = LatLon(39.74, -104.99); val b = LatLon(39.06, -108.55)
        vm.showTrip(Trip("To Grand Junction", a, "Grand Junction, Colorado", b, Route(listOf(a, b), 243.0, true)), listOf(rpt("N0CALL", 146.94)))
        compose.setContent { val t by vm.trip.collectAsState(); t?.let { TripBar(it, onOpen = { opened++ }, onClear = vm::clearTrip) } }
        compose.onNodeWithText("243 mi by road · 1 repeater").assertIsDisplayed()
        compose.onNodeWithText("Trip to Grand Junction").performClick(); assertEquals(1, opened)
        compose.onNodeWithContentDescription("Clear trip from the map").performClick(); compose.waitForIdle()
        assertNull(vm.trip.value); compose.onNodeWithText("Trip to Grand Junction").assertDoesNotExist(); assertEquals(1, opened)
    }
}
