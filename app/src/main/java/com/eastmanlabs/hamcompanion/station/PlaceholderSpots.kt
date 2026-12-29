package com.eastmanlabs.hamcompanion.station

import com.eastmanlabs.hamcompanion.geo.distanceMiles

/** Towns sharing one exact coordinate before it can be a placeholder. In Dec 2026 made-up spots had 12 or more, real shared sites 7 at most. */
const val PLACEHOLDER_TOWNS = 10
private const val SAME_PLACE_MILES = 10.0
private const val SERVED_MILES = 60.0
private const val SERVED_TOWNS = 3

private val NOT_WORD = Regex("""[^\p{L}\p{N}]+""")
private val COUNTRY = Regex("""\s+(usa?|canada)$""")

/** A directory city such as "Long Beach, California USA", split so different spellings can be compared. */
private data class Town(val name: String, val region: String) {
    /** Same name, and regions that agree ("CA" = "California") or aren't given. */
    fun matches(o: Town) = name == o.name && (region.isEmpty() || o.region.isEmpty() || abbreviates(region, o.region) || abbreviates(o.region, region))
}

private fun words(s: String) = s.lowercase().replace(NOT_WORD, " ").trim()

private fun townOf(city: String?): Town? {
    val parts = city.orEmpty().substringBefore('(').split(',')
    val name = words(parts[0]).ifEmpty { return null }
    return Town(name, words(parts.getOrElse(1) { "" }).replace(COUNTRY, "").replace(" ", ""))
}

/** "ca" → "california", "tx" → "texas": same first letter, the rest in order. */
private fun abbreviates(short: String, long: String): Boolean {
    if (short.first() != long.first()) return false
    var i = 0
    for (c in long) if (i < short.length && short[i] == c) i++
    return i == short.length
}

/**
 * HearHam gives stations without a real position a default one, so hundreds from all over the world pile up at a few exact coordinates.
 * Clears the location of those rows ([hasLocation] becomes false); they can still be found by callsign.
 *
 * A spot counts as made up when at least [PLACEHOLDER_TOWNS] towns share it, they are at least half of its rows (a club's many
 * repeaters on one mountain repeat a few names), and the directory doesn't show most of those towns to be around it (a mountain
 * listed under the towns it serves). A row stays at such a spot if the directory has its town within [SAME_PLACE_MILES].
 */
internal fun clearPlaceholderSpots(rows: List<Station>): List<Station> {
    val suspects = rows.filter { it.hasLocation }.groupBy { it.lat to it.lon }.filterValues { at ->
        at.size >= PLACEHOLDER_TOWNS && at.mapNotNullTo(HashSet()) { townOf(it.city)?.name }.size.let { it >= PLACEHOLDER_TOWNS && it * 2 >= at.size }
    }
    if (suspects.isEmpty()) return rows
    // Where the rest of the directory puts the towns named at those spots.
    val wanted = suspects.values.flatten().mapNotNullTo(HashSet()) { townOf(it.city)?.name }
    val known = HashMap<String, MutableList<Pair<Town, Station>>>()
    for (r in rows) if (r.hasLocation && (r.lat to r.lon) !in suspects)
        townOf(r.city)?.takeIf { it.name in wanted }?.let { known.getOrPut(it.name) { ArrayList() } += it to r }

    val lost = HashSet<String>()
    for ((spot, at) in suspects) {
        val milesToTown = at.associate { s ->
            val town = townOf(s.city)
            s.id to known[town?.name].orEmpty().filter { it.first.matches(town!!) }
                .minOfOrNull { (_, r) -> distanceMiles(spot.first, spot.second, r.lat, r.lon) }
        }
        val located = at.mapNotNull { s -> milesToTown[s.id]?.let { townOf(s.city)!!.name to it } }
        val around = located.filter { it.second <= SERVED_MILES }
        if (around.distinctBy { it.first }.size >= SERVED_TOWNS && around.size * 2 >= located.size) continue
        at.mapNotNullTo(lost) { s -> s.id.takeIf { (milesToTown[it] ?: Double.MAX_VALUE) > SAME_PLACE_MILES } }
    }
    return rows.map { if (it.id in lost) it.copy(lat = 0.0, lon = 0.0) else it }
}
