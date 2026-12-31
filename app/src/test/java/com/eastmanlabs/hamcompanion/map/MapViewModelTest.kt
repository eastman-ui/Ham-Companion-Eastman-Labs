package com.eastmanlabs.hamcompanion.map

import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.StationQueries
import com.eastmanlabs.hamcompanion.station.rpt
import com.eastmanlabs.hamcompanion.station.favoriteKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Assert.assertFalse
import org.junit.Test
import java.time.LocalDate

class FakeStations(var all: List<Station>) : StationQueries {
    override suspend fun inBox(south: Double, west: Double, north: Double, east: Double, kinds: Set<StationKind>, centerLat: Double, centerLon: Double, limit: Int) =
        all.filter { it.lat in south..north && it.lon in west..east && it.kind in kinds }.take(limit)
    override suspend fun search(q: String, kinds: Set<StationKind>, centerLat: Double, centerLon: Double, limit: Int) = all.filter {
        it.kind in kinds && (it.callsign.orEmpty().startsWith(q, true) || it.city.orEmpty().contains(q, true) || "%.4f".format(it.outputMhz).startsWith(q))
    }.let { com.eastmanlabs.hamcompanion.station.SearchHits(it.take(limit), it.size > limit) }
    override suspend fun favorites(keys: Set<String>) = all.filter { it.favoriteKey in keys }
    override suspend fun asOfBySource() = all.groupBy { it.source }.mapValues { (_, v) -> v.maxOf { it.asOf } }
}

@OptIn(ExperimentalCoroutinesApi::class)
class MapViewModelTest {
    private val ni6bb = rpt("NI6BB", 146.88, lat = 33.74)
    private val k6che = rpt("K6CHE", 449.78, lat = 33.9)
    private val gmrs = rpt("WRAB123", 462.675, kind = StationKind.Gmrs, lat = 33.75)
    private val all = StationKind.entries.toSet()

    @Before fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun reset() = Dispatchers.resetMain()

    private fun vm(vararg s: Station, kinds: Set<StationKind> = all) =
        MapViewModel(FakeStations(s.toList()), kinds).apply { onCameraMoved(33.0, -119.0, 34.5, -117.5) }

