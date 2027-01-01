package com.eastmanlabs.hamcompanion.packet

import com.eastmanlabs.hamcompanion.radio.FakeRadio
import com.eastmanlabs.hamcompanion.radio.KissDecoder
import com.eastmanlabs.hamcompanion.radio.LinkState
import com.eastmanlabs.hamcompanion.radio.ch
import com.eastmanlabs.hamcompanion.winlink.SessionLog
import com.eastmanlabs.hamcompanion.winlink.core.Ax25Frame
import com.eastmanlabs.hamcompanion.winlink.core.Ax25Frame.Kind
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.File

/** A packet node on the air: takes in-order frames only, asks again (REJ) after a gap, can lose frames it hears. */
internal class Node(val radio: FakeRadio, val call: String = "KE6ONV-2") {
    var refuse = false; var deaf = false
    var lose: (Ax25Frame) -> Boolean = { false }
    val frames = mutableListOf<Ax25Frame>()
    val got = ByteArrayOutputStream()
    private val kiss = KissDecoder()
    private var seen = 0; private var vr = 0; private var vs = 0; private var rejected = false
    private var peer = ""; private var back = emptyArray<String>()

    suspend fun pump() {
        while (seen < radio.kissWrites.size) kiss.feed(radio.kissWrites[seen++]).forEach { on(Ax25Frame.parse(it)!!) }
    }

    private suspend fun on(f: Ax25Frame) {
        frames += f
        if (deaf || f.destination != call || lose(f)) return
        peer = f.source; back = f.digipeaters.reversed().toTypedArray()
        when (f.kind) {
            Kind.SABM -> { vr = 0; vs = 0; hear(if (refuse) 0x1F else 0x73, false) }
            Kind.DISC -> hear(0x73, false)
            Kind.RR -> if (f.command && f.pollFinal) hear((vr shl 5) or 0x11, false)
            Kind.I -> if (f.ns == vr) { got.write(f.info); vr = (vr + 1) % 8; rejected = false; hear((vr shl 5) or 0x01, false) }
                else if (!rejected) { rejected = true; hear((vr shl 5) or 0x09, false) }
            else -> {}
        }
    }

    suspend fun hear(control: Int, command: Boolean, info: ByteArray? = null) {
        val raw = Ax25Frame.encode(peer, call, back, command, control, if (info == null) -1 else 0xF0, info)
        for (i in back.indices) raw[14 + 7 * i + 6] = (raw[14 + 7 * i + 6].toInt() or 0x80).toByte() // the digipeaters repeated it
        radio.frames.emit(raw)
    }

    suspend fun say(text: String) { hear((vr shl 5) or (vs shl 1), true, text.toByteArray()); vs = (vs + 1) % 8 }
    suspend fun hangUp() = hear(0x53, true)
}

@RunWith(RobolectricTestRunner::class)
class PacketTerminalTest {
    private class Bench(val radio: FakeRadio, val node: Node, val t: PacketTerminal, val busy: MutableStateFlow<String?>) {
        val lines get() = t.log.lines.value.map { "${it.kind}${it.text}" }
        val phase get() = t.status.value.phase
    }

    private fun TestScope.bench(open: Boolean = true, keepOpen: Boolean = false): Bench {
        val radio = FakeRadio(listOf(listOf(ch(0, "PKT", 145_050_000)))).apply { kissOn = true }
        val node = Node(radio); val busy = MutableStateFlow<String?>(null)
        val log = SessionLog(File.createTempFile("packet", ".json")) { testScheduler.currentTime }
        val t = PacketTerminal(radio, busy, log, backgroundScope, { keepOpen }, { testScheduler.currentTime }, { testScheduler.currentTime })
        backgroundScope.launch { while (true) { node.pump(); delay(50) } }
        if (open) { t.open("AA:BB"); advanceTimeBy(1_000) }
        return Bench(radio, node, t, busy)
    }

    private fun TestScope.connected(b: Bench, via: String = "") {
        assertNull(b.t.connect("N0CALL", "ke6onv-2", via)); advanceTimeBy(2_000)
        assertEquals(Phase.Connected, b.phase)
    }

