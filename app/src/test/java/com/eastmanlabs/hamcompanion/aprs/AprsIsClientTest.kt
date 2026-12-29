package com.eastmanlabs.hamcompanion.aprs

import com.eastmanlabs.hamcompanion.radio.LinkState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

class AprsIsClientTest {
    @Test fun loginIsReceiveOnly() =
        assertEquals("user N0CALL pass -1 vers HamCompanion 0.2 filter r/1/2/3", loginLine("N0CALL", "r/1/2/3"))

    @Test fun filterFormat() = assertEquals("r/33.74/-118.29/100 g/N0CALL*", rangeFilter(33.7412, -118.2911, 100, "N0CALL"))

    @Test fun noAreaBeforeTheFirstFix() = assertEquals("g/W1AW*", callFilter("W1AW"))

    @Test fun refilterThreshold() {
        // 1 degree of latitude is about 111.2 km.
        assertFalse(needsRefilter(33.0, -118.0, 33.0 + 24 / 111.2, -118.0, 100))
        assertTrue(needsRefilter(33.0, -118.0, 33.0 + 26 / 111.2, -118.0, 100))
    }

    /** A fake APRS-IS server: each accepted connection gets the next script; records what clients send. */
    private class FakeServer(scripts: List<List<String>>) {
        val server = ServerSocket(0)
        val received = CopyOnWriteArrayList<String>()
        init {
            thread(isDaemon = true) {
                for (script in scripts) {
                    val s = server.accept()
                    val r = s.getInputStream().bufferedReader()
                    received += r.readLine()
                    thread(isDaemon = true) { runCatching { while (true) received += (r.readLine() ?: break) } }
                    val w = s.getOutputStream().bufferedWriter()
                    script.forEach { w.write(it + "\r\n") }; w.flush()
                    Thread.sleep(200)
                    s.close()
                }
            }
        }
    }

    @Test fun streamsAndSkipsComments() = runBlocking(Dispatchers.IO) {
        val srv = FakeServer(listOf(listOf("# aprsc 2.1.19", "# logresp N0CALL unverified, server T2TEST", "A>B:>one", "C>D:>two")))
        val client = AprsIsClient("127.0.0.1", srv.server.localPort, backoffMs = listOf(10L))
        val got = withTimeout(5_000) { client.lines("N0CALL") { "r/1/2/3" }.take(2).toList() }
        assertEquals(listOf("A>B:>one", "C>D:>two"), got)
        assertEquals(listOf("user N0CALL pass -1 vers HamCompanion 0.2 filter r/1/2/3"), srv.received.toList())
    }

    @Test fun reconnectsAfterDrop() = runBlocking(Dispatchers.IO) {
        val srv = FakeServer(listOf(listOf("A>B:>one"), listOf("C>D:>two")))
        val client = AprsIsClient("127.0.0.1", srv.server.localPort, backoffMs = listOf(10L))
        val got = withTimeout(5_000) { client.lines("N0CALL") { "r/1/2/3" }.take(2).toList() }
        assertEquals(listOf("A>B:>one", "C>D:>two"), got)
    }

    /** Stopping before the connection is up must not leave a read waiting for its 90 s timeout. */
    @Test fun stoppedWhileConnectingEndsPromptly() = runBlocking(Dispatchers.IO) {
        val server = ServerSocket(0)
        val accepted = CopyOnWriteArrayList<java.net.Socket>()
        thread(isDaemon = true) { while (true) accepted += (runCatching { server.accept() }.getOrNull() ?: break) }
        val client = AprsIsClient("127.0.0.1", server.localPort, backoffMs = listOf(10L))
        val session = launch(start = CoroutineStart.LAZY) { client.lines("N0CALL") { "r/1/2/3" }.collect {} }
        // Unconfined: cancels inside the client's own "Connecting" update, before it opens the socket.
        val stop = launch(Dispatchers.Unconfined) { client.state.first { it == LinkState.Connecting }; session.cancel() }
        try {
            session.start(); stop.join()
            withTimeout(5_000) { session.join() }
            assertEquals(LinkState.Off, client.state.value)
        } finally { server.close(); accepted.forEach { it.close() } }
    }

    /** Review finding: a cancelled old session must not reset the newer session's state or writer. */
    @Test fun oldSessionDoesNotClobberNewOne() = runBlocking(Dispatchers.IO) {
        val server = ServerSocket(0)
        val received = CopyOnWriteArrayList<String>()
        thread(isDaemon = true) {
            while (true) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { runCatching { val r = s.getInputStream().bufferedReader(); while (true) received += (r.readLine() ?: break) } }
            }
        }
        val client = AprsIsClient("127.0.0.1", server.localPort, backoffMs = listOf(10L))
        val a = launch { client.lines("N0CALL") { "r/1/2/3" }.collect {} }
        withTimeout(5_000) { client.state.first { it == LinkState.Connected } }
        a.cancel()
        val b = launch { client.lines("N0CALL") { "r/1/2/3" }.collect {} }
        withTimeout(5_000) { while (received.count { it.startsWith("user ") } < 2) delay(20) }
        withTimeout(5_000) { a.join() } // old session must end promptly, not at the next keepalive
        delay(100)
        assertEquals(LinkState.Connected, client.state.value)
        client.setFilter("r/9/9/9")
        withTimeout(5_000) { while ("#filter r/9/9/9" !in received) delay(20) }
        b.cancel(); server.close()
    }
}
