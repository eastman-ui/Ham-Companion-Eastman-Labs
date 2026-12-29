package com.eastmanlabs.hamcompanion.geo

/** 6-character Maidenhead locator (e.g. EN81cq), sent to Winlink so gateways/CMS know roughly where you are. */
fun maidenhead(lat: Double, lon: Double): String {
    val lo = (lon + 180).coerceIn(0.0, 359.9999); val la = (lat + 90).coerceIn(0.0, 179.9999)
    return buildString {
        append('A' + (lo / 20).toInt()); append('A' + (la / 10).toInt())
        append(((lo % 20) / 2).toInt()); append((la % 10).toInt())
        append('a' + ((lo % 2) * 12).toInt()); append('a' + ((la % 1) * 24).toInt())
    }
}
