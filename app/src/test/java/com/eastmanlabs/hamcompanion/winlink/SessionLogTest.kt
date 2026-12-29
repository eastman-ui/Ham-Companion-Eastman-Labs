package com.eastmanlabs.hamcompanion.winlink

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class SessionLogTest {
    private val file = File.createTempFile("wl-log", ".json").apply { delete() }

    @Test fun keepsLastFiveSessions() {
        val log = SessionLog(file) { 0L }
        repeat(7) { i -> log.start("Session $i"); log.add('*', "line $i"); log.finish("done $i") }
        val past = SessionLog(file) { 0L }.past()
        assertEquals(listOf("Session 6", "Session 5", "Session 4", "Session 3", "Session 2"), past.map { it.first })
        assertEquals(listOf("line 6", "done 6"), past.first().second.map { it.text })
    }

    @Test fun protocolLinesKeptSeparately() {
        var t = 1_000L
        val log = SessionLog(file) { t++ }
        log.start("W8ABC-10")
        log.add('*', "Calling W8ABC-10, try 1 of 10"); log.add('>', "[HamCompanion-1.0-B2FHM$]"); log.add('<', ";PQ: 12345678")
        assertEquals(3, log.lines.value.size)
        assertEquals(listOf("Calling W8ABC-10, try 1 of 10"), log.lines.value.filter { it.kind == '*' }.map { it.text })
        assertEquals(1_000L, log.lines.value.first().at)
    }
}
