package com.eastmanlabs.hamcompanion.map

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.eastmanlabs.hamcompanion.station.Band
import com.eastmanlabs.hamcompanion.station.Favorites
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.favoriteKey
import com.eastmanlabs.hamcompanion.station.rpt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class FavoritesTest {
    private val near = rpt("NEAR", 146.88, lat = 33.7)
    private val far = rpt("FAR", 449.78, lat = 45.0)
    private val favorites = Favorites(ApplicationProvider.getApplicationContext<Context>())

    @Before fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun reset() = Dispatchers.resetMain()

    private fun vm() = MapViewModel(FakeStations(listOf(near, far)), setOf(StationKind.Repeater), favorites = favorites).apply { onCameraMoved(33.0, -119.0, 34.5, -117.5) }
    private fun MapViewModel.shown(): List<String?> { ShadowLooper.idleMainLooper(); return state.value.nearby.map { it.station.callsign } }

    @Test fun showsOnlyStarredStationsWhereverTheyAre() {
        val v = vm()
        assertEquals(listOf("NEAR"), v.shown())
        v.toggleFavorite(far); v.toggleBand(Band.SeventyCm); v.toggleFavoritesOnly()
        assertEquals(listOf("FAR"), v.shown())
        v.toggleFavorite(near); assertEquals(setOf("NEAR", "FAR"), v.shown().toSet())
        v.toggleFavoritesOnly(); assertEquals(listOf("NEAR"), v.shown())
    }

    @Test fun saysHowToAddTheFirstOne() {
        val v = vm(); v.toggleFavoritesOnly(); v.shown()
        assertTrue(v.state.value.emptyReason!!.startsWith("No favorites yet"))
    }

    @Test fun searchStillFindsEverything() {
        val v = vm(); v.toggleFavoritesOnly(); v.onQuery("FAR")
        assertEquals(listOf("FAR"), v.shown())
    }

    @Test fun turningItOnClearsTheSearch() {
        favorites.toggle(near)
        val v = vm(); v.onQuery("FAR"); v.toggleFavoritesOnly()
        assertEquals(listOf("NEAR"), v.shown())
        assertEquals("", v.state.value.query)
    }

    @Test fun unstarringKeepsTheCardOpen() {
        favorites.toggle(near)
        val v = vm(); v.toggleFavoritesOnly(); v.shown(); v.open(near); v.toggleFavorite(near)
        assertEquals(emptyList<String>(), v.shown())
        assertEquals("NEAR", v.focused.value?.callsign)
    }

    @Test fun oneStarPerAirportAndPerAprsStation() {
        val atis = near.copy(id = "apt:KAAA:ATIS", kind = StationKind.Airport, callsign = "KAAA"); val tower = atis.copy(id = "apt:KAAA:TWR")
        assertEquals(atis.favoriteKey, tower.favoriteKey)
        assertEquals(near.copy(id = "aprsis:X", kind = StationKind.AprsDigi).favoriteKey, near.copy(id = "aprs:X", kind = StationKind.AprsHeard).favoriteKey)
    }

    @Test fun editingYourOwnRepeaterKeepsItsStar() {
        favorites.toggle(near); favorites.moved(near.id, near.copy(id = "mine:new"))
        assertEquals(setOf("mine:new"), favorites.keys)
    }
}
