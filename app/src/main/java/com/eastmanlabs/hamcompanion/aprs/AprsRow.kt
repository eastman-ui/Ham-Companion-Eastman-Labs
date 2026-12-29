package com.eastmanlabs.hamcompanion.aprs

import com.eastmanlabs.hamcompanion.geo.bearingCompass
import com.eastmanlabs.hamcompanion.geo.distanceMiles
import com.eastmanlabs.hamcompanion.map.distanceLabel

/** [heard]: "Radio", "Internet", "Radio + Internet", or null if only seen in someone else's path. */
data class AprsRow(val call: String, val symbol: androidx.compose.ui.graphics.vector.ImageVector, val where: String?, val ago: String, val heard: String?, val summary: String, val winlink: Boolean = false)

enum class HeardFilter { All, Radio, Internet }

fun HeardStation.shownBy(f: HeardFilter): Boolean = when (f) {
    HeardFilter.All -> true
    HeardFilter.Radio -> rfEver
    HeardFilter.Internet -> isEver
}

private fun heardLabel(s: HeardStation): String? = when {
    s.rfEver && s.isEver -> "Radio + Internet"
    s.rfEver -> "Radio"
    s.isEver -> "Internet"
    else -> null
}

fun toRow(s: HeardStation, myLat: Double?, myLon: Double?, now: Long): AprsRow {
    val where = if (s.lat != null && s.lon != null && myLat != null && myLon != null)
        distanceLabel(distanceMiles(myLat, myLon, s.lat, s.lon), bearingCompass(myLat, myLon, s.lat, s.lon)) else null
    val summary = s.lastPacket ?: s.weather ?: s.comment?.let { "\"$it\"" } ?: when { s.isDigi -> "digi"; s.isIgate -> "iGate"; else -> "" }
    return AprsRow(s.call, symbolFor(s.symbol), where, ago(now - s.lastHeard), heardLabel(s), summary, mentionsWinlink(s.comment))
}

private fun ago(ms: Long): String {
    val s = maxOf(ms, 0) / 1000
    return when {
        s < 60 -> "$s s"
        s < 3600 -> "${s / 60} min"
        s < 86_400 -> "${s / 3600} h"
        else -> "${s / 86_400} d"
    }
}
