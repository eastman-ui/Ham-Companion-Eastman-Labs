package com.eastmanlabs.hamcompanion.station

import kotlin.math.abs

private val CTCSS_TONES = setOf("67.0", "69.3", "71.9", "74.4", "77.0", "79.7", "82.5", "85.4", "88.5", "91.5", "94.8", "97.4", "100.0", "103.5", "107.2",
    "110.9", "114.8", "118.8", "123.0", "127.3", "131.8", "136.5", "141.3", "146.2", "150.0", "151.4", "156.7", "159.8", "162.2", "165.5", "167.9", "171.3",
    "173.8", "177.3", "179.9", "183.5", "186.2", "189.9", "192.8", "196.6", "199.5", "203.5", "206.5", "210.7", "218.1", "225.7", "229.1", "233.6", "241.8", "250.3", "254.1")
private val BANDS = listOf(28.0..29.7, 50.0..54.0, 144.0..148.0, 219.0..225.0, 420.0..450.0, 462.5..467.75, 902.0..928.0, 1240.0..1300.0)
private val OFFSETS = listOf(0.1, 0.5, 0.6, 1.0, 1.6, 5.0, 12.0, 20.0, 25.0)

private val FREQ = Regex("""(?<![\d.])(\d{2,4}\.\d{2,5}|\d{2,4}\.\d(?=\s*MHz))(?![\d]|\.\d)""", RegexOption.IGNORE_CASE)
private val SIGNED = Regex("""(?<![\d.\w])([+-])\s?(\d{1,2}(?:\.\d{1,4})?)(?:\s*(MHz|kHz))?(?![\d.])""", RegexOption.IGNORE_CASE)
private val KHZ = Regex("""(?<![\d.\w])([+-])\s?(\d{3,4})\s*k(?:Hz)?\b""", RegexOption.IGNORE_CASE)
private val TONE = Regex("""(?<![\d.+-])(\d{2,3}\.\d)(?!\d)""")
private val TONE_WORD = Regex("""\b(?:PL|CTCSS|tone)\b\s*[:=]?\s*(\d{2,3})(?![\d.])""", RegexOption.IGNORE_CASE)
private val DCS_WORD = Regex("""\b(?:DCS|DPL|DTCS)\s*[:=]?\s*D?(\d{3})[NI]?\b""", RegexOption.IGNORE_CASE)
private val DOWN = Regex("""down\s?link|decode|\bTSQL?\b|\bRX\s*(?:tone|PL|CTCSS)|/\s*same""", RegexOption.IGNORE_CASE)
private val CALL = Regex("""\b(A[A-L]\d[A-Z]{1,3}|[KNW][A-Z]?\d[A-Z]{1,3}|W[A-Z]{3}\d{3,4})\b""")
// I and O are left out: they turn words like NOTES and WIDE into callsigns.
private val LOOKALIKE = mapOf('G' to '6', 'Q' to '0', 'l' to '1', 'Z' to '2', 'S' to '5', 'B' to '8')
private const val ALMOST_CALL = "(A[A-L]|[KNW][A-Z]?)([GQlZSB])([A-Z]{1,3})"
private val CALL_BEFORE = Regex("""(?<![A-Za-z0-9])$ALMOST_CALL[ ·•:-]{0,3}$""")
private val CALL_AFTER = Regex("""^[ ·•:-]{0,3}$ALMOST_CALL(?![A-Za-z0-9])""")
private val CC = Regex("""\b(?:CC|colou?r\s*code)(?:/NAC)?\s*[:=]?\s*(\d{1,2})\b""", RegexOption.IGNORE_CASE)
private val COORDS = Regex("""(?<![\d.])(-?\d{1,2}\.\d{3,})\s*°?\s*N?\s*[, ]\s*(-?\d{1,3}\.\d{3,})\s*°?\s*(W)?""")
private const val STATES = "Alabama|Alaska|Arizona|Arkansas|California|Colorado|Connecticut|Delaware|Florida|Georgia|Hawaii|Idaho|Illinois|Indiana|Iowa|Kansas|Kentucky|" +
    "Louisiana|Maine|Maryland|Massachusetts|Michigan|Minnesota|Mississippi|Missouri|Montana|Nebraska|Nevada|New Hampshire|New Jersey|New Mexico|New York|North Carolina|" +
    "North Dakota|Ohio|Oklahoma|Oregon|Pennsylvania|Rhode Island|South Carolina|South Dakota|Tennessee|Texas|Utah|Vermont|Virginia|Washington|West Virginia|Wisconsin|Wyoming|" +
    "A[KLRZ]|C[AOT]|D[CE]|FL|GA|HI|I[ADLN]|K[SY]|LA|M[ADEINOST]|N[CDEHJMVY]|O[HKR]|PA|RI|S[CD]|T[NX]|UT|V[AT]|W[AIVY]"
