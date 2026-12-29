package com.eastmanlabs.hamcompanion.winlink

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.eastmanlabs.hamcompanion.winlink.core.WlMessage
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class RoomMailboxTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), WinlinkDb::class.java)
        .allowMainThreadQueries().build()
    private val dao = db.mail()
    private val box = RoomMailbox(dao, "N0CALL")
    @After fun close() = db.close()

    private fun folder(f: String) = runBlocking { dao.folder(f).first() }

    @Test fun outboxRoundTripsThroughB2fMessage() = runBlocking {
        val row = composeOutbox("N0CALL", "W8AK", "Hello", "Field test", at = 1_000L)
        dao.insert(row)
        val m = box.outbound().single()
        assertEquals(row.mid, m.mid())
        assertEquals(listOf("W8AK"), m.to().map { WlMessage.address(it) })
        assertEquals("Hello", m.subject()); assertTrue(m.bodyText().startsWith("Field test"))
    }

    @Test fun sentMovesToSent() = runBlocking {
        val row = composeOutbox("N0CALL", "W8AK", "s", "b", at = 1L); dao.insert(row)
        box.sent(row.mid)
        assertEquals(listOf(row.mid), folder("sent").map { it.mid }); assertTrue(folder("outbox").isEmpty())
    }

    @Test fun deferredStaysInOutbox() = runBlocking {
        val row = composeOutbox("N0CALL", "W8AK", "s", "b", at = 1L); dao.insert(row)
        box.deferred(row.mid)
        assertEquals(listOf(row.mid), folder("outbox").map { it.mid })
    }

    @Test fun haveInboundDedupes() {
        val m = WlMessage.create("W8AK", listOf("N0CALL"), emptyList(), "Re: Hello", "got it", 2_000L)
        assertEquals(false, box.haveInbound(m.mid()))
        box.received(m, m.toBytes())
        assertEquals(true, box.haveInbound(m.mid()))
        runCatching { box.received(m, m.toBytes()) }
        val inbox = folder("inbox")
        assertEquals(1, inbox.size); assertEquals("W8AK", inbox[0].from); assertEquals("Re: Hello", inbox[0].subject)
    }

    @Test fun migratesDraftsOnce() = runBlocking {
        val store = DraftStore(File.createTempFile("drafts", ".json").apply { delete() })
        store.save(listOf(Draft("W8AK", "One", "first", 5L), Draft("bob@example.com", "Two", "second", 6L)))
        migrateDrafts(store, dao, "N0CALL")
        migrateDrafts(store, dao, "N0CALL")
        assertEquals(setOf("One", "Two"), folder("outbox").map { it.subject }.toSet())
        assertTrue(store.list().isEmpty())
    }

    @Test fun mailToYourselfArrivesAfterItWasSent() = runBlocking {
        val row = composeOutbox("N0CALL", "N0CALL", "test 1", "b", at = 1L); dao.insert(row)
        box.sent(row.mid)
        assertEquals(false, box.haveInbound(row.mid))
        box.received(WlMessage.parse(row.raw!!), row.raw!!)
        assertEquals(listOf(row.mid), folder("inbox").map { it.mid })
        assertEquals(listOf(row.mid), folder("sent").map { it.mid })
        assertEquals(true, box.haveInbound(row.mid))
    }

    @Test fun deferredIsNotOfferedAgainThisSession() = runBlocking {
        val row = composeOutbox("N0CALL", "W8AK", "s", "b", at = 1L); dao.insert(row)
        box.deferred(row.mid)
        assertTrue(box.outbound().isEmpty())
        assertEquals(1, RoomMailbox(dao, "N0CALL").outbound().size) // next session offers it again
    }

    @Test fun blankSubjectGetsPlaceholderAndLongIsCapped() {
        assertEquals("(no subject)", composeOutbox("N0CALL", "W8AK", "  ", "b", at = 1L).subject)
        assertEquals("(no subject)", WlMessage.parse(composeOutbox("N0CALL", "W8AK", "", "b", at = 1L).raw!!).subject())
        assertEquals(128, composeOutbox("N0CALL", "W8AK", "x".repeat(200), "b", at = 1L).subject.length)
    }
}
