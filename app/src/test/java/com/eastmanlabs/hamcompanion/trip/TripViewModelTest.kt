package com.eastmanlabs.hamcompanion.trip

import com.eastmanlabs.hamcompanion.map.FakeStations
import com.eastmanlabs.hamcompanion.station.rpt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class TripViewModelTest {
    @get:Rule val tmp = TemporaryFolder()
    private val dispatcher = StandardTestDispatcher().also { Dispatchers.setMain(it) }
    @After fun tearDown() = Dispatchers.resetMain()

    private val home = LatLon(33.74, -118.29)
    private val north = Place("North Town", 34.74, -118.29)
    private val q = FakeStations(listOf(rpt("ONE", 146.88, lat = 33.9), rpt("TWO", 147.06, lat = 34.5), rpt("OFF", 146.94, lat = 34.2, lon = -117.5)))

    private fun vm(route: suspend (LatLon, LatLon) -> Route) =
        TripViewModel(q, TripStore(tmp.root), search = { listOf(north) }, route = route, here = { home }, io = dispatcher)

    @Test fun planFindsRepeatersInDrivingOrderAndSaves() = runTest(dispatcher) {
        val v = vm { a, b -> Route(listOf(a, b), 69.0, routed = true) }
        v.query.value = "north"; v.search(); advanceUntilIdle()
        assertEquals(listOf(north), v.places.value)
        v.choose(north); advanceUntilIdle()
        assertEquals(listOf("ONE", "TWO"), v.picks.value.map { it.station.callsign })
        assertEquals(listOf("To North Town"), v.saved.value.map { it.name })
    }

    @Test fun noInternetUsesStraightLine() = runTest(dispatcher) {
        val v = vm { _, _ -> throw IOException("offline") }
        v.choose(north); advanceUntilIdle()
        assertTrue(!v.trip.value!!.route.routed)
        assertEquals(2, v.picks.value.size)
        assertEquals("No route from the internet — using a straight line.", v.message.value)
    }

    @Test fun savedTripOpensWithoutNetwork() = runTest(dispatcher) {
        vm { a, b -> Route(listOf(a, b), 69.0, routed = true) }.also { it.choose(north); advanceUntilIdle() }
        val v = vm { _, _ -> error("no network calls") }
        advanceUntilIdle()
        v.open(v.saved.value.single()); advanceUntilIdle()
        assertEquals(listOf("ONE", "TWO"), v.picks.value.map { it.station.callsign })
    }
}
