package com.eastmanlabs.hamcompanion.map

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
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
import java.io.IOException
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
class ParkSpotsTest {
    @get:Rule val rule = createComposeRule()
    private val t = Instant.parse("2026-12-31T20:00:00Z").toEpochMilli()
    private fun o(call: String = "W1AW", khz: String = "14270", mode: String = "SSB", park: String = "US-0052", at: String = "2026-12-31T19:55:00", comment: String = "", lat: String = "40.36") =
        """{"spotId":1,"activator":"$call","frequency":"$khz","mode":"$mode","reference":"$park","parkName":null,"spotTime":"$at","comments":"$comment","invalid":null,"name":"Test Park","locationDesc":"US-CO","latitude":$lat,"longitude":-105.6}"""
    private fun list(vararg s: String) = "[${s.joinToString(",")}]"

    @Test fun readsAPotaSpot() {
        val s = parseSpots(list(o())).single()
        assertEquals(14.27, s.mhz, 1e-9); assertEquals("20m", s.band); assertEquals(t - 5 * 60_000, s.at); assertEquals("Test Park", s.name)
        assertEquals("14.270 MHz · SSB", s.how()); assertEquals("18.0818 MHz · CW", parseSpots(list(o(khz = "18081.8", mode = "CW"))).single().how())
        assertTrue(s.where(39.7 to -105.0).endsWith("mi NW")); assertFalse("mi" in s.where(null))
    }

    @Test fun keepsTheNewestAndDropsThoseWhoLeft() {
        val l = parseSpots(list(o(khz = "7200", at = "2026-12-31T19:40:00"), o(), o(call = "W1AB"), o(call = "W1AC", comment = "Qrt - thanks"), o(call = "W1AC", at = "2026-12-31T19:00:00"), o(call = "W1AD", comment = "QRTX not a word")))
        assertEquals(setOf("W1AW", "W1AB", "W1AD"), l.map { it.call }.toSet()); assertEquals(14.27, l.first { it.call == "W1AW" }.mhz, 1e-9)
    }

    @Test fun skipsWhatItCantUse() {
        assertEquals(1, parseSpots(list(o(khz = ""), o(lat = "null"), o(lat = "95"), o(at = "soon"), "{}", "5", o(call = "W1AB"))).size)
        assertTrue(parseSpots("[]").isEmpty())
    }

    @Test fun asksOnceAMinuteAndKeepsSpotsWhenItFails() = runBlocking {
        var now = t; var asked = 0; var fail = false
        val s = ParkSpotsState({ now }) { asked++; if (fail) throw IOException() else list(o()) }
        s.tick(); now += 30_000; s.tick(); assertEquals(1, asked); assertEquals(1, s.spots.size)
        fail = true; now += 31_000; s.tick(); assertEquals(2, asked); assertTrue(s.failed); assertEquals("the old ones stay", 1, s.spots.size)
        assertEquals("1 park on the air" to false, spotStatus(1, s.loadedAt, s.failed, s.now))
        assertEquals("Spots are 10 min old" to true, spotStatus(1, now, true, now + 600_000)); assertEquals("No spots. They need internet." to true, spotStatus(0, null, true, now))
    }

    @Test fun contactIsReadyToSave() {
        val c = parseSpots(list(o())).single().contact(t)
        assertEquals(listOf("W1AW", "US-0052", "Test Park", "SSB", "DN70ei"), listOf(c.call, c.park, c.parkName, c.mode, c.theirGrid))
        assertNull("a mode the log doesn't have", parseSpots(list(o(mode = "PSK31"))).single().contact(t).mode)
    }

    @Test fun listFiltersByMode() {
        val s = ParkSpotsState({ t }) { list(o(), o(call = "W1AB", mode = "CW", khz = "7030")) }; runBlocking { s.tick() }
        val opened = mutableStateOf<ParkSpot?>(null)
        rule.setContent { ParkSpotsBar(s, null) { opened.value = it } }
        rule.onNodeWithText("2 parks on the air").performClick()
        rule.onNodeWithText("W1AW").assertIsDisplayed(); rule.onNodeWithText("CW").performClick(); rule.onNodeWithText("W1AW").assertDoesNotExist()
        rule.onNodeWithText("W1AB").performClick(); assertEquals("W1AB", opened.value!!.call)
    }

    @Test fun listFromActivate() {
        var fail = true; var now = t; val s = ParkSpotsState({ now }) { if (fail) throw IOException() else list(o()) }; runBlocking { s.tick() }
        var map = 0; var picked: ParkSpot? = null
        rule.setContent { SpotList(s, null, {}, hint = "Tap one", onMap = { map++ }) { picked = it } }
        rule.onNodeWithText("No spots. They need internet.").assertIsDisplayed(); rule.onNodeWithText("Tap one").assertDoesNotExist()
        fail = false; now += 61_000; runBlocking { s.tick() }; rule.waitForIdle()
        rule.onNodeWithText("Tap one").assertIsDisplayed(); rule.onNodeWithText("W1AW").performClick(); assertEquals("W1AW", picked!!.call)
        rule.onNodeWithText("Map").performClick(); assertEquals(1, map)
    }
}
