package com.eastmanlabs.hamcompanion.station

import org.json.JSONObject
import java.io.InputStream
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val LAST_STATUS = DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US)

/**
 * Winlink gateway-status JSON (the format Pat caches, from api.winlink.org/gateway/status.json).
 * Keeps only VHF/UHF "Packet" channels (1200 baud AX.25 — what the UV-Pro's TNC can do); one Station per gateway+frequency.
 * as-of = newest LastStatus in the file.
 */
/** First notes line of every stored gateway; also marks data saved after the 1200-baud filter. */
const val PACKET_1200_NOTE = "Packet 1200 baud"

fun parseWinlinkGateways(input: InputStream): List<Station> {
    val gateways = JSONObject(input.reader().readText()).getJSONArray("Gateways")
    val rows = ArrayList<Pair<Station, LocalDate?>>()
    for (i in 0 until gateways.length()) {
        val g = gateways.getJSONObject(i)
        val call = g.optString("Callsign").trim().uppercase().ifEmpty { continue }
        val last = runCatching { ZonedDateTime.parse(g.optString("LastStatus"), LAST_STATUS).toLocalDate() }.getOrNull()
        val channels = g.optJSONArray("GatewayChannels") ?: continue
        val seen = HashSet<Long>()
        for (j in 0 until channels.length()) {
            val c = channels.getJSONObject(j)
            val hz = c.optLong("Frequency")
            // The UV-Pro's TNC is 1200 baud only; VARA and faster packet gateways are useless to it.
            if (hz < 30_000_000 || c.optString("SupportedModes") != "Packet 1200" || !seen.add(hz)) continue
            val mhz = hz / 1e6
            val notes = listOfNotNull(
                PACKET_1200_NOTE,
                c.optString("Gridsquare").ifEmpty { null }?.let { "Grid $it" },
                c.optString("OperatingHours").ifEmpty { null }?.let { "Hours $it" },
                g.optString("LastStatus").ifEmpty { null }?.let { "Last status $it" },
                g.optString("Comments").trim().ifEmpty { null },
            ).joinToString("\n")
            rows += Station(
                id = "winlink:$call:$hz", kind = StationKind.WinlinkGateway, callsign = call,
                outputMhz = mhz, inputMhz = mhz, txTone = Tone.None, rxTone = Tone.None, mode = "PACKET",
                lat = g.optDouble("Latitude"), lon = g.optDouble("Longitude"), city = null, notes = notes,
                source = "winlink", asOf = LocalDate.MIN,
            ) to last
        }
    }
    val asOf = rows.mapNotNull { it.second }.maxOrNull() ?: LocalDate.now()
    return rows.map { it.first.copy(asOf = asOf) }.filter { !it.lat.isNaN() && !it.lon.isNaN() }
}
