package com.eastmanlabs.hamcompanion.station

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class HearHamParserTest {
    private val asOf = LocalDate.of(2026, 12, 20)
    private val all = parseHearHam(javaClass.classLoader!!.getResourceAsStream("hearham-sample.json")!!, asOf)
    private fun get(call: String) = all.single { it.callsign == call }

    @Test fun keepsOnAirWithCoordinates() = assertEquals(12, all.size)
    @Test fun skipsOffAirAndNoCoordinates() {
        val calls = all.map { it.callsign }
        listOf("N1WPN", "VE3XCN", "W6RBC", "KK7ISV").forEach { assertTrue("$it should be skipped", it !in calls) }
    }
    @Test fun plainRepeater() {
        val s = get("W8HHF")
        assertEquals(442.85, s.outputMhz, 1e-6); assertEquals(447.85, s.inputMhz, 1e-6)
        assertEquals(Tone.Ctcss(103.5), s.txTone); assertEquals(Tone.None, s.rxTone)
        assertEquals("FM", s.mode); assertEquals(StationKind.Repeater, s.kind)
        assertEquals("Toledo, OH", s.city); assertEquals("hearham", s.source); assertEquals(asOf, s.asOf)
        assertEquals("hearham:8982", s.id)
    }
    @Test fun dmrColorCodeWithTone() { val s = get("IR3ZVR"); assertEquals("DMR", s.mode); assertEquals(Tone.Ctcss(131.8), s.txTone) }
    @Test fun dmrColorCodeOnlyIsNoTone() { val s = get("N8LPQ"); assertEquals("DMR", s.mode); assertEquals(Tone.None, s.txTone) }
    @Test fun dcsPrefixDCS() = assertEquals(Tone.Dcs(432), get("W7XDX").txTone)
    @Test fun dcsPrefixDAndNarrow() {
        val s = get("W1KK")
        assertEquals(Tone.Dcs(271), s.txTone); assertEquals(Tone.Ctcss(100.0), s.rxTone)
        assertEquals("FM", s.mode); assertTrue(s.notes!!.contains("Narrow FM"))
    }
    @Test fun mixedModeIsFm() { val s = get("KC1UKH"); assertEquals("FM", s.mode); assertEquals(Tone.Ctcss(103.5), s.txTone) }
    @Test fun nacPrefixedTone() = assertEquals(Tone.Ctcss(100.0), get("K1TQY").txTone)
    @Test fun zeroAndBlankAreNoTone() { assertEquals(Tone.None, get("VE7BYN").txTone); assertEquals(Tone.None, get("VE3ERX").txTone) }
}

class ParseToneTest {
    @Test fun wholeNumberTone() = assertEquals(Tone.Ctcss(123.0), parseTone("123"))
    @Test fun wholeNumberHundred() = assertEquals(Tone.Ctcss(100.0), parseTone(" 100 "))
    @Test fun plPrefixed() = assertEquals(Tone.Ctcss(77.0), parseTone("PL 77"))
    @Test fun nacNotATone() = assertEquals(Tone.Ctcss(100.0), parseTone("NAC117/100.0"))
    @Test fun outOfRangeIntegerIsNotTone() = assertEquals(Tone.None, parseTone("432"))
}
