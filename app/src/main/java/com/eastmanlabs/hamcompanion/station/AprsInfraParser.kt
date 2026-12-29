package com.eastmanlabs.hamcompanion.station

import org.json.JSONObject
import java.io.InputStream
import java.time.LocalDate

/** Bundled APRS digipeaters / iGates (tools/aprs-infra, recorded from APRS-IS receive-only). Returns as-of and stations. */
fun parseAprsInfra(input: InputStream): Pair<LocalDate, List<Station>> {
    val root = JSONObject(input.reader().readText())
    val asOf = LocalDate.parse(root.getString("as_of"))
    val arr = root.getJSONArray("stations")
    val out = ArrayList<Station>(arr.length())
    for (i in 0 until arr.length()) {
        val o = arr.getJSONObject(i)
        val call = o.optString("call").ifEmpty { continue }
        out += Station(
            id = "aprsis:$call", kind = if (o.optString("kind") == "digi") StationKind.AprsDigi else StationKind.AprsIgate,
            callsign = call, outputMhz = 144.39, inputMhz = 144.39, txTone = Tone.None, rxTone = Tone.None, mode = "APRS",
            lat = o.getDouble("lat"), lon = o.getDouble("lon"), city = null,
            notes = o.optString("comment").ifEmpty { null }, source = "aprs-is", asOf = asOf,
        )
    }
    return asOf to out
}
