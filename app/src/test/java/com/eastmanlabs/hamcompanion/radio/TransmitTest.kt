package com.eastmanlabs.hamcompanion.radio

import com.eastmanlabs.hamcompanion.aprs.decodeAx25
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TransmitTest {
    private fun bytes(n: Int) = ByteArray(n) { it.toByte() }

    @Test fun shortFrameIsOneFinalFragment() {
        val msgs = sendDataMessages(bytes(42))
        assertEquals(1, msgs.size)
        assertArrayEquals(byteArrayOf(0, 2, 0, 31, 0x80.toByte()) + bytes(42), msgs[0])
    }

    @Test fun longFrameSplitsInFiftyByteFragments() {
        val frame = bytes(80)
        val msgs = sendDataMessages(frame)
        assertEquals(listOf(0x00, 0x81), msgs.map { it[4].toInt() and 0xFF })
        assertEquals(listOf(55, 35), msgs.map { it.size })
        val joined = msgs.map { decodeTncFragment(it.copyOfRange(4, it.size)) }.flatMap { it.data.toList() }.toByteArray()
        assertArrayEquals(frame, joined)
    }

    @Test fun transmitSendsEveryFragment() = runTest {
        val radio = FakeRadio(listOf(listOf(emptyCh(0))))
        assertNull(radio.transmit(bytes(80)))
        assertEquals(2, radio.transmitted.size)
    }

    @Test fun refusedSendStopsAndSaysWhy() = runTest {
        val radio = FakeRadio(listOf(listOf(emptyCh(0)))).apply { sendDataStatus = 6 }
        assertEquals("The radio refused to send (INCORRECT_STATE). Is the channel busy?", radio.transmit(bytes(80)))
        assertEquals(1, radio.transmitted.size)
    }

    @Test fun testPacketIsAStatusFromTheCallGiven() {
        val p = decodeAx25(testStatusFrame("N0CALL-7", "Ham Companion test"))!!
        assertEquals("N0CALL-7", p.source); assertEquals("APZHC0", p.dest)
        assertEquals(listOf("WIDE1-1"), p.path.map { it.call })
        assertEquals(">Ham Companion test", p.info)
    }
    @Test fun sendNowRefusesWhileBusyAndReleasesAfter() = runTest {
        val radio = FakeRadio(listOf(listOf(emptyCh(0))))
        val busy = kotlinx.coroutines.flow.MutableStateFlow<String?>("reading radio")
        assertEquals("The radio is busy (reading radio). Try again in a moment.", sendNow(radio, "AA:BB", bytes(10), busy, keepOpen = true))
        busy.value = null
        assertNull(sendNow(radio, "AA:BB", bytes(10), busy, keepOpen = true))
        assertNull(busy.value)
        assertEquals(1, radio.transmitted.size)
    }

    @Test fun sendNowConnectsAndClosesUnlessKeptOpen() = runTest {
        val radio = FakeRadio(listOf(listOf(emptyCh(0)))).apply { close() }
        assertNull(sendNow(radio, "CC:DD", bytes(10), kotlinx.coroutines.flow.MutableStateFlow(null), keepOpen = false))
        assertEquals(listOf("CC:DD"), radio.connects)
        assertEquals(LinkState.Off, radio.connectionState.value)
    }
}

class KeyedCheckTest {
    private val frame = ByteArray(20)
    private fun radio(ch: RfChannel = ch(0, "APRS", 144_390_000)) = FakeRadio(listOf(listOf(ch)))
    private suspend fun send(r: FakeRadio) = sendNow(r, "AA:BB", frame, kotlinx.coroutines.flow.MutableStateFlow(null), keepOpen = true)

    @Test fun seenTransmittingIsSent() = runTest { assertNull(send(radio())) }
    @Test fun seenTransmittingThroughKiss() = runTest { assertNull(send(radio().apply { kissOn = true })) }

    @Test fun acceptedButSilentIsNotSent() = runTest {
        for (kiss in listOf(false, true)) {
            val err = send(radio().apply { keys = false; kissOn = kiss })!!
            org.junit.Assert.assertTrue(err, err.startsWith("The radio took the packet but didn't transmit.") && err.contains("channel 1 APRS, sends on 144.390") && err.contains("VFO"))
        }
    }

