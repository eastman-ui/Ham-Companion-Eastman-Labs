package com.eastmanlabs.hamcompanion.station

import com.eastmanlabs.hamcompanion.export.Channel
import com.eastmanlabs.hamcompanion.export.ExportResult
import com.eastmanlabs.hamcompanion.export.dm32Csv
import com.eastmanlabs.hamcompanion.export.radioFoundryYaml
import com.eastmanlabs.hamcompanion.export.uvProCsv
import com.eastmanlabs.hamcompanion.radio.FLAG_HIGH_POWER
import com.eastmanlabs.hamcompanion.radio.FLAG_MIDDLE_POWER
import com.eastmanlabs.hamcompanion.radio.RadioChannel
import com.eastmanlabs.hamcompanion.radio.RfChannel
import com.eastmanlabs.hamcompanion.radio.RadioGroup
import com.eastmanlabs.hamcompanion.radio.RadioModel
import com.eastmanlabs.hamcompanion.radio.RadioSnapshot
import com.eastmanlabs.hamcompanion.radio.TxBand
import com.eastmanlabs.hamcompanion.radio.emptyCh
import com.eastmanlabs.hamcompanion.radio.ferrite.FerriteChannel
import com.eastmanlabs.hamcompanion.radio.rt950.Rt950Channel
import com.eastmanlabs.hamcompanion.radio.uv5rmini.MiniChannel
import com.eastmanlabs.hamcompanion.radio.withStation
import com.eastmanlabs.hamcompanion.staging.ChannelPlan
import com.eastmanlabs.hamcompanion.staging.NOTE_GMRS
import com.eastmanlabs.hamcompanion.staging.NOTE_GMRS_HALF_WATT
import com.eastmanlabs.hamcompanion.staging.NOTE_GMRS_OTHER
import com.eastmanlabs.hamcompanion.staging.NOTE_OUT_OF_BAND
import com.eastmanlabs.hamcompanion.staging.PRESETS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class GmrsTest {
    private val set = PRESETS.first { it.name == "FRS / GMRS" }.channels
    private val on = set.map { it.copy(station = it.station.withGmrsTransmit(true)) }
    private val ham = listOf(TxBand(144, 148), TxBand(222, 225), TxBand(420, 450))
    private val radios: Map<RadioModel, RadioChannel> = mapOf(RadioModel.UvPro to emptyCh(0), RadioModel.Ferrite to FerriteChannel(null, null, 0),
        RadioModel.Rt950 to Rt950Channel(0, ByteArray(32) { 0xFF.toByte() }), RadioModel.Uv5rMini to MiniChannel(0, ByteArray(32) { 0xFF.toByte() }))

    private fun plan(m: RadioModel, bands: List<TxBand> = if (m == RadioModel.UvPro) emptyList() else ham) =
        ChannelPlan(RadioSnapshot("AA", "1", listOf(RadioGroup(0, "G", listOf(radios.getValue(m)))), 0, bands, 0, true, emptyList(), m))
    private fun put(p: ChannelPlan, c: Channel) = p.place(0, c, 0, 0, null).getOrThrow().let { p.changes.single() }

    @Test fun offMeansEveryRadioIsReceiveOnly() = radios.keys.forEach { m -> set.forEach { c ->
        val w = put(plan(m), c); assertTrue("$m ${c.name}", w.after.txDisabled); assertEquals(NOTE_GMRS, w.note)
    } }

    @Test fun onTransmitsOnEveryRadioExceptHalfWattChannels() = radios.keys.forEach { m -> on.forEach { c ->
        val w = put(plan(m), c); val half = c.name in (8..14).map { "GMRS$it" }
        assertEquals("$m ${c.name}", half, w.after.txDisabled)
        assertEquals(if (half) NOTE_GMRS_HALF_WATT else null, w.note)
        assertEquals(Math.round(c.station.outputMhz * 1e6), w.after.rxHz)
        if (!half) assertEquals("$m ${c.name}", Math.round(c.station.inputMhz * 1e6), w.after.txHz)
    } }

    @Test fun onlyGmrsFrequenciesAreOpened() {
        val odd = rpt(null, 463.0, input = 463.0).withGmrsTransmit(true)
        for (m in radios.keys) { val w = put(plan(m), Channel("ODD", odd)); assertTrue(w.after.txDisabled); assertEquals(NOTE_GMRS_OTHER, w.note) }
        val marine = rpt(null, 156.8, input = 156.8)
        assertSame(marine, marine.withGmrsTransmit(true))
        assertTrue(gmrsCanSend(462.5625)); assertTrue(gmrsCanSend(462.725)); assertTrue(gmrsCanSend(467.725))
        for (f in listOf(462.5375, 462.75, 467.5625, 467.7125, 467.75, 467.525)) assertFalse("$f", gmrsCanSend(f))
    }

    @Test fun uvProsOwnBandsStillCount() {
        val w = put(plan(RadioModel.UvPro, ham), on.last())
        assertTrue(w.after.txDisabled); assertEquals(NOTE_OUT_OF_BAND, w.note)
        assertNull(put(plan(RadioModel.UvPro, listOf(TxBand(400, 470))), on.last()).note)
    }

    @Test fun switchComesOffCleanly() = set.zip(on).forEach { (before, after) -> assertEquals(before.station, after.station.withGmrsTransmit(false)) }

    @Test fun editedChannels() {
        val p = plan(RadioModel.Rt950)
        p.edit(0, 0, "RPT", 462.6, 5.0, "141.3").getOrThrow(); assertTrue(p.current(0, 0).txDisabled)
        p.edit(0, 0, "RPT", 462.6, 5.0, "141.3", gmrsTx = true).getOrThrow()
        assertEquals(467_600_000L, p.current(0, 0).txHz); assertEquals("141.3", p.current(0, 0).toneText)
    }

    @Test fun exportsFollowTheSwitch() {
        fun csv(r: ExportResult) = (r as ExportResult.Ok).csv
        fun disabled(c: Channel) = csv(uvProCsv(listOf(c))).trim().lines().last().split(",")[11]
        assertEquals("1", disabled(set.last())); assertEquals("0", disabled(on.last())); assertEquals("1", disabled(on[7]))
        assertTrue(csv(radioFoundryYaml(listOf(set.last()), null, null)).contains("rxOnly: true"))
        assertTrue(csv(radioFoundryYaml(listOf(on.last()), null, null)).contains("rxOnly: false"))
        assertTrue(dm32Csv(listOf(set.last())) is ExportResult.Refused); assertTrue(dm32Csv(listOf(on[7])) is ExportResult.Refused)
        assertTrue(dm32Csv(listOf(on.last())) is ExportResult.Ok)
    }

    /** 0 low, 1 middle, 2 high. */
    private fun level(m: RadioModel, c: RadioChannel): Int = when (c) {
        is RfChannel -> if (c.flags and FLAG_HIGH_POWER != 0) 2 else if (c.flags and FLAG_MIDDLE_POWER != 0) 1 else 0
        is FerriteChannel -> c.bytes!![34].toInt()
        is Rt950Channel -> if (c.bytes[14].toInt() and 15 == 0) 2 else 1
        is MiniChannel -> if (c.bytes[14].toInt() and 3 == 0) 2 else 0
        else -> error("$m")
    }

    @Test fun powerFitsTheChannel() = radios.keys.forEach { m -> on.forEach { c ->
        val n = c.name.removePrefix("GMRS").removeSuffix("R").toInt(); val w = put(plan(m), c).after
        // High is 5 W on the UV-5R Mini, and more on the others.
        if (!w.txDisabled) assertEquals("$m ${c.name}", if (n <= 7 && m != RadioModel.Uv5rMini) 1 else 2, level(m, w))
    } }

    @Test fun uvProGoesBackToHighForTheNextChannel() {
        val ham = Station("h", StationKind.Repeater, "W1XYZ", 146.88, 146.28, Tone.None, Tone.None, "FM", 0.0, 0.0, null, null, "t", java.time.LocalDate.now())
        val gmrs = emptyCh(0).withStation(on.first().station, "GMRS1", false)
        assertEquals(1, level(RadioModel.UvPro, gmrs)); assertEquals(2, level(RadioModel.UvPro, gmrs.withStation(ham, "HAM", false)))
        // A level the user picked for a ham channel stays.
        val mine = gmrs.withStation(ham, "HAM", false).let { it.copy(flags = it.flags and FLAG_HIGH_POWER.inv() or FLAG_MIDDLE_POWER) }
        assertEquals(1, level(RadioModel.UvPro, mine.withStation(ham, "HAM", false)))
    }

    @Test fun uvProExportSaysMiddle() {
        val csv = (uvProCsv(on.filter { it.station.gmrsTransmit }.take(8)) as ExportResult.Ok).csv.lines().drop(1).filter { it.isNotEmpty() }.map { it.split(",")[5] }
        assertEquals(List(7) { "M" } + "H", csv)
    }
}
