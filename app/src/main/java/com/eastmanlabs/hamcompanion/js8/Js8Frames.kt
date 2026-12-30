/*
 * What JS8 frames say. The codes are from JS8Core (https://github.com/JS8Call-improved/JS8Core).
 * MIT License, Copyright (c) 2025 js8core contributors, 2018 Jordan Sherer, 2026 JS8Call (Official). See docs/third-party/JS8Core-MIT.txt.
 */
package com.eastmanlabs.hamcompanion.js8

import com.eastmanlabs.hamcompanion.sdr.bits

/** JS8's numbered word list, which most text is sent with. */
interface Js8Words {
    /** The word with that number, or null past the end. */
    fun word(number: Int): String?
    /** The number of the longest word that [text] begins with, or null. */
    fun longest(text: String): Int?
}

/** One frame in words. [text] is null when it needs the word list and there is none. [first] and [last] mark the ends of a message. */
data class Js8Part(val from: String? = null, val to: String? = null, val command: String? = null, val grid: String? = null, val text: String? = "",
    val first: Boolean = false, val last: Boolean = false)

private const val DIGITS = "0123456789"
private const val LETTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
private const val SIGNS = "$DIGITS$LETTERS /@"
/** Calls that stand for groups, numbered on from the last possible callsign. */
private const val CALLS = 37 * 36 * 10 * 27 * 27 * 27
private val GROUPS = ("<....> @ALLCALL @JS8NET @DX/NA @DX/SA @DX/EU @DX/AS @DX/AF @DX/OC @DX/AN @REGION/1 @REGION/2 @REGION/3 " +
    "@GROUP/0 @GROUP/1 @GROUP/2 @GROUP/3 @GROUP/4 @GROUP/5 @GROUP/6 @GROUP/7 @GROUP/8 @GROUP/9 @COMMAND @CONTROL @NET @NTS " +
    "@RESERVE/0 @RESERVE/1 @RESERVE/2 @RESERVE/3 @RESERVE/4 @APRSIS @RAGCHEW @JS8 @EMCOMM @ARES @MARS @AMRRON @RACES @RAYNET @RADAR @SKYWARN " +
    "@CQ @HB @QSO @QSOPARTY @CONTEST @FIELDDAY @SOTA @IOTA @POTA @QRP @QRO").split(' ')
/** By number; the last means plain text follows. */
private val COMMANDS = ("SNR?,DIT DIT,NACK,HEARING?,GRID?,>,STATUS?,STATUS,HEARING,MSG,MSG TO:,QUERY,QUERY MSGS,QUERY CALL,ACK,GRID,INFO?,INFO,FB,HW CPY?,SK,RR,QSL?,QSL,CMD," +
    "SNR,NO,YES,73,HEARTBEAT SNR,AGN?,").split(',')
private const val SNR = 25
private const val HEARTBEAT_SNR = 29
private val CQS = listOf("CQ CQ CQ", "CQ DX", "CQ QRP", "CQ CONTEST", "CQ FIELD", "CQ FD", "CQ CQ", "CQ")
/** Commands whose text ends in three characters that check it. */
private val CHECKED = setOf(">", "MSG", "MSG TO:", "QUERY", "QUERY MSGS", "QUERY CALL", "CMD")
private const val NO_GRID = 32_767
private const val GRIDS = 180 * 180
/** Commands from a station with a long callsign take the place of its grid, from here up. */
private const val COMMAND_FROM = GRIDS + 10
/** Short codes for common letters, for text the word list packs badly. */
private val SHORT = (" 01,E100,T1101,A0011,O11111,I11100,N10111,S10100,H00011,R00000,D111011,L110011,C110001,U101101,M101011,W001011,F001001,G000101,Y000011,P1111011," +
    "B1111001,.1110100,V1100101,K1100100,-1100001,+1100000,?1011001,!1011000,\"1010101,X1010100,00010101,J0010100,10010001,Q0010000,20001001,Z0001000," +
    "30000101,50000100,411110101,911110100,811110001,611110000,711101011,/11101010").split(',').associate { it.drop(1) to it[0] }