    @Test fun noLocationStillListsStations() {
        val st = vm(ni6bb, k6che).state.value
        assertEquals(2, st.nearby.size)
        st.nearby.forEach { assertNull(it.miles) }
    }
    /** The map library throws for a latitude past 90, or a north below the south. */
    @Test fun aBalloonAnywhereGivesAnAreaTheMapCanShow() = kotlinx.coroutines.runBlocking {
        suspend fun area(lat: Double, lon: Double, toLat: Double, toLon: Double): MapArea {
            val b = Balloon(1, com.eastmanlabs.hamcompanion.sdr.BalloonFix("RS41", "X0000001", lat, lon, 1000.0, null, null, null), 0, 0, 1, listOf(lat to lon), 1000.0, landing = Landing(toLat, toLon, 0, emptyList()))
            return vm().apply { show(b) }.camera.first()
        }
        for ((at, to) in listOf((-17.8 to 179.8) to (-17.6 to -179.9), (-17.6 to -179.9) to (-17.8 to 179.8))) {
            val a = area(at.first, at.second, to.first, to.second)
            assertTrue("$a is a small area", a.north - a.south < 2 && a.east - a.west < 1)
            assertTrue("$a holds both", at.second in a.west..a.east && listOf(to.second - 360, to.second, to.second + 360).any { it in a.west..a.east })
        }
        for (lat in listOf(-90.0, -84.9, 84.9, 90.0)) area(lat, 0.0, lat, 170.0).let { assertTrue("$it", it.south >= -90 && it.north <= 90 && it.south <= it.north) }
        area(39.7, -104.9, 39.9, -103.5).let { assertEquals(-105.05, it.west, 1e-6); assertEquals(-103.35, it.east, 1e-6); assertEquals(37.788, it.south, 1e-6); assertEquals(40.804, it.north, 1e-6) }
    }
    @Test fun locationSortsByDistance() {
        val v = vm(k6che, ni6bb); v.onLocation(33.7501, -118.2803)
        assertEquals(listOf("NI6BB", "K6CHE"), v.state.value.nearby.map { it.station.callsign })
        assertNotNull(v.state.value.nearby[0].miles)
    }
    @Test fun findsStationsSharingASpot() {
        val low = rpt("K6CHE", 449.78, lat = 33.8); val high = rpt("K6CHE", 1286.3, lat = 33.8)
        val st = vm(high, low, ni6bb).state.value
        assertEquals(listOf(449.78), st.sharingSpot(high).map { it.outputMhz })
        assertEquals(listOf(1286.3), st.sharingSpot(low).map { it.outputMhz })
        assertTrue(st.sharingSpot(ni6bb).isEmpty())
    }
    @Test fun hiddenBandsAreNotOfferedAtTheSameSpot() {
        val low = rpt("K6CHE", 449.78, lat = 33.8); val high = rpt("K6CHE", 1286.3, lat = 33.8)
        val v = vm(high, low); v.toggleBand(com.eastmanlabs.hamcompanion.station.bandOf(1286.3))
        assertTrue(v.state.value.sharingSpot(low).isEmpty())
    }
    @Test fun toggleRemovesKind() {
        val v = vm(ni6bb, gmrs); v.toggle(StationKind.Repeater)
        assertEquals(listOf("WRAB123"), v.state.value.nearby.map { it.station.callsign })
    }
    @Test fun filtersStartAsAvailableKinds() =
        assertEquals(setOf(StationKind.Repeater, StationKind.Gmrs), vm(ni6bb, kinds = setOf(StationKind.Repeater, StationKind.Gmrs)).state.value.filters)
    @Test fun noDataReason() = assertEquals("No station data yet — refresh station data in Settings", vm().state.value.emptyReason)
    @Test fun emptyAreaReason() {
        val v = MapViewModel(FakeStations(listOf(ni6bb)), all).apply { onCameraMoved(40.0, -90.0, 41.0, -89.0) }
        assertEquals("No stations here — zoom out or change filters", v.state.value.emptyReason)
    }
    @Test fun queryFiltersFrequency() {
        val v = vm(ni6bb, k6che); v.onQuery("146.88")
        assertEquals(listOf("NI6BB"), v.state.value.nearby.map { it.station.callsign })
    }
    @Test fun queryRespectsFilters() {
        val v = vm(ni6bb, gmrs); v.toggle(StationKind.Gmrs); v.onQuery("W")
        assertTrue(v.state.value.nearby.isEmpty())
    }
    @Test fun clearingQueryReturnsToArea() {
        val v = vm(ni6bb, k6che); v.onQuery("146.88"); v.onQuery("")
        assertEquals(2, v.state.value.nearby.size)
    }
    @Test fun asOfShown() = assertEquals(mapOf("test" to LocalDate.of(2026, 12, 20)), vm(ni6bb).state.value.asOf)

    private fun heard(call: String, digi: Boolean = false) =
        com.eastmanlabs.hamcompanion.aprs.HeardStation(call, "/>", 33.8, -118.2, "hi", null, true, digi, false, 0L)

    @Test fun aprsChipShowsHeardStations() {
        val v = MapViewModel(FakeStations(listOf(ni6bb)), all, heard = { _, _, _, _ -> listOf(heard("W6ABC-9"), heard("KJ6XYZ")) })
            .apply { onCameraMoved(33.0, -119.0, 34.5, -117.5) }
        assertEquals(2, v.state.value.nearby.count { it.station.kind == StationKind.AprsHeard })
        listOf(StationKind.AprsHeard, StationKind.AprsDigi, StationKind.AprsIgate).forEach(v::toggle)
        assertEquals(0, v.state.value.nearby.count { it.station.kind == StationKind.AprsHeard })
    }

    @Test fun heardDigiKeepsKind() {
        val v = MapViewModel(FakeStations(emptyList()), all, heard = { _, _, _, _ -> listOf(heard("N6PV-10", digi = true)) })
            .apply { onCameraMoved(33.0, -119.0, 34.5, -117.5) }
        assertEquals(StationKind.AprsDigi, v.state.value.nearby.single().station.kind)
        assertEquals(144.39, v.state.value.nearby.single().station.outputMhz, 1e-9)
    }

    /** Review finding: new heard stations must appear without panning the map. */
    @Test fun heardStationsUpdateWithoutCameraMove() {
        var list = emptyList<com.eastmanlabs.hamcompanion.aprs.HeardStation>()
        val changes = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val v = MapViewModel(FakeStations(emptyList()), all, heard = { _, _, _, _ -> list }, heardChanges = changes, heardDebounceMs = 0)
            .apply { onCameraMoved(33.0, -119.0, 34.5, -117.5) }
        assertEquals(0, v.state.value.nearby.size)
        list = listOf(heard("W6ABC-9")); changes.tryEmit(Unit)
        assertEquals(1, v.state.value.nearby.size)
    }

