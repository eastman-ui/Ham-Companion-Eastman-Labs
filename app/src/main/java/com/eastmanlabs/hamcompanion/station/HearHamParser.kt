package com.eastmanlabs.hamcompanion.station

import android.util.JsonReader
import android.util.JsonToken
import java.io.InputStream
import java.time.LocalDate

private val CTCSS = Regex("""(?<![\d.])(\d{2,3}\.\d{1,2})(?![\d.])""")
private val WHOLE = Regex("""^(?:PL\s*)?(\d{2,3})$""", RegexOption.IGNORE_CASE)
private val DCS = Regex("""^(?:DCS|DPL|D)\s*0*(\d{1,3})[NI]?$""", RegexOption.IGNORE_CASE)

/** HearHam tone fields are free text ("103.5", "123", "CC1-131.8", "DCS432", "NAC117/100.0", "0"). First 60–260 Hz decimal wins, then a bare whole number, then DCS. */
internal fun parseTone(raw: String?): Tone {
    val s = raw?.trim().orEmpty()
    CTCSS.findAll(s).map { it.value.toDouble() }.firstOrNull { it in 60.0..260.0 }?.let { return Tone.Ctcss(it) }
    WHOLE.find(s)?.groupValues?.get(1)?.toDouble()?.takeIf { it in 60.0..260.0 }?.let { return Tone.Ctcss(it) }
    DCS.find(s)?.let { return Tone.Dcs(it.groupValues[1].toInt()) }
    return Tone.None
}

/** "YSF/FM", "D-STAR/FM", "NFM" → FM (analog usable); then DMR, which has talkgroups to show; otherwise the first mode, uppercased. */
private fun normalizeMode(raw: String?, modes: Set<VoiceMode>): String = when {
    VoiceMode.Fm in modes -> "FM"
    VoiceMode.Dmr in modes -> "DMR"
    modes.isNotEmpty() -> modes.first().stored
    else -> raw?.uppercase()?.split('/')?.map { it.trim() }?.firstOrNull { it.isNotEmpty() } ?: "FM"
}

private fun JsonReader.stringOrNull(): String? = when (peek()) {
    JsonToken.NULL -> { nextNull(); null }
    JsonToken.STRING, JsonToken.NUMBER -> nextString()
    else -> { skipValue(); null }
}

/** HearHam's /api/repeaters/v1 array, with made-up locations cleared ([clearPlaceholderSpots]). */
fun parseHearHam(input: InputStream, asOf: LocalDate): List<Station> = clearPlaceholderSpots(readHearHam(input, asOf))

/** Streams the array as published; skips off-air rows and rows without coordinates. */
internal fun readHearHam(input: InputStream, asOf: LocalDate): List<Station> {
    val out = ArrayList<Station>()
    JsonReader(input.reader()).use { r ->
        r.beginArray()
        while (r.hasNext()) {
            val f = HashMap<String, String?>()
            r.beginObject()
            while (r.hasNext()) f[r.nextName()] = r.stringOrNull()
            r.endObject()
            val lat = f["latitude"]?.toDoubleOrNull() ?: continue
            val lon = f["longitude"]?.toDoubleOrNull() ?: continue
            val hz = f["frequency"]?.toLongOrNull() ?: continue
            if (f["operational"] != "1" || (lat == 0.0 && lon == 0.0)) continue
            val offset = f["offset"]?.toLongOrNull() ?: 0L
            val out_ = hz / 1e6
            val narrow = f["mode"]?.trim().equals("NFM", ignoreCase = true)
            val modes = VoiceMode.inText(f["mode"])
            val mode = normalizeMode(f["mode"], modes)
            val dmr = mode == "DMR"
            val notes = listOfNotNull(
                digitalLine(modes, f["encode"], f["description"]).takeIf { modes != setOf(VoiceMode.Dmr) }, // plain DMR has its own card
                // RadioID / BrandMeister repeater number and HearHam's color code, for the talkgroup lookup (see Dmr.kt).
                if (dmr) listOfNotNull(f["internet_node"]?.trim()?.takeIf { it.all(Char::isDigit) && it.isNotEmpty() }?.let { "RadioID $it" },
                    f["encode"]?.trim()?.uppercase()?.takeIf { Regex("CC\\d{1,2}").matches(it) }).joinToString(" · ").ifEmpty { null } else null,
                "Narrow FM".takeIf { narrow },
                f["restriction"]?.trim()?.takeIf { it.isNotEmpty() },
                f["description"]?.trim()?.takeIf { it.isNotEmpty() },
            ).joinToString("\n").ifEmpty { null }
            out += Station(
                id = "hearham:${f["id"]}",
                kind = if (dmr) StationKind.Dmr else if (out_ in 462.5..467.75) StationKind.Gmrs else StationKind.Repeater,
                callsign = f["callsign"]?.trim()?.uppercase()?.ifEmpty { null },
                outputMhz = out_, inputMhz = (hz + offset) / 1e6,
                txTone = parseTone(f["encode"]), rxTone = parseTone(f["decode"]),
                mode = mode, lat = lat, lon = lon,
                city = f["city"]?.trim()?.ifEmpty { null }, notes = notes,
                source = "hearham", asOf = asOf,
            )
        }
        r.endArray()
    }
    return out
}