/** Reads a frame's 75 bits; null for what no program sends. */
fun js8Part(f: BooleanArray, words: Js8Words?): Js8Part? {
    require(f.size == FRAME)
    val first = f[74]; val last = f[73]
    fun text(from: Int, packed: Boolean): Js8Part {
        // Filled up with a 0 and then 1s.
        val end = (71 downTo from).firstOrNull { !f[it] } ?: return Js8Part(first = first, last = last)
        return Js8Part(text = if (packed) words?.let { unpack(f, from, end, it) } else spell(f, from, end), first = first, last = last)
    }
    if (f[72]) return text(0, true)
    if (f[0]) return text(2, f[1])
    return when (bits(f, 0, 3).toInt()) {
        3 -> {
            val from = call(bits(f, 3, 28).toInt(), f[64]) ?: return null; val to = call(bits(f, 31, 28).toInt(), f[65]) ?: return null
            val c = bits(f, 59, 5).toInt(); val n = bits(f, 66, 6).toInt()
            Js8Part(from, to, COMMANDS[c].ifEmpty { null }, text = if (n == 0) "" else report(n - 31), first = first, last = last)
        }
        0 -> {
            val from = longCall(bits(f, 3, 50)) ?: return null; val n = bits(f, 53, 16).toInt()
            Js8Part(from, if (f[53]) "@ALLCALL" else "@HB", if (f[53]) CQS[bits(f, 69, 3).toInt()] else "HEARTBEAT", grid(n and NO_GRID), first = first, last = last)
        }
        1, 2 -> {
            val who = longCall(bits(f, 3, 50)) ?: return null; val n = bits(f, 53, 16).toInt()
            if (n < COMMAND_FROM || n >= NO_GRID) Js8Part(who, grid = grid(n), first = first, last = last)
            else {
                // Sent in two frames: who from, then who to and what.
                val b = n - COMMAND_FROM; val c = when (b) { in 0..31 -> b; in 128..191 -> SNR; in 192..255 -> HEARTBEAT_SNR; else -> return null }
                Js8Part(to = who, command = COMMANDS[c].ifEmpty { null }, text = if (b < 128) "" else report(b % 64 - 31), first = first, last = last)
            }
        }
        else -> null
    }
}

private fun report(db: Int) = (if (db < 0) "-" else "+") + Math.abs(db).toString().padStart(2, '0')

private fun grid(n: Int): String? {
    if (n >= GRIDS) return null
    val east = 179 - n / 180; val north = n % 180
    return "${LETTERS[east / 10]}${LETTERS[north / 10]}${east % 10}${north % 10}"
}
private fun gridNumber(g: String?): Int =
    if (g == null || !g.matches(Regex("[A-R]{2}\\d\\d.*"))) NO_GRID else (179 - 10 * (g[0] - 'A') - (g[2] - '0')) * 180 + 10 * (g[1] - 'A') + (g[3] - '0')

private fun call(n: Int, portable: Boolean): String? {
    if (n > CALLS) return GROUPS.getOrNull(n - CALLS - 1)
    var v = n; val t = CharArray(6)
    for (i in 5 downTo 3) { t[i] = "$LETTERS "[v % 27]; v /= 27 }
    t[2] = DIGITS[v % 10]; v /= 10; t[1] = SIGNS[v % 36]; v /= 36; t[0] = SIGNS.getOrNull(v) ?: return null
    val s = String(t)
    val c = when {
        s.startsWith("3D0") -> "3DA0" + s.drop(3).trim()
        s[0] == 'Q' && s[1] in LETTERS -> "3X" + s.drop(1).trim()
        else -> s.trim()
    }
    return c.takeIf { it.length >= 3 && ' ' !in it }?.let { if (portable) "$it/P" else it }
}

/** Null for a callsign too long or unusual for this. */
private fun callNumber(call: String): Int? {
    GROUPS.indexOf(call).let { if (it >= 0) return CALLS + 1 + it }
    val c = call.removeSuffix("/P").let { if (it.startsWith("3DA0")) "3D0" + it.drop(4) else if (it.length > 2 && it.startsWith("3X") && it[2] in LETTERS) "Q" + it.drop(2) else it }
    val t = listOf(c, " $c").map { it.padEnd(6) }.firstOrNull { it.matches(Regex("[A-Z0-9 ][A-Z0-9][0-9][A-Z]{0,3} *")) && it.length == 6 } ?: return null
    var v = SIGNS.indexOf(t[0]); v = 36 * v + SIGNS.indexOf(t[1]); v = 10 * v + SIGNS.indexOf(t[2])
    for (i in 3..5) v = 27 * v + "$LETTERS ".indexOf(t[i])
    return v
}