    @Test fun listeningNeverTransmits() = runTest {
        val b = bench()
        advanceTimeBy(600_000)
        assertEquals(Phase.Listening, b.phase); assertTrue(b.radio.kissReceive)
        assertTrue(b.radio.kissWrites.isEmpty() && b.radio.transmitted.isEmpty())
        assertEquals("APRS must stay off the air", PACKET_BUSY, b.busy.value)
        b.t.close(); advanceTimeBy(1_000)
        assertNull(b.busy.value); assertEquals(LinkState.Off, b.radio.connectionState.value)
    }

    @Test fun radioInUseIsLeftAlone() = runTest {
        val b = bench(open = false); b.busy.value = "writing radio"
        b.t.open("AA:BB"); advanceTimeBy(1_000)
        assertEquals(Phase.Off, b.phase); assertTrue(b.t.status.value.note!!.contains("writing radio")); assertEquals("writing radio", b.busy.value)
        b.t.close(); assertEquals("writing radio", b.busy.value)
    }

    @Test fun aprsKeepsItsLink() = runTest {
        val b = bench(keepOpen = true); b.t.close(); advanceTimeBy(1_000)
        assertEquals(LinkState.Connected, b.radio.connectionState.value); assertNull(b.busy.value)
    }

    @Test fun sessionFromConnectToBye() = runTest {
        val b = bench(); connected(b)
        assertEquals("N0CALL-5", b.node.frames.first().source)
        b.node.say("Welcome to KE6"); b.node.say("ONV-2\rde KE6ONV>"); advanceTimeBy(500)
        assertEquals("de KE6ONV>", b.t.partial.value)
        assertTrue(b.t.send("LB")); advanceTimeBy(3_000)
        assertEquals("LB\r", b.node.got.toString())
        b.t.disconnect(); advanceTimeBy(3_000)
        assertEquals(Phase.Listening, b.phase); assertEquals("Disconnected from KE6ONV-2", b.t.status.value.note)
        assertEquals(listOf("<Welcome to KE6ONV-2", ">LB", "<de KE6ONV>"), b.lines.filter { it[0] != '*' })
        assertFalse(b.t.send("?"))
        val n = b.radio.kissWrites.size; advanceTimeBy(600_000); assertEquals("quiet after a session", n, b.radio.kissWrites.size)
    }

    @Test fun callsThroughDigipeater() = runTest {
        val b = bench(); connected(b, "N6BFG-1")
        assertEquals(listOf("N6BFG-1"), b.node.frames.first().digipeaters)
    }

    @Test fun longPasteIsPacedAndWhole() = runTest {
        val b = bench(); connected(b)
        val text = (1..40).joinToString("\n") { "line $it of a long bulletin" }
        b.t.send(text); advanceTimeBy(100)
        assertTrue("two frames at a time", b.node.frames.count { it.kind == Kind.I } <= 2)
        assertTrue(b.t.status.value.waiting >= 0)
        advanceTimeBy(60_000)
        assertEquals(text.replace('\n', '\r') + "\r", b.node.got.toString())
        assertTrue(b.node.frames.filter { it.kind == Kind.I }.all { it.info.size <= 128 })
    }

    @Test fun lostFrameIsSentAgain() = runTest {
        val b = bench(); connected(b)
        var dropped = false
        b.node.lose = { f -> (!dropped && f.kind == Kind.I && f.ns == 0).also { if (it) dropped = true } }
        val text = "x".repeat(500)
        b.t.send(text); advanceTimeBy(60_000)
        assertTrue(dropped); assertEquals("$text\r", b.node.got.toString()); assertEquals(Phase.Connected, b.phase)
    }

    @Test fun refused() = runTest {
        val b = bench(); b.node.refuse = true
        b.t.connect("N0CALL", "KE6ONV-2", ""); advanceTimeBy(3_000)
        assertEquals("KE6ONV-2 refused the connection", b.t.status.value.note); assertEquals(Phase.Listening, b.phase)
    }

