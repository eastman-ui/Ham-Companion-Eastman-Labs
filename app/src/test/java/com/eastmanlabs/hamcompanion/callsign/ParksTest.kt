package com.eastmanlabs.hamcompanion.callsign

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class ParksTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun numbers() {
        assertEquals("US-0052", parkNumber(" us-0052 ")); assertEquals("US-0052", parkNumber("K-0052")); assertEquals("W6/CT-001", parkNumber("w6/ct-001"))
        for (bad in listOf("", "0052", "US-52", "W6/CT-1", "US-0052/../x", "W1AW")) assertNull(bad, parkNumber(bad))
    }

    @Test fun answers() {
        assertEquals(Park("Mount Rainier", "CN96dv"), parsePark("""{"reference":"US-0052","name":"Mount Rainier","latitude":46.8826,"longitude":-121.705,"grid4":"CN96","grid6":"CN96dv"}"""))
        assertEquals(Park("San Gorgonio Mountain", "DM14oc"), parsePark("""{"summitCode":"W6/CT-001","name":"San Gorgonio Mountain","locator":"DM14oc","latitude":34.1006,"longitude":-116.8286}"""))
        assertEquals("no grid given", "CN96dv", parsePark("""{"name":"Mount Rainier","latitude":46.8826,"longitude":-121.705}""")!!.grid)
        assertNull(parsePark("null")); assertThrows(IOException::class.java) { parsePark("<html>") }
    }

    private fun e(call: String, park: String? = null, grid: String? = null, guessed: Boolean = false) =
        CallLogEntry(0, call, null, call.hashCode().toLong(), "DM03vs", null, null, "", theirGrid = grid, gridGuessed = guessed, park = park)

    @Test fun parkBeatsTheLicenseTownButNotATypedGrid() = runBlocking {
        val log = CallLog(File(tmp.root, "log.json"))
        log.add(e("W1A", "US-0052")); log.add(e("W1B", "US-0052", "FN31pr", guessed = true)); log.add(e("W1C", "US-0052", "DM04"))
        log.add(e("W1D", "US-9999")); log.add(e("W1E"))
        val asked = mutableListOf<String>()
        placeContacts(log, { asked += it; if (it == "US-0052") Park("Mount Rainier", "CN96dv") else null }, { "NEWINGTON, CT" }) { 41.7 to -72.7 }
        val by = log.entries.value.associateBy { it.call }
        assertEquals("CN96dv", by["W1A"]!!.theirGrid); assertFalse(by["W1A"]!!.gridGuessed); assertEquals("Mount Rainier", by["W1A"]!!.parkName)
        assertEquals("CN96dv", by["W1B"]!!.theirGrid); assertEquals("DM04", by["W1C"]!!.theirGrid); assertEquals("Mount Rainier", by["W1C"]!!.parkName)
        assertEquals("FN31pq", by["W1D"]!!.theirGrid); assertEquals("FN31pq", by["W1E"]!!.theirGrid)
        assertEquals(listOf("US-0052", "US-9999"), asked.sorted())
    }

    @Test fun withoutInternetTheTownIsUsedUntilNextTime() = runBlocking {
        val log = CallLog(File(tmp.root, "log.json")); log.add(e("W1A", "US-0052"))
        placeContacts(log, { throw IOException("offline") }, { "NEWINGTON, CT" }) { 41.7 to -72.7 }
        assertEquals("FN31pq" to true, log.entries.value.single().let { it.theirGrid to it.gridGuessed })
        placeContacts(log, { Park("Mount Rainier", "CN96dv") }, { null }) { null }
        assertEquals("CN96dv" to false, log.entries.value.single().let { it.theirGrid to it.gridGuessed })
    }

    @Test fun adifNamesTheProgram() {
        val s = adif(listOf(e("W1A", "US-0052"), e("W1B", "W6/CT-001")), "")
        assertEquals(true, "<SIG:4>POTA<SIG_INFO:7>US-0052<POTA_REF:7>US-0052" in s); assertEquals(true, "<SOTA_REF:9>W6/CT-001" in s)
    }
}