private fun longCall(n: Long): String? {
    var v = n; val t = CharArray(11)
    for (i in 10 downTo 0) if (i == 3 || i == 7) { t[i] = if (v % 2 == 1L) '/' else ' '; v /= 2 } else { val by = if (i == 0) 39 else 38; t[i] = SIGNS[(v % by).toInt()]; v /= by }
    return String(t).filter { it != ' ' }.takeIf { v == 0L && it.length >= 3 }
}
private fun longCallNumber(call: String): Long {
    var c = call.filter { it in SIGNS }
    if (c.length > 3 && c[3] != '/') c = c.take(3) + " " + c.drop(3)
    if (c.length > 7 && c[7] != '/') c = c.take(7) + " " + c.drop(7)
    c = c.padEnd(11); var v = 0L
    for (i in 0..10) v = if (i == 3 || i == 7) 2 * v + (if (c[i] == '/') 1 else 0) else (if (i == 0) 39 else 38) * v + SIGNS.indexOf(c[i])
    return v
}

private fun spell(f: BooleanArray, from: Int, end: Int): String {
    val out = StringBuilder(); val code = StringBuilder()
    for (i in from until end) { code.append(if (f[i]) '1' else '0'); SHORT[code.toString()]?.let { out.append(it); code.clear() } }
    return out.toString()
}

/** Numbers of the word list in groups of four bits: 7 and up means more follow, below ends a word, with one more bit for a space after it. */
private fun unpack(f: BooleanArray, from: Int, end: Int, words: Js8Words): String {
    val out = StringBuilder(); var i = from; var high = 0L; var base = 0L; var span = 7L
    while (i + 4 <= end) {
        val v = bits(f, i, 4); i += 4
        if (v >= 7) { high = high * 9 + v - 7; base += span; span *= 9; if (span > 1_000_000_000) break; continue }
        out.append(words.word((high * 7 + v + base).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()) ?: break)
        if (i < end && f[i]) out.append(' ')
        i++; high = 0; base = 0; span = 7
    }
    return out.toString()
}

private fun MutableList<Boolean>.put(v: Long, n: Int) { for (i in n - 1 downTo 0) add(v shr i and 1 == 1L) }

private fun wordBits(number: Int, space: Boolean): List<Boolean> {
    val out = ArrayList<Boolean>(); val groups = ArrayList<Int>(); var rest = number / 7
    while (rest > 0) { rest--; groups += rest % 9 + 7; rest /= 9 }
    for (g in groups.reversed()) out.put(g.toLong(), 4)
    out.put(number % 7 * 2L + if (space) 1 else 0, 5)
    return out
}

/** As much of [text] as fits in one frame, and how many characters that was. */
private fun packed(text: String, start: List<Boolean>, words: Js8Words): Pair<List<Boolean>, Int> {
    val out = ArrayList(start); var at = 0
    while (at < text.length) {
        val end = text.indexOf(' ', at).let { if (it < 0) text.length else it }
        val number = words.longest(if (end == at) " " else text.substring(at, end)) ?: break; val size = words.word(number)!!.length
        val space = end > at && at + size == end && end < text.length
        val b = wordBits(number, space); if (out.size + b.size >= 72) break
        out += b; at += size + if (space) 1 else 0
    }
    return out to at
}
private fun spelled(text: String): Pair<List<Boolean>, Int> {
    val out = arrayListOf(true, false); var at = 0; val codes = SHORT.entries.associate { it.value to it.key }
    for (c in text) { val code = codes[c] ?: break; if (out.size + code.length >= 72) break; code.forEach { out += it == '1' }; at++ }
    return out to at
}

/** The checksum JS8 adds to messages that others store or pass on. */
internal fun js8Check(text: String): String {
    var r = 0
    for (c in text) { r = r xor (c.code and 255); repeat(8) { r = if (r and 1 == 1) (r shr 1) xor 0x8408 else r shr 1 } }
    val s = "$DIGITS$LETTERS+-./?"
    return "${s[r / 1681]}${s[r / 41 % 41]}${s[r % 41]}"
}

/** Whether a callsign can be sent the short way. */
internal fun js8Short(call: String) = callNumber(call) != null

/**
 * The frames that send a message from [me]: a CQ or HEARTBEAT to everyone, a [command] to somebody, or plain [text].
 * Empty when it has characters JS8 can't send.
 */