    /** Auto-zoom: the smallest box around the user that holds enough stations. */
    @Test fun fitsAreaToNearestStations() {
        val near = rpt("N1", 146.0, lat = 33.03)           // ~0.03 deg away
        val mid = rpt("N2", 147.0, lat = 33.4)             // 0.4 deg
        val far = rpt("N3", 145.0, lat = 35.5)             // 2.5 deg
        val v = MapViewModel(FakeStations(listOf(near, mid, far)), all)
        val box = kotlinx.coroutines.runBlocking { v.areaWith(33.0, -118.0, want = 2) }
        assertTrue(33.4 in box.south..box.north)
        assertTrue(35.5 !in box.south..box.north)
        assertTrue(box.north - box.south < 2.0)
        // Nothing nearby at all: fall back to the widest box rather than failing.
        val empty = kotlinx.coroutines.runBlocking { MapViewModel(FakeStations(listOf(rpt("FAR", 146.0, lat = 60.0))), all).areaWith(33.0, -118.0, want = 2) }
        assertTrue(empty.north - empty.south >= 4.0)
    }

    /** A built-in digipeater that has also been heard live shows once (the live one). */
    @Test fun builtInAprsHiddenWhenHeardLive() {
        val seeded = rpt("N6PV-10", 144.39, kind = StationKind.AprsDigi, lat = 33.8).copy(id = "aprsis:N6PV-10", source = "aprs-is")
        val other = rpt("W6DIG", 144.39, kind = StationKind.AprsDigi, lat = 33.81).copy(id = "aprsis:W6DIG", source = "aprs-is")
        val v = MapViewModel(FakeStations(listOf(seeded, other)), all, heard = { _, _, _, _ -> listOf(heard("N6PV-10", digi = true)) })
            .apply { onCameraMoved(33.0, -119.0, 34.5, -117.5) }
        val ids = v.state.value.nearby.map { it.station.id }.sorted()
        assertEquals(listOf("aprs:N6PV-10", "aprsis:W6DIG"), ids)
    }
    @Test fun focusFramesMeAndStationWithLine() = kotlinx.coroutines.test.runTest {
        val v = vm(ni6bb); v.onLocation(33.74, -118.29)
        v.camera.first() // first-fix zoom
        val target = rpt("W6ABC-9", 144.39, lat = 34.0, lon = -118.0, kind = StationKind.AprsHeard)
        v.focus(target)
        val a = v.camera.first()
        assertTrue(a.south < 33.74 && a.north > 34.0 && a.west < -118.29 && a.east > -118.0)
        assertEquals(target.id, v.selectedId.value)
        assertEquals(target, v.focused.value)
        val line = v.focusLine.value!!
        assertEquals((33.74 to -118.29) to (34.0 to -118.0), line.from to line.to)
        assertTrue(line.label, Regex("^2[0-9]\\.[0-9] mi NE$").matches(line.label))
        v.clearFocus()
        assertEquals(null, v.focusLine.value)
    }
    @Test fun focusFromAnotherTabIsNotOverriddenByFirstFix() = kotlinx.coroutines.test.runTest {
        val v = vm(ni6bb)
        assertTrue(!v.hasCameraTarget)
        v.focus(rpt("W6ABC-9", 144.39, lat = 34.0, lon = -118.0, kind = StationKind.AprsHeard))
        assertTrue(v.hasCameraTarget) // MapScreen must not jump to the last known location
        v.onLocation(33.74, -118.29)   // first GPS fix after the tab opens
        val a = v.camera.first()
        assertEquals(34.0, (a.north + a.south) / 2, 0.2) // still framed on the station, not re-zoomed to me
        assertEquals(null, kotlinx.coroutines.withTimeoutOrNull(100) { v.camera.first() })
    }
    @Test fun firstFixBeforeStationDataShowsALocalArea() = kotlinx.coroutines.test.runTest {
        val a = vm().areaWith(39.0, -98.0)
        assertEquals(0.5, a.north - a.south, 1e-9) // not the widest box, 8 degrees
    }
    @Test fun reopeningMapStartsWhereYouLeftIt() {
        val v = vm(ni6bb)
        assertEquals(null, v.startCamera())                       // nothing known: map uses its default
        v.onLocation(41.70, -83.80)
        assertEquals(Triple(41.70, -83.80, 11.0), v.startCamera()) // first open after a fix: your location
        v.onCameraIdle(41.5, -83.6, 9.0)
        assertEquals(Triple(41.5, -83.6, 9.0), v.startCamera())    // coming back from another tab: last view
    }

