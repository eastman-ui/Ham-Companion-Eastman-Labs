package com.eastmanlabs.hamcompanion.sat

import android.content.Context
import androidx.core.content.edit
import com.eastmanlabs.hamcompanion.export.Channel
import com.eastmanlabs.hamcompanion.staging.NOTE_KEPT_RX
import com.eastmanlabs.hamcompanion.staging.savedStation
import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.Tone
import com.eastmanlabs.hamcompanion.station.USER_AGENT
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

/** One thing a satellite sends, all FM. [up] is null when there is nothing to send to with these radios. [short] starts the channel names. */
class SatUse(val label: String, val down: Long, val up: Long? = null, val tone: Double? = null, val short: String, val packets: Boolean = false)

class Satellite(val norad: Int, val name: String, val about: String, val uses: List<SatUse>)

/** Frequencies from AMSAT's FM satellite list of December 17, 2026. Orbits in [ALONE] aren't in CelesTrak's amateur list. */
val SATELLITES = listOf(
    Satellite(25544, "ISS", "The space station. What is on changes with the crew's work.", listOf(
        SatUse("Voice repeater", 437_800_000, 145_990_000, 67.0, "ISS"),
        SatUse("Packets (APRS)", 145_825_000, 145_825_000, null, "ISSAPRS", packets = true),
        SatUse("Pictures (SSTV), on some days", 437_550_000, short = "ISSPIC"),
        SatUse("Astronauts talking, and sometimes pictures", 145_800_000, short = "ISSVOICE"))),
    Satellite(27607, "SO-50", "Works on a 10 minute timer. If it's silent, 2 seconds of transmit with a 74.4 Hz tone starts it.", listOf(
        SatUse("Voice repeater", 436_795_000, 145_850_000, 67.0, "SO50"))),
    Satellite(61781, "AO-123", "Voice repeater. Not always on.", listOf(SatUse("Voice repeater", 435_400_000, 145_850_000, 67.0, "AO123"))),
    Satellite(43017, "AO-91", "Weak battery: don't transmit to it while it's in the Earth's shadow.", listOf(
        SatUse("Voice repeater", 145_960_000, 435_250_000, null, "AO91"))),
    Satellite(101101, "SO-131", "Voice repeater. Data only on Wednesdays.", listOf(SatUse("Voice repeater", 436_888_000, 145_925_000, null, "SO131"))),
    Satellite(101102, "SO-132", "You talk to it on 29.472 MHz FM (10 m), which handhelds can't do.", listOf(SatUse("Voice repeater", 436_665_000, short = "SO132"))),
    Satellite(67291, "RS95S", "On during tests only.", listOf(SatUse("Voice repeater", 436_950_000, 145_920_000, 67.0, "RS95S"))),
    Satellite(43678, "PO-101", "On by schedule only, and failing.", listOf(SatUse("Voice repeater", 145_900_000, 437_500_000, 141.3, "PO101"))),
    Satellite(40908, "CAS-3H", "No set schedule.", listOf(SatUse("Voice repeater", 437_200_000, 144_350_000, null, "CAS3H"))),
)
private val ALONE = listOf(101101, 101102, 67291)

private const val UHF = 400_000_000L

/**
 * Channels for a radio, which can't follow the shift by itself. On 70 cm there are five, to step through during the pass:
 * you listen high and come down, or send low and go up. On 2 m the shift is small enough for one.
 */
fun satelliteChannels(u: SatUse): List<Channel> {
    val steps = if (u.down >= UHF || (u.up ?: 0) >= UHF) listOf(10_000, 5_000, 0, -5_000, -10_000) else listOf(0)
    return steps.mapIndexed { i, s ->
        val name = if (steps.size == 1) u.short else "${u.short}-${i + 1}"
        val down = (u.down + if (u.down >= UHF) s else 0) / 1e6; val up = u.up?.let { (it - if (it >= UHF) s else 0) / 1e6 }
        // Never transmit on what the satellite sends on.
        Channel(name, if (up == null) savedStation("sat:$name", down, down, Tone.None, Tone.None, "FM", NOTE_KEPT_RX)
            else Station("sat:$name", StationKind.Repeater, null, down, up, u.tone?.let { Tone.Ctcss(it) } ?: Tone.None, Tone.None, "FM", 0.0, 0.0, null, null, "satellite", LocalDate.now()))
    }
}

/** Reads CelesTrak's table. Rows that make no sense, and orbits [Sgp4] can't work out, are left out. */
internal fun parseOrbits(csv: String): List<Orbit> {
    val lines = csv.lines().filter { it.isNotBlank() }; val head = lines.firstOrNull()?.split(',') ?: return emptyList()
    return lines.drop(1).mapNotNull { l ->
        val f = l.split(',').takeIf { it.size == head.size } ?: return@mapNotNull null
        fun text(k: String) = head.indexOf(k).takeIf { it >= 0 }?.let { f[it].trim() }
        fun num(k: String) = text(k)?.toDoubleOrNull()
        val epoch = runCatching { LocalDateTime.parse(text("EPOCH")).toInstant(ZoneOffset.UTC) }.getOrNull() ?: return@mapNotNull null
        Orbit(text("OBJECT_NAME") ?: "", text("NORAD_CAT_ID")?.toIntOrNull() ?: return@mapNotNull null, epoch.epochSecond * 1000.0 + epoch.nano / 1e6,
            num("MEAN_MOTION")?.takeIf { it > 0 } ?: return@mapNotNull null, num("ECCENTRICITY") ?: return@mapNotNull null, num("INCLINATION") ?: return@mapNotNull null,
            num("RA_OF_ASC_NODE") ?: return@mapNotNull null, num("ARG_OF_PERICENTER") ?: return@mapNotNull null, num("MEAN_ANOMALY") ?: return@mapNotNull null, num("BSTAR") ?: 0.0)
            .takeIf(Sgp4::covers)
    }
}

