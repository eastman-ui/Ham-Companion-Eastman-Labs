package com.eastmanlabs.hamcompanion.map

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import com.eastmanlabs.hamcompanion.sdr.BalloonFix
import com.eastmanlabs.hamcompanion.sdr.BalloonReceiver
import com.eastmanlabs.hamcompanion.sdr.SdrLink
import com.eastmanlabs.hamcompanion.sdr.UNTESTED
import com.eastmanlabs.hamcompanion.station.AVAILABLE_KINDS
import com.eastmanlabs.hamcompanion.station.Band
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BalloonsTest {
    @get:Rule val rule = createComposeRule()
    private val up = BalloonFix("Vaisala RS41", "X1234567", 39.75, -104.9, 12_000.0, 5.0, 20.0, 90.0)

    @Test fun followsOneBalloon() {
        val b = Balloons(); b.add(up, 403_500_300, 0); assertTrue("one message isn't enough", b.list(0).isEmpty())
        b.add(up.copy(lon = -104.89, meters = 12_005.0), 403_500_100, 1000); val one = b.list(1000).single(); assertEquals(2, one.path.size)
        b.add(up.copy(lat = 10.0), 403_500_100, 2000); assertEquals("a place it can't have reached", 39.75, b.list(2000).single().fix.lat, 0.0)
        b.add(up.copy(meters = 9_000.0, climb = -20.0), 403_500_100, 60_000); val down = b.list(60_000).single(); assertTrue(down.falling); assertEquals(12_005.0, down.highest, 0.0)
        assertEquals("stays where it was last heard", 1, b.list(5 * 3_600_000L).size); assertTrue(b.list(7 * 3_600_000L).isEmpty())
    }

    @Test fun staysOnTheMapWhenItsPlaceIsCorrected() {
        val b = Balloons(); repeat(2) { b.add(up, 403_500_300, 0) }
        repeat(3) { b.add(up.copy(lat = 41.0), 403_500_300, 1000); assertEquals(1, b.list(1000).size) }; assertEquals(41.0, b.list(1000).single().fix.lat, 0.0)
    }

    @Test fun joinsTheNumberThatComesLater() {
        val b = Balloons(); b.add(up.copy(serial = null), 403_500_300, 0); b.add(up, 403_500_900, 1000); b.add(up.copy(serial = null), 403_500_100, 2000); assertEquals("X1234567", b.list(2000).single().title)
        repeat(2) { b.add(up.copy(serial = "X7654321", lat = 41.0), 403_500_300, 3000) }; assertEquals(2, b.list(3000).size)
    }

    @Test fun cardSaysWhatIsKnown() {
        val b = Balloon(1, up, 403_502_300, 0, 5, listOf(39.75 to -104.9), 12_000.0)
        assertEquals(listOf(Reading("Height", "39,370 ft", "rising 980 ft a minute"), Reading("Wind", "45 mph", "from the W")), flightReadings(b)); assertEquals(listOf("6.9 mi N of you", "39.75000, -104.90000 · 5 s ago"), balloonLines(b, 39.65 to -104.9, 5_000))
        val down = b.copy(fix = up.copy(meters = 1000.0, climb = -10.0), highest = 30_000.0); val l = balloonLines(down, null, 90_000)
        assertTrue("$l", "Burst near 98,000 ft" in l && l[1].startsWith("Signal lost")); assertEquals(Reading("Height", "3,281 ft", "falling 1,970 ft a minute"), flightReadings(down)[0])
        for (d in listOf(true, false)) assertEquals(56, balloonBitmap(d, HamColors.onMap, Density(2f)).width)
    }

    @Test fun saysWhatItIsDoing() {
        val winter = 1_767_225_600_000 // 1 January 2026
        assertEquals("4 AM and 4 PM", balloonTimes(winter, ZoneId.of("America/Denver"))); assertEquals("6 AM and 6 PM", balloonTimes(winter, ZoneId.of("America/New_York")))
        fun s(count: Int, at: Long?, ms: Long) = balloonStatus(count, SdrLink.On, null, true, at, ms, "4 AM and 4 PM").first
        assertEquals("Searching for balloons…", s(0, 1, 0)); assertEquals("No balloon in range yet. Most go up around 4 AM and 4 PM.", s(0, 1, 70_000)); assertEquals("Following a balloon", s(1, null, 0)); assertEquals("Searching. 2 heard so far", s(2, 1, 0))
    }

    @Test fun barIsMarkedExperimental() {
        rule.setContent { BalloonsBar(BalloonState(), BalloonReceiver(), null, onSee = {}, onOwn = {}) {} }
        rule.onNodeWithText("Plug in your receiver.").assertIsDisplayed(); rule.onNodeWithText("403 MHz · experimental").assertIsDisplayed()
        rule.onNodeWithContentDescription("About Weather balloons").performClick(); rule.onNodeWithText(UNTESTED, substring = true).assertIsDisplayed()
    }

    @Test fun leadsToABalloonFarAway() {
        val b = Balloon(1, up, 403_500_000, 0, 5, listOf(39.75 to -104.9), 12_000.0); var seen: Balloon? = null
        rule.setContent { BalloonsBar(BalloonState { 0 }.apply { heard(listOf(b)) }, BalloonReceiver(), 39.65 to -104.9, onSee = { seen = it }, onOwn = {}) {} }
        rule.onNodeWithText("6.9 mi N. Tap to see it").performClick(); assertEquals(b, seen)
    }

    @Test fun oneReceiverShowsOneThing() {
        val ctx = ApplicationProvider.getApplicationContext<Context>(); val p = ctx.getSharedPreferences("map", Context.MODE_PRIVATE)
        fun on() = listOf("showAircraft", "showShips", "showBalloons").map { p.getBoolean(it, false) }
        showOwnAircraft(ctx, true); showOwnBalloons(ctx); assertEquals(listOf(false, false, true), on())
        showOwnShips(ctx); assertEquals(listOf(false, true, false), on()); showOwnBalloons(ctx); showOwnAircraft(ctx, true); assertEquals(listOf(true, false, false), on())
    }

    @Test fun switchedFromTheMenu() {
        var on = false; assertFalse(on)
        rule.setContent { FilterMenuButton(AVAILABLE_KINDS, AVAILABLE_KINDS, Band.entries.toSet(), {}, {}, balloons = on, onBalloons = { on = true }) }
        rule.onNodeWithContentDescription("Map filters").performClick(); rule.onNodeWithText("Weather balloons").performScrollTo().performClick(); assertTrue(on)
    }
}
