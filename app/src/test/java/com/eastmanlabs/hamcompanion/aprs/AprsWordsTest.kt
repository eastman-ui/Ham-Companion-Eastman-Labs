package com.eastmanlabs.hamcompanion.aprs

import org.junit.Assert.assertEquals
import org.junit.Test

class AprsWordsTest {
    private fun words(info: String) = aprsWords(RawPacket("N0CALL-9", "APRS", emptyList(), info, Via.RF))

    @Test fun packetsReadAsWords() {
        assertEquals("52 mph SE · On the road", words("!3944.10N/10459.40Wk126/045/A=000000 On the road"))
        assertEquals("1,200 ft", words("!3944.10N/10459.40W>/A=001200"))
        assertEquals("Sent its position", words("!3944.10N/10459.40W>"))
        assertEquals("55°F · wind SE 3 mph · rain 0.00 in last hour · 1012 mb · humidity 88%", words("@300317z3944.10N/10459.40W_136/003g003t055r000p040P035h88b10116Station"))
        assertEquals("Two-way IGate", words("=3944.10NI10459.40W&PHG5040/Two-way IGate"))
        assertEquals("78 ft", aprsWords(RawPacket("N0CALL-9", "S4PYRY", emptyList(), "`.Jpl -/`\"4/}_%", Via.RF)))
        assertEquals("→ W1AW: hello", words(":W1AW     :hello{12"))
        assertEquals("→ W1AW: got message 12", words(":W1AW     :ack12"))
        assertEquals("On the air", words(">On the air"))
        assertEquals("Sent telemetry", words("T#123,010,020,030,040,050,00000000"))
        assertEquals("shown as it was sent", "BBS up", words("BBS\u0007 up\r"))
    }
}
