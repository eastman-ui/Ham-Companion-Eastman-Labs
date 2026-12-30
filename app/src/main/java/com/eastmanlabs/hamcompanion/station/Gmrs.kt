package com.eastmanlabs.hamcompanion.station

private const val GMRS_TX_NOTE = "GMRS transmit on"

/** On a GMRS channel, or listed as a GMRS repeater. */
val Station.isGmrs: Boolean get() = kind == StationKind.Gmrs || bandOf(outputMhz) == Band.Gmrs || bandOf(inputMhz) == Band.Gmrs

/**
 * GMRS channels this app will let a radio transmit on (47 CFR 95.1763): 1–7, 15–22 and the eight repeater inputs.
 * 8–14 are left out: they allow half a watt radiated, and no radio here is known to go that low (the UV-5R Mini's and RT-950 Pro's lowest is 1 W or more).
 */
fun gmrsCanSend(mhz: Double): Boolean {
    val khz = Math.round(mhz * 10_000) / 10.0
    fun on(first: Double, count: Int) = (0 until count).any { Math.abs(khz - first - it * 25.0) <= 0.6 }
    return gmrsFiveWatts(mhz) || on(462_550.0, 8) || on(467_550.0, 8)
}

/** Channels 1–7, which allow 5 W radiated (47 CFR 95.1767). The others it may send on allow 50 W. */
fun gmrsFiveWatts(mhz: Double): Boolean = (0 until 7).any { Math.abs(mhz * 1000 - 462_562.5 - it * 25.0) <= 0.6 }

fun gmrsHalfWatt(mhz: Double) = !gmrsCanSend(mhz) && mhz in 467.562..467.713

/** The user turned transmit on for this channel. Kept in the notes so it follows the channel into the list, presets and exports. */
val Station.gmrsTxAsked: Boolean get() = isGmrs && notes?.contains(GMRS_TX_NOTE) == true
val Station.gmrsTransmit: Boolean get() = gmrsTxAsked && gmrsCanSend(inputMhz)

/** A radio that puts out more than 5 W on high must use its middle level here. */
val Station.gmrsLowerPower: Boolean get() = gmrsTransmit && gmrsFiveWatts(inputMhz)

/** Other stations come back unchanged. */
fun Station.withGmrsTransmit(on: Boolean): Station = when {
    !isGmrs || on == gmrsTxAsked -> this
    on -> copy(notes = listOfNotNull(notes?.ifEmpty { null }, GMRS_TX_NOTE).joinToString(" · "))
    else -> copy(notes = notes?.replace(" · $GMRS_TX_NOTE", "")?.replace(GMRS_TX_NOTE, "")?.ifEmpty { null })
}
