package com.eastmanlabs.hamcompanion.staging

import com.eastmanlabs.hamcompanion.export.Channel
import com.eastmanlabs.hamcompanion.export.ExportResult
import com.eastmanlabs.hamcompanion.export.dm32Csv
import com.eastmanlabs.hamcompanion.export.radioFoundryYaml
import com.eastmanlabs.hamcompanion.export.uvProCsv
import com.eastmanlabs.hamcompanion.radio.ChannelSound
import com.eastmanlabs.hamcompanion.radio.RadioChannel
import com.eastmanlabs.hamcompanion.radio.RadioGroup
import com.eastmanlabs.hamcompanion.radio.RadioModel
import com.eastmanlabs.hamcompanion.radio.RadioSnapshot
import com.eastmanlabs.hamcompanion.radio.RfChannel
import com.eastmanlabs.hamcompanion.radio.ch
import com.eastmanlabs.hamcompanion.radio.emptyCh
import com.eastmanlabs.hamcompanion.radio.ferrite.FerriteChannel
import com.eastmanlabs.hamcompanion.radio.rt950.Rt950Channel
import com.eastmanlabs.hamcompanion.radio.uv5rmini.MiniChannel
import com.eastmanlabs.hamcompanion.station.Tone
import com.eastmanlabs.hamcompanion.station.rpt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SavedPresetsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val blank: Map<RadioModel, RadioChannel> = mapOf(
        RadioModel.UvPro to emptyCh(0),
        RadioModel.Rt950 to Rt950Channel(0, ByteArray(32) { 0xFF.toByte() }),
        RadioModel.Ferrite to FerriteChannel(null, null, 0),
        RadioModel.Uv5rMini to MiniChannel(0, ByteArray(32) { 0xFF.toByte() }),
    )
    private fun plan(m: RadioModel) =
        ChannelPlan(RadioSnapshot("AA", "1", listOf(RadioGroup(0, "G", listOf(blank.getValue(m)))), 0, emptyList(), 0, true, emptyList(), m))
    private fun put(m: RadioModel, c: Channel): RadioChannel = plan(m).run { place(0, c, 0, 0, null).getOrThrow(); current(0, 0) }
    private fun facts(c: RadioChannel) = listOf(c.nameText, c.rxHz, c.txHz, c.toneText, c.rxToneText, c.sound, c.txDisabled)

    @Test fun groupsAreKeptAndOldPresetsStillOpen() {
        val list = listOf("A", "B", "C").map { Channel(it, rpt(null, 146.52, input = 146.52)) }
        val file = tmp.newFile().also { it.delete() }
        SavedPresets(file).save("Two", list, listOf(PresetGroup("1–100", 2), PresetGroup("101–200", 1)))
        assertEquals(listOf("1–100" to listOf("A", "B"), "101–200" to listOf("C")), SavedPresets(file).load().single().split.map { (n, c) -> n to c.map { it.name } })
        // One group, or groups that don't add up, is a plain list.
        for (groups in listOf(emptyList(), listOf(PresetGroup("1–100", 3)), listOf(PresetGroup("1–100", 2), PresetGroup("101–200", 5)))) {
            val p = SavedPresets(file).save("Two", list, groups).single()
            assertEquals(3, p.channels.size); assertTrue(p.groups.isEmpty()); assertEquals("A, B, C", p.about)
        }
        assertFalse(file.readText().contains("groups")) // what older versions wrote, and still read
    }

    /** Read from any radio, save, close the app, put on any radio: the channel is the same. */
    @Test fun everyRadioToEveryRadio() {
        val made = listOf(
            Channel("NI6BB", rpt("NI6BB", 146.88, input = 146.28, tone = Tone.Ctcss(88.5)).copy(rxTone = Tone.Ctcss(100.0))),
            Channel("K6CHE", rpt("K6CHE", 449.78, input = 444.78, tone = Tone.Dcs(23), notes = "Narrow FM").copy(rxTone = Tone.Dcs(754))),
            Channel("CALL", rpt(null, 146.52, input = 146.52)),
        )
        for (from in blank.keys) for (to in blank.keys) for (c in made) {
            val original = put(from, c)
            val store = SavedPresets(tmp.newFile().also { it.delete() })
            store.save("Trip", channelsToSave(listOf(original)).also { assertEquals(emptyList<String>(), it.leftOut) }.channels)
            val copy = put(to, store.load().single().channels.single())
            assertEquals("$from to $to ${c.name}", facts(original), facts(copy))
        }
    }

    @Test fun receiveOnlyStaysReceiveOnlyEverywhere() {
        for (from in blank.keys) {
            val quiet = blank.getValue(from).withStation(rpt(null, 146.52, input = 146.52), "LISTEN", true, 0)
            val saved = channelsToSave(listOf(quiet)).channels
            for (to in blank.keys) assertTrue("$from to $to", put(to, saved.single()).txDisabled)
            assertEquals("1", (uvProCsv(saved) as ExportResult.Ok).csv.lines()[1].split(",")[11])
            assertTrue((radioFoundryYaml(saved, null, null) as ExportResult.Ok).csv.contains("rxOnly: true"))
            assertTrue(dm32Csv(saved) is ExportResult.Refused)
        }
    }

    @Test fun gmrsNeverStartsTransmitting() {
        val open = ch(0, "GMRS1", 462_562_500) // transmits on the radio it came from
        assertFalse(open.txDisabled)
        val saved = channelsToSave(listOf(open)).channels.single()
        for (to in blank.keys) assertTrue("$to", put(to, saved).txDisabled)
    }

    @Test fun airbandIsAmAndOnlyGoesWhereItCan() {
        for (from in listOf(RadioModel.Rt950, RadioModel.Uv5rMini, RadioModel.Ferrite)) {
            val tower = blank.getValue(from).withStation(rpt("KTOA", 124.0, mode = "AM", input = 124.0), "KTOA-TWR", true, 0)
            assertEquals(ChannelSound.Am, tower.sound)
            val saved = channelsToSave(listOf(tower)).channels.single()
            assertEquals("AM", saved.station.mode)
            assertEquals(ChannelSound.Am, put(RadioModel.Ferrite, saved).sound)
            assertTrue(plan(RadioModel.UvPro).place(0, saved, 0, 0, null).isFailure)
        }
    }

    @Test fun emptySkippedDigitalAndReversedToneLeftOut() {
        val reversed = (put(RadioModel.Rt950, Channel("REV", rpt("X", 146.88))) as Rt950Channel).let { c -> Rt950Channel(0, c.bytes.copyOf().also { it[10] = 106; it[11] = 0 }) }
        assertTrue(reversed.toneText.endsWith("I"))
        val dmr = (ch(1, "DMR") as RfChannel).copy(rxMod = 2)
        val r = channelsToSave(listOf(emptyCh(0), dmr, reversed, ch(2, "GOOD"), ch(3, "")))
        assertEquals(listOf("GOOD", "146520"), r.channels.map { it.name })
        assertEquals(listOf("DMR: not an FM or AM channel", "REV: reversed DCS tone"), r.leftOut)
    }

    @Test fun sameNameReplacesAndDeleteRemoves() {
        val store = SavedPresets(tmp.root.resolve("presets.json"))
        val a = channelsToSave(listOf(ch(0, "A"))).channels; val b = channelsToSave(listOf(ch(0, "B"), ch(1, "C"))).channels
        store.save("Home", a); store.save("Trip", a)
        assertEquals(listOf("HOME" to 2, "Trip" to 1), store.save("HOME", b).map { it.name to it.channels.size })
        assertEquals(listOf("Trip"), store.delete("HOME").map { it.name })
    }

    /** A damaged file must not be overwritten by the next save. */
    @Test fun damagedFileIsReportedAndKept() {
        val f = tmp.root.resolve("presets.json").apply { writeText("{oops") }
        assertThrows(java.io.IOException::class.java) { SavedPresets(f).load() }
        assertThrows(java.io.IOException::class.java) { SavedPresets(f).save("X", channelsToSave(listOf(ch(0))).channels) }
        assertEquals("{oops", f.readText())
    }
}
