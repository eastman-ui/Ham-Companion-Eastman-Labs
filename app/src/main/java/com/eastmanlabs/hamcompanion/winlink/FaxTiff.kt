package com.eastmanlabs.hamcompanion.winlink

/** A black and white picture. [dark] has one entry per pixel, row by row. */
class FaxPicture(val width: Int, val height: Int, val dark: BooleanArray) {
    /** Turned a quarter to the right ([clockwise]) or to the left. */
    fun turned(clockwise: Boolean): FaxPicture {
        val out = BooleanArray(dark.size)
        for (y in 0 until height) for (x in 0 until width) if (dark[y * width + x])
            out[if (clockwise) x * height + (height - 1 - y) else (width - 1 - x) * height + y] = true
        return FaxPicture(height, width, out)
    }
}

private const val MAX_PIXELS = 12_000_000

/**
 * Reads the fax pictures NOAA makes its charts in, which Android can't open: TIFF files with one strip, packed as
 * fax group 4 (ITU-T T.6) or one-dimensional group 3 (T.4). Null when [data] is anything else or is damaged.
 */
fun faxPicture(data: ByteArray): FaxPicture? = runCatching { readTiff(data) }.getOrNull()

private fun readTiff(d: ByteArray): FaxPicture? {
    val little = when { d[0] == 'I'.code.toByte() && d[1] == d[0] -> true; d[0] == 'M'.code.toByte() && d[1] == d[0] -> false; else -> return null }
    fun b(at: Int) = d[at].toInt() and 0xFF
    fun u16(at: Int) = if (little) b(at) or (b(at + 1) shl 8) else (b(at) shl 8) or b(at + 1)
    fun u32(at: Int) = if (little) u16(at) or (u16(at + 2) shl 16) else (u16(at) shl 16) or u16(at + 2)
    if (u16(2) != 42) return null
    val dir = u32(4); val tags = HashMap<Int, Int>()
    for (i in 0 until u16(dir)) {
        val e = dir + 2 + i * 12
        if (u32(e + 4) == 1) tags[u16(e)] = if (u16(e + 2) == 3) u16(e + 8) else u32(e + 8)
    }
    val width = tags[256] ?: return null; val height = tags[257] ?: return null
    // More than one strip has a list here instead of a single number.
    val from = tags[273] ?: return null; val size = tags[279] ?: return null
    if (width !in 1..10_000 || height !in 1..10_000 || width * height > MAX_PIXELS || from !in 0..d.size || (tags[258] ?: 1) != 1) return null
    val bits = Bits(d, from, minOf(d.size.toLong(), from.toLong() + (size.toLong() and 0xFFFFFFFFL)).toInt(), lowFirst = tags[266] == 2)
    val flat = when (tags[259]) { 4 -> false; 3 -> if ((tags[292] ?: 0) and 1 == 0) true else return null; else -> return null }
    val out = BooleanArray(width * height)
    // Where the color changes along a line, closed off with the width.
    var above = intArrayOf(width, width, width); var line = IntArray(width + 4)
    for (y in 0 until height) {
        val n = (if (flat) flatLine(bits, width, line) else foldedLine(bits, width, above, line)) ?: break
        line[n] = width; line[n + 1] = width; line[n + 2] = width
        var i = 0
        while (i < n) { out.fill(true, y * width + line[i], y * width + line[i + 1]); i += 2 }
        val old = above; above = line; line = if (old.size < width + 4) IntArray(width + 4) else old
    }
    // In most of these files the "black" codes stand for white paper.
    return FaxPicture(width, height, if (tags[262] == 1) BooleanArray(out.size) { !out[it] } else out)
}

private class Bits(private val d: ByteArray, from: Int, end: Int, private val lowFirst: Boolean) {
    private var at = from * 8L; private val last = end * 8L
    val ended get() = at >= last
    fun peek(n: Int): Int { var v = 0; for (i in 0 until n) v = (v shl 1) or bit(at + i); return v }
    fun skip(n: Int) { at += n }
    fun next(): Int = bit(at).also { at++ }
    private fun bit(p: Long): Int {
        if (p >= last) return 0
        val b = d[(p shr 3).toInt()].toInt(); val i = (p and 7).toInt()
        return (b shr if (lowFirst) i else 7 - i) and 1
    }
}

/** One line by itself: runs of white and black in turn. */
private fun flatLine(bits: Bits, width: Int, out: IntArray): Int? {
    // Every line starts with at least 11 zeros and a one. More zeros may come first to fill up time.
    if (bits.peek(11) == 0) { while (!bits.ended && bits.next() == 0) Unit }
    if (bits.ended) return null
    var x = 0; var n = 0; var black = false
    while (x < width) { x += run(bits, black) ?: return null; out[n++] = x; black = !black }
    while (n > 0 && out[n - 1] == width) n--
    return n
}