fun js8Message(me: String, myGrid: String?, to: String?, command: String?, text: String, speed: Js8Speed, words: Js8Words?): List<BooleanArray> {
    val frames = ArrayList<BooleanArray>()
    fun add(b: List<Boolean>, data: Boolean = false) { frames += BooleanArray(FRAME).also { f -> b.forEachIndexed { i, v -> f[i] = v }; f[72] = data } }
    fun long(kind: Int, call: String, n: Int, low: Int = 0) = add(ArrayList<Boolean>().apply { put(kind.toLong(), 3); put(longCallNumber(call), 50); put(n.toLong(), 16); put(low.toLong(), 3) })
    var rest = text.uppercase().trim()
    if (to == null && command != null) {
        val cq = CQS.indexOf(command); require(cq >= 0 || command == "HEARTBEAT")
        long(0, me, gridNumber(myGrid) or if (cq >= 0) 0x8000 else 0, maxOf(0, cq)); rest = ""
    } else if (to != null) {
        val c = if (command == null) COMMANDS.size - 1 else COMMANDS.indexOf(command); require(c in COMMANDS.indices)
        val db = if (c == SNR || c == HEARTBEAT_SNR) rest.toIntOrNull() else null; val n = if (db == null) 0 else db.coerceIn(-30, 31) + 31
        if (db != null) rest = ""
        if (js8Short(me) && js8Short(to)) add(ArrayList<Boolean>().apply {
            put(3, 3); put(callNumber(me)!!.toLong(), 28); put(callNumber(to)!!.toLong(), 28); put(c.toLong(), 5)
            add(me.endsWith("/P")); add(to.endsWith("/P") && to !in GROUPS); put(n.toLong(), 6)
        }) else {
            long(1, me, gridNumber(myGrid)); long(2, to, COMMAND_FROM + when (c) { SNR -> 128 + n; HEARTBEAT_SNR -> 192 + n; else -> c })
        }
        if (rest.isNotEmpty() && command in CHECKED && !(to == "@APRSIS" && command!!.startsWith("MSG"))) rest += " " + js8Check(rest)
    } else rest = "$me: $rest"
    while (rest.isNotEmpty()) {
        // Only Normal says which way a frame is packed; the others always use the word list.
        val a = words?.let { packed(rest, if (speed == Js8Speed.Normal) listOf(true, true) else emptyList(), it) }; val b = if (speed == Js8Speed.Normal) spelled(rest) else null
        val (bits, n) = listOfNotNull(a, b).maxByOrNull { it.second }?.takeIf { it.second > 0 } ?: return emptyList()
        add(bits + false + List(71 - bits.size) { true }, speed != Js8Speed.Normal); rest = rest.drop(n)
    }
    if (frames.isEmpty()) return frames
    frames.first()[74] = true; frames.last()[73] = true
    return frames
}

/** A message put together from its frames. [whole] once its last frame came. */
data class Js8Text(val from: String?, val to: String?, val command: String?, val grid: String?, val text: String, val speed: Js8Speed, val hz: Float, val db: Int, val at: Long,
    val whole: Boolean, /** Null when it carries no check. */ val checked: Boolean? = null)

/** Puts frames together into messages: those that follow each other on the same frequency belong together. */
class Js8Talk(private val words: Js8Words?) {
    var messages: List<Js8Text> = emptyList(); private set

    fun clear() { messages = emptyList() }
    /** Shows a message of our own among the others. */
    fun sent(m: Js8Text) { messages = (listOf(m) + messages).take(200) }

    /** Adds what the turn beginning [at] brought. */
    fun add(heard: List<Js8Heard>, at: Long) {
        for (h in heard) {
            val p = js8Part(h.frame, words) ?: continue; val said = p.text ?: "…"
            val i = if (p.first) -1 else messages.indexOfFirst { !it.whole && it.speed == h.speed && Math.abs(it.hz - h.hz) < maxOf(4f, h.speed.spacing) && at - it.at in 1..h.speed.seconds * 2_500L }
            val m = if (i < 0) Js8Text(p.from, p.to, p.command, p.grid, said, h.speed, h.hz, h.db, at, p.last)
            else messages[i].let { it.copy(from = it.from ?: p.from, to = it.to ?: p.to, command = it.command ?: p.command, grid = it.grid ?: p.grid, text = it.text + said, hz = h.hz, db = maxOf(it.db, h.db), at = at, whole = p.last) }
            messages = (listOf(if (m.whole) finished(m) else m) + messages.filterIndexed { k, _ -> k != i }).take(200)
        }
    }

    private fun finished(m: Js8Text): Js8Text {
        if (m.command == null && m.to == null && m.from == null) Regex("^([A-Z0-9/]{3,11}): ?").find(m.text)?.let { return m.copy(from = it.groupValues[1], text = m.text.drop(it.value.length)) }
        if (m.command !in CHECKED || m.text.length < 5 || m.text[m.text.length - 4] != ' ' || (m.to == "@APRSIS" && m.command!!.startsWith("MSG"))) return m
        return m.copy(text = m.text.dropLast(4), checked = js8Check(m.text.dropLast(4)) == m.text.takeLast(3))
    }
}