    @Test fun saysWhatBlocksIt() = runTest {
        val locked = send(radio().apply { keys = false; pttLock = true })!!
        org.junit.Assert.assertTrue(locked, locked.contains("PTT lock is on"))
        val c = ch(0, "APRS", 144_390_000)
        val off = send(radio(c.copy(flags = c.flags or FLAG_TX_DISABLE)).apply { keys = false })!!
        org.junit.Assert.assertTrue(off, off.contains("Transmit is turned off for this channel"))
    }

    @Test fun statusFlags() {
        fun status(b: Int) = decodeHtStatus(byteArrayOf(0, 2, 0x80.toByte(), 20, 0, b.toByte(), 0))!!
        assertEquals(true, status(0xC0).transmitting); assertEquals(false, status(0xC0).hearing)
        assertEquals(false, status(0xA0).transmitting); assertEquals(true, status(0xA0).hearing)
    }
}

class KissSendTest {
    private val frame = byteArrayOf(0x82.toByte(), 0xC0.toByte(), 0x41, 0xDB.toByte())

    @Test fun kissFrameEscapes() = org.junit.Assert.assertArrayEquals(
        byteArrayOf(0xC0.toByte(), 0, 0x82.toByte(), 0xDB.toByte(), 0xDC.toByte(), 0x41, 0xDB.toByte(), 0xDD.toByte(), 0xC0.toByte()), kissFrame(frame))

    @Test fun settingsDecode() {
        val body = byteArrayOf(0) + BitWriter().put(0, 12).put(5, 4).put(0, 54).put(1, 1).put(0, 9).bytes()
        org.junit.Assert.assertEquals(RadioSettings(squelch = 5, kissOn = true), decodeRadioSettings(byteArrayOf(0, 2, 0x80.toByte(), 10) + body))
    }

    @Test fun kissOnSendsThroughKissService() = kotlinx.coroutines.test.runTest {
        val r = FakeRadio(listOf(listOf(ch(0)))).apply { kissOn = true; squelch = 0 }
        org.junit.Assert.assertNull(r.transmit(frame))
        org.junit.Assert.assertTrue(r.transmitted.isEmpty())
        org.junit.Assert.assertArrayEquals(kissFrame(frame), r.kissWrites.single())
    }

    @Test fun kissOffUsesCommandPath() = kotlinx.coroutines.test.runTest {
        val r = FakeRadio(listOf(listOf(ch(0))))
        org.junit.Assert.assertNull(r.transmit(frame))
        org.junit.Assert.assertEquals(1, r.transmitted.size); org.junit.Assert.assertTrue(r.kissWrites.isEmpty())
    }

    @Test fun refusedAtSquelchZeroSaysSo() = kotlinx.coroutines.test.runTest {
        val r = FakeRadio(listOf(listOf(ch(0)))).apply { squelch = 0; sendDataStatus = 6 }
        val err = r.transmit(frame)!!
        org.junit.Assert.assertTrue(err, err.contains("Squelch is 0"))
    }

    @Test fun settingsUnreadableFallsBackToCommandPath() = kotlinx.coroutines.test.runTest {
        val r = FakeRadio(listOf(listOf(ch(0)))).apply { settingsFail = true }
        org.junit.Assert.assertNull(r.transmit(frame)); org.junit.Assert.assertEquals(1, r.transmitted.size)
    }

    @Test fun readWontTakeTheRadioFromASend() = runTest {
        val radio = FakeRadio(listOf(listOf(emptyCh(0))))
        val busy = kotlinx.coroutines.flow.MutableStateFlow<String?>("transmitting")
        try { RadioProgrammer(radio, "AA:BB", busy).readAll { }; org.junit.Assert.fail("read anyway") }
        catch (e: RadioError) { assertEquals(RADIO_BUSY, e.status) }
        assertEquals("the send still holds it", "transmitting", busy.value)
        org.junit.Assert.assertTrue(radio.sent.isEmpty())
    }

    @Test fun cancelledSendIsNotAFailedSend() = runTest {
        val radio = FakeRadio(listOf(listOf(emptyCh(0)))).apply { onCall = { throw kotlinx.coroutines.CancellationException("closed") } }
        val busy = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
        try { sendNow(radio, "AA:BB", ByteArray(5), busy, keepOpen = true); org.junit.Assert.fail("reported a failure") }
        catch (e: kotlinx.coroutines.CancellationException) { }
        assertNull(busy.value)
    }
}
