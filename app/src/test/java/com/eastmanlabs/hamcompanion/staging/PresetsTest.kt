package com.eastmanlabs.hamcompanion.staging

import com.eastmanlabs.hamcompanion.radio.ChannelSound
import com.eastmanlabs.hamcompanion.radio.RadioChannel
import com.eastmanlabs.hamcompanion.radio.RadioGroup
import com.eastmanlabs.hamcompanion.radio.RadioModel
import com.eastmanlabs.hamcompanion.radio.RadioSnapshot
import com.eastmanlabs.hamcompanion.radio.emptyCh
import com.eastmanlabs.hamcompanion.radio.ferrite.FerriteChannel
import com.eastmanlabs.hamcompanion.radio.uv5rmini.MiniChannel
import com.eastmanlabs.hamcompanion.station.UV_PRO_NAME_MAX
import com.eastmanlabs.hamcompanion.station.isAmateur
import com.eastmanlabs.hamcompanion.station.nameClashes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PresetsTest {
    private val all = PRESETS + AM_PRESETS
    private fun set(name: String) = all.first { it.name == name }.channels

    @Test fun counts() {
        assertEquals(5, set("MURS").size)
        assertEquals(30, set("FRS / GMRS").size)
        assertEquals(7, set("NOAA weather").size)
    }

    @Test fun namesFitAndDontClash() = all.forEach { p ->
        assertTrue(p.channels.all { it.name.length <= UV_PRO_NAME_MAX })
        assertTrue(nameClashes(p.channels.map { it.name }).isEmpty())
    }

    @Test fun serviceChannelsAreNotHam() =
        all.filter { it.name != "Ham calling" }.flatMap { it.channels }.forEach { assertTrue(it.name, !isAmateur(it.station.inputMhz)) }

    @Test fun knownFrequencies() {
        assertEquals(156.8, set("Marine").first { it.name == "MAR16" }.station.outputMhz, 1e-6)
        assertEquals(462.5625, set("FRS / GMRS").first().station.outputMhz, 1e-6)
        assertEquals(146.52, set("Ham calling").first { it.name == "CALL2M" }.station.outputMhz, 1e-6)
    }

    /** Time signals go on the Ferrite radio only, as receive-only AM; other radios say why not. */
    @Test fun timeSignals() {
        assertEquals(listOf(2.5, 5.0, 10.0, 15.0, 20.0, 25.0), set("Time signals (WWV)").map { it.station.outputMhz })
        fun plan(m: RadioModel, blank: RadioChannel) =
            ChannelPlan(RadioSnapshot("AA", "1", listOf(RadioGroup(0, "G", listOf(blank))), 0, emptyList(), 0, true, emptyList(), m))
        for (c in set("Time signals (WWV)")) {
            val p = plan(RadioModel.Ferrite, FerriteChannel(null, null, 0)); p.place(0, c, 0, 0, null).getOrThrow()
            val on = p.current(0, 0)
            assertEquals(Math.round(c.station.outputMhz * 1e6), on.rxHz); assertEquals(ChannelSound.Am, on.sound)
            assertTrue(on.txDisabled); assertEquals(c.name, on.nameText)
            assertEquals("Out of UV-5R Mini range", plan(RadioModel.Uv5rMini, MiniChannel(0, ByteArray(32) { 0xFF.toByte() })).blocker(c))
            assertEquals("AM — not for this radio", plan(RadioModel.UvPro, emptyCh(0)).blocker(c))
        }
    }

    /** Services that are narrowband are written narrow on every radio's terms. */
    @Test fun narrowServicesAreNarrow() {
        val p = ChannelPlan(RadioSnapshot("AA", "1", listOf(RadioGroup(0, "G", listOf(FerriteChannel(null, null, 0)))), 0, emptyList(), 0, true, emptyList(), RadioModel.Ferrite))
        for (n in listOf("VFIRE21", "GMRS1", "MURS1")) {
            p.place(0, PRESETS.flatMap { it.channels }.first { it.name == n }, 0, 0, null).getOrThrow()
            assertEquals(n, ChannelSound.NarrowFm, p.current(0, 0).sound); p.undo(0, 0)
        }
    }

    /** 47 CFR 95.1763(c): repeaters listen exactly 5 MHz above channels 15 to 22. */
    @Test fun gmrsRepeaterPairs() {
        val pairs = set("FRS / GMRS").filter { it.name.endsWith("R") }
        assertEquals((15..22).map { "GMRS${it}R" }, pairs.map { it.name })
        assertEquals((0..7).map { 467.55 + it * 0.025 }.map { Math.round(it * 1e4) }, pairs.map { Math.round(it.station.inputMhz * 1e4) })
        pairs.forEach { p -> assertEquals(set("FRS / GMRS").first { it.name == p.name.dropLast(1) }.station.outputMhz, p.station.outputMhz, 0.0) }
    }

    @Test fun allSimplex() = all.flatMap { it.channels }.filterNot { it.name.matches(Regex("GMRS\\d+R")) }.forEach { assertEquals(it.station.outputMhz, it.station.inputMhz, 0.0) }
}
