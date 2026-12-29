// Marker format, APRS icon paths and XML escaping ported to Kotlin with changes from APRS2TAK 539724204b3e (MIT, Copyright (c) 2026 BubsGarage,
// https://github.com/BubsGarage/APRS2TAK). See THIRD-PARTY-NOTICES.md.
package com.eastmanlabs.hamcompanion.atak

import com.eastmanlabs.hamcompanion.aprs.HeardStation
import com.eastmanlabs.hamcompanion.map.freqLabel
import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.StationKind
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

const val ATAK_GROUP = "239.2.3.1"
const val ATAK_PORT = 6969
const val ATAK_UDP_PORT = 4242
/** Iconset uid used by the APRS symbol pack. Import that pack in ATAK to see the symbols. */
const val APRS_ICONSET = "3a9d2f4e-7b61-4c58-9e02-5d4b8c1a6f71"
private const val OVERLAY_BASES = "!#%&()-0;=>AEW^_acknsuvyh"
private val COT_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)

fun cotTime(ms: Long): String = COT_TIME.format(Instant.ofEpochMilli(ms))

/** One Cursor-on-Target event for ATAK. [staleMs] is how long the marker stays valid. */
fun cotEvent(
    uid: String, type: String, callsign: String, lat: Double, lon: Double, remarks: String,
    nowMs: Long, staleMs: Long, iconPath: String? = null,
): String {
    val now = cotTime(nowMs)
    val stale = cotTime(nowMs + staleMs)
    val icon = iconPath?.let { """<usericon iconsetpath="${xml(it)}"/>""" }.orEmpty()
    return """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
        """<event version="2.0" uid="${xml(uid)}" type="${xml(type)}" time="$now" start="$now" stale="$stale" how="m-g">""" +
        """<point lat="$lat" lon="$lon" hae="9999999.0" ce="9999999.0" le="9999999.0"/>""" +
        """<detail><contact callsign="${xml(callsign)}"/>$icon<remarks>${xml(remarks)}</remarks></detail></event>"""
}

fun heardCot(s: HeardStation, nowMs: Long): String? {
    val lat = s.lat ?: return null
    val lon = s.lon ?: return null
    if (lat == 0.0 && lon == 0.0) return null
    val remarks = listOfNotNull(s.symbol, s.weather, s.comment, s.lastPacket).joinToString(" · ")
    val icon = iconPath(s.symbol)
    return cotEvent("HAMCOMPANION.APRS.${s.call}", if (icon != null) "a-u-G" else "a-n-G", s.call, lat, lon, remarks, nowMs, 30 * 60_000L, icon)
}

fun repeaterCot(s: Station, nowMs: Long): String? {
    if (s.kind != StationKind.Repeater) return null
    if (s.lat == 0.0 && s.lon == 0.0) return null
    val call = s.callsign ?: s.id
    val remarks = listOfNotNull(freqLabel(s.outputMhz), s.city, s.notes).joinToString(" · ")
    val icon = iconPath("/r")
    return cotEvent("HAMCOMPANION.RPT.${s.id}", "a-u-G", call, s.lat, s.lon, remarks, nowMs, 60 * 60_000L, icon)
}

/** Path inside the APRS iconset, or null when the symbol is unknown. */
fun iconPath(symbol: String?): String? {
    if (symbol == null || symbol.length < 2) return null
    return iconPath(symbol[0], symbol[1])
}

fun iconPath(table: Char, code: Char): String? {
    if (code < '!' || code > '~') return null
    val c3 = "%03d".format(code.code)
    if (table == '/') return "$APRS_ICONSET/Primary/P$c3.png"
    if (table == '\\') return "$APRS_ICONSET/Alternate/A$c3.png"
    val overlay = when (table) {
        in '0'..'9', in 'A'..'Z' -> table
        in 'a'..'j' -> '0' + (table - 'a')
        else -> return null
    }
    return if (code in OVERLAY_BASES) "$APRS_ICONSET/Overlay/O$c3$overlay.png" else "$APRS_ICONSET/Alternate/A$c3.png"
}

private fun xml(s: String) = buildString(s.length) {
    for (c in s) {
        if (c < ' ' && c != '\n' && c != '\r' && c != '\t') continue
        when (c) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&apos;")
            else -> append(c)
        }
    }
}