    @Test fun noAnswerStopsAfterTries() = runTest {
        val b = bench(); b.node.deaf = true
        b.t.connect("N0CALL", "KE6ONV-2", "", PacketSettings(retries = 4)); advanceTimeBy(9_000)
        assertEquals(2, b.t.status.value.tries); assertEquals(4, b.t.status.value.maxTries)
        advanceTimeBy(300_000)
        assertEquals("No answer from KE6ONV-2 after 4 tries", b.t.status.value.note)
        assertEquals(4, b.node.frames.count { it.kind == Kind.SABM })
        advanceTimeBy(600_000); assertEquals(4, b.node.frames.size)
    }

    @Test fun waitsLongerBetweenTries() = runTest {
        val b = bench(); val at = mutableListOf<Long>()
        b.node.lose = { at += testScheduler.currentTime; true }
        b.t.connect("N0CALL", "KE6ONV-2", ""); advanceTimeBy(200_000)
        val gaps = at.zipWithNext { x, y -> y - x }
        assertTrue(gaps.toString(), gaps.last() > gaps.first() && gaps.last() < 2 * gaps.first() + 500)
    }

    @Test fun nodeGoesSilent() = runTest {
        val b = bench(); connected(b); b.node.deaf = true
        b.t.send("LB"); advanceTimeBy(20_000); assertEquals(Phase.Retrying, b.phase)
        advanceTimeBy(300_000); assertEquals("Lost KE6ONV-2: no reply after 10 tries", b.t.status.value.note)
    }

    @Test fun idleLinkIsChecked() = runTest {
        val b = bench(); connected(b); advanceTimeBy(200_000)
        assertTrue(b.node.frames.any { it.kind == Kind.RR && it.command && it.pollFinal }); assertEquals(Phase.Connected, b.phase)
    }

    @Test fun nodeHangsUpAndGetsItsAnswer() = runTest {
        val b = bench(); connected(b); b.node.hangUp(); advanceTimeBy(3_000)
        assertEquals("KE6ONV-2 disconnected", b.t.status.value.note)
        assertEquals(Kind.UA, b.node.frames.last().kind)
    }

    @Test fun stopWhileCalling() = runTest {
        val b = bench(); b.node.deaf = true
        b.t.connect("N0CALL", "KE6ONV-2", ""); advanceTimeBy(3_000); b.t.disconnect(); advanceTimeBy(1_000)
        assertEquals("Stopped", b.t.status.value.note); val n = b.node.frames.size
        advanceTimeBy(100_000); assertEquals(n, b.node.frames.size)
    }

    @Test fun bluetoothDropIsNotConnected() = runTest {
        val b = bench(); connected(b); b.radio.connectionState.value = LinkState.Off; advanceTimeBy(15_000)
        assertEquals(Phase.Off, b.phase); assertEquals("Bluetooth connection lost", b.t.status.value.note)
        assertNull(b.busy.value); assertTrue(b.lines.any { it.contains("Bluetooth connection lost") })
    }

    @Test fun busyChannelDoesNotEndTheSession() = runTest {
        val b = bench(); b.radio.kissOn = false; b.radio.sendDataStatus = 6
        b.t.connect("N0CALL", "KE6ONV-2", ""); advanceTimeBy(3_000)
        assertEquals(Phase.Connecting, b.phase); assertTrue(b.lines.any { it.contains("refused to send") })
        b.radio.kissOn = true; advanceTimeBy(20_000); assertEquals(Phase.Connected, b.phase)
    }

    @Test fun framesForOthersOnlyFillTheHeardList() = runTest {
        val b = bench(); connected(b)
        val beacon = Ax25Frame.encode("BEACON", "KQ6UP", arrayOf("W6ABC-1"), true, 0x03, 0xF0, "Grand Terrace BBS\r".toByteArray())
        beacon[20] = (beacon[20].toInt() or 0x80).toByte()
        b.radio.frames.emit(beacon); b.radio.frames.emit(beacon)
        b.radio.frames.emit(Ax25Frame.encode("N0CALL-7", "KE6ONV-2", null, true, 0x00, 0xF0, "not for the terminal".toByteArray()))
        advanceTimeBy(500)
        assertTrue(b.lines.none { it[0] == '<' })
        val h = b.t.heard.value.first { it.call == "KQ6UP" }
        assertEquals(HeardPacket("KQ6UP", listOf("W6ABC-1"), "Grand Terrace BBS", h.at, 2), h)
        assertTrue(b.t.frames.value.any { it.contains("< KQ6UP>BEACON,W6ABC-1* <UI C>") && it.contains("\n84 8a") })
        assertTrue(b.t.frames.value.any { it.contains("> N0CALL-5>KE6ONV-2 <SABM C P>") })
    }

