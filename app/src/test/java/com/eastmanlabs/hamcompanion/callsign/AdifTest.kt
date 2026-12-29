package com.eastmanlabs.hamcompanion.callsign

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdifTest {
    private val at = java.time.Instant.parse("2026-12-30T01:05:09Z").toEpochMilli()
    private fun e(mhz: Double? = 146.52, mode: String? = "FM", name: String? = "Jane Smith", note: String = "") =
        CallLogEntry(1, "N6ABC", name, at, "DM03vs", "San Pedro, California", mhz, note, mode)

    /** Reads a record the way a logging program does: by the stated lengths. */
    private fun fields(record: String): Map<String, String> {
        val out = mutableMapOf<String, String>(); var i = 0
        while (true) {
            val open = record.indexOf('<', i); if (open < 0) return out
            val close = record.indexOf('>', open); val tag = record.substring(open + 1, close).split(":")
            if (tag.size == 1) return out
            val n = tag[1].toInt(); out[tag[0]] = record.substring(close + 1, close + 1 + n); i = close + 1 + n
        }
    }
    private fun one(e: CallLogEntry, my: String = "W1AW") = fields(adif(listOf(e), my).substringAfter("<EOH>"))

    @Test fun writesTimeInUtcWithBandAndMode() {
        val f = one(e())
        assertEquals("N6ABC", f["CALL"]); assertEquals("20261230", f["QSO_DATE"]); assertEquals("010509", f["TIME_ON"])
        assertEquals("2m", f["BAND"]); assertEquals("146.52", f["FREQ"]); assertEquals("FM", f["MODE"])
        assertEquals("W1AW", f["STATION_CALLSIGN"]); assertEquals("DM03vs", f["MY_GRIDSQUARE"]); assertEquals("San Pedro", f["MY_CITY"])
        assertFalse("the grid is mine, not theirs", "GRIDSQUARE" in f)
    }

    @Test fun leavesOutWhatIsNotKnown() {
        val f = one(e(mhz = null, mode = null, name = null), my = "")
        assertEquals(setOf("CALL", "QSO_DATE", "TIME_ON", "MY_GRIDSQUARE", "MY_CITY"), f.keys)
        assertFalse("GMRS has no ham band", "BAND" in one(e(mhz = 462.55)))
    }

    @Test fun reportsAndTheirGrid() {
        val f = one(e().copy(sent = "5-5", received = "3-1", theirGrid = "FN31pr"))
        assertEquals("55", f["RST_SENT"]); assertEquals("31", f["RST_RCVD"]); assertEquals("FN31pr", f["GRIDSQUARE"])
        assertFalse("a town from the license isn't where they were", "GRIDSQUARE" in one(e().copy(theirGrid = "FN31pr", gridGuessed = true)))
        assertEquals("-12", one(e().copy(sent = "-12"))["RST_SENT"])
    }

    @Test fun digitalModesUseTheParentMode() {
        assertEquals("MFSK" to "JS8", one(e(mode = "JS8")).let { it["MODE"] to it["SUBMODE"] })
        assertEquals("DIGITALVOICE" to "DMR", one(e(mode = "DMR")).let { it["MODE"] to it["SUBMODE"] })
    }

    @Test fun lengthsHoldWithAccentsTagsAndLineBreaks() {
        val f = one(e(name = "José", note = "He said \u201Chi\u201D\n<EOR> 73"))
        assertEquals("Jose", f["NAME"]); assertEquals("He said \"hi\" <EOR> 73", f["COMMENT"])
    }

    @Test fun oneRecordForEachContact() {
        val s = adif(listOf(e(), e()), "W1AW")
        assertEquals(2, Regex("<EOR>").findAll(s).count()); assertTrue("<ADIF_VER:5>3.1.4" in s)
    }
}
