package com.eastmanlabs.hamcompanion.station

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class StationDaoTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), StationDb::class.java)
        .allowMainThreadQueries().build()
    private val dao = db.stations()
    private val ni6bb = rpt("NI6BB", 146.88, tone = Tone.Ctcss(88.5), city = "San Pedro, CA")
    private val k6chE = rpt("K6CHE", 449.78, tone = Tone.Dcs(23), lat = 33.9, city = "Palos Verdes, CA")
    private val toledo = rpt("W8HHF", 442.85, lat = 41.65, lon = -83.54, city = "Toledo, OH")
    private val gmrs = rpt("WRAB123", 462.675, kind = StationKind.Gmrs)

    @After fun close() = db.close()

    @Test fun roundTripKeepsTones() = runTest {
        dao.replaceSource("test", listOf(ni6bb, k6chE))
        assertEquals(setOf(ni6bb, k6chE), dao.search("").toSet())
    }
    @Test fun inBoxFiltersArea() = runTest {
        dao.replaceSource("test", listOf(ni6bb, toledo))
        assertEquals(listOf("NI6BB"), dao.inBox(33.0, -119.0, 34.5, -117.5, StationKind.entries.toSet(), 33.74, -118.29).map { it.callsign })
    }
    @Test fun inBoxFiltersKinds() = runTest {
        dao.replaceSource("test", listOf(ni6bb, gmrs))
        assertEquals(listOf("WRAB123"), dao.inBox(33.0, -119.0, 34.5, -117.5, setOf(StationKind.Gmrs), 33.74, -118.29).map { it.callsign })
    }
    @Test fun favoritesAreFoundAnywhere() = runTest {
        val atis = rpt("KAAA", 121.8).copy(id = "apt:1", kind = StationKind.Airport); val tower = atis.copy(id = "apt:2", outputMhz = 118.1)
        val digi = rpt("W1XYZ-1", 144.39).copy(id = "aprsis:W1XYZ-1", kind = StationKind.AprsDigi)
        dao.replaceSource("test", listOf(ni6bb, toledo, atis, tower, digi))
        assertEquals(setOf(toledo, atis, tower, digi), dao.favorites(setOf(toledo.favoriteKey, atis.favoriteKey, digi.favoriteKey)).toSet())
        assertEquals(emptyList<Station>(), dao.favorites(emptySet()))
    }
    @Test fun searchByCallsignPrefix() = runTest { dao.replaceSource("test", listOf(ni6bb, toledo)); assertEquals(listOf("NI6BB"), dao.search("ni6").map { it.callsign }) }
    @Test fun searchByFrequency() = runTest { dao.replaceSource("test", listOf(ni6bb, toledo)); assertEquals(listOf("NI6BB"), dao.search("146.88").map { it.callsign }) }
    @Test fun searchByCity() = runTest { dao.replaceSource("test", listOf(ni6bb, toledo)); assertEquals(listOf("NI6BB"), dao.search("san pedro").map { it.callsign }) }
    @Test fun townSpotIsTheMiddleOfItsStations() = runTest {
        dao.replaceSource("test", listOf(rpt("A1A", 146.1, lat = 41.6, lon = -72.6, city = "Newton, CT"), rpt("A1B", 146.2, lat = 41.7, lon = -72.7, city = "NEWTON, CT USA"),
            rpt("A1C", 146.3, lat = 45.0, lon = -72.8, city = "Newton, CT"), rpt("A1D", 146.4, lat = 39.0, lon = -105.0, city = "Newton, Connecticut"),
            rpt("A1E", 146.5, lat = 0.0, lon = 0.0, city = "Newton, CT")))
        assertEquals(41.7 to -72.7, dao.townSpot("NEWTON, CT"))
        assertEquals(null, dao.townSpot("Newton, CO")); assertEquals(null, dao.townSpot("Nowhere, CT"))
    }
    @Test fun replaceOnlyTouchesOwnSource() = runTest {
        dao.replaceSource("test", listOf(ni6bb))
        dao.replaceSource("other", listOf(toledo.copy(source = "other")))
        dao.replaceSource("test", listOf(k6chE))
        assertEquals(setOf("K6CHE", "W8HHF"), dao.search("").map { it.callsign }.toSet())
    }
    @Test fun asOfPerSource() = runTest {
        dao.replaceSource("test", listOf(ni6bb))
        assertEquals(mapOf("test" to LocalDate.of(2026, 12, 20)), dao.asOfBySource())
    }
    @Test fun inBoxLimitKeepsNearestToCentre() = runTest {
        val far = rpt("FAR", 146.1, lat = 33.1, lon = -118.95); val near = rpt("NEAR", 146.2, lat = 33.75, lon = -118.25)
        dao.replaceSource("test", listOf(far, near))
        assertEquals(listOf("NEAR"), dao.inBox(33.0, -119.0, 34.5, -117.5, StationKind.entries.toSet(), 33.74, -118.29, limit = 1).map { it.callsign })
    }
    /** The old search stopped at 200 rows in no set order, so nearby stations could go missing. */
    @Test fun broadSearchKeepsTheNearestAndCountsPast200() = runTest {
        val far = (1..300).map { rpt("W8F$it", 146.0 + it / 1000.0, lat = 41.65, lon = -83.54) }
        dao.replaceSource("test", far + ni6bb + gmrs)
        val hits = dao.search("146", setOf(StationKind.Repeater), 33.74, -118.29)
        assertEquals("NI6BB", hits.stations.first().callsign); assertEquals(301, hits.stations.size); assertEquals(false, hits.more)
        val capped = dao.search("146", setOf(StationKind.Repeater), 33.74, -118.29, limit = 100)
        assertEquals(100, capped.stations.size); assertEquals(true, capped.more); assertEquals("NI6BB", capped.stations.first().callsign)
        assertEquals(emptyList<Station>(), dao.search("W", setOf(StationKind.Dmr), 0.0, 0.0).stations)
    }
}
