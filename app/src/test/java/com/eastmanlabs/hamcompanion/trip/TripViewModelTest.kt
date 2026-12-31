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

    private fun vm(route: suspend (List<LatLon>) -> Route) =
        TripViewModel(q, TripStore(tmp.root), search = { listOf(north) }, route = route, here = { home }, io = dispatcher)

    @Test fun planFindsRepeatersInDrivingOrderAndSaves() = runTest(dispatcher) {
        val v = vm { Route(it, 69.0, routed = true) }
        v.query.value = "north"; v.search(); advanceUntilIdle()
        assertEquals(listOf(north), v.places.value)
        v.choose(north); advanceUntilIdle()
        assertEquals(listOf("ONE", "TWO"), v.picks.value.map { it.station.callsign })
        assertEquals(listOf("To North Town"), v.saved.value.map { it.name })
    }

    @Test fun stopsCanBeAddedMovedAndRemoved() = runTest(dispatcher) {
        val asked = mutableListOf<List<LatLon>>()
        val v = vm { asked += it; Route(it, 69.0, routed = true) }
        val east = Place("East Town", 34.2, -117.5)
        v.choose(north); advanceUntilIdle(); v.addStop(east); advanceUntilIdle()
        assertEquals("To East Town via North Town", v.trip.value!!.name)
        assertEquals(listOf(home, LatLon(34.74, -118.29), LatLon(34.2, -117.5)), asked.last())
        assertEquals(setOf("ONE", "TWO", "OFF"), v.picks.value.map { it.station.callsign }.toSet())
        v.moveStopUp(1); advanceUntilIdle()
        assertEquals(listOf(east, north), v.trip.value!!.stops)
        v.removeStop(0); advanceUntilIdle()
        assertEquals(listOf("To North Town"), v.saved.value.map { it.name }) // the changed trip replaces the old one
        v.removeStop(0); advanceUntilIdle()
        assertEquals(1, v.trip.value!!.stops.size) // the last one stays
    }

    @Test fun changingStopsWithNoInternetKeepsTheTrip() = runTest(dispatcher) {
        var online = true
        val v = vm { if (!online) throw IOException("offline"); Route(it, 69.0, routed = true) }
        v.choose(north); advanceUntilIdle(); val before = v.trip.value
        online = false; v.addStop(Place("East Town", 34.2, -117.5)); advanceUntilIdle()
        assertEquals(before, v.trip.value)
        assertEquals("Couldn't change the stops (offline). This needs internet.", v.message.value)
        assertEquals(null, v.busy.value)
    }

    @Test fun noInternetUsesStraightLine() = runTest(dispatcher) {
        val v = vm { throw IOException("offline") }
        v.choose(north); advanceUntilIdle()
        assertTrue(!v.trip.value!!.route.routed)
        assertEquals(2, v.picks.value.size)
        assertEquals("No route from the internet — using a straight line.", v.message.value)
    }

    @Test fun savedTripOpensWithoutNetwork() = runTest(dispatcher) {
        vm { Route(it, 69.0, routed = true) }.also { it.choose(north); advanceUntilIdle() }
        val v = vm { error("no network calls") }
        advanceUntilIdle()
        v.open(v.saved.value.single()); advanceUntilIdle()
        assertEquals(listOf("ONE", "TWO"), v.picks.value.map { it.station.callsign })
    }
}
