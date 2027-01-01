package com.eastmanlabs.hamcompanion.radio.uv5rmini

import com.eastmanlabs.hamcompanion.radio.RadioError
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HrlRemoteTest {
    private class Fake(var state: String) : MiniPort {
        val sent = mutableListOf<String>()
        override val incoming = Channel<ByteArray>(Channel.UNLIMITED)
        override suspend fun reopen() {}
        override val log: (String) -> Unit = {}
        override suspend fun write(bytes: ByteArray) {
            val c = String(bytes).trim(); sent += c
            // split across packets, with an unasked line in between
            val a = when (c) { "!state" -> "#rx open\r\n@$state\r\n@ok\r\n"; "!ping" -> "@pong x\r\n@ok\r\n"; "!key 1" -> "@err busy\r\n"; else -> "@ok\r\n" }
            a.toByteArray().toList().chunked(7).forEach { incoming.trySend(it.toByteArray()) }
        }
    }

    @Test fun readsState() = runTest {
        val s = HrlRemote(Fake("screen APP app PACKET freq 145.05000 RX rssi -120 quiet VFO 0")).state()
        assertEquals(HrlState("APP", "PACKET", 145_050_000, false), s)
        assertTrue(hrlState("screen MAIN freq 146.52000 TX rssi -60 carrier MR 3")!!.transmitting)
    }

    @Test fun refusals() = runTest {
        val f = Fake("screen APP app PACKET freq 145.05000 RX rssi -120 quiet VFO 0"); val r = HrlRemote(f)
        suspend fun fails(c: String) = runCatching { r.ask(c) }.exceptionOrNull() is RadioError
        assertTrue(fails("key 1"))
        assertTrue(fails("key 0")); assertFalse("!key 0" in f.sent)
        assertTrue(fails("w 0 0")); assertTrue(fails("up start")); assertTrue(fails("key PTT")); assertTrue(fails("state\r\n!key 0"))
        f.state = "screen MAIN freq 145.05000 RX rssi -120 quiet VFO 0"
        assertFalse(fails("key 0"))
    }
}
