package com.eastmanlabs.hamcompanion.winlink

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.eastmanlabs.hamcompanion.station.Station
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TypedGatewayTest {
    @get:Rule val rule = createComposeRule()

    @Test fun checksWhatWasTyped() {
        val (s, why) = checkGateway(" n0call-10 ", "145.05"); assertNull(why)
        assertEquals("N0CALL-10", s!!.callsign); assertEquals(145.05, s.outputMhz, 1e-9)
        for ((c, f) in listOf("" to "145.05", "N0CALL-16" to "145.05", "N0CALL" to "", "N0CALL" to "144.05", "N0CALL" to "162.55", "N0CALL" to "x")) assertNull("$c $f", checkGateway(c, f).first)
    }

    @Test fun keptInTheSettings() {
        val box = object : SecretBox { override fun seal(plain: String) = plain; override fun open(sealed: String) = sealed }
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertTrue(WinlinkPrefs(ctx, box).typed.isEmpty())
        val l = listOf(typedGateway("N0CALL-10", 145.05), typedGateway("N1CALL", 441.0125)); WinlinkPrefs(ctx, box).typed = l
        WinlinkPrefs(ctx, box).gateway = l[1].id; assertEquals(l[1].id, WinlinkPrefs(ctx, box).gateway)
        assertEquals(l.map { it.id }, WinlinkPrefs(ctx, box).typed.map { it.id })
    }

    @Test fun typedOrPickedFromTheList() {
        val used = mutableListOf<Station>()
        rule.setContent { GatewayDialog({ q -> listOf(typedGateway("N0CALL-10", 145.07)).filter { it.callsign!!.startsWith(q) } }, {}, { used += it }) }
        rule.onNodeWithText("Use").assertIsNotEnabled()
        rule.onNodeWithText("Callsign, with its number").performTextInput("n0c")
        rule.waitUntil(5_000) { rule.onAllNodesWithText("N0CALL-10").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("N0CALL-10").performClick()
        assertEquals("N0CALL-10" to 145.07, used.single().let { it.callsign to it.outputMhz })
        rule.onNodeWithText("Frequency, MHz").performTextInput("145.05")
        rule.onNodeWithText("Use").assertIsEnabled().performClick()
        assertEquals("N0C" to 145.05, used.last().let { it.callsign to it.outputMhz })
    }
}