private val CITY = Regex("""((?:[A-Z][A-Za-z.'-]+ ){0,3}[A-Z][A-Za-z.'-]+),\s*($STATES)\b""")

/**
 * Pulls repeater details out of text read from a photo or screenshot. Only fields it is fairly sure of are filled;
 * the user checks them before saving. Null = no repeater frequency found.
 */
fun readRepeaterText(raw: String): RepeaterDraft? {
    // Text readers often return a comma or a space around the decimal point, and long dashes for minus.
    val text = raw.replace(Regex("[\u2010-\u2015\u2212]"), "-").replace(Regex("""(?<=\d)\s?[,·]\s?(?=\d{3}\b)"""), ".").replace(Regex("""(?<=\d{3})\. (?=\d{3}\b)"""), ".")
    val freqs = FREQ.findAll(text).filter { m -> m.groupValues[1].toDouble().let { f -> BANDS.any { f in it } } }.toList()
    if (freqs.isEmpty()) return null
    fun value(m: MatchResult) = m.groupValues[1].toDouble()
    fun labelled(words: String) = Regex("""\b(?:$words)\b[^\d\n]{0,25}\n?[^\d\n]{0,5}""", RegexOption.IGNORE_CASE).findAll(text)
        .firstNotNullOfOrNull { l -> freqs.firstOrNull { it.range.first in l.range.last..l.range.last + 1 } }
    val outMatch = labelled("output|receive|RX|downlink") ?: freqs.first()
    val out = value(outMatch)

    val signed = SIGNED.findAll(text).firstNotNullOfOrNull { m ->
        val v = m.groupValues[2].toDouble(); val sign = if (m.groupValues[1] == "-") -1 else 1
        v.takeIf { x -> OFFSETS.any { abs(it - x) < 0.0001 } }?.let { it * sign }
    } ?: KHZ.find(text)?.let { it.groupValues[2].toDouble() / 1000 * if (it.groupValues[1] == "-") -1 else 1 }
    val pair = (listOfNotNull(labelled("input|transmit|TX|uplink")) + freqs).map { value(it) - out }
        .firstOrNull { d -> OFFSETS.any { abs(it - abs(d)) < 0.0001 } }
    // "146.880-" or "146.88 (+)": direction only, usual amount for the band.
    val direction = Regex("""^\s?(?:MHz\s?)?\(?([+-])(?!\s?\d)""", RegexOption.IGNORE_CASE).find(text.substring(outMatch.range.last + 1))?.groupValues?.get(1)
    val usual = usualOffset(out)
    val offset = signed ?: pair ?: if (direction != null && usual != null) abs(usual) * (if (direction == "-") -1 else 1) else usual

    val tones = TONE.findAll(text).map { it.groupValues[1] }.filter { it in CTCSS_TONES }.toList()
        .ifEmpty { TONE_WORD.findAll(text).map { it.groupValues[1] }.mapNotNull { w -> CTCSS_TONES.firstOrNull { it.substringBefore('.') == w } }.toList() }
        .ifEmpty { DCS_WORD.findAll(text).map { "DCS ${it.groupValues[1]}" }.toList() }
    val tx = tones.firstOrNull().orEmpty()
    val rx = if (tx.isNotEmpty() && DOWN.containsMatchIn(text)) tones.getOrNull(1) ?: tx else ""

    val coords = COORDS.findAll(text).firstNotNullOfOrNull { m ->
        val la = m.groupValues[1].toDouble(); val lo = m.groupValues[2].toDouble().let { if (m.groupValues[3].isNotEmpty()) -abs(it) else it }
        (la to lo).takeIf { la in 15.0..72.0 && lo in -180.0..-60.0 }
    }
    val mode = modeOf(text) ?: "FM"
    val city = CITY.find(text)
    // "NIGBB 146.880": photos often turn the digit into a letter. Only trusted right next to the frequency.
    fun almostCall() = freqs.firstNotNullOfOrNull { CALL_BEFORE.find(text.substring(0, it.range.first)) ?: CALL_AFTER.find(text.substring(it.range.last + 1)) }
        ?.destructured?.let { (prefix, digit, suffix) -> "$prefix${LOOKALIKE[digit[0]]}$suffix" }
    return RepeaterDraft(
        callsign = CALL.find(text)?.value ?: almostCall().orEmpty(), output = trimMhz(out),
        offset = offset?.let { (if (it > 0) "+" else "") + trimMhz(it) }.orEmpty(), txTone = tx, rxTone = rx, mode = mode,
        colorCode = if (mode == "DMR") CC.find(text)?.groupValues?.get(1).orEmpty() else "",
        city = city?.let { "${it.groupValues[1]}, ${it.groupValues[2]}" }.orEmpty(),
        lat = coords?.first?.let(::trimMhz).orEmpty(), lon = coords?.second?.let(::trimMhz).orEmpty(),
    )
}
