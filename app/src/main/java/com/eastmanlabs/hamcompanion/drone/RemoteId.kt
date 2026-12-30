package com.eastmanlabs.hamcompanion.drone

import java.nio.ByteBuffer
import java.nio.ByteOrder

/*
 * Broadcast Remote ID (ASTM F3411): what most drones must send so people nearby can tell what is flying. Byte layout as in the
 * Open Drone ID project's reference code. The operator's ID number is left out on purpose: nothing here needs it.
 */

private const val SIZE = 25
private const val MOST = 9

sealed interface DroneMessage
/** Who it is. [serial] is false for a number that only lasts one flight. */
data class DroneId(val id: String, val serial: Boolean, val type: Int) : DroneMessage
/** Where it is. Heights in meters: [altitude] above sea level, [height] above the takeoff point or, if [overGround], above the ground. */
data class DroneSpot(
    val lat: Double, val lon: Double, val status: Int, val altitude: Double?, val height: Double?, val overGround: Boolean, val speed: Double?, val climb: Double?, val course: Int?,
) : DroneMessage
data class DroneText(val text: String) : DroneMessage
/** Where the pilot is, or where it took off if not [live]. */
data class DronePilot(val lat: Double, val lon: Double, val live: Boolean) : DroneMessage

/** Reads one message, or a pack of them, starting at [at]. Anything damaged or unknown is skipped. */
fun droneMessages(b: ByteArray, at: Int = 0): List<DroneMessage> {
    if (at < 0 || b.size < at + 3) return emptyList()
    if (b[at].toInt() and 0xF0 != 0xF0) return listOfNotNull(message(b, at))
    val n = b[at + 2].toInt() and 255
    if (b[at + 1].toInt() != SIZE || n !in 1..MOST) return emptyList()
    return (0 until n).mapNotNull { message(b, at + 3 + it * SIZE) }
}

private fun message(b: ByteArray, at: Int): DroneMessage? {
    if (b.size < at + SIZE) return null
    val m = ByteBuffer.wrap(b, at, SIZE).slice().order(ByteOrder.LITTLE_ENDIAN); fun u(i: Int) = m.get(i).toInt() and 255
    return when (u(0) shr 4) {
        0 -> when (val kind = u(1) shr 4) {
            1, 2 -> text(b, at + 2, 20)?.let { DroneId(it, true, u(1) and 15) }
            3, 4 -> (2..21).joinToString("") { "%02X".format(u(it)) }.trimEnd('0').takeIf { it.isNotEmpty() }?.let { DroneId((if (kind == 3) "Flight " else "Session ") + it.take(12), false, u(1) and 15) }
            else -> null
        }
        1 -> spot(m.getInt(5), m.getInt(9))?.let { (lat, lon) ->
            fun meters(i: Int) = (m.getShort(i).toInt() and 0xFFFF).takeIf { it != 0 }?.let { it * 0.5 - 1000 }
            val flags = u(1); val course = u(2) + if (flags and 2 != 0) 180 else 0
            DroneSpot(lat, lon, flags shr 4, meters(15) ?: meters(13), meters(17), flags and 4 != 0,
                (if (flags and 1 != 0) u(3) * 0.75 + 255 * 0.25 else u(3) * 0.25).takeIf { it < 254.5 }, m.get(4).toInt().takeIf { it != 126 }?.let { it * 0.5 }, course.takeIf { it <= 360 }?.let { it % 360 })
        }
        3 -> text(b, at + 2, 23)?.let(::DroneText)
        4 -> spot(m.getInt(2), m.getInt(6))?.let { (lat, lon) -> DronePilot(lat, lon, u(1) and 3 == 1) }
        else -> null
    }
}

/** Zero for both means it doesn't know. */
private fun spot(lat: Int, lon: Int): Pair<Double, Double>? =
    (lat / 1e7 to lon / 1e7).takeIf { (la, lo) -> (lat != 0 || lon != 0) && la in -90.0..90.0 && lo in -180.0..180.0 }

/** Anyone can send anything, so only plain characters are kept. */
private fun text(b: ByteArray, at: Int, n: Int): String? =
    String(b, at, n, Charsets.ISO_8859_1).substringBefore('\u0000').filter { it in ' '..'~' }.trim().ifEmpty { null }

/** A drone on the map. [key] tells it apart: its ID if it sent one, else the address it sends from. */
data class Drone(
    val key: String, val id: DroneId?, val spot: DroneSpot, val text: String?, val pilot: DronePilot?, val heardAt: Long, val path: List<Pair<Double, Double>>,
) {
    val title: String get() = id?.id ?: "Drone"
    val emergency: Boolean get() = spot.status == 3
}

/** Puts together what each sender says. Bluetooth senders split it over several messages, and one drone can send in several ways at once. */
class DroneTracker(private val clock: () -> Long = System::currentTimeMillis) {
    private class Track { var id: DroneId? = null; var spot: DroneSpot? = null; var text: String? = null; var pilot: DronePilot? = null; var spotAt = 0L; var lastAt = 0L; val path = ArrayDeque<Pair<Double, Double>>() }
    private val tracks = HashMap<String, Track>()
    var messages = 0L; private set

    /** [from] is the sender's address, [at] when it was heard. */
    @Synchronized fun heard(from: String, l: List<DroneMessage>, at: Long = clock()) {
        if (l.isEmpty()) return
        messages += l.size
        if (from !in tracks && tracks.size >= MANY) tracks.minBy { it.value.lastAt }.let { tracks.remove(it.key) }
        val t = tracks.getOrPut(from) { Track() }; if (at < t.lastAt) return
        t.lastAt = at
        for (m in l) when (m) {
            is DroneId -> if (m.serial || t.id?.serial != true) t.id = m
            is DroneText -> t.text = m.text
            is DronePilot -> t.pilot = m
            is DroneSpot -> { t.spot = m; t.spotAt = at; val p = m.lat to m.lon; if (t.path.lastOrNull() != p) { t.path += p; if (t.path.size > POINTS) t.path.removeFirst() } }
        }
    }

    /** Drones with a position heard in the last few minutes. */
    @Synchronized fun list(): List<Drone> {
        val now = clock(); tracks.values.removeAll { now - it.lastAt > KEEP_MS }
        return tracks.entries.filter { it.value.spot != null && now - it.value.spotAt <= KEEP_MS }.groupBy { it.value.id?.id ?: it.key }.map { (key, same) ->
            val t = same.maxBy { it.value.spotAt }.value; val all = same.map { it.value }.sortedByDescending { it.lastAt }
            Drone(key, t.id, t.spot!!, t.text ?: all.firstNotNullOfOrNull { it.text }, t.pilot ?: all.firstNotNullOfOrNull { it.pilot }, t.spotAt, all.maxBy { it.path.size }.path.toList())
        }.sortedBy { it.key }
    }

    private companion object { const val MANY = 200; const val POINTS = 300; const val KEEP_MS = 180_000L }
}
