package com.eastmanlabs.hamcompanion.staging

import com.eastmanlabs.hamcompanion.export.UV_PRO_GROUP_MAX
import com.eastmanlabs.hamcompanion.radio.RadioModel
import com.eastmanlabs.hamcompanion.radio.ferrite.FE_ZONE_MAX
import com.eastmanlabs.hamcompanion.radio.rt950.RT_PER_ZONE
import com.eastmanlabs.hamcompanion.radio.uv5rmini.MINI_PER_GROUP

/**
 * How many channels one zone or group [holds], and how many more it can take ([free]) once everything already waiting
 * in To add is placed. [free] is null until the radio is read.
 */
data class ZoneRoom(val label: String, val holds: Int, val free: Int?)

/** The most channels one zone or group of [model] holds, for when the radio hasn't been read. [ferrite]: an RT-950 last seen on Ferrite or Hiram. */
fun zoneMax(model: RadioModel, ferrite: Boolean = false): Int = when (model) {
    RadioModel.UvPro -> UV_PRO_GROUP_MAX
    RadioModel.Rt950 -> if (ferrite) FE_ZONE_MAX else RT_PER_ZONE
    RadioModel.Ferrite -> FE_ZONE_MAX
    RadioModel.Uv5rMini -> MINI_PER_GROUP
    RadioModel.Dm32 -> com.eastmanlabs.hamcompanion.radio.dm32.DM32_ZONE_MAX
}
