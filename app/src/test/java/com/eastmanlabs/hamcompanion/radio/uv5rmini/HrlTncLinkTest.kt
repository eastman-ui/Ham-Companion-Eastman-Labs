package com.eastmanlabs.hamcompanion.radio.uv5rmini

import androidx.test.core.app.ApplicationProvider
import com.eastmanlabs.hamcompanion.aprs.ListenPrefs
import com.eastmanlabs.hamcompanion.radio.LinkState
import com.eastmanlabs.hamcompanion.radio.Radio
import com.eastmanlabs.hamcompanion.radio.RadioError
import com.eastmanlabs.hamcompanion.radio.RadioModel
import com.eastmanlabs.hamcompanion.radio.kissFrame
import com.eastmanlabs.hamcompanion.radio.sendNow
import com.eastmanlabs.hamcompanion.radio.transmit
import com.eastmanlabs.hamcompanion.winlink.currentRxMhz
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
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

private class FakeTnc(var openError: RadioError? = null) : KissPort {
    override val incoming = Channel<ByteArray>(Channel.UNLIMITED)
    val written = mutableListOf<ByteArray>()
    var opens = 0; var closed = false; var writeError: RadioError? = null
    override suspend fun open() { opens++; openError?.let { throw it } }
    override suspend fun write(bytes: ByteArray) { writeError?.let { throw it }; written += bytes }
    override fun close() { closed = true; incoming.close() }
}

@RunWith(RobolectricTestRunner::class)
class HrlTncLinkTest {
    private val tncs = mutableListOf<FakeTnc>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val busy = MutableStateFlow<String?>(null)
    private fun link(error: RadioError? = null) = HrlTncLink({ FakeTnc(error).also { tncs += it } }, busy, scope)
    private suspend fun HrlTncLink.awaitOff() = withTimeout(3_000) { connectionState.first { it == LinkState.Off } }
    @After fun done() = scope.cancel()

    @Test fun heardFrameSplitAcrossNotificationsArrivesWhole() = runBlocking {
        val l = link(); l.connect(HRL_TNC_NAME)
        val got = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(3_000) { l.frames.first() } }
        val f = ByteArray(70) { (0xA0 + it).toByte() } // passes through the escaped bytes C0 and DB
        kissFrame(f).toList().chunked(20).forEach { tncs[0].incoming.send(it.toByteArray()) }
        assertArrayEquals(f, got.await())
    }

    @Test fun connectingAndListeningSendNothing() = runBlocking {
        val l = link(); l.connect(HRL_TNC_NAME); l.startAprsReceive(); l.startKissReceive()
        assertNull(l.currentRxMhz())
        assertEquals(0, tncs[0].written.size)
    }

    @Test fun transmitWritesOneKissFrame() = runBlocking {
        val l = link(); l.connect(HRL_TNC_NAME)
        val f = ByteArray(30) { it.toByte() }
        assertNull(l.transmit(f)); assertNull(l.confirmKeyed())
        assertArrayEquals(kissFrame(f), tncs[0].written.single())
    }

    @Test fun transmitWithoutARadioSaysSo() = runBlocking {
        assertTrue(link().transmit(ByteArray(20))!!.contains("isn't connected"))
    }

    @Test fun failedWriteIsReported() = runBlocking {
        val l = link(); l.connect(HRL_TNC_NAME)
        tncs[0].writeError = RadioError("Bluetooth stayed busy")
        assertTrue(l.transmit(ByteArray(20))!!.contains("Bluetooth stayed busy"))
    }

    @Test fun sendNowConnectsSendsAndCloses() = runBlocking {
        val l = link()
        assertNull(sendNow(l, HRL_TNC_NAME, ByteArray(20), busy, keepOpen = false))
        assertEquals(1, tncs[0].written.size); assertTrue(tncs[0].closed)
        assertEquals(LinkState.Off, l.connectionState.value)
    }

    @Test fun lostBluetoothTurnsOffAndReconnects() = runBlocking {
        val l = link(); l.connect(HRL_TNC_NAME)
        tncs[0].incoming.close(); l.awaitOff()
        l.connect(HRL_TNC_NAME)
        assertEquals(2, tncs.size); assertEquals(LinkState.Connected, l.connectionState.value)
    }

    @Test fun secondConnectReusesTheLink() = runBlocking {
        val l = link(); l.connect(HRL_TNC_NAME); l.connect(HRL_TNC_NAME)
        assertEquals(1, tncs.size)
    }

    @Test fun failedConnectClosesThePort() = runBlocking {
        val l = link(RadioError("not found"))
        try { l.connect(HRL_TNC_NAME); fail() } catch (e: RadioError) { assertEquals("not found", e.message) }
        assertTrue(tncs[0].closed); assertEquals(LinkState.Off, l.connectionState.value)
    }

    @Test fun programmingTakesTheRadioButPacketUseDoesNot() = runBlocking {
        val l = link(); l.connect(HRL_TNC_NAME)
        for (b in listOf("transmitting", "winlink", com.eastmanlabs.hamcompanion.packet.PACKET_BUSY)) { busy.value = b; kotlinx.coroutines.delay(50) }
        assertEquals(LinkState.Connected, l.connectionState.value)
        busy.value = "reading radio"; l.awaitOff()
        assertTrue(tncs[0].closed)
    }

    @Test fun miniOnTheRadioTabUsesTheTnc() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val p = ListenPrefs(ctx); p.radioAddress = "38:D2"
        p.radioModel = RadioModel.Uv5rMini
        assertTrue(Radio.aprsLink(ctx) is HrlTncLink); assertEquals(HRL_TNC_NAME, Radio.aprsAddress(ctx))
        p.radioModel = RadioModel.UvPro
        assertEquals("38:D2", Radio.aprsAddress(ctx))
    }

    @Test fun winlinkPlansToTuneTheMini() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        ListenPrefs(ctx).radioModel = RadioModel.Uv5rMini
        Radio.busy.value = null
        val plan = com.eastmanlabs.hamcompanion.winlink.Winlink.planTune(ctx, 145.05)
        assertEquals(com.eastmanlabs.hamcompanion.radio.TunePlan.Set(145_050_000), plan)
    }

    @Test fun tuningARadioTheAppHasNotReadIsRefused() = runBlocking {
        val why = runCatching { link().tuner().go(com.eastmanlabs.hamcompanion.radio.TunePlan.Set(145_050_000)) }.exceptionOrNull()
        assertEquals(HRL_NOT_READ, why?.message)
    }
}
