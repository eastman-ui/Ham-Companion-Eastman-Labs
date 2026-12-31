package com.eastmanlabs.hamcompanion.radio

import com.eastmanlabs.hamcompanion.station.Station

/** Radios the Radio tab can program. */
/** Ferrite = an RT-950 Pro running Ferrite firmware: a snapshot model only, never picked (the app detects it). */
enum class RadioModel(val label: String, val nameMax: Int) { UvPro("UV-Pro", 10), Rt950("RT-950 Pro", 12), Ferrite("RT-950 Pro", 16), Uv5rMini("UV-5R Mini", 12), Dm32("DM-32UV", 16) }

/** Aircraft voice, always AM. */
val AIRBAND_HZ = 118_000_000L until 137_000_000L

enum class ChannelSound { Fm, NarrowFm, Am, Other }

/** One memory channel, whatever radio it came from. ChannelPlan and the slot list only use this. */
interface RadioChannel {
    val isEmpty: Boolean
    val nameText: String
    val rxHz: Long
    val txHz: Long
    val txDisabled: Boolean
    /** Transmit tone: "118.8", "D023", or "". */
    val toneText: String
    /** Receive tone, written like [toneText]. */
    val rxToneText: String
    val sound: ChannelSound
    /** For a digital channel, its mode and settings in words; "" for the rest. */
    val digitalText: String get() = ""
    /** Never written (RT-950 channels 961–990). */
    val locked: Boolean get() = false
    /** Can't be emptied or moved from the app: it stays where it is when a group is deleted. */
    val pinned: Boolean get() = locked
    /** This place holding what [other] holds. Only for radios with a fixed set of groups. */
    fun holding(other: RadioChannel): RadioChannel = throw UnsupportedOperationException("This radio's channels aren't moved between groups")
    fun withStation(s: Station, name: String, txDisable: Boolean, slot: Int): RadioChannel
    fun cleared(slot: Int): RadioChannel
    fun movedTo(slot: Int): RadioChannel
    /** Same channel with a new name (uppercased, cut to the radio's limit); nothing else changes. */
    fun withName(name: String): RadioChannel
}
