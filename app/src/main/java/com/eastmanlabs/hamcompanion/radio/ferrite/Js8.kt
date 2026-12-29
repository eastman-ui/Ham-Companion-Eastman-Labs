package com.eastmanlabs.hamcompanion.radio.ferrite

/** One decoded JS8 line from the radio's screen readback. [index] is the row the radio answers. */
data class Js8Heard(val index: Int, val snrDb: Int, val audioHz: Int, val text: String)

/** What the RT-950 is showing, read over Bluetooth. */
data class Js8Snapshot(
    val screenId: String,
    val screen: String,
    val title: String,
    val onJs8: Boolean,
    val stage: String,
    val slotMs: Int,
    val txText: String,
    val heard: List<Js8Heard>,
    /** Dial in Hz, from the rad950 line. 0 if the radio did not report it. */
    val dialHz: Long = 0,
    val utcReady: Boolean = false,
    val clock: String = "",
) {
    /** Hiram Hub, where key 4 opens JS8Call. */
    val onHub: Boolean get() = title.contains("HUB", ignoreCase = true) || screen.contains("Hub", ignoreCase = true)

    /** A Hiram screen. Stock Ferrite screens are left alone so the app does not press keys on them. */
    val hiram: Boolean get() = onJs8 || onHub ||
        screenId.startsWith("rad950") || screenId.contains("hiram", ignoreCase = true) ||
        listOf(title, screen).any { n -> HIRAM_NAMES.any { n.contains(it, ignoreCase = true) } }
}

private val HIRAM_NAMES = listOf("JS8", "FT8", "WSPR", "RAD950", "HIRAM", "HUB")

/** One JS8 free-text slot: up to 13 of A–Z, digits, space, and + - . / ? */
fun js8Text(raw: String): String =
    raw.uppercase().filter { it in JS8_CHARS }.take(JS8_TEXT_MAX).trim()

/** Phone draft, up to 36 characters, split into the radio's 13-character slots. */
fun js8Draft(raw: String): String =
    raw.uppercase().filter { it in JS8_CHARS }.take(JS8_DRAFT_MAX)

fun js8Chunks(raw: String): List<String> {
    val text = js8Draft(raw).trim()
    if (text.isEmpty()) return emptyList()
    val out = ArrayList<String>()
    var rest = text
    while (rest.isNotEmpty()) {
        if (rest.length <= JS8_TEXT_MAX) { out += rest; break }
        val window = rest.take(JS8_TEXT_MAX + 1)
        val cut = window.lastIndexOf(' ').takeIf { it > 0 } ?: JS8_TEXT_MAX
        out += rest.take(cut).trim()
        rest = rest.drop(cut).trim()
    }
    return out.filter { it.isNotEmpty() }
}

const val JS8_TEXT_MAX = 13
const val JS8_DRAFT_MAX = 36
private const val JS8_CHARS = " 0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ+-./?"

/** JS8 dials in Hiram's band-jump order. TX is allowed on 17m–10m and 6m/2m/70cm. */
val JS8_BANDS = listOf(
    Js8Band(0, "10m", 28_078_000, true),
    Js8Band(1, "12m", 24_922_000, true),
    Js8Band(2, "15m", 21_078_000, true),
    Js8Band(3, "17m", 18_104_000, true),
    Js8Band(4, "20m", 14_078_000, false),
    Js8Band(5, "30m", 10_130_000, false),
    Js8Band(6, "40m", 7_078_000, false),
    Js8Band(7, "60m", 5_357_000, false),
    Js8Band(8, "80m", 3_578_000, false),
    Js8Band(9, "160m", 1_842_000, false),
    Js8Band(10, "6m", 50_318_000, true),
    Js8Band(11, "2m", 144_178_000, true),
    Js8Band(12, "70cm", 432_178_000, true),
)

data class Js8Band(val index: Int, val name: String, val hz: Long, val tx: Boolean)

fun js8BandFor(dialHz: Long): Js8Band? = JS8_BANDS.minByOrNull { kotlin.math.abs(it.hz - dialHz) }?.takeIf { kotlin.math.abs(it.hz - dialHz) < 2_000 }

/** Band in meters, plus the dial, for the JS8 card. */
fun js8BandLabel(dialHz: Long): String {
    val band = js8BandFor(dialHz)
    val mhz = if (dialHz > 0) "%.3f MHz".format(java.util.Locale.US, dialHz / 1e6) else null
    return when {
        band != null && mhz != null -> "${band.name} · $mhz"
        mhz != null -> mhz
        else -> "Band not reported"
    }
}

private val ROW = Regex("""ft8_row\s+(\d+)\s+(-?\d+)dB\s+(\d+)Hz\s+"([^"]*)"""")
private val TITLE = Regex("""title="([^"]*)"""")
private val SCREEN = Regex("""^screen\s+(\S+)\s+"([^"]*)"""")
private val JS8_NAME = Regex("""\bJS8\b""")

/** Reads the Hiram UI text: screen title, the ft8 status line, and each ft8_row. */
fun parseJs8Ui(text: String): Js8Snapshot {
    var screenId = ""
    var screen = ""
    var title = ""
    var stage = ""
    var slotMs = 0
    var tx = ""
    var dialHz = 0L
    var utcReady = false
    var clock = ""
    val heard = ArrayList<Js8Heard>()
    for (line in text.lineSequence()) {
        val t = line.trim()
        SCREEN.find(t)?.let { screenId = it.groupValues[1]; screen = it.groupValues[2] }
        TITLE.find(t)?.let { title = it.groupValues[1] }
        if (t.startsWith("rad950 ")) {
            dialHz = field(t, "dial").toLongOrNull()?.times(10) ?: dialHz
            utcReady = field(t, "utc") == "1"
            clock = field(t, "clk")
        }
        if (t.startsWith("ft8 ")) {
            stage = field(t, "stage")
            slotMs = field(t, "slot_ms").toIntOrNull() ?: 0
            tx = quoted(t, "txmsg")
        }
        ROW.find(t)?.let {
            heard += Js8Heard(it.groupValues[1].toInt(), it.groupValues[2].toInt(), it.groupValues[3].toInt(), it.groupValues[4])
        }
    }
    val label = "$title $screen"
    return Js8Snapshot(screenId, screen, title.ifEmpty { screen }, JS8_NAME.containsMatchIn(label), stage, slotMs, tx, heard, dialHz, utcReady, clock)
}

private fun field(line: String, key: String): String {
    val at = line.indexOf("$key=")
    if (at < 0) return ""
    return line.substring(at + key.length + 1).takeWhile { it != ' ' }
}

private fun quoted(line: String, key: String): String {
    val at = line.indexOf("$key=\"")
    if (at < 0) return ""
    return line.substring(at + key.length + 2).substringBefore('"')
}
