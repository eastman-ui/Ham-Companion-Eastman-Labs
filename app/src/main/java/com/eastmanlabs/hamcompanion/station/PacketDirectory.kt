package com.eastmanlabs.hamcompanion.station

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.time.LocalDate
import java.util.Locale

/*
 * WW2BSA's Nationwide Amateur Radio AX.25 Packet Directory (a Google My Maps map, read as KML).
 * Folders are node software types. The Winlink folder (own layer), nodes marked OFF AIR and nodes with no
 * frequency are skipped; HF-only nodes are kept for reference (mode "HF"). Emails and phone numbers are dropped.
 */
const val PACKET_DIRECTORY_KML = "https://www.google.com/maps/d/kml?mid=1Fh1Ei9of2rGgB7OuBHjRAfW5LiNibYWR&forcekml=1"

private val SKIP_FOLDERS = listOf("winlink")
// HF: MHz with a decimal, kHz with a decimal, or whole kHz from 80 m up (so years like 1999 aren't read as 160 m).
private val HF_MHZ = Regex("""(?<![\d.])(\d{1,2}\.\d{1,4})(?![\d.])""")
private val HF_KHZ = Regex("""(?<![\d.])(\d{4,5}(?:\.\d{1,2})?)(?![\d.])""")
private fun hfFreqs(t: String): List<Double> =
    (HF_MHZ.findAll(t).mapNotNull { it.value.toDoubleOrNull() } +
        HF_KHZ.findAll(t).mapNotNull { m -> m.value.toDoubleOrNull()?.takeIf { it >= 3500 || '.' in m.value }?.div(1000) })
        .filter(::hamHf).map { Math.round(it * 1e6) / 1e6 }.distinct().toList()
private val CALL = Regex("""\b(?:[AKNW][A-Z]?|[A-Z]{2})\d[A-Z]{1,3}\b""")
private val FREQ = Regex("""(?<![\d.])(\d{2,3}\.\d{2,4})(?![\d.])""")
private val EMAIL = Regex("""[\w.+-]+@[\w-]+\.[\w.]+""")
private val PHONE = Regex("""\(?\b\d{3}\)?[ .-]\d{3}[.-]\d{4}\b""")
private fun vhf(m: Double) = m in 50.0..54.0 || m in 144.0..148.0 || m in 222.0..225.0 || m in 420.0..450.0

private fun clean(html: String) = android.text.Html.fromHtml(html, android.text.Html.FROM_HTML_MODE_LEGACY).toString()
    .replace(EMAIL, "").replace(PHONE, "").replace(Regex("""\s+"""), " ").trim()

fun parsePacketDirectory(input: InputStream, asOf: LocalDate): List<Station> {
    val p = Xml.newPullParser().apply { setInput(input, null) }
    val out = ArrayList<Station>(); val seen = HashSet<String>()
    var folder = ""; var depth = 0; var inPlacemark = false
    var name = ""; var desc = ""; var coords = ""; var tag = ""
    while (p.next() != XmlPullParser.END_DOCUMENT) when (p.eventType) {
        XmlPullParser.START_TAG -> { tag = p.name
            when (p.name) { "Folder" -> depth++; "Placemark" -> { inPlacemark = true; name = ""; desc = ""; coords = "" } } }
        XmlPullParser.TEXT, XmlPullParser.CDSECT -> when {
            tag == "name" && !inPlacemark && depth > 0 -> folder = p.text.trim()
            tag == "name" && inPlacemark -> name += p.text
            tag == "description" && inPlacemark -> desc += p.text
            tag == "coordinates" && inPlacemark -> coords += p.text
        }
        XmlPullParser.END_TAG -> { if (p.name == tag) tag = ""
            when (p.name) {
                "Folder" -> depth--
                "Placemark" -> { inPlacemark = false; placemark(folder, name.trim(), clean(desc), coords.trim(), asOf)?.let { if (seen.add(it.id)) out += it } }
            }
        }
    }
    return out
}

private fun placemark(folder: String, name: String, desc: String, coords: String, asOf: LocalDate): Station? {
    if (SKIP_FOLDERS.any { folder.lowercase().contains(it) } || name.startsWith("Info:") || "OFF AIR" in name.uppercase()) return null
    val (lon, lat) = coords.split(',').mapNotNull { it.trim().toDoubleOrNull() }.takeIf { it.size >= 2 } ?: return null
    val call = CALL.find(name.uppercase())?.value ?: CALL.find(desc.uppercase())?.value ?: return null
    val freqs = (FREQ.findAll(name) + FREQ.findAll(desc)).mapNotNull { it.value.toDoubleOrNull() }.filter(::vhf).distinct().toList()
    // Network 105 (ROBUST Packet net) entries often give no frequency: the net is named for 14.105 MHz.
    val net105 = "NETWORK105" in "$name $desc".uppercase().replace(" ", "")
    val hf = hfFreqs("$name $desc").ifEmpty { if (net105) listOf(14.105) else emptyList() }
    val f = freqs.firstOrNull() ?: hf.firstOrNull() ?: return null
    val vhfLabel = freqs.joinToString(", ") { String.format(Locale.US, "%.3f", it) }
    val hfLabel = hf.joinToString(", ") { it.toBigDecimal().stripTrailingZeros().toPlainString() }
    return Station(
        id = "ww2bsa:$call:${String.format(Locale.US, "%.4f", f)}", kind = StationKind.PacketBbs, callsign = call,
        outputMhz = f, inputMhz = f, txTone = Tone.None, rxTone = Tone.None, mode = if (freqs.isEmpty()) "HF" else "PACKET", lat = lat, lon = lon, city = null,
        notes = "$folder · Frequencies: " + (if (freqs.isEmpty()) "$hfLabel MHz (HF)" + (if (net105 && hfFreqs("$name $desc").isEmpty()) " · Network 105 default, check before calling" else "") else "$vhfLabel MHz" + (if (hf.isEmpty()) "" else " · HF: $hfLabel MHz")) +
            "\n${desc.take(400)}",
        source = "ww2bsa", asOf = asOf,
    )
}
