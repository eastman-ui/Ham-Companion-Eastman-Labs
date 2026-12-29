package com.eastmanlabs.hamcompanion.map

import com.eastmanlabs.hamcompanion.station.Tone
import com.eastmanlabs.hamcompanion.station.rpt
import org.junit.Assert.assertEquals
import org.junit.Test

class StationFormatTest {
    @Test fun ctcss() = assertEquals("tone 103.5 Hz", toneLabel(Tone.Ctcss(103.5)))
    @Test fun dcs() = assertEquals("tone DCS 023", toneLabel(Tone.Dcs(23)))
    @Test fun none() = assertEquals("no tone", toneLabel(Tone.None))
    @Test fun minus() = assertEquals("offset −600 kHz", offsetLabel(rpt("X", 146.88, input = 146.28)))
    @Test fun plus() = assertEquals("offset +5 MHz", offsetLabel(rpt("X", 444.85, input = 449.85)))
    @Test fun oddSplit() = assertEquals("offset −250.3 kHz", offsetLabel(rpt("X", 446.525, input = 446.2747)))
    @Test fun simplex() = assertEquals("simplex", offsetLabel(rpt("X", 146.52, input = 146.52)))
    @Test fun freq() = assertEquals("146.880 MHz", freqLabel(146.88))
    @Test fun milesNull() = assertEquals("—", distanceLabel(null, null))
    @Test fun miles() = assertEquals("6.2 mi E", distanceLabel(6.234, "E"))
}
