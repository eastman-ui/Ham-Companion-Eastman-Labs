package com.eastmanlabs.hamcompanion.winlink

import com.eastmanlabs.hamcompanion.radio.FakeRadio
import com.eastmanlabs.hamcompanion.winlink.core.Ax25Frame
import com.eastmanlabs.hamcompanion.winlink.core.ByteStream
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

/** A scripted RMS gateway on the other end of the radio: answers SABM, acks I frames, can send text. */
private class Gateway(val radio: FakeRadio, val call: String = "W8ABC-10") {
    var answer = true
    val got = ByteArrayOutputStream()
    private var seen = 0; private var vr = 0; private var vs = 0
    private val parts = ByteArrayOutputStream()
    private var peer = ""

    suspend fun pump() {
        while (seen < radio.transmitted.size) {
            val body = radio.transmitted[seen++]
            parts.write(body, 1, body.size - 1)
            if (body[0].toInt() and 0x80 == 0) continue // more fragments to come
            val f = Ax25Frame.parse(parts.toByteArray()); parts.reset()
            if (f == null || f.destination != call) continue
            peer = f.source
            when (f.kind) {
                Ax25Frame.Kind.SABM -> if (answer) hear(0x63 or 0x10, command = false)
                Ax25Frame.Kind.I -> { got.write(f.info); vr = (f.ns + 1) % 8; hear((vr shl 5) or 0x01, command = false) }
                Ax25Frame.Kind.DISC -> hear(0x63 or 0x10, command = false)
                else -> {}
            }
        }
    }

    private suspend fun hear(control: Int, command: Boolean, pid: Int = -1, info: ByteArray? = null) =
        radio.frames.emit(Ax25Frame.encode(peer, call, null, command, control, pid, info))

    suspend fun say(text: String) { hear((vr shl 5) or (vs shl 1), command = true, pid = 0xF0, info = text.toByteArray()); vs = (vs + 1) % 8 }
}

@RunWith(RobolectricTestRunner::class)
class RadioTransportTest {
    private fun TestScope.setup(): Triple<FakeRadio, Gateway, Pair<RadioTransport, SessionLog>> {
        val radio = FakeRadio(listOf(emptyList()))
        val gw = Gateway(radio)
        val log = SessionLog(File.createTempFile("log", ".json")) { testScheduler.currentTime }
        backgroundScope.launch { while (true) { gw.pump(); delay(50) } }
        return Triple(radio, gw, RadioTransport(radio, backgroundScope, log) { testScheduler.currentTime } to log)
    }

    private fun ByteStream.text() = buildString { while (available() > 0) append(read(0).toChar()) }
    private fun SessionLog.events() = lines.value.filter { it.kind == '*' }.map { it.text }

    @Test fun connectsWhenGatewayAnswers() = runTest {
        val (_, _, tl) = setup(); val (t, log) = tl
        t.connect("N0CALL", "W8ABC-10")
        assertEquals(listOf("Calling W8ABC-10, try 1 of 10", "Connected to W8ABC-10"), log.events())
    }

    @Test fun registersForReceivedPackets() = runTest {
        val (radio, _, tl) = setup(); val (t, _) = tl
        t.connect("N0CALL", "W8ABC-10")
        assertTrue(radio.sent.any { it.contentEquals(com.eastmanlabs.hamcompanion.radio.encodeRegisterEvent(com.eastmanlabs.hamcompanion.radio.EVENT_HT_STATUS_CHANGED)) })
    }

    @Test fun noAnswerAfterRetries() = runTest {
        val (_, gw, tl) = setup(); val (t, log) = tl
        gw.answer = false
        try { t.connect("N0CALL", "W8ABC-10"); fail("connected to nobody") } catch (e: IOException) { assertEquals("NO ANSWER", e.message) }
        assertTrue(log.events().toString(), "Calling W8ABC-10, try 3 of 10" in log.events())
    }

    @Test fun ignoresFramesForOthers() = runTest {
        val (radio, gw, tl) = setup(); val (t, _) = tl
        val stream = t.connect("N0CALL", "W8ABC-10")
        radio.frames.emit(Ax25Frame.encode("APRS", "W8XYZ-9", null, true, 0x03, 0xF0, "!4142.13N/08349.51W>".toByteArray()))
        radio.frames.emit(Ax25Frame.encode("N8OTHR", "W8ABC-10", null, true, 0x00, 0xF0, "not for you".toByteArray()))
        gw.say("[WL2K-5.0-B2FWIHJM$]\r")
        advanceTimeBy(1_000)
        assertEquals("[WL2K-5.0-B2FWIHJM$]\r", stream.text())
    }

    @Test fun dataFlowsBothWays() = runTest {
        val (_, gw, tl) = setup(); val (t, _) = tl
        t.connect("N0CALL", "W8ABC-10")
        t.write("[HamCompanion-1.0-B2FHM$]\r".toByteArray())
        advanceTimeBy(3_000)
        assertEquals("[HamCompanion-1.0-B2FHM$]\r", gw.got.toString())
    }

    @Test fun radioErrorDuringCallBecomesIOException() = runTest {
        val (radio, _, tl) = setup(); val (t, log) = tl
        radio.onCall = { throw com.eastmanlabs.hamcompanion.radio.RadioError("Not connected") }
        try { t.connect("N0CALL", "W8ABC-10"); fail("connected") } catch (e: IOException) { assertTrue(e.message, e.message!!.contains("Not connected")) }
        assertTrue(log.events().toString(), log.events().any { it.contains("Not connected") })
    }

    @Test fun radioErrorMidTransferEndsLink() = runTest {
        val (radio, _, tl) = setup(); val (t, _) = tl
        val stream = t.connect("N0CALL", "W8ABC-10")
        radio.onCall = { throw com.eastmanlabs.hamcompanion.radio.RadioError("Disconnected") }
        t.write("hello\r".toByteArray())
        advanceTimeBy(5_000)
        assertTrue(stream.isClosed)
    }

    @Test fun bluetoothDropEndsLink() = runTest {
        val (radio, _, tl) = setup(); val (t, log) = tl
        val stream = t.connect("N0CALL", "W8ABC-10")
        radio.connectionState.value = com.eastmanlabs.hamcompanion.radio.LinkState.Off
        advanceTimeBy(1_000)
        assertTrue(stream.isClosed)
        assertTrue(log.events().toString(), log.events().any { it.contains("Bluetooth connection lost") })
    }

    @Test fun closeWhileCallingStopsTransmitting() = runTest {
        val (radio, gw, tl) = setup(); val (t, _) = tl
        gw.answer = false
        var err: String? = null
        backgroundScope.launch { try { t.connect("N0CALL", "W8ABC-10") } catch (e: IOException) { err = e.message } }
        advanceTimeBy(10_000)
        t.close()
        val n = radio.transmitted.size
        advanceTimeBy(100_000)
        assertEquals(n, radio.transmitted.size)
        assertEquals("Stopped", err)
    }
}
