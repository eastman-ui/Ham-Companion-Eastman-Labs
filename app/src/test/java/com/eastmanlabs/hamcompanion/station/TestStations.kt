package com.eastmanlabs.hamcompanion.station

import java.time.LocalDate

/** Test helper: a repeater with sensible defaults. Input = output − 0.6 (2 m) or + 5 (70 cm) unless given. */
fun rpt(
    call: String?, out: Double, mode: String = "FM", input: Double? = null,
    tone: Tone = Tone.None, lat: Double = 33.7501, lon: Double = -118.2803,
    kind: StationKind = StationKind.Repeater, city: String? = null, notes: String? = null,
) = Station(
    id = "${call}_$out", kind = kind, callsign = call, outputMhz = out,
    inputMhz = input ?: if (out < 300) out - 0.6 else out + 5.0,
    txTone = tone, rxTone = Tone.None, mode = mode, lat = lat, lon = lon,
    city = city, notes = notes, source = "test", asOf = LocalDate.of(2026, 12, 20),
)

/** Test helper: everything matching [q], any kind. */
suspend fun StationDao.search(q: String): List<Station> = search(q, StationKind.entries.toSet(), 0.0, 0.0).stations