/** Keeps the table's first line and the rows of satellites the app lists. */
internal fun ours(csv: String): List<String> {
    val lines = csv.lines().filter { it.isNotBlank() }; val at = lines.firstOrNull()?.split(',')?.indexOf("NORAD_CAT_ID") ?: -1
    if (at < 0) throw IOException("Not an orbit table")
    val known = SATELLITES.map { it.norad.toString() }
    return listOf(lines[0].trim()) + lines.drop(1).filter { it.split(',').getOrNull(at)?.trim() in known }.map { it.trim() }
}

private const val HOUR = 3_600_000L
/** CelesTrak has new data every 2 hours and asks not to be asked more often. A day is fresh enough here. */
internal const val FRESH_MS = 24 * HOUR
internal const val AGAIN_MS = 2 * HOUR

/** Orbits kept on the phone, so passes can be worked out without internet. */
class OrbitStore(private val file: File, private val prefs: android.content.SharedPreferences, private val get: (String) -> String = ::fetch) {
    constructor(ctx: Context) : this(File(ctx.filesDir, "orbits.csv"), ctx.getSharedPreferences("satellites", Context.MODE_PRIVATE))

    fun load(): List<Orbit> = if (file.exists()) parseOrbits(file.readText()) else emptyList()
    val updated: Long get() = prefs.getLong("updated", 0)
    /** Also after a failure: their rules say to stop asking when something is wrong. */
    fun mayAsk(now: Long) = now - prefs.getLong("asked", 0) !in 0 until AGAIN_MS
    fun isOld(now: Long) = now - updated !in 0 until FRESH_MS

    /** Loads new orbits. Throws [IOException] when it can't; what was there stays. */
    fun update(now: Long) {
        prefs.edit { putLong("asked", now) }
        val main = ours(get("GROUP=amateur")); if (main.size < 2) throw IOException("Empty orbit table")
        // A failure here only costs that satellite.
        val more = ArrayList<String>()
        for (n in ALONE) { val t = try { ours(get("CATNR=$n")) } catch (_: IOException) { break }; if (t.first() == main.first()) more += t.drop(1) }
        val fresh = parseOrbits((main + more).joinToString("\n")); if (fresh.isEmpty()) throw IOException("Empty orbit table")
        // One that is missing this time keeps its old orbit.
        val at = main.first().split(',').indexOf("NORAD_CAT_ID"); fun id(l: String) = l.split(',').getOrNull(at)
        val have = (main + more).map(::id).toSet()
        val kept = if (file.exists()) ours(file.readText()).takeIf { it.first() == main.first() }.orEmpty().drop(1).filter { id(it) !in have } else emptyList()
        val tmp = File(file.path + ".new"); tmp.writeText((main + more + kept).joinToString("\n")); if (!tmp.renameTo(file)) { file.delete(); if (!tmp.renameTo(file)) throw IOException("Couldn't save the orbits") }
        prefs.edit { putLong("updated", now) }
    }
}

private fun fetch(query: String): String {
    val c = URL("https://celestrak.org/NORAD/elements/gp.php?$query&FORMAT=csv").openConnection() as HttpURLConnection
    try {
        c.connectTimeout = 15_000; c.readTimeout = 20_000; c.setRequestProperty("User-Agent", USER_AGENT)
        if (c.responseCode != 200) throw IOException("CelesTrak answered ${c.responseCode}")
        return c.inputStream.bufferedReader().use { it.readText() }
    } finally { c.disconnect() }
}

/** A satellite the receiver stays tuned to while it moves. */
class SatFollow(val sat: Satellite, val use: SatUse, private val orbit: Sgp4, val sky: Sky) {
    val title get() = "${sat.name} · ${use.label}"
    fun look(ms: Long): Look? = sky.look(orbit, ms)
    fun shift(ms: Long): Int? = look(ms)?.shift(use.down)
    /** The one going on, or the next one the list would show. */
    fun next(ms: Long): Pass? = sky.passes(orbit, ms, ms + 48 * HOUR).firstOrNull { it.rise <= ms || it.highest >= LOWEST }
}

/** A pass of one of the listed satellites. */
class SatPass(val sat: Satellite, val orbit: Sgp4, val pass: Pass)

/** Lower passes are mostly behind hills and houses. */
private const val LOWEST = 10.0

/** Passes in the next day that get high enough to be worth it, soonest first. */
fun passesOver(orbits: List<Orbit>, sky: Sky, now: Long, least: Double = LOWEST): List<SatPass> = SATELLITES.flatMap { s ->
    val o = orbits.firstOrNull { it.norad == s.norad }?.let(::Sgp4) ?: return@flatMap emptyList()
    sky.passes(o, now, now + 24 * HOUR).filter { it.highest >= least }.map { SatPass(s, o, it) }
}.sortedBy { it.pass.rise }

private val WINDS = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
fun wind(degrees: Double) = WINDS[Math.floorMod(Math.round(degrees / 45).toInt(), 8)]
