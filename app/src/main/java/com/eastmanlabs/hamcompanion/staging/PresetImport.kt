package com.eastmanlabs.hamcompanion.staging

import com.eastmanlabs.hamcompanion.export.Channel
import com.eastmanlabs.hamcompanion.station.INPUT
import com.eastmanlabs.hamcompanion.station.Row
import com.eastmanlabs.hamcompanion.station.TONE_DOWN
import com.eastmanlabs.hamcompanion.station.TONE_UP
import com.eastmanlabs.hamcompanion.station.Tone
import com.eastmanlabs.hamcompanion.station.chirpTones
import com.eastmanlabs.hamcompanion.station.defaultName
import com.eastmanlabs.hamcompanion.station.fileRows
import com.eastmanlabs.hamcompanion.station.modeText
import com.eastmanlabs.hamcompanion.station.offsetInput
import com.eastmanlabs.hamcompanion.station.outputMhz

/** Channels read from a file; [leftOut] is reason to names. */
data class PresetImport(val channels: List<Channel>, val leftOut: Map<String, List<String>>) {
    /** "281 channels, 91 receive-only. Left out: 44 DMR, 1 NXDN (W0PE-N)." */
    val summary: String get() {
        val rx = channels.count { it.station.savedReceiveOnly }
        return "${channels.size} channel${if (channels.size == 1) "" else "s"}" + (if (rx > 0) ", $rx receive-only" else "") + "." +
            if (leftOut.isEmpty()) "" else leftOut.entries.joinToString(prefix = " Left out: ", postfix = ".") { (why, names) ->
                "${names.size} $why" + if (names.size <= 3) " (${names.joinToString()})" else ""
            }
    }
}

private val FM = setOf("FM", "ANALOG", "AUTO")
private val NARROW = setOf("NFM", "FMN", "NBFM")
private val RX_ONLY = Regex("""\b(receive|rx)[ -]?only\b""", RegexOption.IGNORE_CASE)
private val PLAIN_NUMBER = Regex("""(\d*\.?\d+)\s*(MHz|Hz)?""", RegexOption.IGNORE_CASE)
private val DCS = Regex("""(?:D|DCS|DPL|DTCS)[ -]?(\d{1,3})([NIR]?)""")
private val NO_TONE = setOf("", "0", "0.0", "NONE", "OFF", "NO", "-", "CSQ", "N/A")

/** Null when it can't be read, or is a reversed DCS code: a channel with the wrong tone would look fine and never work. */
private fun tone(text: String?): Tone? {
    val t = text.orEmpty().trim().uppercase().removePrefix("CTCSS").removePrefix("PL").removeSuffix("HZ").trim()
    if (t in NO_TONE) return Tone.None
    DCS.matchEntire(t)?.let { m -> return m.groupValues[1].toInt().takeIf { it in 1..777 && m.groupValues[2] !in setOf("I", "R") }?.let { Tone.Dcs(it) } }
    return t.toDoubleOrNull()?.takeIf { it in 60.0..260.0 }?.let { Tone.Ctcss(it) }
}

/** The UV-Pro app's file: hundredths of a hertz, or a DCS code number. */
private fun uvProTone(text: String?): Tone? {
    val n = text.orEmpty().trim().ifEmpty { "0" }.toIntOrNull() ?: return null
    return when (n) { 0 -> Tone.None; in 1..777 -> Tone.Dcs(n); in 6000..26000 -> Tone.Ctcss(n / 100.0); else -> null }
}

private fun tones(r: Row): Pair<Tone?, Tone?> {
    if (r.chirp) {
        val (up, down) = chirpTones(r)
        val polarity = r["dtcspolarity"].orEmpty().uppercase().padEnd(2, 'N')
        return up.takeUnless { it is Tone.Dcs && polarity[0] == 'R' } to down.takeUnless { it is Tone.Dcs && polarity[1] == 'R' }
    }
    if (r.has("txsubaudioctcssfreqdcsnumber")) return uvProTone(r["txsubaudioctcssfreqdcsnumber"]) to uvProTone(r["rxsubaudioctcssfreqdcsnumber"])
    // "88.5 / same" or "97.4 / 100.0" in one column: what you send, then what the repeater sends.
    val pair = r.get("toneupdown", "tones", "ctcdcsencode", *TONE_UP).orEmpty().takeUnless { it.equals("N/A", true) }.orEmpty().split('/', limit = 2)
    val up = tone(pair[0])
    val down = r.get("ctcdcsdecode", *TONE_DOWN) ?: pair.getOrNull(1)
    return up to if (down.equals("same", true) || down?.trim().equals("same", true)) up else tone(down)
}

/** Transmit frequency in MHz, or null when the row doesn't clearly give one: the channel is then receive-only. */
private fun transmitMhz(r: Row, out: Double): Double? {
    if (r["notes", "note", "comment", "comments"]?.let { RX_ONLY.containsMatchIn(it) } == true) return null
    if (r["forbidtx", "txdis0off1on"] == "1" || r["duplex"].equals("off", true)) return null
    r.get(*INPUT)?.let { text ->
        val n = PLAIN_NUMBER.matchEntire(text)?.groupValues?.get(1)?.toDoubleOrNull() ?: return null
        return (if (n > 1e6) n / 1e6 else n).takeIf { it in 28.0..1300.0 }
    }
    return r.offsetInput(out) ?: out.takeUnless { r.has(*INPUT) }
}

/**
 * Reads a channel list (CSV with any program's column names, CHIRP CSV, this app's own exports or JSON) as a preset.
 * Only what these radios can use is kept: FM and AM, 108 to 520 MHz. Throws with a message for the user when it can't.
 */
fun parsePresetFile(raw: String): PresetImport {
    val kept = mutableListOf<Channel>(); val leftOut = linkedMapOf<String, MutableList<String>>()
    fileRows(raw).forEach { r ->
        val name = r["channelname", "name", "title", "callsign", "call", "alias"].orEmpty().filter { it.code in 32..126 }.trim()
        val out = r.outputMhz()
        fun skip(why: String) { leftOut.getOrPut(why) { mutableListOf() } += name.ifEmpty { out?.toString() ?: "no name" } }
        if (out == null) return@forEach skip("without a frequency")
        val mode = (r["channeltype"] ?: r.modeText()).uppercase()
        val words = mode.split(Regex("[^A-Z0-9]+")).filter { it.isNotEmpty() }
        val am = "AM" in words || r["rxmodulation0fm1am"] == "1"
        if (!am && words.isNotEmpty() && words.none { it in FM || it in NARROW }) return@forEach skip(mode.take(12))
        if (out !in 108.0..520.0) return@forEach skip("outside 108-520 MHz")
        val (up, down) = tones(r)
        if (up == null || down == null) return@forEach skip("with a tone the app can't use")
        val tx = transmitMhz(r, out)
        val width = r["bandwidth", "width", "bandwidth1250025000"].orEmpty()
        val narrow = !am && (words.any { it in NARROW || it == "NARROW" } || width.startsWith("12") || width.startsWith("narrow", true))
        val notes = listOfNotNull(NOTE_NARROW.takeIf { narrow }, NOTE_KEPT_RX.takeIf { tx == null }).joinToString(" · ").ifEmpty { null }
        val s = savedStation("saved:${kept.size}", out, tx ?: out, up, down, if (am) "AM" else "FM", notes)
        kept += Channel(name.ifEmpty { defaultName(s) }, s)
    }
    val result = PresetImport(kept, leftOut)
    require(kept.isNotEmpty()) { "No channels these radios can use in this file." + result.summary.substringAfter("0 channels.") }
    return result
}
