package com.eastmanlabs.hamcompanion.callsign

import com.eastmanlabs.hamcompanion.aprs.plainAprs
import java.text.Normalizer
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Modes the log offers, with how ADIF writes each: mode, submode. */
internal val LOG_MODES = linkedMapOf<String, Pair<String, String?>>(
    "FM" to ("FM" to null), "SSB" to ("SSB" to null), "CW" to ("CW" to null), "AM" to ("AM" to null),
    "DMR" to ("DIGITALVOICE" to "DMR"), "FT8" to ("FT8" to null), "FT4" to ("MFSK" to "FT4"), "JS8" to ("MFSK" to "JS8"),
)

private val BANDS = listOf(
    1.8..2.0 to "160m", 3.5..4.0 to "80m", 5.06..5.45 to "60m", 7.0..7.3 to "40m", 10.1..10.15 to "30m", 14.0..14.35 to "20m",
    18.068..18.168 to "17m", 21.0..21.45 to "15m", 24.89..24.99 to "12m", 28.0..29.7 to "10m", 50.0..54.0 to "6m",
    144.0..148.0 to "2m", 222.0..225.0 to "1.25m", 420.0..450.0 to "70cm", 902.0..928.0 to "33cm", 1240.0..1300.0 to "23cm",
)

/** The ham band [mhz] is in, like "20m"; null outside them. */
internal fun bandOf(mhz: Double?): String? = mhz?.let { f -> BANDS.firstOrNull { f in it.first }?.second }

private val DAY = DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC)
private val TIME = DateTimeFormatter.ofPattern("HHmmss").withZone(ZoneOffset.UTC)

/** One line of the plain characters an .adi file may hold: "José" becomes "Jose", anything without a plain form "?". */
private fun plain(text: String) = Normalizer.normalize(plainAprs(text), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
    .replace(Regex("\\s+"), " ").trim().map { if (it.code in 32..126) it else '?' }.joinToString("")

private fun field(name: String, value: String?) = plain(value.orEmpty()).let { if (it.isEmpty()) "" else "<$name:${it.length}>$it" }

/**
 * The log as ADIF, which logging programs import. [myCall] is the user's callsign, empty if not set. A contact's grid and
 * place are where the user was, so they go in the MY_ fields. What isn't known is left out, never guessed.
 */
fun adif(entries: List<CallLogEntry>, myCall: String): String = buildString {
    append("Ham Companion contact log\n").append(field("ADIF_VER", "3.1.4")).append(field("PROGRAMID", "Ham Companion")).append("<EOH>\n")
    entries.forEach { e ->
        val at = Instant.ofEpochMilli(e.at); val mode = LOG_MODES[e.mode]
        append(field("CALL", e.call)).append(field("QSO_DATE", DAY.format(at))).append(field("TIME_ON", TIME.format(at)))
        append(field("BAND", bandOf(e.mhz)))
        append(field("FREQ", e.mhz?.let { java.math.BigDecimal.valueOf(it).stripTrailingZeros().toPlainString() }))
        append(field("MODE", mode?.first)).append(field("SUBMODE", mode?.second)).append(field("NAME", e.name))
        append(field("RST_SENT", reportDigits(e.sent))).append(field("RST_RCVD", reportDigits(e.received)))
        append(field("GRIDSQUARE", e.theirGrid?.takeIf { !e.gridGuessed && e.theirSpot != null }))
        e.park?.let { p ->
            if (isSummit(p)) append(field("SOTA_REF", p)) else append(field("SIG", "POTA")).append(field("SIG_INFO", p)).append(field("POTA_REF", p))
        }
        e.myPark?.let { p ->
            if (isSummit(p)) append(field("MY_SOTA_REF", p)) else append(field("MY_SIG", "POTA")).append(field("MY_SIG_INFO", p)).append(field("MY_POTA_REF", p))
        }
        append(field("STATION_CALLSIGN", myCall)).append(field("MY_GRIDSQUARE", e.grid)).append(field("MY_CITY", e.place?.substringBefore(",")))
        append(field("COMMENT", e.note)).append("<EOR>\n")
    }
}
