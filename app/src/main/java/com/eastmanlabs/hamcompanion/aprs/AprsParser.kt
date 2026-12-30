package com.eastmanlabs.hamcompanion.aprs

import kotlin.math.pow

// APRS 1.01 decoding, written for this app. PocketPacket core/Aprs.java (MIT, Bub's Garage) was used as a cross-check.

data class Weather(
    val windDirDeg: Int? = null,
    val windMph: Int? = null,
    val gustMph: Int? = null,
    val tempF: Int? = null,
    val rain1hIn: Double? = null,
    val rain24hIn: Double? = null,
    val rainMidnightIn: Double? = null,
    val humidityPct: Int? = null,
    val pressureMb: Double? = null,
    val luminosityWm2: Int? = null,
)

sealed interface Aprs {
    val station: String

    data class Position(
        override val station: String, val lat: Double, val lon: Double, val symTable: Char, val symCode: Char,
        val courseDeg: Int?, val speedMph: Double?, val altFt: Int?, val comment: String, val weather: Weather?,
    ) : Aprs
    data class MessageTo(override val station: String, val addressee: String, val text: String, val id: String?) : Aprs
    data class Ack(override val station: String, val addressee: String, val id: String) : Aprs
    data class Rej(override val station: String, val addressee: String, val id: String) : Aprs
    data class Status(override val station: String, val text: String) : Aprs
    data class WeatherOnly(override val station: String, val weather: Weather, val comment: String) : Aprs
    data class Unknown(override val station: String) : Aprs
}

private const val KNOTS_TO_MPH = 1.15078
private const val METERS_TO_FEET = 3.28084

/** Never throws: anything it can't read comes back as [Aprs.Unknown] (the raw packet is kept elsewhere). */
fun parseAprs(p: RawPacket): Aprs = try { parse(p) ?: Aprs.Unknown(p.source) } catch (e: Exception) { Aprs.Unknown(p.source) }

private fun parse(p: RawPacket): Aprs? {
    val info = p.info
    if (info.isEmpty()) return null
    val src = p.source
    return when (info[0]) {
        '!', '=' -> position(src, info, 1)
        '/', '@' -> position(src, info, 8)
        '`', '\'', '\u001c', '\u001d' -> micE(src, p.dest, info)
        ';' -> obj(info)
        ')' -> item(info)
        ':' -> message(src, info)
        '>' -> Aprs.Status(src, info.substring(1).trim())
        '_' -> if (info.length >= 9) Aprs.WeatherOnly(src, weatherFields(info.substring(9), null), "") else null
        '}' -> parseTnc2(info.substring(1))?.let { parse(it.copy(via = p.via)) }
        else -> null
    }
}

// ---- positions

private fun position(station: String, info: String, at: Int): Aprs.Position? {
    if (at >= info.length) return null
    // Uncompressed starts with latitude digits; compressed starts with the symbol table (/, \\, A-Z, a-j).
    val c = info[at]
    return if (c.isDigit() || c == ' ') uncompressed(station, info, at) else compressed(station, info, at)
}

/** DDMM.mm with spaces for ambiguity (read as 0). */
private fun coord(s: String, degDigits: Int, hemi: Char, pos: Char, neg: Char, max: Int): Double? {
    val t = s.replace(' ', '0')
    if (t.length != degDigits + 5 || t[degDigits + 2] != '.') return null
    val deg = t.substring(0, degDigits).toIntOrNull() ?: return null
    val min = t.substring(degDigits).toDoubleOrNull() ?: return null
    if (deg > max || min >= 60) return null
    val v = deg + min / 60
    return when (hemi.uppercaseChar()) { pos -> v; neg -> -v; else -> null }
}

private fun uncompressed(station: String, info: String, at: Int): Aprs.Position? {
    if (info.length < at + 19) return null
    val lat = coord(info.substring(at, at + 7), 2, info[at + 7], 'N', 'S', 90) ?: return null
    val table = info[at + 8]
    val lon = coord(info.substring(at + 9, at + 17), 3, info[at + 17], 'E', 'W', 180) ?: return null
    val code = info[at + 18]
    return finishPosition(station, lat, lon, table, code, info.substring(at + 19), null, null)
}

