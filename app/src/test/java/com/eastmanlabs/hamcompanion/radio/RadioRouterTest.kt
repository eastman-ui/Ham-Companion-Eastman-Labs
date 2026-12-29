package com.eastmanlabs.hamcompanion.radio

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class RadioRouterTest {
    private fun event() = byteArrayOf(0, 2, 0, 9, 2, 0x80.toByte(), 1)
    private val reply = byteArrayOf(0, 2, 0x80.toByte(), 13, 0, 7)

    @Test fun eventsBetweenRequestAndReplyAreKept() = runTest {
        val incoming = Channel<ByteArray>(Channel.UNLIMITED)
        val router = RadioRouter(backgroundScope, incoming)
        val events = async { router.events.take(3).toList() }
        testScheduler.runCurrent()
        val got = async { router.awaitReply(0x800D, 3_000) }
        testScheduler.runCurrent()
        listOf(event(), event(), reply, event()).forEach { incoming.send(it) }
        assertArrayEquals(reply, got.await())
        assertEquals(3, events.await().size)
    }

    @Test fun classifiesRegisterReplyAndEvent() {
        val e = classify(byteArrayOf(0, 2, 0, 9, 2, 0x80.toByte(), 1, 2)) as Incoming.Event
        assertEquals(2, e.type)
        assertArrayEquals(byteArrayOf(0x80.toByte(), 1, 2), e.body)
        assertEquals(0x8006, (classify(byteArrayOf(0, 2, 0x80.toByte(), 6, 0)) as Incoming.Reply).command)
        assert(classify(byteArrayOf(0, 3, 0, 9)) is Incoming.Other)
        assertArrayEquals(byteArrayOf(0, 2, 0, 6, 1), encodeRegisterEvent(EVENT_HT_STATUS_CHANGED))
    }
}
