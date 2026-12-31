package com.eastmanlabs.hamcompanion.staging

import com.eastmanlabs.hamcompanion.export.Channel
import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.Tone
import java.time.LocalDate

/** A named set of channels to add in one tap. Non-ham ones are written receive-only (see ChannelPlan). */
/** [groups]: how [channels] were split on the radio they came from, in order. Empty when they came from one group. */
data class PresetSet(val name: String, val about: String, val channels: List<Channel>, val groups: List<PresetGroup> = emptyList()) {
    /** Each group's name with its channels. */
    val split: List<Pair<String, List<Channel>>> get() {
        var at = 0
        return groups.map { g -> g.name to channels.subList(at, at + g.count).also { at += g.count } }
    }
}

data class PresetGroup(val name: String, val count: Int)

private fun ch(name: String, mhz: Double, note: String? = null, mode: String = "FM", input: Double = mhz) = Channel(name, Station(
    id = "preset:$name", kind = StationKind.Repeater, callsign = null, outputMhz = mhz, inputMhz = input,
    txTone = Tone.None, rxTone = Tone.None, mode = mode, lat = 0.0, lon = 0.0, city = null, notes = note,
    source = "preset", asOf = LocalDate.of(2026, 12, 21),
))

private fun r3(x: Double) = Math.round(x * 10_000) / 10_000.0

// FCC 47 CFR 95.563: list position is the channel number minus one.
// GMRS shares these center frequencies with FRS.
private val FRS_GMRS_MHZ = listOf(
    462.5625, 462.5875, 462.6125, 462.6375, 462.6625, 462.6875, 462.7125, // 1–7
    467.5625, 467.5875, 467.6125, 467.6375, 467.6625, 467.6875, 467.7125, // 8–14
    462.5500, 462.5750, 462.6000, 462.6250, 462.6500, 462.6750, 462.7000, 462.7250, // 15–22
)

/** Sets every radio can mostly take. */
val PRESETS = listOf(
    PresetSet("Ham calling", "2 m, 1.25 m and 70 cm calling, APRS, ISS voice", listOf(
        ch("CALL2M", 146.52), ch("CALL220", 223.5), ch("CALL70", 446.0), ch("APRS", 144.39), ch("ISS", 145.8),
    )),
    PresetSet("NOAA weather", "Weather radio, receive only", (1..7).map { ch("NOAA$it", r3(162.4 + (it - 1) * 0.025)) }),
    PresetSet("MURS", "Channels 1–5, receive only", listOf(
        ch("MURS1", 151.82, NOTE_NARROW), ch("MURS2", 151.88, NOTE_NARROW), ch("MURS3", 151.94, NOTE_NARROW),
        ch("MURS4", 154.57), ch("MURS5", 154.6),
    )),
    PresetSet("FRS / GMRS", "Channels 1–22, and 15R–22R for repeaters", // repeaters listen 5 MHz up
        FRS_GMRS_MHZ.mapIndexed { index, mhz -> ch("GMRS${index + 1}", mhz, NOTE_NARROW) } +
            FRS_GMRS_MHZ.drop(14).mapIndexed { index, mhz -> ch("GMRS${index + 15}R", mhz, input = r3(mhz + 5)) }),
    PresetSet("Marine", "Common US VHF marine channels, receive only", listOf(
        ch("MAR16", 156.8), ch("MAR09", 156.45), ch("MAR06", 156.3), ch("MAR13", 156.65), ch("MAR22A", 157.1),
        ch("MAR68", 156.425), ch("MAR69", 156.475), ch("MAR71", 156.575), ch("MAR72", 156.625), ch("MAR78A", 156.925),
    )),
    // National Interoperability Field Operations Guide (CISA); all narrowband since 2013.
    PresetSet("Public safety interop", "National fire, medical, police and search and rescue channels, receive only", listOf(
        "VCALL10" to 155.7525, "VTAC11" to 151.1375, "VTAC12" to 154.4525, "VTAC13" to 158.7375, "VTAC14" to 159.4725,
        "VFIRE21" to 154.28, "VMED28" to 155.34, "VLAW31" to 155.475, "VSAR16" to 155.16,
        "UCALL40" to 453.2125, "UTAC41" to 453.4625, "UTAC42" to 453.7125, "UTAC43" to 453.8625,
    ).map { (name, mhz) -> ch(name, mhz, NOTE_NARROW) }),
)

/** AM sets that some radios can't receive, kept out of "Add all". */
val AM_PRESETS = listOf(
    // NIST. WWVH (Hawaii) shares 2.5 to 15 MHz. Canada's CHU closed on June 22, 2026.
    PresetSet("Time signals (WWV)", "Atomic clock time on shortwave. RT-950 Pro with Ferrite or Hiram only; 25 MHz is experimental", listOf(
        ch("WWV2.5", 2.5, mode = "AM"), ch("WWV5", 5.0, mode = "AM"), ch("WWV10", 10.0, mode = "AM"),
        ch("WWV15", 15.0, mode = "AM"), ch("WWV20", 20.0, mode = "AM"), ch("WWV25", 25.0, mode = "AM"),
    )),
    PresetSet("Airband", "Emergency, shared airport and plane-to-plane, receive only. RT-950 Pro with Ferrite or Hiram, and UV-5R Mini", listOf(
        ch("GUARD", 121.5, mode = "AM"), ch("AIRSAR", 123.1, mode = "AM"), ch("UNICOM", 122.8, mode = "AM"),
        ch("MULTICOM", 122.9, mode = "AM"), ch("AIR2AIR", 122.75, mode = "AM"), ch("HELO", 123.025, mode = "AM"),
    )),
)
