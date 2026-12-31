package com.eastmanlabs.hamcompanion.radio.ferrite

import androidx.test.core.app.ApplicationProvider
import com.eastmanlabs.hamcompanion.aprs.ListenPrefs
import com.eastmanlabs.hamcompanion.radio.LinkState
import com.eastmanlabs.hamcompanion.radio.Radio
import com.eastmanlabs.hamcompanion.radio.RadioError
import com.eastmanlabs.hamcompanion.radio.RadioModel
import com.eastmanlabs.hamcompanion.radio.UvProLink
import com.eastmanlabs.hamcompanion.radio.transmit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FerriteHybridLinkTest {
    private val radio = FakeFerrite()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val busy = MutableStateFlow<String?>(null)
    private fun link(r: FakeFerrite = radio) = FerriteHybridLink({ r }, busy, scope, renewMs = 200, quietMs = 300)
    @After fun done() = scope.cancel()

    @Test fun heardFramesReachFlow() = runBlocking {
        val l = link(); l.connect("50:F8")
        val got = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(3_000) { l.frames.first() } }
        val f = ByteArray(60) { it.toByte() }
        radio.hear(f)
        assertArrayEquals(f, got.await())
        l.close()
    }

    @Test fun transmitFrameSendsHybridFrame() = runBlocking {
        val l = link(); l.connect("50:F8")
        val f = ByteArray(80) { (it + 1).toByte() }
        assertNull(l.transmit(f))
        assertEquals(1, radio.sentFrames.size); assertArrayEquals(f, radio.sentFrames[0])
        l.close()
    }

    @Test fun findsTheRadiosOwnWaitingMessages() = runBlocking {
        val l = link()
        assertEquals("not holding the radio", emptyList<WaitingMessage>(), l.waitingMessages())
        radio.messages += FakeFerrite.Msg(true, 2, "W6CX", "to us, so not ours to send")
        repeat(12) { radio.messages += FakeFerrite.Msg(false, 3, "W6CX", "acknowledged number $it, long enough to need more than one page") }
        radio.messages += FakeFerrite.Msg(false, 4, "N0CALL-7", "TEST")
        radio.messages += FakeFerrite.Msg(false, 2, "NI6BB", "")
        l.connect("50:F8")
        assertEquals(listOf(WaitingMessage("N0CALL-7", "TEST"), WaitingMessage("NI6BB", "")), l.waitingMessages())
        l.close()
    }

    @Test fun stopsWaitingMessagesWithoutSending() = runBlocking {
        radio.messages += FakeFerrite.Msg(false, 4, "N0CALL-7", "TEST")
        val l = link(); l.connect("50:F8")
        l.stopMessages(l.waitingMessages())
        assertEquals(7, radio.messages.single().state); assertTrue(l.waitingMessages().isEmpty())
        assertTrue(radio.sentFrames.isEmpty()); assertTrue(0x54 !in radio.types)
        radio.messages[0].state = 4; radio.ignoreStop = true
        try { l.stopMessages(l.waitingMessages()); fail("said it stopped") } catch (e: RadioError) { assertTrue(e.message!!.contains("didn't confirm")) }
        l.close()
    }

    @Test fun olderFirmwareWithoutTheListHasNoneWaiting() = runBlocking {
        radio.hasMessages = false
        val l = link(); l.connect("50:F8")
        assertEquals(emptyList<WaitingMessage>(), l.waitingMessages())
        l.close()
    }

    @Test fun sendingARadioMessageStaysRefused() {
        try { FerriteSession(radio, { null }).guard(0x54, byteArrayOf(1, 65, 1, 65)); fail("allowed") } catch (e: RadioError) { }
    }

    @Test fun renewKeepsFramesHeld() = runBlocking {
        val l = link(); l.connect("50:F8")
        delay(900)
        assertTrue(radio.subscribes.toString(), radio.subscribes.count { it == 0x80 } >= 3)
        l.close()
    }

    @Test fun closeReleasesFrames() = runBlocking {
        val l = link(); l.connect("50:F8")
        l.close()
        withTimeout(3_000) { while (radio.subscribes.lastOrNull() != 0) delay(20) }
        assertEquals(LinkState.Off, l.connectionState.value)
    }

    @Test fun programmingClosesTheLink() = runBlocking {
        val l = link(); l.connect("50:F8")
        busy.value = "reading radio"
        withTimeout(3_000) { l.connectionState.first { it == LinkState.Off } }
        Unit
    }

    @Test fun closeAndWaitFinishesTheRelease() = runBlocking {
        val l = link(); l.connect("50:F8")
        l.closeAndWait()
        assertEquals(LinkState.Off, l.connectionState.value)
        assertEquals(0, radio.subscribes.last())
    }

    @Test fun pinRequiredStopsListeningWithMessage() = runBlocking {
        val l = link(FakeFerrite(pin = "1234"))
        try { l.connect("50:F8"); fail("connected") } catch (e: RadioError) {
            assertEquals(FE_PIN_NEEDED, e.status)
            assertTrue(e.message, e.message!!.contains("PIN"))
        }
        assertEquals(LinkState.Off, l.connectionState.value)
    }

    /** A Hiram with APRS works like Ferrite: frames are held, heard and sent. */
    @Test fun hiramWithAprsConnects() = runBlocking {
        val hiram = FakeFerrite().apply { flavour = "hiram"; hiramAprs = true }
        val l = link(hiram)
        l.connect("50:F8")
        assertEquals(LinkState.Connected, l.connectionState.value)
        assertTrue(hiram.framesHeld)
        assertEquals(listOf("hiram-aprs"), hiram.flavours)
        assertEquals(null, l.transmitFrame(ByteArray(40) { it.toByte() }))
        assertEquals(1, hiram.sentFrames.size)
        l.close()
    }

    /** No clear answer: nothing is remembered, and the app doesn't hold frames it may never get. */
    @Test fun unclearHiramIsNotRemembered() = runBlocking {
        val hiram = FakeFerrite().apply { flavour = "hiram"; coopStatus = 7 }
        try { link(hiram).connect("50:F8"); fail("connected") } catch (e: RadioError) {
            assertTrue("a retry can help: ${e.message}", e.status != FE_NO_PACKET)
        }
        assertTrue(hiram.flavours.toString(), hiram.flavours.isEmpty())
        assertTrue(hiram.subscribes.isEmpty())
    }

    /** Standard Ferrite and XL are never asked Hiram's question. */
    @Test fun onlyHiramIsAskedForAprs() = runBlocking {
        for (f in listOf(null, "xl")) {
            val r = FakeFerrite().apply { flavour = f }
            val l = link(r); l.connect("50:F8"); l.close()
            assertTrue("$f: ${r.types}", 0x65 !in r.types)
        }
    }

    /** This Hiram has no packet engine: it accepts Hybrid frames and never sends them, so the app must not hold them. */
    @Test fun hiramIsRefusedBeforeHoldingFrames() = runBlocking {
        val hiram = FakeFerrite().apply { flavour = "hiram" }
        val l = link(hiram)
        try { l.connect("50:F8"); fail("connected") } catch (e: RadioError) {
            assertEquals(FE_NO_PACKET, e.status)
            assertTrue(e.message, e.message!!.contains("Hiram"))
        }
        assertEquals(LinkState.Off, l.connectionState.value)
        assertTrue(hiram.subscribes.toString(), hiram.subscribes.isEmpty())
    }

    @Test fun ferriteXlStillConnects() = runBlocking {
        val l = link(FakeFerrite().apply { flavour = "xl" })
        l.connect("50:F8")
        assertEquals(LinkState.Connected, l.connectionState.value)
        l.close()
    }

    /** KISS on Bluetooth takes every byte, so HELLO is never answered; the message has to say where to look. */
    @Test fun silentRadioPointsAtTheKissSetting() = runBlocking {
        val l = FerriteHybridLink({ radio.apply { dropAnswers = 99 } }, busy, scope, renewMs = 200, quietMs = 50)
        try { l.connect("50:F8"); fail("connected") } catch (e: RadioError) {
            assertTrue(e.message, e.message!!.contains("KISS") && e.message!!.contains("0 5 3"))
        }
        assertEquals(LinkState.Off, l.connectionState.value)
    }

    @Test fun kissOnTheCableIsNamedAsTheReason() = runBlocking {
        val l = link(FakeFerrite().apply { kissOnCable = true })
        try { l.connect("50:F8"); fail("connected") } catch (e: RadioError) {
            assertTrue(e.message, e.message!!.contains("KISS") && e.message!!.contains("0 5 3"))
        }
        assertEquals(LinkState.Off, l.connectionState.value)
    }

    @Test fun restoreIsPendingOnlyAfterAFrequencyChange() = runBlocking {
        val l = link()
        assertEquals(false, l.restorePending("50:F8"))
        l.connect("50:F8"); l.useFrequency(145_050_000)
        assertEquals(true, l.restorePending("50:F8"))
        l.restoreFrequency()
        assertEquals(false, l.restorePending("50:F8"))
        l.close()
    }

    @Test fun aprsLinkFollowsPicker() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val p = ListenPrefs(ctx)
        p.radioModel = RadioModel.UvPro; p.radioAddress = "38:D2"; p.rt950Address = "50:F8"
        assertTrue(Radio.aprsLink(ctx) is UvProLink); assertEquals("38:D2", Radio.aprsAddress(ctx))
        p.radioModel = RadioModel.Rt950
        assertTrue(Radio.aprsLink(ctx) is FerriteHybridLink); assertEquals("50:F8", Radio.aprsAddress(ctx))
    }

    @Test fun winlinkKeepsLinkOpen() = runBlocking {
        val l = link(); l.connect("50:F8")
        busy.value = "winlink"
        delay(500)
        assertEquals(LinkState.Connected, l.connectionState.value)
        l.close()
    }

    /** Goes quiet once the frames are held, so a connect can be cancelled right after that. */
    private class QuietAfterHold(val r: FakeFerrite) : com.eastmanlabs.hamcompanion.radio.rt950.Rt950Port by r, AutoCloseable by r {
        val waiting = kotlinx.coroutines.CompletableDeferred<Unit>()
        override suspend fun write(bytes: ByteArray) {
            if (r.framesHeld) { waiting.complete(Unit); kotlinx.coroutines.awaitCancellation() }
            r.write(bytes)
        }
    }

    @Test fun cancelledConnectLetsGoOfTheRadio() = runBlocking {
        val port = QuietAfterHold(radio)
        val l = FerriteHybridLink({ port }, busy, scope, renewMs = 200, quietMs = 300)
        val connecting = async(Dispatchers.Default) { l.connect("50:F8") }
        withTimeout(3_000) { port.waiting.await() }
        connecting.cancel(); connecting.join()
        assertTrue("Bluetooth closed", radio.closed)
        assertEquals(LinkState.Off, l.connectionState.value)
    }
}
