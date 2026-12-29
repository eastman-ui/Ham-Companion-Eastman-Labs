package com.eastmanlabs.hamcompanion

import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CrashLogTest {
    @Test fun keepsStackOnceThenClears() {
        val log = CrashLog(File.createTempFile("crash", ".txt").also { it.delete() })
        assertNull(log.take())
        log.record("main", IllegalArgumentException("Padding must be non-negative"))
        val text = log.take()!!
        assertTrue(text, text.contains("Padding must be non-negative") && text.contains("CrashLogTest"))
        assertNull(log.take())
    }
}