    @Test fun badInputNeverTransmits() = runTest {
        val b = bench()
        assertTrue(b.t.connect("N0CALL", "not a call", "")!!.contains("callsign"))
        assertTrue(b.t.connect("N0CALL", "KE6ONV-2", "??")!!.contains("Via"))
        assertTrue(b.t.connect("N0CALL", "N0CALL-5", "")!!.contains("your own"))
        connected(b); val n = b.node.frames.size
        assertTrue(b.t.connect("N0CALL", "KQ6UP", "") != null)
        assertEquals(n, b.node.frames.size)
    }

    @Test fun leavingHangsUpThenGivesTheRadioBack() = runTest {
        val b = bench(); connected(b); b.t.leave(); advanceTimeBy(5_000)
        assertEquals(Kind.DISC, b.node.frames.last().kind); assertNull(b.busy.value); assertEquals(Phase.Off, b.phase)
    }

    @Test fun comingStraightBackKeepsTheRadio() = runTest {
        val b = bench(); b.node.deaf = true; b.t.connect("N0CALL", "KE6ONV-2", ""); advanceTimeBy(1_000)
        b.t.leave(); b.t.open("AA:BB"); advanceTimeBy(30_000)
        assertEquals(PACKET_BUSY, b.busy.value); assertEquals("the call goes on", Phase.Connecting, b.phase)
    }

    @Test fun silentRadioIsReported() = runTest {
        val b = bench(); b.radio.keys = false; b.node.deaf = true
        b.t.connect("N0CALL", "KE6ONV-2", ""); advanceTimeBy(5_000)
        assertTrue(b.lines.toString(), b.lines.any { it.contains("didn't transmit") })
    }

    private fun TestScope.offFrequency(b: Bench) { b.radio.groups[0].add(ch(1, "APRS", 144_390_000).encode()); b.radio.chA = 1 }

    @Test fun tunesForTheSessionAndPutsItBack() = runTest {
        val b = bench(); offFrequency(b)
        b.t.tune(145.05)
        assertEquals("Wait until the radio is tuned.", b.t.connect("N0CALL", "KE6ONV-2", ""))
        advanceTimeBy(5_000)
        assertEquals(0, b.radio.chA); assertEquals(145.05, b.t.mhz.value!!, 0.0001); assertFalse(b.t.tuning.value)
        assertTrue("tuning must not transmit", b.radio.kissWrites.isEmpty())
        connected(b)
        b.t.leave(); advanceTimeBy(30_000)
        assertEquals("back before APRS gets the radio", 1, b.radio.chA); assertNull(b.busy.value)
    }

    @Test fun addingAChannelNeedsAYes() = runTest {
        val b = bench(); b.radio.groups[0].add(com.eastmanlabs.hamcompanion.radio.emptyCh(1).encode())
        b.t.tune(145.09); advanceTimeBy(5_000)
        assertEquals(1, b.t.askAdd.value!!.slot); assertTrue(b.radio.writes.isEmpty())
        b.t.answerAdd(false); advanceTimeBy(5_000); assertTrue(b.radio.writes.isEmpty()); assertNull(b.t.askAdd.value)
        b.t.tune(145.09); advanceTimeBy(5_000); b.t.answerAdd(true); advanceTimeBy(5_000)
        assertEquals(1, b.radio.chA); assertEquals(145.09, b.t.mhz.value!!, 0.0001)
        b.t.tune(145.05); advanceTimeBy(5_000); assertEquals(0, b.radio.chA)
    }

