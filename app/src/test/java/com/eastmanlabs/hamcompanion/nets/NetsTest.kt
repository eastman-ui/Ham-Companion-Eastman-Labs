package com.eastmanlabs.hamcompanion.nets

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.eastmanlabs.hamcompanion.callsign.CallLogEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.DayOfWeek
import java.time.DayOfWeek.MONDAY
import java.time.DayOfWeek.THURSDAY
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
class NetsTest {
    @get:Rule val rule = createComposeRule()
    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()
    private val denver = ZoneId.of("America/Denver")
    private val net = Net(1, "Club net", 146.94, setOf(MONDAY, THURSDAY), LocalTime.of(19, 0), 15, "Tone 103.5")
    /** Thursday. */
    private fun at(h: Int, m: Int = 0, day: Int = 31) = ZonedDateTime.of(2026, 12, day, h, m, 0, 0, denver)
    private fun next(from: ZonedDateTime) = net.next(from.toInstant(), denver)!!

    @Test fun findsTheNextOne() {
        assertEquals(at(19), next(at(12))); assertEquals("it starts now", at(19), next(at(19))); assertEquals("over: the Monday after", ZonedDateTime.of(2027, 1, 4, 19, 0, 0, 0, denver), next(at(19, 1)))
        val weekly = net.copy(days = setOf(THURSDAY)); assertEquals(at(19).plusDays(7), weekly.next(at(20).toInstant(), denver))
    }

    @Test fun keepsItsHourWhenTheClocksChange() {
        val sunday = net.copy(days = setOf(DayOfWeek.SUNDAY)); val n = sunday.next(ZonedDateTime.of(2027, 3, 13, 12, 0, 0, 0, denver).toInstant(), denver)!!
        assertEquals(19, n.hour); assertEquals(14, n.dayOfMonth)
    }

    @Test fun remindsOnceBeforeEach() {
        assertEquals(at(18, 45).toInstant(), net.nextReminder(at(12).toInstant(), denver))
        assertEquals("just reminded, so not again", 4, net.nextReminder(at(18, 45).toInstant(), denver)!!.atZone(denver).dayOfMonth)
        assertNull(net.copy(remind = null).nextReminder(at(12).toInstant(), denver))
    }

    @Test fun words() {
        assertEquals("Today, in 40 min", whenText(at(19), at(18, 20))); assertEquals("Today, in 7 h", whenText(at(19), at(12))); assertEquals("Today, in 1 h 30 min", whenText(at(19), at(17, 30)))
        assertEquals("Tomorrow", whenText(at(19), at(23, 0, 30))); assertEquals("Thursday", whenText(at(19), at(12, 0, 28))); assertEquals("Starting now", whenText(at(19), at(19)))
        assertEquals("Mon, Thu", daysText(net.days)); assertEquals("Every day", daysText(DayOfWeek.entries.toSet())); assertEquals("Weekdays", daysText(DayOfWeek.entries.take(5).toSet()))
    }

    @Test fun savedAndReadBack() {
        assertEquals(listOf(net), netsFrom(netsJson(listOf(net)))); assertTrue(netsFrom("junk").isEmpty()); assertTrue(netsFrom(null).isEmpty())
        assertEquals("a damaged one is left out", listOf(net), netsFrom(netsJson(listOf(net)).dropLast(1) + """,{"id":2,"name":"x","days":[9],"time":"25:00"}]"""))
        val s = NetSession("Club net", 146.94, 5, listOf(CheckIn("W1AW", null, 6, true))); assertEquals(s, sessionFrom(sessionJson(s))); assertNull(sessionFrom("{"))
    }

    @Test fun listToShare() {
        val t = at(19).toInstant().toEpochMilli()
        assertEquals("Club net\nThursday, December 31, 2026, 7:00 PM · 146.940 MHz\n2 check-ins\n\n1. W1AW Jane Smith 7:00 PM\n2. W1AB 7:01 PM (traffic)",
            NetSession("Club net", 146.94, t, listOf(CheckIn("W1AW", "Jane Smith", t), CheckIn("W1AB", null, t + 60_000, true))).report(denver))
    }

    @Test fun alarmIsSetAndTakenAway() {
        val alarms = shadowOf(ctx.getSystemService(AlarmManager::class.java))
        NetPrefs(ctx).nets = listOf(net); NetReminders.schedule(ctx); assertEquals(1, alarms.scheduledAlarms.size)
        NetPrefs(ctx).nets = emptyList(); NetReminders.schedule(ctx); assertEquals(0, alarms.scheduledAlarms.size)
    }

    @Test fun notifiesOnlyForTheNetThatIsDue() {
        shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>()).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val due = ZonedDateTime.now().withSecond(0).withNano(0); val start = due.plusMinutes(15)
        val soon = Net(1, "Club net", 146.94, setOf(start.dayOfWeek), start.toLocalTime(), 15); val other = Net(2, "Other", null, setOf(start.plusDays(2).dayOfWeek), LocalTime.NOON, 15)
        NetPrefs(ctx).nets = listOf(soon, other); val nm = shadowOf(ctx.getSystemService(NotificationManager::class.java))
        NetReminders().onReceive(ctx, Intent("com.eastmanlabs.hamcompanion.NET").putExtra("at", due.toInstant().toEpochMilli()))
        assertEquals(1, nm.size()); nm.setNotificationsEnabled(true)
        NetReminders().onReceive(ctx, Intent(Intent.ACTION_BOOT_COMPLETED)); assertEquals("a restart only sets the alarm", 1, nm.size())
    }

    @Test fun takesCheckIns() {
        var added = emptyList<CallLogEntry>(); val prefs = NetPrefs(ctx).apply { nets = listOf(net) }
        rule.setContent { NetsPage(prefs, { if (it == "W1AW") "Jane Smith" else null }, { added = it }, {}) }
        rule.onNodeWithText("Check-ins").performClick()
        for (c in listOf("w1aw", "W1AB")) { rule.onNodeWithText("Callsign").performScrollTo().performTextInput(c); rule.onNodeWithText("Check in").performScrollTo().performClick(); rule.waitUntil(5000) { prefs.session!!.list.any { it.call == c.uppercase() } } }
        rule.onNodeWithText("1. W1AW").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Callsign").performScrollTo().performTextInput("W1AW/M"); rule.onNodeWithText("Already number 1").assertExists(); rule.onNodeWithText("Check in").assertIsNotEnabled()
        rule.onNodeWithText("End").performScrollTo().performClick(); rule.onNodeWithText("Add to contacts").performClick()
        assertEquals(listOf("W1AW", "W1AB"), added.map { it.call }); assertEquals("Jane Smith", added[0].name); assertNull("nothing made up", added[0].mode); assertNull(prefs.session)
    }
}
