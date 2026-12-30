package com.eastmanlabs.hamcompanion.sdr

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    private val silent = { object : SdrSound { override fun play(audio: FloatArray) {}; override fun close() {} } }

    @Test fun listensOverUsbAndReconnects() {
        val d = FakeDongle(); val sky = FakeSky(); d.next = { sky.block(0.05) }
        val r = SdrRadio(prefs, silent)
        r.connectUsb { RtlUsb.open(d) }; until("picture") { r.lines > 2 }; assertEquals("R820T", r.tuner?.name)
        d.log.clear(); assertNull(r.tune(146_520_000)); until("tuned") { d.log.any { it.startsWith("o 610 34 10") } }
        // Straight back on: the second start has to wait until the first has let go.
        var letGo = -1; r.connectUsb { letGo = d.closed; RtlUsb.open(d) }; val n = r.lines; until("again") { r.link == SdrLink.On && r.lines > n + 2 }
        assertEquals(1, letGo); assertNull(r.error)
        d.dead = true; until("unplugged") { r.link == SdrLink.Off && r.error != null }; assertEquals(2, d.closed)
        assertTrue(r.error!!, "disconnected" in r.error!! || "stopped answering" in r.error!!)
    }

    @Test fun aFailedTuneIsReported() {
        val d = FakeDongle(); val r = SdrRadio(prefs, silent); val source = RtlUsb.open(d)
        r.connectUsb { object : SdrSource by source { override fun frequency(hz: Long) { if (hz < 150_000_000) throw java.io.IOException("The receiver stopped answering.") else source.frequency(hz) } } }
        until("on") { r.lines > 2 }; r.tune(146_520_000); until("reported") { r.error != null }
        assertEquals("The receiver stopped answering.", r.error); assertEquals(SdrLink.Off, r.link)
    }

    @Test fun scanStopsWhereSomethingIsHeard() {
        val spots = listOf(146_520_000L, 146_940_000L, 147_000_000L).map { SdrSpot(it, SdrMode.Fm, "") }; val s = SdrScan(spots)
        assertEquals(spots[0], s.next(0f, 8f))
        fun untilMove(db: Float): Pair<Int, SdrSpot> { var n = 1; while (true) { s.next(db, 8f)?.let { return n to it }; n++; assertTrue(n < 500) } }
        assertEquals("ignores old samples, then moves", SdrScan.SETTLE + 1 to spots[1], untilMove(0f))
        repeat(300) { assertNull(s.next(20f, 8f)) }; assertTrue(s.heard)
        assertEquals("waits for a reply", SdrScan.HOLD to spots[2], untilMove(0f)); assertFalse(s.heard)
        assertEquals(spots[0], untilMove(0f).second)
    }

    /** Runs a sweep over a made-up band with [on] sending, and gives where it stopped, what the dial showed and how many blocks it took. */
    private fun sweep(range: LongRange, from: Long, up: Boolean, mode: SdrMode, on: Map<Long, Double>, stops: Int, wide: Double): Triple<List<Long>, List<Long>, Int> {
        val s = SdrSweep(range, up, from) { mode }; val dsp = SdrReceiver().also { it.mode = mode }; val sky = FakeSky(); var at = from; var n = 0
        val empty = dsp.process(sky.block(0.02)).line
        val found = ArrayList<Long>(); val dial = ArrayList<Long>(); var stay = 0
        while (found.size < stops) {
            assertTrue("stuck, found $found", n++ < 3_000)
            // Once it stays, the station goes off, so the sweep moves on.
            val near = on.filter { (hz, _) -> kotlin.math.abs(hz - at) < 480_000 && !(s.heard && hz == at) }.map { (hz, level) -> Triple((hz - at).toInt(), level, "fm" to { t: Double -> wide * kotlin.math.sin(6283 * t) } as Any) }
            val to = s.next(if (near.isEmpty()) empty else dsp.process(sky.block(0.02, *near.toTypedArray())).line, 8f); dial += s.dial
            if (s.heard) { if (stay++ == 0) found += at } else stay = 0
            if (to != null) at = to.hz
        }
        return Triple(found, dial, n)
    }

    @Test fun sweepsABandAndStopsOnEachStation() {
        val stations = mapOf(88_500_000L to 0.05, 91_100_000L to 0.2, 91_900_000L to 0.04, 94_700_000L to 0.1)
        val (up, dial, _) = sweep(87_700_000L..107_900_000L, 87_700_000, true, SdrMode.Broadcast, stations, 4, 60_000.0)
        assertEquals(stations.keys.toList(), up)
        assertEquals("shows every channel on the way", (87_700_000L..94_700_000L step 200_000).toSet(), dial.filter { it <= 94_700_000 }.toSet())
        assertEquals(stations.keys.reversed(), sweep(87_700_000L..107_900_000L, 95_500_000, false, SdrMode.Broadcast, stations, 4, 60_000.0).first)
    }

    @Test fun sweepsTwoWayChannelsAndGoesRound() {
        val on = mapOf(144_390_000L to 0.02, 146_520_000L to 0.05, 146_535_000L to 0.0, 147_195_000L to 0.01)
        val (got, _, blocks) = sweep(144_000_000L..148_000_000L, 146_000_000, true, SdrMode.Fm, on, 3, 3_000.0)
        assertEquals("146.52 and up, then from the bottom", listOf(146_520_000L, 147_195_000L, 144_390_000L), got)
        assertTrue("took $blocks blocks of 32 ms", blocks < 900)
    }

    /** Found with a real receiver: it stopped on its own clock's tone after going round, and between two stations at the bottom of the FM band. */
    @Test fun sweepSkipsWhatIsNotAStation() {
        val clock = mapOf(144_001_500L to 0.05, 144_390_000L to 0.05)
        assertEquals(listOf(144_390_000L), sweep(144_000_000L..148_000_000L, 147_500_000, true, SdrMode.Fm, clock, 1, 0.0).first)
        val low = mapOf(87_700_000L to 0.05, 87_900_000L to 0.1, 88_100_000L to 0.004)
        val got = sweep(87_700_000L..107_900_000L, 107_300_000, true, SdrMode.Broadcast, low, 1, 60_000.0).first
        assertEquals(listOf(87_900_000L), got)
    }

    @Test fun sweepStaysOnAStationUntilAskedAgain() {
        assertEquals("not the sideband part", 144_305_000L..148_000_000L, sweepRange(APRS_HZ)); assertEquals(144_000_000L..144_300_000L, sweepRange(144_200_000))
        assertEquals(28_000_000L..29_000_000L, sweepRange(28_074_000)); assertEquals(29_005_000L..29_700_000L, sweepRange(29_600_000)); assertEquals(87_700_000L..107_900_000L, sweepRange(100_100_000)); assertEquals(150_000_000L..153_000_000L, sweepRange(151_400_000))
        val r = SdrRadio(prefs, silent); val d = FakeDongle(); val sky = FakeSky()
        d.next = { sky.block(0.02, *listOf(100_100_000L, 100_900_000L).map { Triple((it - r.hz).toInt(), 0.1, "fm" to { t: Double -> 60_000 * kotlin.math.sin(6283 * t) } as Any) }.filter { kotlin.math.abs(it.first) < 480_000 }.toTypedArray()) }
        r.connectUsb { RtlUsb.open(d) }; until("on") { r.lines > 2 }; r.tune(99_700_000)
        r.startSweep(true); until("first") { r.scanning && r.hearing && r.hz == 100_100_000L }; Thread.sleep(300); assertEquals(100_100_000, r.hz); assertEquals(100_100_000, r.dial)
        r.startSweep(true); until("next") { r.hearing && r.hz == 100_900_000L }
        r.tune(99_700_000); assertFalse(r.scanning); assertEquals(99_700_000, r.dial); r.stop()
    }

    @Test fun tuningStopsTheScan() {
        val r = SdrRadio(prefs, silent); val d = FakeDongle(); val sky = FakeSky(); d.next = { sky.block(0.05) }
        r.connectUsb { RtlUsb.open(d) }; until("on") { r.lines > 2 }
        r.startScan(listOf(SdrSpot(146_520_000, SdrMode.Fm, ""), SdrSpot(118_300_000, SdrMode.Am, "")))
        until("goes round") { r.hz == 118_300_000L }; until("and round") { r.hz == 146_520_000L }; assertTrue(r.scanning)
        r.tune(162_400_000); assertFalse(r.scanning); Thread.sleep(150); assertEquals(162_400_000, r.hz); r.stop()
    }

    @Test fun savesFrequenciesAndRemembersBands() {
        prefs.edit().clear().commit(); val r = SdrRadio(prefs)
        r.tune(146_940_000); r.toggleSaved("My | repeater"); r.tune(100_300_000); r.pickBand(SdrBand.TwoMeters)
        assertEquals(146_940_000, r.hz); assertEquals(SdrMode.Fm, r.mode)
        r.pickBand(SdrBand.Air); assertEquals(122_800_000, r.hz); assertEquals(SdrMode.Am, r.mode)
        val again = SdrRadio(prefs); assertEquals(listOf(SdrSpot(146_940_000, SdrMode.Fm, "My | repeater")), again.saved)
        again.tune(146_940_000); again.toggleSaved(""); assertTrue(SdrRadio(prefs).saved.isEmpty())
        assertEquals(emptyList<SdrSpot>(), spotsFrom("x\n5|Fm|low\n146520000|Nope|a\n146520000|Fm"))
        SdrBand.entries.forEach { assertTrue(it.name, it.start in it.range); assertEquals(it, SdrBand.at(it.start)) }
        assertEquals(12_500, stepAt(462_562_500, SdrMode.Fm)); assertEquals(5_000, stepAt(146_520_000, SdrMode.Fm))
    }

    @Test fun namesTheSignalsInView() {
        val w = Waterfall(); val dsp = SdrReceiver(); val sky = FakeSky()
        val voice = "fm" to { t: Double -> 2500 * kotlin.math.sin(6283 * t) }
        repeat(20) { w.add(dsp.process(sky.block(0.02, Triple(-75_000, 0.05, voice), Triple(100_000, 0.15, voice))).line) }
        val p = w.peaks(SdrMode.Fm.widthHz); assertEquals(p.toString(), 2, p.size)
        assertEquals(100_000.0, p[0].first, 2_000.0); assertEquals(-75_000.0, p[1].first, 2_000.0); assertTrue(p[0].second > p[1].second)
        w.shift(100_000); assertEquals(0.0, w.peaks(SdrMode.Fm.widthHz)[0].first, 2_000.0)
        assertEquals("W1AW", nameAt(146_941_000, listOf(SdrSpot(146_940_000, SdrMode.Fm, "W1AW")))); assertNull(nameAt(146_950_000, listOf(SdrSpot(146_940_000, SdrMode.Fm, "W1AW"))))
    }

    @Test fun aircraftComeFromTheReceiver() {
        fun hex(h: String) = h.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val iq = FakeSkyAir().samples(SDR_BLOCK, 0.02, listOf(Triple(500.4, hex("8D40621D58C386435CC412692AD6"), 0.3), Triple(9000.7, hex("8D40621D58C382D690C8AC2863A7"), 0.3)))
        val d = FakeDongle(); d.next = { iq }; val a = AirReceiver()
        a.start(null, 0) { RtlUsb.open(d) }; until("a plane") { a.list(null).isNotEmpty() }
        assertEquals("40621d", a.list(52.3 to 4.8).single().hex); assertEquals(SdrLink.On, a.link); assertTrue(a.messages >= 2)
        a.start(null, 0) { RtlUsb.open(d) }; until("again") { a.link == SdrLink.On }; assertEquals("let go first", 1, d.closed)
        val quiet = FakeDongle(); a.start(null, 0) { RtlUsb.open(quiet) }; until("nothing in the air") { a.link == SdrLink.On && d.closed == 2 }
        assertEquals("counts from 0 each time", 0, a.messages)
        quiet.dead = true; until("unplugged") { a.error != null }; assertEquals(SdrLink.Off, a.link); a.stop()
    }

    @Test fun smallPlanesComeFromTheReceiver() {
        val iq = uatSamples(SDR_BLOCK, 0.02, listOf(Triple(900.4, uatPlane(0xa00001, "N123AB", 39.74, -104.99, 8500, 80, -60), 0.3)))
        val d = FakeDongle(); d.next = { iq }; val a = AirReceiver(); a.band = AirBand.Mhz978
        a.start(null, 0) { RtlUsb.open(d) }; until("a plane") { a.list(null).isNotEmpty() }
        assertEquals("N123AB", a.list(39.7 to -105.0).single().flight); a.stop()
    }

    @Test fun bothFrequenciesTakeTurns() {
        val turns = ArrayList<Pair<String, Int>>(); fun add(s: String) { if (turns.lastOrNull()?.first == s) turns[turns.size - 1] = s to turns.last().second + 1 else turns += s to 1 }
        val take = takingTurns({ add(if (it) "to 978" else "to 1090") }, { add("1090") }, { add("978") }); val quarter = ByteArray(2 * 500_000)
        // The block at the change and the quarter second after it are left out.
        repeat(32 + 2 + 17 + 2 + 32 + 2 + 1) { take(quarter) }
        assertEquals(listOf("1090" to 32, "to 978" to 1, "978" to 17, "to 1090" to 1, "1090" to 32, "to 978" to 1, "978" to 1), turns)
    }

    @Test fun shipsComeFromTheReceiver() {
        val iq = aisSamples(2 * SDR_BLOCK, 0.02, listOf(OnAir(aisBytes("177KQJ5000G?tO`K>RA1wUbN0TKH"), 9000.3, 0.3))); val n = AtomicInteger()
        val d = FakeDongle(); d.next = { val k = n.getAndIncrement() % 2; iq.copyOfRange(k * 2 * SDR_BLOCK, (k + 1) * 2 * SDR_BLOCK) }; val s = ShipReceiver()
        s.start(null, 0) { RtlUsb.open(d) }; until("a ship") { s.list(null).isNotEmpty() }
        assertEquals(477553000, s.list(47.6 to -122.3).single().mmsi); assertEquals(SdrLink.On, s.link); assertTrue(s.messages >= 1)
        d.dead = true; until("unplugged") { s.error != null }; assertEquals(SdrLink.Off, s.link); s.stop()
    }

    @Test fun balloonsComeFromTheReceiver() {
        // The balloon is 200 kHz above the middle of the first place searched.
        val bits = (0 until 3).flatMap { List(400) { it % 2 == 1 } + rs41Frame(it) }; val blocks = (bits.size / 4800.0 * SDR_RATE / SDR_BLOCK).toInt(); val iq = ByteArray(2 * blocks * SDR_BLOCK); var p = 0.0; val rnd = java.util.Random(2)
        for (i in 0 until blocks * SDR_BLOCK) { p += 2 * Math.PI * (200_000 + (toneAt(bits, 4800.0, 2400.0, i.toDouble() / SDR_RATE) ?: 0.0)) / SDR_RATE; iq[2 * i] = (127.9 + 10 * Math.cos(p) + rnd.nextGaussian() * 3).toInt().toByte(); iq[2 * i + 1] = (127.9 + 10 * Math.sin(p) + rnd.nextGaussian() * 3).toInt().toByte() }
        val n = AtomicInteger(); val d = FakeDongle(); d.next = { val k = n.getAndIncrement() % blocks; iq.copyOfRange(k * 2 * SDR_BLOCK, (k + 1) * 2 * SDR_BLOCK) }; val s = BalloonReceiver()
        s.start(null, 0) { RtlUsb.open(d) }; until("a balloon") { s.list().isNotEmpty() }
        val b = s.list().single(); assertEquals("X1234567", b.title); assertEquals(BalloonSearch.FIRST + 200_000.0, b.hz.toDouble(), 700.0); until("following it") { s.searching == null }
        s.others(); until("searching") { s.searching != null }; d.dead = true; until("unplugged") { s.error != null }; assertEquals(SdrLink.Off, s.link); s.stop()
    }

    /** Sends the same packet over and over on [APRS_HZ]. */
    private fun aprsDongle(): FakeDongle {
        val f = com.eastmanlabs.hamcompanion.aprs.encodeAx25(com.eastmanlabs.hamcompanion.aprs.RawPacket("N0CALL-9", "APRS", emptyList(), "!3944.10N/10459.40W>Hi", com.eastmanlabs.hamcompanion.aprs.Via.RF))
        val x = packetSound(listOf(f)); val sky = FakeSky(); val l = List(x.size / 1024 + 2) { sky.block(0.02, Triple(0, 0.2, "fm" to { t: Double -> 2500.0 * (x.getOrNull((t * AUDIO_RATE).toInt()) ?: 0f) })) }
        val n = AtomicInteger(); return FakeDongle().apply { next = { l[n.getAndIncrement() % l.size] } }
    }

    @Test fun packetsShowOnThePage() {
        val d = aprsDongle(); val got = CopyOnWriteArrayList<Long>()
        val r = SdrRadio(prefs, { object : SdrSound { override fun play(audio: FloatArray) {}; override fun close() {} } }, onPacket = { _, hz -> got += hz })
        assertNull(r.pickBand(SdrBand.Aprs)); assertEquals(SdrBand.Aprs, SdrBand.at(r.hz)); r.connectUsb { RtlUsb.open(d) }
        until("packets") { r.packets.size > 1 }; r.stop()
        assertEquals("N0CALL-9", r.packets[0].from); assertEquals("Hi", r.packets[0].text); assertEquals(APRS_HZ, got[0])
        until("let go") { d.closed == 1 && SdrTurn.pages.value == 0 }
    }

    @Test fun aprsListeningGivesWayToAPageAndStops() = kotlinx.coroutines.runBlocking {
        val d = aprsDongle(); val heard = AtomicInteger(); val on = AtomicInteger()
        val job = launch(kotlinx.coroutines.Dispatchers.Default) { listenForPackets({ RtlUsb.open(d) }, 0, null, { on.incrementAndGet() }) { heard.incrementAndGet() } }
        until("a packet") { heard.get() > 0 }; assertEquals(1, on.get())
        val page = aprsDongle(); val a = AirReceiver(); a.start(null, 0) { assertEquals("APRS let go first", 1, d.closed); RtlUsb.open(page) }
        until("page has it") { a.link == SdrLink.On }; job.join(); assertNull(a.error); a.stop(); until("page done") { SdrTurn.pages.value == 0 }
        val e = aprsDongle(); val again = launch(kotlinx.coroutines.Dispatchers.Default) { listenForPackets({ RtlUsb.open(e) }, 0, null, {}) { heard.incrementAndGet() } }
        val n = heard.get(); until("hears again") { heard.get() > n }; again.cancel(); again.join(); assertEquals("cancelling lets go", 1, e.closed)
        val f = aprsDongle().apply { dead = true }
        assertTrue(runCatching { listenForPackets({ RtlUsb.open(f) }, 0, null, {}) {} }.exceptionOrNull() is java.io.IOException)
    }
}