    @Test fun tuneFailureIsSaid() = runTest {
        val b = bench(); offFrequency(b); b.radio.ignoresSettings = true
        b.t.tune(145.05); advanceTimeBy(20_000)
        assertTrue(b.t.tuneNote.value!!, b.t.tuneNote.value!!.contains("didn't switch")); assertEquals(Phase.Listening, b.phase)
    }

    @Test fun frequencyIsRead() = runTest { assertEquals(145.05, bench().t.mhz.value!!, 1e-6) }

    /** Tuned over another link, which must be closed while this one is open (the UV-5R Mini). */
    private class Elsewhere(val radio: FakeRadio, val at: MutableList<String> = mutableListOf()) : com.eastmanlabs.hamcompanion.radio.RadioLink by radio {
        var fails = false; var hz = 0L
        private val t = object : com.eastmanlabs.hamcompanion.radio.Tuner {
            override val beforeLink = true
            override val how = ""
            override suspend fun mhz() = hz.takeIf { it > 0 }?.div(1e6)
            override suspend fun plan(hz: Long, saved: com.eastmanlabs.hamcompanion.radio.RadioSnapshot?) = com.eastmanlabs.hamcompanion.radio.TunePlan.Set(hz)
            override suspend fun go(plan: com.eastmanlabs.hamcompanion.radio.TunePlan, learned: (Int, List<com.eastmanlabs.hamcompanion.radio.RfChannel>) -> Unit, trace: (String) -> Unit): String {
                assertEquals(LinkState.Off, connectionState.value); delay(5_000)
                if (fails) throw com.eastmanlabs.hamcompanion.radio.RadioError("It didn't tune.")
                hz = (plan as com.eastmanlabs.hamcompanion.radio.TunePlan.Set).hz; at += "go"; return "there"
            }
            override suspend fun back(): String? { if (hz > 0) { assertEquals(LinkState.Off, connectionState.value); at += "back" }; hz = 0; return null }
        }
        override fun tuner() = t
    }
    private fun TestScope.elsewhere(): Pair<Elsewhere, PacketTerminal> {
        val l = Elsewhere(FakeRadio(listOf(listOf(ch(0, "PKT", 145_050_000)))).apply { kissOn = true })
        return l to PacketTerminal(l, MutableStateFlow(null), SessionLog(File.createTempFile("packet", ".json")) { testScheduler.currentTime }, backgroundScope, { true },
            { testScheduler.currentTime }, { testScheduler.currentTime })
    }

    @Test fun radioTunedOverAnotherLinkComesBack() = runTest {
        val (l, t) = elsewhere()
        t.open("AA:BB"); advanceTimeBy(1_000); assertEquals(Phase.Listening, t.status.value.phase); assertNull(t.mhz.value)
        t.tune(145.05); advanceTimeBy(2_000); assertEquals("not lost, only tuning", Phase.Listening, t.status.value.phase); assertTrue(t.tuning.value)
        advanceTimeBy(8_000); assertEquals(145.05, t.mhz.value!!, 1e-6); assertEquals(LinkState.Connected, l.connectionState.value); assertFalse(t.tuning.value)
        t.close(); advanceTimeBy(8_000); assertEquals(listOf("go", "back"), l.at); assertEquals(Phase.Off, t.status.value.phase)
        // and tuned before it's connected at all
        t.tune(145.09); advanceTimeBy(1_000); assertTrue(t.tuning.value); advanceTimeBy(8_000)
        assertEquals(Phase.Listening, t.status.value.phase); assertEquals(145.09, t.mhz.value!!, 1e-6)
    }

    @Test fun failedTuningEndsListeningAndSaysWhy() = runTest {
        val (l, t) = elsewhere(); t.open("AA:BB"); advanceTimeBy(1_000)
        l.fails = true; t.tune(145.05); advanceTimeBy(10_000)
        assertEquals(Phase.Off, t.status.value.phase); assertEquals("It didn't tune.", t.status.value.note); assertNotNullConnect(t)
        t.tune(145.05); advanceTimeBy(10_000); assertEquals("It didn't tune.", t.status.value.note)
    }
    private fun assertNotNullConnect(t: PacketTerminal) = assertTrue("sending stays off", t.connect("N0CALL", "KE6ONV-2", "") != null)
}
