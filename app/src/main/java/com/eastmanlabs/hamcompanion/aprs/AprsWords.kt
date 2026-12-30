package com.eastmanlabs.hamcompanion.aprs

import com.eastmanlabs.hamcompanion.geo.compassOf
import java.util.Locale
import kotlin.math.roundToInt

/** What a packet says in plain words, e.g. "52 mph SE · 1,200 ft · On the road". What can't be read is shown as it was sent. */
fun aprsWords(p: RawPacket, a: Aprs = parseAprs(p)): String = when (a) {
    is Aprs.Position -> a.weather?.let(::weatherText)?.ifEmpty { null } ?: listOfNotNull(
        a.speedMph?.roundToInt()?.takeIf { it > 0 }?.let { "$it mph" + a.courseDeg?.let { c -> " " + compassOf(c.toDouble()) }.orEmpty() },
        a.altFt?.takeIf { it != 0 }?.let { String.format(Locale.US, "%,d ft", it) },
        a.comment.ifEmpty { null },
    ).joinToString(" · ").ifEmpty { "Sent its position" }
    is Aprs.MessageTo -> "→ ${a.addressee}: ${a.text}"
    is Aprs.Ack -> "→ ${a.addressee}: got message ${a.id}"
    is Aprs.Rej -> "→ ${a.addressee}: refused message ${a.id}"
    is Aprs.Status -> a.text
    is Aprs.WeatherOnly -> weatherText(a.weather)
    is Aprs.Unknown -> if (p.info.startsWith("T#")) "Sent telemetry" else p.info
}.filter { !it.isISOControl() || it == '\n' }.replace('\n', ' ').trim()
