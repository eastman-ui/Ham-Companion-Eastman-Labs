package com.eastmanlabs.hamcompanion.aprs

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AprsRepositoryTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AprsDb::class.java)
        .allowMainThreadQueries().build()
    private val dao = db.aprs()
    private var clock = 1_000_000_000L
    private val repo = AprsRepository(dao, { "N0CALL" }, { clock }, { "N0CALL-7" })
    @After fun close() = db.close()

    private fun pkt(info: String, via: Via = Via.IS, src: String = "W6ABC-9", path: List<Hop> = emptyList(), gatedBy: String? = null) =
        RawPacket(src, "APRS", path, info, via, gatedBy)

    @Test fun nothingIsForMeWithoutACallsign() = runTest {
        val r = AprsRepository(dao, { "" }, { clock }, { "" })
        r.ingest(pkt(":W1AW-7   :hello{1")); r.ingest(pkt(":-7       :hello{2"))
        assertEquals(0, dao.inboxFlow().first().size)
    }

    @Test fun dedupMergesRf() = runTest {
        assertTrue(repo.ingest(pkt("!3345.00N/11817.00W>hi")))
        clock += 10_000
        assertFalse(repo.ingest(pkt("!3345.00N/11817.00W>hi ", via = Via.RF)))
        assertEquals(1, dao.rawFor("W6ABC-9").size)
        assertTrue(dao.station("W6ABC-9")!!.rfEver)
    }

    @Test fun tracksBothSources() = runTest {
        repo.ingest(pkt("!3345.00N/11817.00W>hi"))
        dao.station("W6ABC-9")!!.let { assertTrue(it.isEver); assertFalse(it.rfEver) }
        clock += 120_000
        repo.ingest(pkt("!3345.10N/11817.00W>moved", via = Via.RF))
        dao.station("W6ABC-9")!!.let { assertTrue(it.isEver); assertTrue(it.rfEver) }
    }

    @Test fun pathDigiTakesPacketSource() = runTest {
        repo.ingest(pkt(">x", via = Via.RF, path = listOf(Hop("N6PV-10", true))))
        dao.station("N6PV-10")!!.let { assertTrue(it.rfEver); assertFalse(it.isEver) }
    }

    @Test fun aRepeatedMessageIsReportedAgainButStoredOnce() = runTest {
        val got = mutableListOf<Aprs.MessageTo>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { repo.toMe.collect { got += it } }
        repo.ingest(pkt(":N0CALL-7 :Login [527]:{33", src = "WLNK-1")); clock += 60_000
        repo.ingest(pkt(":N0CALL-7 :Login [527]:{33", src = "WLNK-1")); repo.ingest(pkt(":W1AW     :hello{2"))
        assertEquals(listOf("33", "33"), got.map { it.id }); assertEquals(1, dao.inbox().size)
    }

    @Test fun outsideWindowNotDup() = runTest {
        repo.ingest(pkt(">status")); clock += 31_000; repo.ingest(pkt(">status"))
        assertEquals(2, dao.rawFor("W6ABC-9").size)
    }

    @Test fun positionAndWeatherStored() = runTest {
        repo.ingest(pkt("!3345.00N/11817.00W_220/004t077", src = "KJ6WX"))
        val s = dao.station("KJ6WX")!!
        assertEquals(33.75, s.lat!!, 1e-4); assertEquals("/_", s.symbol)
        assertEquals("77°F · wind SW 4 mph", s.weather)
    }

    @Test fun digiFromUsedHop() = runTest {
        repo.ingest(pkt(">x", via = Via.RF, path = listOf(Hop("N6PV-10", true), Hop("WIDE2-1", false), Hop("WIDE1", true))))
        assertTrue(dao.station("N6PV-10")!!.isDigi)
        assertNull(dao.station("WIDE2-1")); assertNull(dao.station("WIDE1"))
    }

    @Test fun igateFromQ() = runTest {
        repo.ingest(pkt(">x", gatedBy = "K6IG-10"))
        assertTrue(dao.station("K6IG-10")!!.isIgate)
    }

    @Test fun digiAndIgateFromSymbol() = runTest {
        repo.ingest(pkt("!3345.00N/11817.00W#", src = "D1")); repo.ingest(pkt("!3345.00NI11817.00W&", src = "I1"))
        assertTrue(dao.station("D1")!!.isDigi); assertTrue(dao.station("I1")!!.isIgate)
    }

    @Test fun inboxMatching() = runTest {
        listOf(":N0CALL   :one{1", ":N0CALL-7 :two{2", ":n0call   :three", ":N0CALLX  :nope", ":N0CALL   :ack5", ":W6XYZ    :other")
            .forEachIndexed { i, info -> clock += 60_000; repo.ingest(pkt(info, src = "S$i")) }
        val inbox = dao.inbox()
        assertEquals(listOf("three", "two", "one"), inbox.map { it.text })
    }

    @Test fun messageRetryNotDuplicated() = runTest {
        repo.ingest(pkt(":N0CALL   :hello{7")); clock += 60_000; repo.ingest(pkt(":N0CALL   :hello{7"))
        assertEquals(1, dao.inbox().size)
    }

    @Test fun sameReplyWithoutAnIdIsShownAgain() = runTest {
        repo.ingest(pkt(":N0CALL   :Low 52")); clock += 10_000; repo.ingest(pkt(":N0CALL   :Low 52"))
        assertEquals(1, dao.inbox().size) // the same packet heard twice
        clock += 60_000; repo.ingest(pkt(":N0CALL   :Low 52"))
        assertEquals(2, dao.inbox().size) // asked again, same answer
    }

    @Test fun gatedCopyOfAnInternetReplyIsNotShownTwice() = runTest {
        repo.ingest(pkt(":N0CALL   :Low 52", src = "WXBOT")); clock += 4_000
        repo.ingest(pkt("}WXBOT>APRS,TCPIP,KG6LJY-2*::N0CALL   :Low 52", via = Via.RF, src = "KG6LJY-2"))
        assertEquals(1, dao.inbox().size)
    }

    @Test fun pruneRemovesOld() = runTest {
        repo.ingest(pkt("!3345.00N/11817.00W>", src = "OLD"))
        repo.ingest(pkt(":N0CALL   :old msg", src = "OLD"))
        clock += 23 * 3_600_000L
        repo.ingest(pkt("!3345.00N/11817.00W>", src = "NEW"))
        clock += 2 * 3_600_000L
        repo.prune(24)
        assertNull(dao.station("OLD")); assertTrue(dao.rawFor("OLD").isEmpty()); assertTrue(dao.inbox().isEmpty())
        assertTrue(dao.track("OLD").isEmpty())
        assertEquals("NEW", dao.station("NEW")!!.call)
    }

    @Test fun trackSkipsJitter() = runTest {
        repo.ingest(pkt("!3345.00N/11817.00W>a")); clock += 60_000
        repo.ingest(pkt("!3345.005N/11817.00W>b".replace("3345.005N", "3345.01N"))) // ~18 m
        clock += 60_000
        repo.ingest(pkt("!3345.10N/11817.00W>c")) // ~185 m
        assertEquals(2, dao.track("W6ABC-9").size)
    }

    @Test fun inBoxOnlyPositioned() = runTest {
        repo.ingest(pkt("!3345.00N/11817.00W>", src = "P")); repo.ingest(pkt(">no position", src = "N"))
        assertEquals(listOf("P"), dao.inBox(33.0, -119.0, 34.0, -118.0).map { it.call })
    }

    @Test fun rowShowsWhatWasLastSent() = runTest {
        repo.ingest(pkt(">Ham Companion test", src = "N0CALL-7"))
        repo.ingest(pkt(":WXBOT    :41.7192/-83.7076 current{4", src = "N0CALL-7"))
        val s = dao.station("N0CALL-7")!!
        assertEquals("→ WXBOT: 41.7192/-83.7076 current", s.lastPacket)
        assertEquals("Ham Companion test", s.comment) // the comment is kept, just not shown over newer traffic
        repo.ingest(pkt("!3345.00N/11817.00W>moving", src = "N0CALL-7"))
        assertEquals(null, dao.station("N0CALL-7")!!.lastPacket) // a position brings the comment back
    }

    @Test fun acksForAnotherOfMyRadiosAreIgnored() = runTest {
        repo.ingest(pkt(":N0CALL-8 :ack5", src = "W8AK")); repo.ingest(pkt(":N0CALL   :rej6", src = "W8AK"))
        assertTrue(dao.acks().isEmpty())
    }

    @Test fun acksForMeStoredOutsideInbox() = runTest {
        repo.ingest(pkt(":N0CALL-7 :ack5", src = "W8AK")); repo.ingest(pkt(":N0CALL-7 :ack5", src = "W8AK")) // IGate + RF copy
        repo.ingest(pkt(":N0CALL-7 :rej6", src = "W8AK")); repo.ingest(pkt(":W6XYZ    :ack7", src = "W8AK"))
        assertEquals(listOf(AprsAck("W8AK", "5", clock), AprsAck("W8AK", "6", clock, rejected = true)), dao.acks().sortedBy { it.id })
        assertTrue(dao.inbox().isEmpty())
    }
}
