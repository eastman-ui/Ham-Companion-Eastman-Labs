package com.eastmanlabs.hamcompanion.callsign

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CallLogTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun e(call: String, at: Long, note: String = "") = CallLogEntry(0, call, "Jane Smith", at, "DM03vs", "San Pedro", 146.52, note)

    @Test fun addPersistsNewestFirst() {
        val f = tmp.newFile("calllog.json").also { it.delete() }
        CallLog(f).apply { add(e("N6ABC", 1_000)); add(e("W6XYZ", 2_000)) }
        val l = CallLog(f).entries.value
        assertEquals(listOf("W6XYZ", "N6ABC"), l.map { it.call })
        assertTrue(l[0].id != l[1].id)
    }

    @Test fun deleteRemoves() {
        val log = CallLog(tmp.newFile("a.json").also { it.delete() })
        log.add(e("N6ABC", 1_000)); log.add(e("W6XYZ", 2_000))
        log.delete(log.entries.value.first { it.call == "N6ABC" }.id)
        assertEquals(listOf("W6XYZ"), log.entries.value.map { it.call })
    }

    @Test fun updateChangesNote() {
        val log = CallLog(tmp.newFile("u.json").also { it.delete() })
        log.add(e("N6ABC", 1_000))
        log.update(log.entries.value[0].copy(note = "QSL sent"))
        assertEquals("QSL sent", log.entries.value[0].note)
    }

    @Test fun csvQuotesCommasAndQuotes() {
        val log = CallLog(tmp.newFile("b.json").also { it.delete() })
        log.add(e("N6ABC", 1_000, note = "He said \"hi\", ok"))
        val lines = log.csv().lines()
        assertEquals("call,name,date,time,grid,place,mhz,mode,sent,received,park_summit,their_grid,miles,note,my_park_summit", lines[0])
        assertTrue(lines[1], lines[1].endsWith(",\"He said \"\"hi\"\", ok\","))
        assertTrue(lines[1], lines[1].startsWith("N6ABC,Jane Smith,"))
    }

    @Test fun corruptFileStartsEmpty() {
        val f = tmp.newFile("c.json").apply { writeText("{{") }
        val log = CallLog(f)
        assertTrue(log.entries.value.isEmpty())
        assertEquals("{{", f.readText())
    }
}
