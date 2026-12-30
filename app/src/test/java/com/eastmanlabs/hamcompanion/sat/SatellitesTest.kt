package com.eastmanlabs.hamcompanion.sat

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.eastmanlabs.hamcompanion.export.Channel
import com.eastmanlabs.hamcompanion.radio.RadioGroup
import com.eastmanlabs.hamcompanion.radio.RadioModel
import com.eastmanlabs.hamcompanion.radio.RadioSnapshot
import com.eastmanlabs.hamcompanion.radio.emptyCh
import com.eastmanlabs.hamcompanion.sdr.SDR_OFFSET
import com.eastmanlabs.hamcompanion.sdr.SdrMode
import com.eastmanlabs.hamcompanion.sdr.SdrRadio
import com.eastmanlabs.hamcompanion.sdr.SdrSound
import com.eastmanlabs.hamcompanion.sdr.SdrSource
import com.eastmanlabs.hamcompanion.sdr.SdrTuner
import com.eastmanlabs.hamcompanion.staging.ChannelPlan
import com.eastmanlabs.hamcompanion.station.Tone
import com.eastmanlabs.hamcompanion.station.UV_PRO_NAME_MAX
import com.eastmanlabs.hamcompanion.station.nameClashes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SatellitesTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val compose = createComposeRule()
    private val prefs = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("sat-test", 0)
    @Before fun clean() { prefs.edit().clear().commit() }

    private val head = "OBJECT_NAME,OBJECT_ID,EPOCH,MEAN_MOTION,ECCENTRICITY,INCLINATION,RA_OF_ASC_NODE,ARG_OF_PERICENTER,MEAN_ANOMALY,EPHEMERIS_TYPE,CLASSIFICATION_TYPE,NORAD_CAT_ID,ELEMENT_SET_NO,REV_AT_EPOCH,BSTAR,MEAN_MOTION_DOT,MEAN_MOTION_DDOT"
    private val epoch = Instant.now().atOffset(ZoneOffset.UTC).toLocalDateTime().withNano(463_136_000)
    private fun row(name: String, id: Int, anomaly: Double = 254.9) = "$name,1998-067A,$epoch,15.50060364,.00064275,51.6326,19.5,116.9,$anomaly,0,U,$id,999,38509,.13126128E-3,-.48E-6,0"
    private val table = listOf(head, row("ISS (ZARYA)", 25544), row("SAUDISAT 1C (SO-50)", 27607, 100.0), row("SOMETHING ELSE", 4), "broken,row").joinToString("\r\n")

    @Test fun readsTheTable() {
        val l = parseOrbits(table); assertEquals(listOf(25544, 27607, 4), l.map { it.norad })
        assertEquals(.00064275, l[0].eccentricity, 0.0); assertEquals(1.3126128e-4, l[0].drag, 1e-12)
        assertEquals(epoch.toInstant(ZoneOffset.UTC).toEpochMilli() + 0.136, l[0].epoch, 0.01)
        assertTrue(parseOrbits("<html>no</html>").isEmpty()); assertTrue(parseOrbits("").isEmpty())
        assertTrue("too high", parseOrbits(table.replace("15.50060364", "1.0027")).isEmpty())
    }

    @Test fun keepsOnlyListedSatellitesAndAsksRarely() {
        val asked = ArrayList<String>(); var bad = false
        val store = OrbitStore(tmp.root.resolve("orbits.csv"), prefs) { q ->
            asked += q; if (bad) throw IOException("CelesTrak answered 403")
            if (q.startsWith("GROUP")) table else if (q == "CATNR=101101") "$head\n${row("UNNE-1B (HADES-E2)", 101101)}" else "No GP data found"
        }
        val now = 1_800_000_000_000L
        assertTrue(store.isOld(now)); assertTrue(store.mayAsk(now)); assertTrue(store.load().isEmpty())
        store.update(now)
        assertEquals("the next one gave nothing, so it stopped asking", listOf("GROUP=amateur", "CATNR=101101", "CATNR=101102"), asked)
        assertEquals(listOf(25544, 27607, 101101), store.load().map { it.norad }); assertFalse("SOMETHING" in tmp.root.resolve("orbits.csv").readText())
        assertFalse(store.isOld(now + FRESH_MS - 1)); assertTrue(store.isOld(now + FRESH_MS)); assertFalse(store.mayAsk(now + AGAIN_MS - 1)); assertTrue(store.mayAsk(now + AGAIN_MS))
        bad = true
        try { store.update(now + FRESH_MS); fail() } catch (_: IOException) {}
        assertEquals("the old ones stay", 3, store.load().size); assertEquals(now, store.updated); assertFalse(store.mayAsk(now + FRESH_MS + 1))
    }

    private val all = SATELLITES.flatMap { it.uses }.flatMap(::satelliteChannels)
    private fun use(short: String) = SATELLITES.flatMap { it.uses }.first { it.short == short }

    @Test fun radioChannels() {
        assertTrue(all.all { it.name.length <= UV_PRO_NAME_MAX }); assertTrue(nameClashes(all.map { it.name }).isEmpty())
        // Coming closer it is heard high, so listen high first.
        assertEquals(listOf(436.805, 436.8, 436.795, 436.79, 436.785), satelliteChannels(use("SO50")).map { Math.round(it.station.outputMhz * 1e4) / 1e4 })
        assertTrue(satelliteChannels(use("SO50")).all { it.station.inputMhz == 145.85 && it.station.txTone == Tone.Ctcss(67.0) })
        // Sending on 70 cm it's the other way round.
        assertEquals(listOf(435.24, 435.245, 435.25, 435.255, 435.26), satelliteChannels(use("AO91")).map { Math.round(it.station.inputMhz * 1e4) / 1e4 })
        assertEquals(1, satelliteChannels(use("ISSAPRS")).size)
    }

    @Test fun listenOnlyChannelsCantTransmit() {
        fun put(c: Channel) = ChannelPlan(RadioSnapshot("AA", "1", listOf(RadioGroup(0, "G", listOf(emptyCh(0)))), 0, emptyList(), 0, true, emptyList(), RadioModel.UvPro)).let { it.place(0, c, 0, 0, null).getOrThrow(); it.changes.single().after }
        for (u in SATELLITES.flatMap { it.uses }) for (c in satelliteChannels(u)) assertEquals(c.name, u.up == null, put(c).txDisabled)
    }

    private class Fake : SdrSource {
        val tuned = CopyOnWriteArrayList<Int>(); @Volatile var over = false
        override val tuner = SdrTuner(5, 29)
        override fun sampleRate(hz: Int) {}
        override fun correction(ppm: Int) {}
        override fun gain(step: Int?) {}
        override fun frequency(hz: Long) { tuned += hz.toInt() }
        override fun read(into: ByteArray) { if (over) throw IOException("over"); Thread.sleep(2); into.fill(127) }
        override fun cancel() { over = true }
        override fun close() { over = true }
    }

    private val orbits = parseOrbits(table)
    private fun follow(short: String): SatFollow { val s = SATELLITES.first { x -> x.uses.any { it.short == short } }; return SatFollow(s, use(short), Sgp4(orbits.first { it.norad == s.norad }), Sky(39.0, -98.0)) }

    @Test fun receiverFollowsTheSatellite() {
        val f = follow("SO50"); val pass = f.next(System.currentTimeMillis())!!
        val source = Fake(); val r = SdrRadio(prefs, { object : SdrSound { override fun play(audio: FloatArray) {}; override fun close() {} } })
        assertNull(r.follow(f, pass.rise)); assertEquals(SdrMode.Fm, r.mode); assertEquals(436_795_000, r.hz); assertEquals(f.shift(pass.rise), r.shift); assertTrue(r.shift > 5_000)
        r.keepUp(pass.set); assertEquals(f.shift(pass.set), r.shift); assertTrue(r.shift < -5_000)
        // Never more than half a kHz off on the way.
        for (t in pass.rise..pass.set step 1_000) { r.keepUp(t); assertTrue(Math.abs(r.shift - f.shift(t)!!) < 500) }
        r.connectUsb { source }
        val end = System.currentTimeMillis() + 8_000; while (source.tuned.isEmpty()) { assertTrue(System.currentTimeMillis() < end); Thread.sleep(10) }
        assertEquals("tuned with the shift from the start", (436_795_000 + f.shift(System.currentTimeMillis())!! - SDR_OFFSET).toDouble(), source.tuned.first().toDouble(), 700.0)
        r.tune(162_550_000); assertNull(r.following); assertEquals(0, r.shift)
        while ((162_550_000 - SDR_OFFSET) !in source.tuned) { assertTrue(System.currentTimeMillis() < end); Thread.sleep(10) }
        r.stop()
    }

    @Test fun scanningEndsFollowing() {
        val r = SdrRadio(prefs); r.follow(follow("ISS")); assertNotNull(r.following); r.stopFollowing(); assertNull(r.following); assertEquals(437_800_000, r.hz); assertEquals(0, r.shift)
    }

    @Test fun pageListsPassesAndOpensOne() {
        val store = OrbitStore(tmp.root.resolve("o.csv"), prefs) { if (it.startsWith("GROUP")) table else throw IOException() }
        var added = emptyList<Channel>(); var heard: SatFollow? = null
        compose.setContent { SatellitesPage({ 39.0 to -98.0 }, store, { heard = it }) { added = it } }
        compose.waitUntil(20_000) { compose.onAllNodesWithText("° high", substring = true).fetchSemanticsNodes().isNotEmpty() || compose.onAllNodesWithText("Up now").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText("SO-50").onFirst().performClick(); compose.waitForIdle() // only this one
        compose.onAllNodesWithText("SO-50")[1].performScrollTo().performClick(); compose.waitForIdle()
        compose.onNodeWithText("Receive 436.795 MHz", substring = true).assertExists()
        compose.onNodeWithText("Add 5 to radio").performScrollTo().performClick(); assertEquals("SO50-1", added.first().name)
        compose.onNodeWithText("Listen").performScrollTo().performClick(); assertEquals("SO-50 · Voice repeater", heard?.title)
    }

    @Test fun pageSaysWhatIsMissing() {
        val store = OrbitStore(tmp.root.resolve("o.csv"), prefs) { throw IOException() }
        compose.setContent { SatellitesPage({ null }, store, {}) {} }
        compose.onNodeWithText("Open the Map tab once", substring = true).assertIsDisplayed()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Couldn't get new orbits", substring = true).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun words() {
        assertEquals("N", wind(359.0)); assertEquals("SW", wind(225.0)); assertEquals("0:45", until(45_000)); assertEquals("12 min", until(720_000)); assertEquals("3 h 12 min", until(11_520_000))
        assertEquals("+9.5 kHz", kHz(9_500)); assertEquals("−3.0 kHz", kHz(-3_000))
    }
}
