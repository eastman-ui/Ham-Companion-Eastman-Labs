package com.eastmanlabs.hamcompanion.radio.ferrite

import com.eastmanlabs.hamcompanion.radio.RadioError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class FerriteAprsFreqTest {
    private val radio = FakeFerrite()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val memory = object : AprsRestoreMemory {
        val m = HashMap<String, ByteArray>()
        override fun get(address: String) = m[address]
        override fun set(address: String, rec: ByteArray?) { if (rec == null) m.remove(address) else m[address] = rec }
    }
    private fun link(busy: MutableStateFlow<String?> = MutableStateFlow(null)) = FerriteHybridLink({ radio }, busy, scope, renewMs = 200, quietMs = 300, restore = memory)
    @After fun done() = scope.cancel()

    @Test fun setsAndRestoresAprsFrequency() = runBlocking {
        val before = radio.aprsRecord.copyOf()
        val l = link(MutableStateFlow("winlink")); l.connect("50:F8")
        assertEquals(144.39, l.aprsMhz!!, 1e-6)
        l.useFrequency(145_090_000)
        assertEquals(145_090_000L, aprsHz(radio.aprsRecord))
        assertEquals(145.09, l.aprsMhz!!, 1e-6)
        l.restoreFrequency()
        assertArrayEquals(before, radio.aprsRecord)
        assertNull(memory.get("50:F8"))
        l.close()
    }

    @Test fun refusesGatewayOffFiveKhzStep() = runBlocking {
        val l = link(); l.connect("50:F8")
        try { l.useFrequency(145_092_500); fail("set") } catch (e: RadioError) { assertTrue(e.message, e.message!!.contains("5 kHz")) }
        assertTrue(radio.aprsWrites.isEmpty()); assertTrue(radio.types.none { it == 0x11 })
        assertNull(memory.get("50:F8"))
        l.close()
    }

    @Test fun guardRefusesOtherAprsFields() = runBlocking {
        val s = FerriteSession(radio, { null }, quietMs = 300)
        s.hello()
        val base = s.readAprs()
        val bad = base.copyOf().also { it[3] = 9 }
        val p = byteArrayOf(5, 0, 0, 0, 0, bad.size.toByte(), 0) + bad.copyOfRange(0, 138)
        try { s.guard(0x11, p); fail("allowed") } catch (e: RadioError) { }
        val good = base.copyOf().also { it.put16(0, 29018) }
        s.guard(0x11, byteArrayOf(5, 0, 0, 0, 0, good.size.toByte(), 0) + good)
        try { s.guard(0x11, byteArrayOf(1, 0, 0, 0, 0, 1, 0, 0)); fail("settings write allowed") } catch (e: RadioError) { }
        try { s.guard(0x10, byteArrayOf(1, 0, 0, 0, 0, 200.toByte())); fail("settings read allowed") } catch (e: RadioError) { }
    }

    @Test fun restoresAprsFrequencyLeftByDeadSession() = runBlocking {
        val original = radio.aprsRecord.copyOf()
        memory.set("50:F8", original)
        radio.aprsRecord = original.copyOf().also { it.put16(0, 29018) } // left on 145.090 by a session that died
        val l = link(); l.connect("50:F8")
        assertEquals(144_390_000L, aprsHz(radio.aprsRecord))
        assertNull(memory.get("50:F8"))
        assertEquals(144.39, l.aprsMhz!!, 1e-6)
        l.close()
    }

    @Test fun restoreKeepsUserChangesElsewhere() = runBlocking {
        val l = link(MutableStateFlow("winlink")); l.connect("50:F8") // a Winlink session holds busy, so the retry loop waits
        l.useFrequency(145_090_000)
        radio.aprsRecord[4] = 7 // the user changed another APRS setting on the keypad meanwhile
        l.restoreFrequency()
        assertEquals(144_390_000L, aprsHz(radio.aprsRecord))
        assertEquals(7.toByte(), radio.aprsRecord[4])
        l.close()
    }

    @Test fun savesRestoreBeforeWriting() = runBlocking {
        val l = link(); l.connect("50:F8")
        var savedFirst = false
        radio.afterAprsWrite = { savedFirst = memory.get("50:F8") != null; radio.afterAprsWrite = null }
        l.useFrequency(145_090_000)
        assertTrue(savedFirst)
        l.close()
    }

    @Test fun refusesSendWhileRestorePending() = runBlocking {
        val l = link(); l.connect("50:F8")
        memory.set("50:F8", radio.aprsRecord.copyOf()) // a restore that failed after Winlink
        val err = l.transmitFrame(ByteArray(20))
        assertTrue(err ?: "sent", err?.contains("putting it back") == true)
        assertTrue(radio.sentFrames.isEmpty())
        l.close()
    }

    @Test fun listenLoopRetriesPendingRestore() = runBlocking {
        val l = link(); l.connect("50:F8")
        l.useFrequency(145_090_000) // session over, restore not done yet
        kotlinx.coroutines.withTimeout(3_000) { while (memory.get("50:F8") != null) kotlinx.coroutines.delay(50) }
        assertEquals(144_390_000L, aprsHz(radio.aprsRecord))
        l.close()
    }

    @Test fun concurrentConnectsOpenOnePort() = runBlocking {
        var opens = 0
        val l = FerriteHybridLink({ opens++; radio }, MutableStateFlow(null), scope, renewMs = 200, quietMs = 300, restore = memory)
        val a = scope.async { l.connect("50:F8") }
        val b = scope.async { l.connect("50:F8") }
        a.await(); b.await()
        assertEquals(1, opens)
        l.close()
    }

    @Test fun programmerRestoresPendingAprs() = runBlocking {
        val original = radio.aprsRecord.copyOf()
        memory.set("50:F8", original)
        radio.aprsRecord = original.copyOf().also { it.put16(0, 29018) }
        FerriteProgrammer(radio, "50:F8", MutableStateFlow(null), { null }, quietMs = 300, restore = memory).readAll {}
        assertEquals(144_390_000L, aprsHz(radio.aprsRecord))
        assertNull(memory.get("50:F8"))
    }

    @Test fun tunesForThePacketTerminal() = runBlocking {
        val before = radio.aprsRecord.copyOf()
        val l = link(MutableStateFlow(com.eastmanlabs.hamcompanion.packet.PACKET_BUSY)); l.connect("50:F8")
        val t = l.tuner()
        t.go(t.plan(145_050_000, null)); assertEquals(145.05, t.mhz()!!, 1e-6)
        assertNull("sends while it's there", l.transmitFrame(ByteArray(20))); assertEquals(1, radio.sentFrames.size)
        assertNull(t.back()); assertArrayEquals(before, radio.aprsRecord); assertNull(memory.get("50:F8"))
        assertTrue(t.plan(145_052_500, null) is com.eastmanlabs.hamcompanion.radio.TunePlan.Cannot)
        assertTrue(t.plan(144_050_000, null) is com.eastmanlabs.hamcompanion.radio.TunePlan.Cannot)
        l.close()
    }
}
