package com.eastmanlabs.hamcompanion.station

/** What a repeater can carry. [stored] is its name in [Station.mode]. */
enum class VoiceMode(val label: String, val stored: String, private val found: String) {
    Fm("FM", "FM", """(?<![A-Z])N?FM"""),
    Fusion("Fusion", "YSF", "YSF|C4FM|FUSION"),
    DStar("D-STAR", "D-STAR", "D-?STAR"),
    P25("P25", "P25", "P-?25"),
    Nxdn("NXDN", "NXDN", "NXDN"),
    M17("M17", "M17", "M17"),
    Dmr("DMR", "DMR", "DMR");

    private val regex = Regex(found)

    companion object {
        /** The modes named in a directory's mode text, such as "YSF/FM" or "P25YSFD-STARNXDNDMR/FM". */
        fun inText(raw: String?): Set<VoiceMode> = raw?.uppercase().orEmpty().let { s -> entries.filterTo(LinkedHashSet()) { it.regex.containsMatchIn(s) } }
    }
}

private const val LINE = "Digital modes: "
private val NAC = Regex("""\bNAC\s*([0-9A-F]{3})\b""")
private val RAN = Regex("""\bRAN\s*(\d{1,2})\b""")
private val CAN = Regex("""\bCAN\s*(\d{1,2})\b""")
private val CC = Regex("""\bCC\s*(\d{1,2})\b""")
private val MODULE = Regex("""(?:^|/)\s*([A-E])\s*(?=/|$)""")
private val REFLECTOR = Regex("""\b((?:REF|XRF)\d{3}|XLX[0-9A-Z]{3})(?: ?([A-Z])\b)?""")

/**
 * The first line of a repeater's notes: its digital modes and the codes to reach them, or null for analog only.
 * [codes] is HearHam's tone field, which also holds them ("67.0/CC9/RAN1/NAC293/C/CAN0").
 */
internal fun digitalLine(modes: Set<VoiceMode>, codes: String?, description: String?): String? {
    val c = codes?.uppercase().orEmpty()
    fun code(re: Regex) = re.find(c)?.groupValues?.get(1)
    return (modes - VoiceMode.Fm).takeIf { it.isNotEmpty() }?.joinToString(" · ", LINE) { m ->
        listOfNotNull(m.label, when (m) {
            VoiceMode.P25 -> code(NAC)?.let { "NAC $it" }
            VoiceMode.Nxdn -> code(RAN)?.let { "RAN $it" }
            VoiceMode.M17 -> code(CAN)?.let { "CAN $it" }
            VoiceMode.Dmr -> code(CC)?.let { "CC $it" }
            VoiceMode.DStar -> listOfNotNull(code(MODULE)?.let { "module $it" }, REFLECTOR.find(description?.uppercase().orEmpty())?.let { (listOf("linked to") + it.groupValues.drop(1).filter(String::isNotEmpty)).joinToString(" ") })
                .joinToString(", ").ifEmpty { null }
            else -> null
        }).joinToString(" ")
    }
}

/** Its digital modes with their codes, such as "Fusion · P25 NAC 293"; null when there is nothing to add to the mode. */
val Station.digitalText: String? get() = notes?.lineSequence()?.firstOrNull()?.takeIf { it.startsWith(LINE) }?.removePrefix(LINE)

/** The part of [digitalText] that says more than the mode names: "P25 NAC 293"; null without any codes. */
val Station.digitalCodes: String? get() = digitalText?.split(" · ")?.filter { t -> VoiceMode.entries.none { it.label == t } }?.joinToString(" · ")?.ifEmpty { null }

/** Notes without the line [digitalText] shows. */
val Station.plainNotes: String? get() = if (digitalText == null) notes else notes!!.substringAfter('\n', "").ifEmpty { null }

/** Every mode this repeater carries; empty when it isn't one of these (packet, TV). */
val Station.voiceModes: Set<VoiceMode> get() = digitalText?.let { t -> VoiceMode.inText(t) + VoiceMode.entries.filter { it == VoiceMode.Fm && mode == "FM" } }
    ?: VoiceMode.entries.filterTo(LinkedHashSet()) { it.stored == mode }

/** "FM + Fusion", "D-STAR", or whatever the directory calls it. */
fun modeLabel(s: Station): String = s.voiceModes.sortedBy { it.ordinal }.joinToString(" + ") { it.label }.ifEmpty { s.mode }
