package com.eastmanlabs.hamcompanion.station

import org.json.JSONObject
import java.io.InputStream
import java.time.LocalDate

/**
 * Bundled airport list (tools/airports/build.py, from the FAA NASR, public domain): one receive-only AM station per
 * frequency. Notes start with the frequency's type (ATIS, TWR, ...), then the airport name.
 */
fun parseAirports(input: InputStream): Pair<LocalDate, List<Station>> {
    val root = JSONObject(input.reader().readText())
    val asOf = LocalDate.parse(root.getString("asOf"))
    val source = root.optString("source", "ourairports")
    val arr = root.getJSONArray("airports")
    val out = ArrayList<Station>()
    for (i in 0 until arr.length()) {
        val a = arr.getJSONObject(i)
        val ident = a.getString("id")
        val freqs = a.getJSONArray("freqs")
        for (j in 0 until freqs.length()) {
            val f = freqs.getJSONArray(j)
            val type = f.getString(0); val mhz = f.getDouble(1)
            val desc = f.optString(2).takeIf { it.isNotBlank() && !it.equals(type, ignoreCase = true) }
            out += Station(
                id = "apt:$ident:$type:%.3f".format(java.util.Locale.US, mhz), kind = StationKind.Airport, callsign = ident,
                outputMhz = mhz, inputMhz = mhz, txTone = Tone.None, rxTone = Tone.None, mode = "AM",
                lat = a.getDouble("lat"), lon = a.getDouble("lon"), city = a.optString("city").ifEmpty { null },
                notes = listOfNotNull(type, a.getString("name"), desc).joinToString(" · "), source = source, asOf = asOf,
            )
        }
    }
    return asOf to out
}

/** The frequency's type (ATIS, TWR, GND, CTAF, ...) for an airport station. */
val Station.airportType: String get() = notes?.substringBefore(" · ").orEmpty()
