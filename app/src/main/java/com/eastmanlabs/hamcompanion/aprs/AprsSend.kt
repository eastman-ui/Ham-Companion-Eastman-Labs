package com.eastmanlabs.hamcompanion.aprs

import com.eastmanlabs.hamcompanion.geo.distanceMiles
import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.isAmateur
import java.util.Locale
import kotlin.math.abs

const val APRS_FREQ_MHZ = 144.39
private val CALL = Regex("^[A-Z0-9]{3,6}(-[0-9]{1,2})?$")

/** APRS message body: addressee padded to 9, text, message id (for the ack). */
/** What WXBOT reports: current conditions, or the forecast for a period. */
val WEATHER_WHEN = listOf("current", "today", "tonight", "tomorrow")

/** WXBOT query: decimal "lat/lon" (4 places, ~10 m) then [whenWord]. WXBOT answers as APRS messages. */
fun weatherQuery(lat: Double, lon: Double, whenWord: String? = null) =
    String.format(java.util.Locale.US, "%.4f/%.4f", lat, lon) + (whenWord?.let { " $it" } ?: "")

fun messageInfo(to: String, text: String, id: String) = ":${to.uppercase().padEnd(9)}:$text{$id"

/** Why this message can't be sent, or null. */
fun messageProblem(to: String, text: String): String? = when {
    !CALL.matches(to.trim().uppercase()) -> "Not a callsign"
    text.isBlank() -> "Message is empty"
    text.length > 67 -> "67 characters max"
    text.any { it in "|~{" } -> "Can't contain | ~ {"
    else -> null
}

/** Uncompressed position, "person" symbol (/[), with a short comment. */
fun positionInfo(lat: Double, lon: Double, comment: String): String {
    fun dm(v: Double, degDigits: Int): String {
        val d = abs(v).toInt(); val m = (abs(v) - d) * 60
        return "%0${degDigits}d%05.2f".format(Locale.US, d, m)
    }
    return "!${dm(lat, 2)}${if (lat >= 0) "N" else "S"}/${dm(lon, 3)}${if (lon >= 0) "E" else "W"}[$comment"
}

/** Frame from [call] (with its SSID, see ListenPrefs.aprsCall) via WIDE1-1,WIDE2-1. */
fun aprsFrame(call: String, info: String): ByteArray =
    encodeAx25(RawPacket(call, "APZHC0", listOf(Hop("WIDE1-1", false), Hop("WIDE2-1", false)), info, Via.RF))


/** Message ids [to] has acknowledged. */
fun ackedIds(acks: List<AprsAck>, to: String): Set<String> =
    acks.filter { !it.rejected && it.station.equals(to.trim(), ignoreCase = true) }.map { it.id }.toSet()

fun rejectedIds(acks: List<AprsAck>, to: String): Set<String> =
    acks.filter { it.rejected && it.station.equals(to.trim(), ignoreCase = true) }.map { it.id }.toSet()

/** Nearest digipeater the radio itself has heard (so it's likely in range), with its distance in miles. */
fun nearestRfDigi(heard: List<HeardStation>, lat: Double, lon: Double): Pair<HeardStation, Double>? =
    heard.filter { it.isDigi && it.rfEver && it.lat != null && it.lon != null }
        .map { it to distanceMiles(lat, lon, it.lat!!, it.lon!!) }.minByOrNull { it.second }

data class GatewayPick(val station: Station, val miles: Double, val heardOnAprs: Boolean)

private fun inUvPro(mhz: Double) = mhz in 136.0..174.0 || mhz in 400.0..520.0

/** Winlink gateways this radio can use (2 m / 70 cm), nearest first; flags ones whose callsign was heard on APRS. */
fun recommendGateways(stations: List<Station>, heardCalls: Set<String>, lat: Double, lon: Double, max: Int = 8): List<GatewayPick> {
    val heardBase = heardCalls.map { it.uppercase().substringBefore('-') }.toSet()
    return stations.filter { it.kind == StationKind.WinlinkGateway && inUvPro(it.outputMhz) && isAmateur(it.outputMhz) }
        .map { GatewayPick(it, distanceMiles(lat, lon, it.lat, it.lon), it.callsign.orEmpty().uppercase().substringBefore('-') in heardBase) }
        .sortedBy { it.miles }.take(max)
}

private val WINLINK_WORDS = Regex("\\b(winlink|wl2k|rms)\\b", RegexOption.IGNORE_CASE)

/** The operator's own comment mentions Winlink. A hint only: APRS has no field that marks a Winlink gateway. */
fun mentionsWinlink(comment: String?) = comment != null && WINLINK_WORDS.containsMatchIn(comment)

/** Heard APRS stations whose comment mentions Winlink, nearest first, skipping base calls already in the official gateway list. */
fun possibleGateways(heard: List<HeardStation>, listedBaseCalls: Set<String>, lat: Double, lon: Double, max: Int = 8): List<Pair<HeardStation, Double>> =
    heard.filter { it.lat != null && it.lon != null && mentionsWinlink(it.comment) && it.call.uppercase().substringBefore('-') !in listedBaseCalls }
        .map { it to distanceMiles(lat, lon, it.lat!!, it.lon!!) }
        .sortedBy { it.second }.take(max)
