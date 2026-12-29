package com.eastmanlabs.hamcompanion.sdr

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.DataInputStream
import java.net.ConnectException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
class SdrRadioTest {
    private val prefs = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("sdr-test", 0)
    private fun until(what: String, ok: () -> Boolean) { val end = System.currentTimeMillis() + 8_000; while (!ok()) { assertTrue(what, System.currentTimeMillis() < end); Thread.sleep(10) } }

    @Test fun listensTunesAndStops() {
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress()); val got = CopyOnWriteArrayList<Pair<Int, Int>>(); val gone = AtomicInteger()
        thread {
            server.accept().use { s ->
                thread { runCatching { val i = DataInputStream(s.getInputStream()); while (true) got += i.readByte().toInt() to i.readInt() } }
                val o = s.getOutputStream(); o.write("RTL0".toByteArray() + byteArrayOf(0, 0, 0, 5, 0, 0, 0, 29))
                val b = FakeSky().block(0.05); runCatching { while (true) { o.write(b); Thread.sleep(5) } }; gone.incrementAndGet()
            }
        }
        val played = AtomicInteger(); val closed = AtomicInteger()
        val r = SdrRadio(prefs, { object : SdrSound { override fun play(audio: FloatArray) { played.incrementAndGet() }; override fun close() { closed.incrementAndGet() } } })
        r.connectNetwork("127.0.0.1:${server.localPort}")
        until("sound and picture") { played.get() > 4 && r.lines > 2 }
        assertEquals(SdrLink.On, r.link); assertEquals("R820T", r.tuner?.name)
        until("tuned below the wanted frequency") { (1 to (162_550_000 - SDR_OFFSET)) in got }
        assertNull(r.tune(118_300_000)); assertEquals(SdrMode.Am, r.mode)
        r.pickGain(7)
        until("commands sent") { (1 to (118_300_000 - SDR_OFFSET)) in got && (13 to 7) in got }
        assertEquals("This receiver covers 24 to 1766 MHz.", r.tune(7_200_000)); assertEquals(118_300_000, r.hz)
        r.stop(); assertEquals(SdrLink.Off, r.link)
        until("hung up") { gone.get() == 1 && closed.get() == 1 }
        assertNull("stopping isn't an error", r.error)
        val again = SdrRadio(prefs); assertEquals(118_300_000, again.hz); assertEquals(SdrMode.Am, again.mode); assertEquals(7, again.gain)
    }

    @Test fun saysWhyItCouldNotConnect() {
        val r = SdrRadio(prefs, connect = { throw ConnectException("refused") })
        r.connectNetwork("not an address"); assertEquals("Type an address like 192.168.1.20 or 192.168.1.20:1234.", r.error); assertEquals(SdrLink.Off, r.link)
        r.connectNetwork("192.168.1.20"); until("fails") { r.link == SdrLink.Off }
        assertTrue(r.error!!, r.error!!.startsWith("Nothing answers at 192.168.1.20, port 1234."))
        r.connectDriver(); until("fails") { r.link == SdrLink.Off && r.error != null }
        assertTrue(r.error!!, r.error!!.startsWith("The SDR driver app isn't answering."))
    }

    @Test fun waterfallFollowsTuning() {
        val w = Waterfall(); val line = FloatArray(SPAN_BINS); line[SPAN_BINS / 2 + 200] = 40f // 100 kHz up
        w.add(line)
        val colors = IntArray(64) { it }; val px = IntArray(WATERFALL_WIDTH * WATERFALL_ROWS)
        w.paint(colors, px); assertEquals(WATERFALL_WIDTH / 2 + 100, px.indices.maxBy { px[it] }); assertEquals(63, px.max())
        w.shift(100_000); w.paint(colors, px); assertEquals("now in the middle", WATERFALL_WIDTH / 2, px.indices.maxBy { px[it] })
        w.shift(1_000_000_000); w.paint(colors, px); assertEquals(0, px.max())
    }

    @Test fun aTapJumpsToTheNearestSignal() {
        val w = Waterfall(); val dsp = SdrReceiver(); val sky = FakeSky()
        repeat(10) { w.add(dsp.process(sky.block(0.02, Triple(-75_000, 0.05, "fm" to { t: Double -> 2500 * kotlin.math.sin(6283 * t) }))).line) }
        for (off in listOf(-84_000, -75_000, -67_000)) {
            val near = w.signalNear(0.5f + off / (2f * SPAN_HZ), SdrMode.Fm.widthHz)!!
            assertEquals("tapped $off", 162_475_000, tapped(162_550_000, (0.5 + near / (2 * SPAN_HZ)).toFloat(), 5_000))
        }
        assertNull("empty spot", w.signalNear(0.8f, SdrMode.Fm.widthHz)); w.signalNear(0f, SdrMode.Broadcast.widthHz); w.signalNear(1f, SdrMode.Fm.widthHz)
    }

    @Test fun readsAndShowsFrequencies() {
        assertEquals(162_550_000L, parseHz("162.55")); assertEquals(118_300_000L, parseHz(" 118,3 MHz")); assertEquals(146_520_000L, parseHz("146520"))
        assertNull(parseHz("")); assertNull(parseHz("abc")); assertNull(parseHz("-5"))
        assertEquals("162.550", mhzText(162_550_000)); assertEquals("146.5125", mhzText(146_512_500))
        assertEquals("tap in the middle stays", 162_550_000, tapped(162_550_000, 0.5f, 5_000)); assertEquals(162_400_000, tapped(162_550_000, 0.1883f, 5_000))
        assertEquals("iqsrc://-a 127.0.0.1 -p 14423 -s 1024000 -f 162294000", driverUri(162_294_000)); assertNotNull(driverIntent(1).data)
    }
}
