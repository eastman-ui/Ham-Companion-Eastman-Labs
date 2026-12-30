package com.eastmanlabs.hamcompanion.station

private const val GMRS_TX_NOTE = "GMRS transmit on"

/** On a GMRS channel, or listed as a GMRS repeater. */
val Station.isGmrs: Boolean get() = kind == StationKind.Gmrs || bandOf(outputMhz) == Band.Gmrs || bandOf(inputMhz) == Band.Gmrs

/**
 * GMRS channels this app will let a radio transmit on (47 CFR 95.1763): 1–7, 15–22 and the eight repeater inputs.
 * 8–14 are left out: they allow half a watt, and channels are written at high power.
 */
fun gmrsCanSend(mhz: Double): Boolean {
    val khz = Math.round(mhz * 10_000) / 10.0
    fun on(first: Double, step: Double, count: Int) = (0 until count).any { Math.abs(khz - first - it * step) <= 0.6 }
    return on(462_562.5, 25.0, 7) || on(462_550.0, 25.0, 8) || on(467_550.0, 25.0, 8)
}

fun gmrsHalfWatt(mhz: Double) = !gmrsCanSend(mhz) && mhz in 467.562..467.713

/** The user turned transmit on for this channel. Kept in the notes so it follows the channel into the list, presets and exports. */
val Station.gmrsTxAsked: Boolean get() = isGmrs && notes?.contains(GMRS_TX_NOTE) == true
val Station.gmrsTransmit: Boolean get() = gmrsTxAsked && gmrsCanSend(inputMhz)

/** Other stations come back unchanged. */
fun Station.withGmrsTransmit(on: Boolean): Station = when {
    !isGmrs || on == gmrsTxAsked -> this
    on -> copy(notes = listOfNotNull(notes?.ifEmpty { null }, GMRS_TX_NOTE).joinToString(" · "))
    else -> copy(notes = notes?.replace(" · $GMRS_TX_NOTE", "")?.replace(GMRS_TX_NOTE, "")?.ifEmpty { null })
}
