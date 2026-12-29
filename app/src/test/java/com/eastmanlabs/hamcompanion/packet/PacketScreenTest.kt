package com.eastmanlabs.hamcompanion.packet

import android.content.Context
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.eastmanlabs.hamcompanion.radio.FakeRadio
import com.eastmanlabs.hamcompanion.radio.ch
import com.eastmanlabs.hamcompanion.winlink.SessionLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class PacketScreenTest {
    @get:Rule val rule = createComposeRule()
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val radio = FakeRadio(listOf(listOf(ch(0, "PKT", 145_050_000)))).apply { kissOn = true }
    private val node = Node(radio)
    private val t = PacketTerminal(radio, MutableStateFlow(null), SessionLog(File.createTempFile("packet", ".json")), scope, { false })

    private val saved = listOf(PacketRoute("KE6ONV-2", mhz = 145.050), PacketRoute("KQ6UP", mhz = 145.050), PacketRoute("WA6TJQ-1", mhz = 145.050), PacketRoute("N6BFG", "N6BFG-1", 145.090))

    @org.junit.Before fun saveRoutes() { PacketPrefs(ctx).routes = saved }
    @After fun stop() = scope.cancel()

    private fun show() {
        scope.launch { while (true) { node.pump(); delay(20) } }
        t.open("AA:BB")
        rule.setContent { PacketScreen(t, PacketPrefs(ctx), "N0CALL", {}, {}) }
        rule.waitUntil(5_000) { t.mhz.value != null }
    }
    private fun seen(text: String) = rule.waitUntil(5_000) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    @Test fun radioTheAppCannotTuneHasNoChangeHint() {
        t.open("AA:BB")
        rule.setContent { PacketScreen(t, PacketPrefs(ctx), "N0CALL", {}, {}, canTune = false) }
        seen("Radio connected · listening"); seen("PACKET screen: press 1")
        assertTrue(rule.onAllNodesWithText("Change", substring = true).fetchSemanticsNodes().isEmpty())
    }

    @Test fun savedRouteToSessionAndBack() {
        show()
        rule.onNodeWithText("KE6ONV-2").performScrollTo().performClick()
        assertTrue("picking a route must not transmit", radio.kissWrites.isEmpty())
        rule.onNodeWithText("Callsign or node").assertTextContains("KE6ONV-2")
        rule.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        rule.onAllNodesWithText("Connect")[1].performScrollTo().performClick()
        seen("Connected to KE6ONV-2")
        rule.waitUntil(5_000) { t.status.value.phase == Phase.Connected }
        rule.waitForIdle()
        rule.onNodeWithText("LB").assertIsEnabled().performClick()
        rule.waitUntil(5_000) { node.got.toString() == "LB\r" }
        rule.onNodeWithText("Type a line").performTextInput("R 5"); rule.onNodeWithText("Send").performClick()
        rule.waitUntil(10_000) { node.got.toString() == "LB\rR 5\r" }
        runBlocking { node.say("Msg 5 from KQ6UP\rde KE6ONV>") }
        seen("Msg 5 from KQ6UP"); seen("de KE6ONV>")
        rule.onNodeWithText("Disconnect").performClick()
        seen("Disconnected from KE6ONV-2")
        rule.onNodeWithText("LB").assertIsNotEnabled()
    }

    @Test fun wrongFrequencyAsksFirst() {
        show()
        rule.onNodeWithText("N6BFG via N6BFG-1").performScrollTo().performClick()
        rule.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        rule.onAllNodesWithText("Connect")[1].performScrollTo().performClick()
        rule.onNodeWithText("Your radio is on 145.050 MHz, but this route is on 145.090. Tune the radio first?").assertExists()
        rule.onNodeWithText("Cancel").performClick()
        assertTrue(radio.kissWrites.isEmpty()); assertEquals(Phase.Listening, t.status.value.phase)
    }

    @Test fun offersToTuneAndAsksBeforeAddingAChannel() {
        radio.groups[0].add(com.eastmanlabs.hamcompanion.radio.emptyCh(1).encode())
        show()
        rule.onNodeWithText("N6BFG via N6BFG-1").performScrollTo().performClick()
        rule.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        rule.onAllNodesWithText("Connect")[1].performScrollTo().performClick()
        rule.onNodeWithText("Tune to 145.090").performClick()
        seen("Add 145.090 to the radio?"); assertTrue(radio.writes.isEmpty())
        rule.onNodeWithText("Add and tune").performClick()
        seen("Radio channel 145.090 MHz")
        assertEquals(1, radio.chA); assertTrue("tuning must not transmit", radio.kissWrites.isEmpty())
    }

    @Test fun deletedRoutesStayDeleted() {
        show()
        rule.onNodeWithContentDescription("Delete KQ6UP").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(listOf("KE6ONV-2", "WA6TJQ-1", "N6BFG"), PacketPrefs(ctx).routes.map { it.to })
        PacketPrefs(ctx).routes = emptyList(); assertTrue(PacketPrefs(ctx).routes.isEmpty())
    }

    @Test fun startsWithNoRoutes() {
        ctx.getSharedPreferences("packet", Context.MODE_PRIVATE).edit().clear().commit()
        assertTrue(PacketPrefs(ctx).routes.isEmpty())
    }

    @Test fun routesAndSettingsAreKept() {
        val r = PacketRoute("N0CALL-3", "W6ABC-1, W6XYZ", 145.01, "hill \"top\"")
        PacketPrefs(ctx).run { routes = listOf(r, PacketRoute("TUJBBS")); settings = PacketSettings(9, 64, 1, 5) }
        assertEquals(listOf(r, PacketRoute("TUJBBS")), PacketPrefs(ctx).routes); assertEquals(PacketSettings(9, 64, 1, 5), PacketPrefs(ctx).settings)
    }

    @Test fun settingsLimits() {
        assertEquals(PacketSettings(5, 128, 2, 10), checkSettings("5", "128", "2", "10", 7).first)
        listOf(listOf("7", "128", "2", "10"), listOf("0", "128", "2", "10"), listOf("16", "128", "2", "10"), listOf("5", "63", "2", "10"),
            listOf("5", "256", "2", "10"), listOf("5", "128", "8", "10"), listOf("5", "128", "2", "0"), listOf("5", "", "2", "10"))
            .forEach { (s, p, m, r) -> assertNotNull("$s $p $m $r", checkSettings(s, p, m, r, 7).second) }
    }

    @Test fun aprsSsidIsRefusedWhateverItIs() {
        assertEquals("SSID 8 is used by APRS in this app. Pick another.", checkSettings("8", "128", "2", "10", 8).second)
        assertEquals(7, checkSettings("7", "128", "2", "10", 8).first?.ssid)
    }

    @Test fun frequencyWarnings() {
        assertNull(tuneProblem(145.05, 145.05)); assertNull(tuneProblem(145.05, null)); assertNull(tuneProblem(null, 145.05))
        assertTrue(tuneProblem(144.39, null)!!.contains("APRS"))
        assertTrue(tuneProblem(null, 145.05, canTune = false)!!.contains("145.050")); assertNull(tuneProblem(null, null, canTune = false))
    }
}
