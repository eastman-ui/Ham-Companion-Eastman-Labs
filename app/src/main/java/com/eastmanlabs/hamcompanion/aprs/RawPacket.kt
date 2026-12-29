package com.eastmanlabs.hamcompanion.aprs

import java.io.ByteArrayOutputStream

enum class Via { RF, IS }

data class Hop(val call: String, val used: Boolean)

/** One APRS packet, whether heard on the radio (AX.25) or read from APRS-IS (TNC2 text). */
data class RawPacket(
    val source: String,
    val dest: String,
    val path: List<Hop>,
    val info: String,
    val via: Via,
    val gatedBy: String? = null,
)

fun RawPacket.tnc2(): String =
    (listOf("$source>$dest") + path.map { it.call + if (it.used) "*" else "" }).joinToString(",") + ":" + info

private const val UI_CONTROL = 0x03
private const val NO_LAYER3 = 0xF0
private const val MAX_ADDRESSES = 10 // dest, source, up to 8 digipeaters

/** Decodes an AX.25 UI frame (no flags, no FCS). Null for anything else. */
fun decodeAx25(frame: ByteArray): RawPacket? {
    val calls = mutableListOf<Pair<String, Boolean>>()
    var i = 0
    while (true) {
        if (i + 7 > frame.size || calls.size == MAX_ADDRESSES) return null
        val chars = (0 until 6).map { ((frame[i + it].toInt() and 0xFF) shr 1).toChar() }.joinToString("").trimEnd()
        if (chars.isEmpty() || !chars.all { it.isLetterOrDigit() }) return null
        val b = frame[i + 6].toInt() and 0xFF
        val ssid = (b shr 1) and 0x0F
        calls += (if (ssid == 0) chars else "$chars-$ssid") to (b and 0x80 != 0)
        i += 7
        if (b and 1 != 0) break
    }
    if (calls.size < 2 || i + 2 > frame.size) return null
    if (frame[i].toInt() and 0xFF != UI_CONTROL || frame[i + 1].toInt() and 0xFF != NO_LAYER3) return null
    val info = String(frame, i + 2, frame.size - i - 2, Charsets.ISO_8859_1)
    return RawPacket(calls[1].first, calls[0].first, calls.drop(2).map { Hop(it.first, it.second) }, info, Via.RF)
}

/** For transmitting in a later part. Tested, but nothing in the app calls it. */
fun encodeAx25(p: RawPacket): ByteArray {
    val out = ByteArrayOutputStream()
    val all = listOf(p.dest to false, p.source to false) + p.path.map { it.call to it.used }
    all.forEachIndexed { n, (call, used) ->
        val base = call.substringBefore('-'); val ssid = call.substringAfter('-', "0").toInt()
        require(base.length in 1..6 && ssid in 0..15) { "bad callsign $call" }
        base.padEnd(6).forEach { out.write(it.code shl 1) }
        val cmd = if (n == 0) 0x80 else 0           // dest carries the command bit
        val h = if (n >= 2 && used) 0x80 else 0      // digipeaters carry has-been-repeated
        out.write(cmd or h or 0x60 or (ssid shl 1) or if (n == all.lastIndex) 1 else 0)
    }
    out.write(UI_CONTROL); out.write(NO_LAYER3)
    out.write(p.info.toByteArray(Charsets.ISO_8859_1))
    return out.toByteArray()
}

private val GATING_Q = setOf("qAR", "qAO", "qAo", "qAS")
private val NOT_HOPS = setOf("TCPIP", "TCPXX")

/** Parses an APRS-IS line. Null for server comments (#) and malformed lines. */
fun parseTnc2(line: String): RawPacket? {
    if (line.startsWith("#")) return null
    val colon = line.indexOf(':'); if (colon < 0) return null
    val header = line.substring(0, colon)
    val gt = header.indexOf('>'); if (gt <= 0) return null
    val parts = header.substring(gt + 1).split(',')
    val dest = parts[0]; if (dest.isEmpty()) return null
    val path = mutableListOf<Hop>()
    var gatedBy: String? = null
    var k = 1
    while (k < parts.size) {
        val t = parts[k]
        if (t.startsWith("q") && t.length == 3) { if (t in GATING_Q) gatedBy = parts.getOrNull(k + 1); break }
        val call = t.removeSuffix("*")
        if (call !in NOT_HOPS && call.isNotEmpty()) path += Hop(call, t.endsWith("*"))
        k++
    }
    return RawPacket(header.substring(0, gt), dest, path, line.substring(colon + 1), Via.IS, gatedBy)
}
