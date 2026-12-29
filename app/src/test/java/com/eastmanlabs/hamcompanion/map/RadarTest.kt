package com.eastmanlabs.hamcompanion.map

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RadarTest {
    @get:Rule val compose = createComposeRule()
    private val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("radar", 0)
    private val at = 1_798_513_800_000L // 2026-12-29 03:10 UTC
    private val min = 60_000L

    @Test fun readsThePicturesTimeAndNamesItInTheTiles() {
        assertEquals(at, parseRadarTime("""{"meta": {"vcp": null, "product": "N0Q", "site": "USCOMP", "valid": "2026-12-29T03:10:00Z", "radar_quorum": "144/147"}}"""))
        assertEquals("https://mesonet.agron.iastate.edu/cache/tile.py/1.0.0/ridge::USCOMP-N0Q-202612290310/{z}/{x}/{y}.png", radarTiles(at))
    }

    @Test fun loopIsTheLast55MinutesOldestFirst() {
        val f = radarFrames(at)
        assertEquals(12, f.size); assertEquals(at - 55 * min, f.first()); assertEquals(at, f.last())
        assertTrue(f.zipWithNext().all { (a, b) -> b - a == 5 * min })
    }

    @Test fun saysWhenThePictureIsOld() {
        assertFalse(radarStatus(at, false, false, at + 6 * min).second)
        val (text, warn) = radarStatus(at, false, true, at + 95 * min)
        assertTrue(warn); assertTrue(text, text.startsWith("Old radar") && text.endsWith("1 h 35 min ago"))
        assertFalse("an earlier picture of the loop isn't a fault", radarStatus(at, true, false, at + 50 * min).second)
        assertEquals("No radar. It needs internet." to true, radarStatus(null, false, true, at))
    }

    @Test fun looksForNewerPicturesAndKeepsTheLastOneOffline() = runBlocking {
        var now = at + 3 * min; var online = true; var asked = 0
        val r = RadarState(prefs, { now }) { asked++; if (online) at else throw IOException("offline") }
        r.tick(); assertEquals(at, r.latest)
        now += min; r.tick(); assertEquals("not asked every minute", 1, asked)
        r.playing = true; online = false; now += min; r.tick()
        assertTrue(r.failed); assertEquals(at, r.latest); assertFalse(r.playing)
        online = true; now += min; r.tick(); assertFalse("asked again a minute after failing", r.failed)
        assertEquals("remembered", at, RadarState(prefs, { now }) { 0 }.latest)
        assertNull("too old to show", RadarState(prefs, { at + 7 * 60 * min }) { 0 }.latest)
    }

    @Test fun barPlaysAndCreditsTheSource() {
        val r = RadarState(prefs, { at + 4 * min }) { at }
        runBlocking { r.tick() }
        compose.setContent { RadarBar(r) }
        compose.onNodeWithText("4 min ago", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Iowa State", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Play", substring = true).assertIsEnabled().performClick()
        assertTrue(r.playing)
        compose.onNodeWithContentDescription("Stop", substring = true).performClick()
        assertFalse(r.playing)
    }

    @Test fun nothingToPlayWithoutInternet() {
        val r = RadarState(prefs.also { it.edit().clear().commit() }, { at }) { throw IOException("offline") }
        runBlocking { r.tick() }
        compose.setContent { RadarBar(r) }
        compose.onNodeWithText("No radar. It needs internet.").assertIsDisplayed()
        compose.onNodeWithContentDescription("Play", substring = true).assertIsNotEnabled()
    }
}
