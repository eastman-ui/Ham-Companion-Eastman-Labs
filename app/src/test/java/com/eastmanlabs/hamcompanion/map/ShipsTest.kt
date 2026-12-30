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
import com.eastmanlabs.hamcompanion.sdr.AirFrom
import com.eastmanlabs.hamcompanion.sdr.ShipReceiver
import com.eastmanlabs.hamcompanion.sdr.UNTESTED
import com.eastmanlabs.hamcompanion.station.AVAILABLE_KINDS
import com.eastmanlabs.hamcompanion.station.Band
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShipsTest {
    @get:Rule val rule = createComposeRule()
    private val ferry = Ship(366000001, ShipKind.Ship, "TEST FERRY", "WXX0001", 60, 47.6, -122.4, 12.34, 91.0, 88, 0, "SEATTLE", 100, 60_000, 60_000)

    @Test fun cardSaysWhatIsKnown() {
        assertEquals(listOf("Passenger ship · WXX0001 · 328 ft long", "12.3 kt (14 mph) · heading E", "Going to SEATTLE", "6.9 mi N of you", "366000001 · position 5 s old"), shipLines(ferry, 47.5 to -122.4, 65_000))
        assertEquals(listOf("At anchor", "Not moving", "003669999 · position 0 s old"), shipLines(Ship(3669999, ShipKind.Ship, status = 1, knots = 0.1, heardAt = 5), null, 0))
        assertTrue(shipLines(Ship(970000001, ShipKind.Distress, status = 14), null, 0).contains("Distress beacon"))
    }

    @Test fun pointsOnlyWhereItReallyPoints() {
        assertEquals(88.0, ferry.way!!, 0.0); assertEquals(91.0, ferry.copy(heading = null).way!!, 0.0); assertNull(ferry.copy(heading = null, knots = 0.2).way)
        assertEquals(ShipIcon.ShipStill, ferry.copy(heading = null, knots = null).icon); assertEquals(ShipIcon.ShipMark, ferry.copy(kind = ShipKind.Mark).icon)
        ShipIcon.entries.forEach { assertEquals(48, shipBitmap(it, HamColors.onMap, Density(2f)).width) }
    }

    @Test fun barIsMarkedExperimental() {
        rule.setContent { ShipsBar(ShipState(), ShipReceiver(), null) {} }
        rule.onNodeWithText("Plug in your receiver.").assertIsDisplayed(); rule.onNodeWithText("162 MHz · experimental").assertIsDisplayed()
        rule.onNodeWithContentDescription("About Ships from your receiver").performClick(); rule.onNodeWithText(UNTESTED, substring = true).assertIsDisplayed()
    }

    @Test fun longErrorsOpenWithATap() {
        val whole = "Nothing answers at 10.0.2.2, port 1234. Check that rtl_tcp is running there."; var again = 0
        assertEquals("Can't get aircraft. Check internet.", shortStatus("Can't get aircraft. Check internet.")); assertEquals("The receiver disconnected.", shortStatus("The receiver disconnected."))
        rule.setContent { ShipsBar(ShipState(), ShipReceiver().apply { error = whole }, null) { again++ } }
        rule.onNodeWithText(whole).assertDoesNotExist(); rule.onNodeWithText("Nothing answers at 10.0.2.2, port 1234.").performClick(); rule.onNodeWithText(whole).assertIsDisplayed()
        rule.onNodeWithText("Close").performClick(); rule.onNodeWithContentDescription("Retry").performClick(); assertEquals(1, again)
    }

    @Test fun oneReceiverShowsPlanesOrShips() {
        val ctx = ApplicationProvider.getApplicationContext<Context>(); val p = ctx.getSharedPreferences("map", Context.MODE_PRIVATE)
        showOwnAircraft(ctx, true); showOwnShips(ctx); assertTrue(p.getBoolean("showShips", false)); assertFalse(p.getBoolean("showAircraft", true))
        showOwnAircraft(ctx, true); assertFalse(p.getBoolean("showShips", true)); assertTrue(p.getBoolean("showAircraft", false))
        p.edit().putString("aircraftFrom", AirFrom.Internet.name).commit(); showOwnShips(ctx); assertTrue("both when planes come by internet", p.getBoolean("showAircraft", false))
    }

    @Test fun switchedFromTheMenu() {
        var on = false
        rule.setContent { FilterMenuButton(AVAILABLE_KINDS, AVAILABLE_KINDS, Band.entries.toSet(), {}, {}, ships = on, onShips = { on = true }) }
        rule.onNodeWithContentDescription("Map filters").performClick(); rule.onNodeWithText("Ships (SDR)").performScrollTo().performClick(); assertTrue(on)
    }
}
