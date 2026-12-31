package com.eastmanlabs.hamcompanion.callsign

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
class ActivationTest {
    @get:Rule val rule = createComposeRule()
    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()
    private val noon = Instant.parse("2026-12-31T12:00:00Z").toEpochMilli()
    private var next = 1L
    private fun e(call: String, mhz: Double? = 14.25, mode: String? = "SSB", at: Long = noon, my: String = "US-0052", park: String? = null) =
        CallLogEntry(next++, call, null, at, null, null, mhz, "", mode, park = park, myPark = my)

    @Test fun parkCountsAgainOnAnotherBandModeOrPark() {
        val d = activationDays(listOf(e("W1AW"), e("w1aw"), e("W1AW", mhz = 7.2), e("W1AW", mode = "CW"), e("W1AW", park = "US-0001"))).single()
        assertEquals(4, d.counted); assertEquals(10, d.needed); assertFalse(d.done)
        assertTrue(activationDays((1..10).map { e("K${it}AA") }).single().done)
    }

    @Test fun contactsPotaWouldRefuseDontCount() {
        val d = activationDays(listOf(e("W1AW", mhz = null), e("W1AB", mode = null), e("W1AC", mhz = 462.55))).single()
        assertEquals(0, d.counted); assertEquals("they stay in the log", 3, d.contacts.size)
    }

    @Test fun summitCountsEachStationOnce() {
        val s = "W6/CT-001"
        val d = activationDays(listOf(e("W1AW", my = s), e("W1AW", mhz = 7.2, my = s), e("W1AB", my = s), e("W1AC", my = s), e("W1AD", my = s))).single()
        assertEquals(4, d.counted); assertTrue(d.done)
    }

    @Test fun midnightUtcStartsANewActivation() {
        val midnight = Instant.parse("2027-01-01T00:00:00Z").toEpochMilli()
        val days = activationDays(listOf(e("W1AW", at = midnight - 1), e("W1AW", at = midnight), e("W1AW").copy(myPark = null)))
        assertEquals(listOf("2027-01-01", "2026-12-31"), days.map { it.day.toString() })
        assertEquals(midnight, utcDayEnds(midnight - 1)); assertNull(duplicateOf(days[0], e("W1AW", mhz = 7.2, at = midnight + 5)))
        assertNotNull(duplicateOf(days[0], e("W1AW", at = midnight + 5)))
        assertNull("editing a contact isn't a duplicate of itself", duplicateOf(days[0], days[0].contacts[0]))
    }

    @Test fun fileForPota() {
        val d = activationDays(listOf(e("W1AB", park = "US-0001"))).single()
        assertEquals("W1AW@US-0052-20261231.adi", activationFileName("W1AW", d))
        val a = adif(d.contacts, "W1AW")
        for (f in listOf("<MY_SIG:4>POTA", "<MY_SIG_INFO:7>US-0052", "<SIG:4>POTA", "<SIG_INFO:7>US-0001", "<BAND:3>20m", "<STATION_CALLSIGN:4>W1AW")) assertTrue(f, f in a)
        val s = activationDays(listOf(e("W1AB", my = "W6/CT-001"))).single()
        assertFalse('/' in activationFileName("W1AW", s)); assertTrue("<MY_SOTA_REF:9>W6/CT-001" in adif(s.contacts, "W1AW")); assertFalse("MY_SIG" in adif(s.contacts, "W1AW"))
    }

    @Test fun myParkSurvivesSaving() {
        val one = e("W1AW").copy(myParkName = "A Park")
        assertEquals(listOf(one), callLogFromJson(callLogJson(listOf(one))))
        assertNull("older logs don't have it", callLogFromJson(org.json.JSONArray("""[{"id":1,"call":"W1AW","at":5}]""")).single().myPark)
    }

    @Test fun callsignsWithExtras() {
        assertEquals("W1AW", baseCall("w1aw/p")); assertEquals("W1AW", baseCall("VE3/W1AW")); assertEquals("DL1ABC", baseCall("DL1ABC/QRP"))
        for (bad in listOf("", "W1", "WAW", "123", "/P")) assertNull(bad, baseCall(bad))
    }

    private val asked = mutableListOf<String>()
    private fun show(log: MutableList<CallLogEntry>) {
        val list = mutableStateOf(log.toList())
        rule.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ActivationPage(list.value, ActivationPrefs(ctx), { "DM79ho" }, { asked += it; Park("Rocky Mountain National Park", "DM80") }, { "Jane Smith" }, { null },
                    onLog = { log.add(0, it.copy(id = next++)); list.value = log.toList() }, onEdit = {}, onExport = {}, now = { noon })
            }
        }
    }

    @Test fun logsFromAPark() {
        val log = mutableListOf<CallLogEntry>(); show(log)
        rule.onNodeWithText("Start").assertIsNotEnabled()
        rule.onNodeWithText("Park or summit number").performTextInput("k-0052")
        rule.mainClock.advanceTimeBy(1000); rule.waitUntil(5000) { asked.isNotEmpty() }; rule.waitForIdle()
        assertEquals(listOf("US-0052"), asked)
        rule.onNodeWithText("Start").performClick()
        rule.onNodeWithText("0 of 10").assertIsDisplayed()
        rule.onNodeWithText("Their callsign").performScrollTo().performTextInput("w1aw/p")
        rule.onNodeWithText("Log contact").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithText("Frequency, MHz").performScrollTo().performTextInput("14.06")
        rule.onNodeWithText("CW").performScrollTo().performClick()
        rule.onNodeWithText("Log contact").performScrollTo().assertIsEnabled().performClick()
        val c = log.single()
        assertEquals(listOf("W1AW/P", "US-0052", "5-9-9", "5-9-9", "CW", "DM79ho"), listOf(c.call, c.myPark, c.sent, c.received, c.mode, c.grid)); assertEquals(14.06, c.mhz!!, 0.0)
        rule.onNodeWithText("1 of 10").performScrollTo().assertIsDisplayed()
        // The same station again on the same band and mode is flagged, but can still be logged.
        rule.onNodeWithText("Their callsign").performScrollTo().performTextInput("W1AW/P")
        rule.onNodeWithText("Log anyway").performScrollTo().performClick()
        rule.onNodeWithText("1 of 10").performScrollTo().assertIsDisplayed(); assertEquals(2, log.size)
        assertEquals("still running after a restart", "US-0052", ActivationPrefs(ctx).current!!.park)
        rule.onNodeWithText("End activation").performScrollTo().performClick()
        assertNull(ActivationPrefs(ctx).current)
    }

    @Test fun summitsAreNotLookedUp() {
        show(mutableListOf())
        rule.onNodeWithText("Park or summit number").performTextInput("W6/CT-001")
        rule.mainClock.advanceTimeBy(2000); rule.waitForIdle()
        rule.onNodeWithText("Start").performClick(); rule.onNodeWithText("0 of 4").assertIsDisplayed()
        assertTrue(asked.isEmpty())
    }
}
