package com.eastmanlabs.hamcompanion.station

const val UV_PRO_NAME_MAX = 10 // the radio stores 10 bytes

enum class Band(val suffix: String?, val label: String) {
    TwoMeter("2", "2 m"), OneTwentyFive("125", "1.25 m"), SeventyCm("70", "70 cm"), Gmrs("G", "GMRS"), Hf("HF", "HF"), Other(null, "Other")
}

/** US amateur bands this radio family can reach (2 m, 1.25 m, 70 cm). */
fun isAmateur(mhz: Double) = mhz in 144.0..148.0 || mhz in 219.0..225.0 || mhz in 420.0..450.0

fun bandOf(mhz: Double): Band = when (mhz) {
    in 144.0..148.0 -> Band.TwoMeter
    in 219.0..225.0 -> Band.OneTwentyFive
    in 420.0..450.0 -> Band.SeventyCm
    in 462.5..467.75 -> Band.Gmrs
    in 1.8..30.0 -> Band.Hf
    else -> Band.Other
}

/** Callsign only, no spaces, ≤ 10 chars. Falls back to the frequency without a band suffix. */
fun defaultName(s: Station): String =
    dmrTarget(s)?.let { t -> "${s.callsign ?: "DMR"} ${t.tg}/${t.slot}".take(16) } ?:
    if (s.kind == StationKind.Airport) "${s.callsign}-${s.airportType.replace("UNICOM", "UNIC")}".take(UV_PRO_NAME_MAX) else
    s.callsign?.uppercase()?.filterNot { it.isWhitespace() }?.takeIf { it.isNotEmpty() }?.take(UV_PRO_NAME_MAX)
        ?: "%.3f".format(java.util.Locale.US, s.outputMhz).replace(".", "").take(UV_PRO_NAME_MAX)

fun nameClashes(names: List<String>): Set<String> =
    names.groupingBy { it }.eachCount().filterValues { it > 1 }.keys

private fun inUvProRange(mhz: Double) = mhz in 136.0..174.0 || mhz in 400.0..520.0

fun uvProProblems(s: Station): List<String> = buildList {
    if (!inUvProRange(s.outputMhz) || !inUvProRange(s.inputMhz)) add("Out of UV-Pro range")
    if (s.mode.uppercase() !in setOf("FM", "PACKET")) add("Digital mode (${s.mode.uppercase()})")
}