    @Test fun bandChipsFilterEveryKind() {
        val w6x = rpt("W6X", 223.94, lat = 33.8)
        val v = vm(ni6bb, k6che, w6x, gmrs)
        assertEquals(setOf("NI6BB", "K6CHE", "W6X", "WRAB123"), v.state.value.nearby.map { it.station.callsign }.toSet())
        v.toggleBand(com.eastmanlabs.hamcompanion.station.Band.TwoMeter); v.toggleBand(com.eastmanlabs.hamcompanion.station.Band.SeventyCm)
        assertEquals(setOf("W6X", "WRAB123"), v.state.value.nearby.map { it.station.callsign }.toSet())
    }

    @Test fun airportsOfferedButOffAtStart() {
        assertTrue(StationKind.Airport in com.eastmanlabs.hamcompanion.station.AVAILABLE_KINDS)
        val v = MapViewModel(FakeStations(emptyList()), com.eastmanlabs.hamcompanion.station.AVAILABLE_KINDS)
        assertFalse(StationKind.Airport in v.state.value.filters)
        assertTrue(StationKind.Repeater in v.state.value.filters)
    }

    private fun flat() = com.eastmanlabs.hamcompanion.geo.GroundPath(listOf(0.0, 1000.0).map { com.eastmanlabs.hamcompanion.geo.GroundPoint(it, 33.7, -118.3, 0.0) })

    @Test fun lineOfSightLoadsGroundAndClosesWithTheCard() {
        val v = MapViewModel(FakeStations(listOf(ni6bb)), all, groundPath = { _, _ -> flat() })
        v.onLocation(33.7, -118.3)
        v.lineOfSight(ni6bb)
        assertEquals(ni6bb.id, v.selectedId.value)
        assertEquals(flat(), v.sight.value!!.ground)
        v.clearFocus()
        assertNull(v.sight.value)
    }
    @Test fun lineOfSightNeedsALocation() {
        val v = MapViewModel(FakeStations(listOf(ni6bb)), all, groundPath = { _, _ -> flat() })
        v.lineOfSight(ni6bb)
        assertNull(v.sight.value!!.ground)
        assertTrue(v.sight.value!!.error!!.contains("location"))
    }
    @Test fun lineOfSightShowsWhyItFailed() {
        val v = MapViewModel(FakeStations(listOf(ni6bb)), all, groundPath = { _, _ -> throw java.io.IOException("No internet") })
        v.onLocation(33.7, -118.3)
        v.lineOfSight(ni6bb)
        assertEquals("No internet", v.sight.value!!.error)
    }
    @Test fun openingAnotherStationEndsLineOfSight() {
        val v = MapViewModel(FakeStations(listOf(ni6bb, k6che)), all, groundPath = { _, _ -> flat() })
        v.onLocation(33.7, -118.3)
        v.lineOfSight(ni6bb)
        v.focus(k6che)
        assertNull(v.sight.value)
    }

    @Test fun coverageLoadsWithoutALocationAndClosesWithTheCard() {
        val area = com.eastmanlabs.hamcompanion.geo.GroundArea(ni6bb.lat, ni6bb.lon, 80_000.0) { _, _ -> 0.0 }
        val v = MapViewModel(FakeStations(listOf(ni6bb)), all, groundArea = { _, _ -> area })
        v.showCoverage(ni6bb)
        assertEquals(ni6bb.id, v.selectedId.value); assertTrue(area === v.coverage.value!!.area)
        v.clearFocus(); assertNull(v.coverage.value)
    }
    @Test fun coverageAndLineOfSightReplaceEachOther() {
        val v = MapViewModel(FakeStations(listOf(ni6bb)), all, groundPath = { _, _ -> flat() }, groundArea = { _, _ -> throw java.io.IOException("No internet") })
        v.onLocation(33.7, -118.3)
        v.showCoverage(ni6bb); assertEquals("No internet", v.coverage.value!!.error)
        v.lineOfSight(ni6bb); assertNull(v.coverage.value); assertTrue(v.sight.value != null)
        v.showCoverage(ni6bb); assertNull(v.sight.value)
    }

