package com.eastmanlabs.hamcompanion.callsign

import com.eastmanlabs.hamcompanion.geo.gridCenter
import com.eastmanlabs.hamcompanion.geo.greatCircle
import com.eastmanlabs.hamcompanion.geo.maidenhead
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class ContactsTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun e(call: String = "W1AW", mine: String? = "DM03vs", theirs: String? = "FN31pr", guessed: Boolean = false) =
        CallLogEntry(0, call, null, 1_000, mine, null, null, "", theirGrid = theirs, gridGuessed = guessed)

    @Test fun gridCenterIsInsideItsSquare() {
        for (g in listOf("FN31pr", "DM03vs", "AA00aa", "RR99xx", "FN31")) {
            val (la, lo) = gridCenter(g)!!; assertTrue(g, maidenhead(la, lo).startsWith(g))
        }
        for (bad in listOf("", "FN3", "FN31p", "ZZ99", "FN31zz", "W1AW")) assertNull(bad, gridCenter(bad))
    }

    @Test fun distances() {
        assertEquals(2515.5, e().miles!!, 1.0); assertTrue(e().distanceText()!!.matches(Regex("2,\\d{3} mi (NE|E)")))
        assertTrue(e(guessed = true).distanceText()!!.startsWith("about 2,")); assertEquals("under 5 mi", e(theirs = "DM03vs").distanceText())
        assertNull(e(mine = null).distanceText()); assertNull(e(theirs = null).distanceText())
    }

    @Test fun lineOverThePacificDoesNotJumpAcrossTheMap() {
        val p = greatCircle(34.0 to -118.0, 35.0 to 139.0)
        assertTrue(p.zipWithNext().all { (a, b) -> kotlin.math.abs(a.second - b.second) < 20 })
        assertEquals(35.0, p.last().first, 1e-6); assertEquals(139.0 - 360, p.last().second, 1e-6)
        assertTrue("goes north of both ends", p.maxOf { it.first } > 45)
        assertEquals(2, greatCircle(1.0 to 1.0, 1.0 to 1.0).size)
    }

    @Test fun reports() {
        for (ok in listOf("", "5-5", "3-1", "59", "5/9", "599", "5-9-9", "59+20", "-12", "+05")) assertTrue(ok, reportOk(ok))
        for (bad in listOf("5", "6-5", "5-0", "5-", "0-0", "5999")) assertFalse(bad, reportOk(bad))
        assertEquals("599", reportDigits("5-9-9")); assertNull(reportDigits("junk")); assertNull(reportDigits(null))
    }

    @Test fun reportsFromTheButtons() {
        assertEquals("5-9", reportFrom(5, 9, "FM")); assertEquals("5-9-9", reportFrom(5, 9, "CW")); assertEquals("3-4-7", reportFrom(3, 4, "CW", "5-9-7"))
        assertEquals(5 to 7, reportParts("57")); assertNull(reportParts("-12")); assertNull(reportParts(""))
        assertEquals("-05", dbReport(-5)); assertEquals("+12", dbReport(12)); assertEquals("+00", dbReport(0))
        for (db in -30..20) { assertTrue(reportOk(dbReport(db))); assertEquals(db, reportDb(dbReport(db))) }
    }

    @Test fun typedReportsAreTidied() {
        for ((typed, saved) in listOf("59" to "5-9", "5/9" to "5-9", " 599 " to "5-9-9", "59+20" to "5-9+20", "5-7" to "5-7", "-12" to "-12", "" to null, " " to null))
            assertEquals(saved, tidyReport(typed))
        assertEquals("junk stays, so it can be fixed", "5999", tidyReport("5999"))
    }

    @Test fun days() {
        val today = java.time.LocalDate.of(2027, 1, 1)
        assertEquals("Today", dayLabel(today, today)); assertEquals("Yesterday", dayLabel(today.minusDays(1), today))
        assertEquals("December 30, 2026", dayLabel(today.minusDays(2), today)); assertEquals("Sunday, January 3", dayLabel(today.plusDays(2), today))
    }

    @Test fun licensePlacesOnlyContactsWithoutOne() = kotlinx.coroutines.runBlocking {
        val log = CallLog(File(tmp.root, "log.json"))
        log.add(e("N6ABC", theirs = "DM12")); log.add(e("W1AW", theirs = null)); log.add(e("W1XX", theirs = null)); log.add(e("DL1ABC", theirs = null))
        var asked = 0
        placeContacts(log, { null }, { if (it.startsWith("W1")) "NEWINGTON, CT" else null }) { asked++; 41.7 to -72.7 }
        assertEquals("one lookup for one town", 1, asked)
        val saved = CallLog(File(tmp.root, "log.json")).entries.value.associateBy { it.call }
        assertEquals("DM12" to false, saved["N6ABC"]!!.let { it.theirGrid to it.gridGuessed })
        assertEquals("FN31pq" to true, saved["W1AW"]!!.let { it.theirGrid to it.gridGuessed })
        assertNull(saved["DL1ABC"]!!.theirGrid)
    }

    @Test fun reportsAndPlaceAreKeptOnThePhone() {
        val f = File(tmp.root, "log.json"); CallLog(f).add(e(guessed = true).copy(sent = "5-5", received = "3-1"))
        val r = CallLog(f).entries.value.single()
        assertEquals(listOf("5-5", "3-1", "FN31pr", true), listOf(r.sent, r.received, r.theirGrid, r.gridGuessed))
        assertEquals("Sent 5-5 · Received 3-1", r.reportText())
    }
}