private fun b91(s: String): Int = s.fold(0) { acc, ch -> acc * 91 + (ch.code - 33) }

private fun compressed(station: String, info: String, at: Int): Aprs.Position? {
    if (info.length < at + 13) return null
    val table = info[at]
    val lat = 90 - b91(info.substring(at + 1, at + 5)) / 380926.0
    val lon = -180 + b91(info.substring(at + 5, at + 9)) / 190463.0
    if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
    val code = info[at + 9]
    val c = info[at + 10]; val s = info[at + 11]; val t = info[at + 12]
    var course: Int? = null; var speed: Double? = null; var alt: Int? = null
    if (c != ' ') {
        val cv = c.code - 33
        if ((t.code - 33) and 0x18 == 0x10) alt = 1.002.pow(cv * 91 + (s.code - 33)).toInt()
        else if (cv in 0..89) { course = if (cv == 0) 360 else cv * 4; speed = (1.08.pow(s.code - 33) - 1) * KNOTS_TO_MPH }
    }
    return finishPosition(station, lat, lon, table, code, info.substring(at + 13), course, speed, alt)
}

private val CSE_SPD = Regex("""^(\d{3})/(\d{3})""")
/** A station's power and antenna in code, such as "PHG5132/". */
private val POWER = Regex("""^PHG\d{4}[\d,/]*""")
/** Which radio sent it, in code, at the end of a Mic-E packet. */
private val MIC_E_RADIO = Regex("""_[\x21-\x7e]$""")
private val ALTITUDE = Regex("""/A=(-?\d{5,6})""")

private fun finishPosition(
    station: String, lat: Double, lon: Double, table: Char, code: Char, rest: String,
    course: Int?, speedMph: Double?, alt: Int? = null,
): Aprs.Position {
    var comment = rest
    var cse = course; var spd = speedMph
    val weather = if (code == '_') {
        // Weather station: "ddd/sss" is wind direction/speed, never course/speed.
        val m = Regex("""^([\d. ]{3})/([\d. ]{3})""").find(rest)
        val w = weatherFields(if (m != null) rest.substring(7) else rest, m)
        cse = null; spd = null
        comment = ""
        w
    } else {
        CSE_SPD.find(rest)?.let { m ->
            val c = m.groupValues[1].toInt(); val s = m.groupValues[2].toInt()
            if (c in 1..360) cse = c
            spd = s * KNOTS_TO_MPH
            comment = rest.substring(7)
        }
        null
    }
    var altFt = alt
    ALTITUDE.find(comment)?.let { m -> altFt = m.groupValues[1].toInt(); comment = comment.removeRange(m.range) }
    return Aprs.Position(station, lat, lon, table, code, cse, spd, altFt, comment.replace(POWER, "").trim(), weather)
}

// ---- Mic-E

private fun micE(station: String, dest: String, info: String): Aprs.Position? {
    val d = dest.substringBefore('-')
    if (d.length != 6 || info.length < 9) return null
    val digits = d.map { ch ->
        when (ch) {
            in '0'..'9' -> ch - '0'
            in 'A'..'J' -> ch - 'A'
            in 'P'..'Y' -> ch - 'P'
            'K', 'L', 'Z' -> 0
            else -> return null
        }
    }
    val north = d[3] in 'P'..'Z'
    val lonOffset = if (d[4] in 'P'..'Z') 100 else 0
    val west = d[5] in 'P'..'Z'
    val latDeg = digits[0] * 10 + digits[1]
    val latMin = digits[2] * 10 + digits[3] + (digits[4] * 10 + digits[5]) / 100.0
    if (latDeg > 90 || latMin >= 60) return null
    val lat = (latDeg + latMin / 60) * if (north) 1 else -1

    fun b(i: Int) = info[i].code - 28
    var lonDeg = b(1) + lonOffset
    if (lonDeg in 180..189) lonDeg -= 80 else if (lonDeg in 190..199) lonDeg -= 190
    var lonMin = b(2); if (lonMin >= 60) lonMin -= 60
    val lonHund = b(3)
    if (lonDeg !in 0..180 || lonHund !in 0..99) return null
    val lon = (lonDeg + (lonMin + lonHund / 100.0) / 60) * if (west) -1 else 1

    val sp = b(4); val dc = b(5); val se = b(6)
    var speedKn = sp * 10 + dc / 10; if (speedKn >= 800) speedKn -= 800
    var course = (dc % 10) * 100 + se; if (course >= 400) course -= 400
    val code = info[7]; val table = info[8]

    var rest = info.substring(9)
    var altFt: Int? = null
    // Optional radio-type byte, then "xxx}" altitude in base-91 metres above -10000 m.
    val altAt = when { rest.length >= 4 && rest[3] == '}' -> 0; rest.length >= 5 && rest[4] == '}' -> 1; else -> -1 }
    if (altAt >= 0) {
        altFt = ((b91(rest.substring(altAt, altAt + 3)) - 10000) * METERS_TO_FEET).toInt()
        rest = rest.substring(altAt + 4)
    } else if (rest.isNotEmpty() && rest[0] in "`'>]") rest = rest.substring(1)
    return Aprs.Position(
        station, lat, lon, table, code,
        course.takeIf { it in 1..360 }, speedKn * KNOTS_TO_MPH, altFt, rest.trim().replace(MIC_E_RADIO, ""), null,
    )
}