/** One line told by how it differs from the one [above] it. */
private fun foldedLine(bits: Bits, width: Int, above: IntArray, out: IntArray): Int? {
    var a = -1; var n = 0; var black = false
    fun change(x: Int) { if (x < 0 || x > width) error("Off the line"); out[n++] = x; a = x; black = !black }
    while (a < width) {
        // The first change above, right of here, to the other color.
        var i = if (black) 1 else 0
        while (above[i] <= a && above[i] < width) i += 2
        val b1 = above[i]; val b2 = if (b1 < width) above[i + 1] else width
        when {
            bits.peek(1) == 1 -> { bits.skip(1); change(b1) }
            bits.peek(3) == 0b011 -> { bits.skip(3); change(b1 + 1) }
            bits.peek(3) == 0b010 -> { bits.skip(3); change(b1 - 1) }
            bits.peek(3) == 0b001 -> {
                bits.skip(3)
                val first = run(bits, black) ?: return null; val second = run(bits, !black) ?: return null
                val start = maxOf(a, 0); change(start + first); change(start + first + second)
            }
            bits.peek(4) == 0b0001 -> { bits.skip(4); a = b2 }
            bits.peek(6) == 0b000011 -> { bits.skip(6); change(b1 + 2) }
            bits.peek(6) == 0b000010 -> { bits.skip(6); change(b1 - 2) }
            bits.peek(7) == 0b0000011 -> { bits.skip(7); change(b1 + 3) }
            bits.peek(7) == 0b0000010 -> { bits.skip(7); change(b1 - 3) }
            else -> return null // the end, or damage: keep the lines so far
        }
    }
    while (n > 0 && out[n - 1] == width) n--
    return n
}

/** A run's length: any number of big steps, then one of 0 to 63. */
private fun run(bits: Bits, black: Boolean): Int? {
    val codes = if (black) BLACK else WHITE; var total = 0
    while (true) {
        val hit = codes[bits.peek(13)]
        if (hit == 0) return null
        bits.skip(hit and 15); val length = hit shr 4; total += length
        if (length < 64) return total
    }
}

/** Every 13-bit start, with the run it stands for and how many bits that took. */
private fun table(short: String, long: String): IntArray {
    val out = IntArray(1 shl 13)
    fun add(code: String, length: Int) { val free = 13 - code.length; val first = code.toInt(2) shl free; for (i in 0 until (1 shl free)) out[first + i] = (length shl 4) or code.length }
    short.split(' ').forEachIndexed { i, c -> add(c, i) }
    long.split(' ').forEachIndexed { i, c -> add(c, (i + 1) * 64) }
    return out
}

// The codes of ITU-T T.4, tables 2 and 3: runs of 0 to 63, then of 64, 128 and so on. From 1792 both colors share them.
private const val LONGEST = "00000001000 00000001100 00000001101 000000010010 000000010011 000000010100 000000010101 000000010110 000000010111 000000011100 000000011101 000000011110 000000011111"
private val WHITE by lazy { table(
    "00110101 000111 0111 1000 1011 1100 1110 1111 10011 10100 00111 01000 001000 000011 110100 110101 101010 101011 0100111 0001100 0001000 0010111 0000011 0000100 0101000 0101011 0010011 0100100 0011000 00000010 00000011 00011010 " +
    "00011011 00010010 00010011 00010100 00010101 00010110 00010111 00101000 00101001 00101010 00101011 00101100 00101101 00000100 00000101 00001010 00001011 01010010 01010011 01010100 01010101 00100100 00100101 01011000 01011001 01011010 01011011 01001010 01001011 00110010 00110011 00110100",
    "11011 10010 010111 0110111 00110110 00110111 01100100 01100101 01101000 01100111 011001100 011001101 011010010 011010011 011010100 011010101 011010110 011010111 011011000 011011001 011011010 011011011 010011000 010011001 010011010 011000 010011011 $LONGEST") }
private val BLACK by lazy { table(
    "0000110111 010 11 10 011 0011 0010 00011 000101 000100 0000100 0000101 0000111 00000100 00000111 000011000 0000010111 0000011000 0000001000 00001100111 00001101000 00001101100 00000110111 00000101000 00000010111 00000011000 000011001010 000011001011 000011001100 000011001101 000001101000 000001101001 " +
    "000001101010 000001101011 000011010010 000011010011 000011010100 000011010101 000011010110 000011010111 000001101100 000001101101 000011011010 000011011011 000001010100 000001010101 000001010110 000001010111 000001100100 000001100101 000001010010 000001010011 000000100100 000000110111 000000111000 000000100111 000000101000 000001011000 000001011001 000000101011 000000101100 000001011010 000001100110 000001100111",
    "0000001111 000011001000 000011001001 000001011011 000000110011 000000110100 000000110101 0000001101100 0000001101101 0000001001010 0000001001011 0000001001100 0000001001101 0000001110010 0000001110011 0000001110100 0000001110101 0000001110110 0000001110111 0000001010010 0000001010011 0000001010100 0000001010101 0000001011010 0000001011011 0000001100100 0000001100101 $LONGEST") }