    @Test fun matchesStepNearestFirstAndWrap() {
        val v = vm(k6che, ni6bb, rpt("W6FAR", 146.7, lat = 36.0)); v.onLocation(33.7501, -118.2803); v.onQuery("1"); v.onQuery("")
        assertTrue(v.state.value.matches.isEmpty())
        v.onQuery("K"); v.onQuery("")
        v.onQuery("146")
        assertEquals(listOf("NI6BB", "W6FAR"), v.state.value.matches.map { it.callsign })
        assertEquals(-1, v.state.value.matchIndex(v.selectedId.value))
        fun open() = v.focused.value?.callsign to v.state.value.matchIndex(v.selectedId.value)
        v.stepMatch(1); assertEquals("NI6BB" to 0, open())
        v.stepMatch(1); assertEquals("W6FAR" to 1, open())
        v.stepMatch(1); assertEquals("NI6BB" to 0, open())
        v.stepMatch(-1); assertEquals("W6FAR" to 1, open())
        v.clearFocus() // closing the card keeps your place
        assertEquals(1, v.state.value.matchIndex(v.selectedId.value))
        v.stepMatch(1); assertEquals("NI6BB" to 0, open())
        v.onQuery("146."); assertEquals(null, v.state.value.matchId)
    }
    @Test fun matchesCountPastTheTwoHundredShown() {
        val v = vm(*(1..350).map { rpt("W6A$it", 146.88, lat = 33.0 + it / 100.0) }.toTypedArray()); v.onQuery("146.88")
        assertEquals(200, v.state.value.nearby.size); assertEquals(350, v.state.value.matches.size); assertFalse(v.state.value.moreMatches)
        v.stepMatch(-1); assertEquals("W6A350", v.focused.value?.callsign)
    }
    @Test fun matchesRespectBandsAndNothingFoundIsSafe() {
        val v = vm(ni6bb, k6che); v.toggleBand(com.eastmanlabs.hamcompanion.station.Band.SeventyCm); v.onQuery("K6CHE")
        assertTrue(v.state.value.matches.isEmpty()); v.stepMatch(1); assertNull(v.selectedId.value)
    }
    @Test fun matchLabels() {
        assertEquals("No matches", matchLabel(-1, 0, false)); assertEquals("1 match", matchLabel(-1, 1, false))
        assertEquals("12 matches", matchLabel(-1, 12, false)); assertEquals("3 of 12", matchLabel(2, 12, false))
        assertEquals("1 of 2,000+", matchLabel(0, 2000, true))
        assertEquals(listOf("None", "12", "3/12", "1/2,000+"), listOf(shortMatchLabel(-1, 0, false), shortMatchLabel(-1, 12, false), shortMatchLabel(2, 12, false), shortMatchLabel(0, 2000, true)))
    }
    @Test fun mapCenterIsWhereTheMapWasLeft() {
        val v = vm(ni6bb); assertNull(v.mapCenter())
        v.onCameraIdle(39.5, -119.8, 9.0); assertEquals(39.5 to -119.8, v.mapCenter())
    }

    @Test fun matchWithoutLocationOpensButDoesNotMoveTheMap() = kotlinx.coroutines.test.runTest {
        val lost = rpt("K2GXT", 442.075, lat = 0.0, lon = 0.0, city = "Rochester, NY")
        val v = vm(lost, rpt("K2GXA", 146.88, lat = 33.74))
        v.onLocation(33.7501, -118.2803)
        v.camera.first() // the first fix
        v.onQuery("K2GX")
        assertEquals("placed stations first", listOf("K2GXA", "K2GXT"), v.state.value.matches.map { it.callsign })
        assertNull(v.state.value.nearby.last().miles)
        v.stepMatch(-1)
        assertEquals(lost, v.focused.value); assertEquals(lost.id, v.selectedId.value)
        assertNull(kotlinx.coroutines.withTimeoutOrNull(100) { v.camera.first() })
        v.focus(lost)
        assertNull(v.focusLine.value)
        assertNull(kotlinx.coroutines.withTimeoutOrNull(100) { v.camera.first() })
        assertFalse(canCheckSight(lost))
    }

    @Test fun locateStaysCloseWithEveryStationHidden() {
        val v = vm(); v.setFilters(emptySet()); val a = kotlinx.coroutines.runBlocking { v.areaWith(39.0, -98.0) }
        assertEquals(0.2, a.north - a.south, 1e-9)
    }
}
