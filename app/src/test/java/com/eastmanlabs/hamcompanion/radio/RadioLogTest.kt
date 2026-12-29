package com.eastmanlabs.hamcompanion.radio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioLogTest {
    @Test fun logKeepsNewest400() {
        RadioLog.clear()
        repeat(450) { RadioLog.note("line $it") }
        val l = RadioLog.lines.value
        assertEquals(400, l.size)
        assertTrue(l.first(), l.first().endsWith("line 50")); assertTrue(l.last().endsWith("line 449"))
    }
}