// ---- objects, items, messages

private fun obj(info: String): Aprs? {
    if (info.length < 18) return null
    val name = info.substring(1, 10).trim()
    return when (info[10]) {
        '_' -> Aprs.Unknown(name)
        '*' -> position(name, info, 18)
        else -> null
    }
}

private fun item(info: String): Aprs? {
    val end = info.indexOfAny(charArrayOf('!', '_'), 1)
    if (end !in 4..10) return null
    val name = info.substring(1, end).trim()
    return if (info[end] == '_') Aprs.Unknown(name) else position(name, info, end + 1)
}

private val ACK = Regex("""^ack([A-Za-z0-9}]{1,5})\s*$""")
private val REJ = Regex("""^rej([A-Za-z0-9}]{1,5})\s*$""")
private val MSG_ID = Regex("""\{([A-Za-z0-9}]{1,5})\s*$""")

private fun message(station: String, info: String): Aprs? {
    if (info.length < 11 || info[10] != ':') return null
    val to = info.substring(1, 10).trim()
    val body = info.substring(11)
    ACK.find(body)?.let { return Aprs.Ack(station, to, it.groupValues[1]) }
    REJ.find(body)?.let { return Aprs.Rej(station, to, it.groupValues[1]) }
    val id = MSG_ID.find(body)
    return Aprs.MessageTo(station, to, (if (id != null) body.substring(0, id.range.first) else body).trimStart().trimEnd('\r', '\n') /* trailing space kept: split replies rejoin on it */, id?.groupValues?.get(1))
}

// ---- weather fields

private val WX_WIDTH = mapOf('c' to 3, 's' to 3, 'g' to 3, 't' to 3, 'r' to 3, 'p' to 3, 'P' to 3, 'h' to 2, 'b' to 5, 'L' to 3, 'l' to 4)

/** Reads letter+value fields until an unknown letter. [wind] is the "ddd/sss" match of a weather position. */
private fun weatherFields(s: String, wind: MatchResult?): Weather {
    val v = mutableMapOf<Char, Int?>()
    var i = 0
    while (i < s.length) {
        val w = WX_WIDTH[s[i]] ?: break
        if (i + 1 + w > s.length) break
        v[s[i]] = s.substring(i + 1, i + 1 + w).trim().toIntOrNull()
        i += 1 + w
    }
    val dir = wind?.groupValues?.get(1)?.trim()?.toIntOrNull() ?: v['c']
    val spd = wind?.groupValues?.get(2)?.trim()?.toIntOrNull() ?: v['s']
    return Weather(
        windDirDeg = dir,
        windMph = spd,
        gustMph = v['g'],
        tempF = v['t'],
        rain1hIn = v['r']?.div(100.0),
        rain24hIn = v['p']?.div(100.0),
        rainMidnightIn = v['P']?.div(100.0),
        humidityPct = v['h']?.let { if (it == 0) 100 else it },
        pressureMb = v['b']?.div(10.0),
        luminosityWm2 = v['L'] ?: v['l']?.plus(1000),
    )
}
