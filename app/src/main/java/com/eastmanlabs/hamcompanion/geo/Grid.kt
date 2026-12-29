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

private val GRID = Regex("[A-R]{2}[0-9]{2}([A-X]{2})?", RegexOption.IGNORE_CASE)

/** The middle of a 4 or 6 character grid square as lat to lon, or null when [grid] isn't one. */
fun gridCenter(grid: String): Pair<Double, Double>? {
    val g = grid.trim().uppercase()
    if (!GRID.matches(g)) return null
    var lon = (g[0] - 'A') * 20.0 + (g[2] - '0') * 2 - 180; var lat = (g[1] - 'A') * 10.0 + (g[3] - '0') - 90
    if (g.length == 6) { lon += (g[4] - 'A' + 0.5) / 12; lat += (g[5] - 'A' + 0.5) / 24 } else { lon += 1; lat += 0.5 }
    return lat to lon
}

/** Points along the shortest way over the globe. Longitudes run on past 180 instead of jumping back, so a map draws one line. */
fun greatCircle(from: Pair<Double, Double>, to: Pair<Double, Double>, steps: Int = 48): List<Pair<Double, Double>> {
    fun vec(p: Pair<Double, Double>): DoubleArray {
        val la = Math.toRadians(p.first); val lo = Math.toRadians(p.second)
        return doubleArrayOf(Math.cos(la) * Math.cos(lo), Math.cos(la) * Math.sin(lo), Math.sin(la))
    }
    val a = vec(from); val b = vec(to)
    val angle = Math.acos((0..2).sumOf { a[it] * b[it] }.coerceIn(-1.0, 1.0))
    if (Math.sin(angle) < 1e-9) return listOf(from, to)
    var last = from.second
    return (0..steps).map { i ->
        val f = i.toDouble() / steps; val p = Math.sin((1 - f) * angle) / Math.sin(angle); val q = Math.sin(f * angle) / Math.sin(angle)
        val v = DoubleArray(3) { p * a[it] + q * b[it] }
        var lon = Math.toDegrees(Math.atan2(v[1], v[0]))
        while (lon - last > 180) lon -= 360
        while (lon - last < -180) lon += 360
        last = lon
        Math.toDegrees(Math.atan2(v[2], Math.hypot(v[0], v[1]))) to lon
    }
}
