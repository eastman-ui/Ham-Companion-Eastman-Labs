package com.eastmanlabs.hamcompanion.radio.ferrite

import android.content.Context
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.eastmanlabs.hamcompanion.aprs.AprsDb
import com.eastmanlabs.hamcompanion.aprs.AprsSendSheet
import com.eastmanlabs.hamcompanion.aprs.ListenPrefs
import com.eastmanlabs.hamcompanion.radio.RadioModel
import com.eastmanlabs.hamcompanion.radio.rt950.Rt950Link
import com.eastmanlabs.hamcompanion.station.StationQueries
import com.eastmanlabs.hamcompanion.winlink.WinlinkPrefs
import com.eastmanlabs.hamcompanion.winlink.WinlinkScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy

private const val ADDR = "50:F8:00:00:00:01"

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HiramSelectedTest {
    @get:Rule val compose = createComposeRule()
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val listen = ListenPrefs(ctx)
    /** Not closed: the page may still be reading it when a test ends. It is only in memory. */
    private val db = Room.inMemoryDatabaseBuilder(ctx, AprsDb::class.java).allowMainThreadQueries().build()
    private val queries = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(StationQueries::class.java)) { self, m, args ->
        when (m.name) { "equals" -> self === args[0]; "hashCode" -> 1; "toString" -> "no stations"; else -> emptyList<Any>() }
    } as StationQueries

    @Before fun pickRt950() { listen.radioModel = RadioModel.Rt950; listen.rt950Address = ADDR }
    private fun answers(flavour: String) = Rt950Link(ctx, ADDR, unlock = false).flavour(flavour)

    @Test fun onlyTheSelectedHiramRadioCounts() {
        assertFalse("never answered", hiramSelected(ctx))
        answers("hiram"); assertTrue(hiramSelected(ctx))
        listen.radioModel = RadioModel.UvPro; assertFalse("UV-Pro picked", hiramSelected(ctx))
        listen.radioModel = RadioModel.Rt950; listen.rt950Address = "50:F8:00:00:00:02"; assertFalse("another RT-950", hiramSelected(ctx))
    }

    @Test fun reflashingBringsRadioBack() {
        answers("hiram"); answers(""); assertFalse("standard Ferrite", hiramSelected(ctx))
        answers("hiram"); answers("hiram-aprs"); assertFalse("Hiram with APRS", hiramSelected(ctx))
        answers("hiram"); Rt950Prefs(ctx).set(ADDR, null); assertTrue("a failed read proves nothing", hiramSelected(ctx))
        Rt950Prefs(ctx).set(ADDR, FW_STOCK); assertFalse("stock", hiramSelected(ctx))
    }

    @Test fun winlinkLosesRadioWhenHiramAnswersAndGetsItBack() {
        WinlinkPrefs(ctx).connectVia = "radio"
        compose.setContent { WinlinkScreen(queries, db.aprs(), onAddToRadio = {}) }
        compose.onNodeWithText("Radio").assertExists()
        compose.runOnIdle { answers("hiram") }
        compose.onNodeWithText(HIRAM_WINLINK_TEXT).assertExists()
        compose.onNodeWithText("Connect · Internet (CMS)").assertExists()
        compose.onAllNodesWithText("Radio").assertCountEquals(0)
        compose.onAllNodesWithText("Gateways nearby", ignoreCase = true).assertCountEquals(0)
        compose.onNodeWithText("HF").assertExists() // a separate HF radio still works
        compose.runOnIdle { listen.radioModel = RadioModel.UvPro }
        compose.onNodeWithText("Connect to a gateway").assertExists()
        assertEquals("radio", WinlinkPrefs(ctx).connectVia)
    }

    @Test fun aprsSendIsInternetOnly() {
        answers("hiram")
        compose.setContent { AprsSendSheet(db.aprs(), listen, null) }
        compose.onNodeWithText(HIRAM_APRS_TEXT).assertExists()
        compose.onNodeWithText("Set APRS-IS passcode").assertExists()
        compose.onAllNodesWithText("Radio").assertCountEquals(0)
    }
}
