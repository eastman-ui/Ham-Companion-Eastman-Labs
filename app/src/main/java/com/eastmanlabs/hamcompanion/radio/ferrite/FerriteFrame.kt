// Ferrite link-protocol framing. Ported from Blue950 ferrite.js
// (MIT License, (c) 2026 Manny Gonzalez, https://github.com/gonzalu/Blue950).
// Protocol: https://ferritefw.dev/dev/link-protocol/
package com.eastmanlabs.hamcompanion.radio.ferrite

/** CRC-16/CCITT-FALSE: poly 0x1021, init 0xFFFF. */
fun crc16(d: ByteArray): Int {
    var c = 0xFFFF
    for (b in d) {
        c = c xor ((b.toInt() and 0xFF) shl 8)
        repeat(8) { c = if (c and 0x8000 != 0) (c shl 1) xor 0x1021 else c shl 1; c = c and 0xFFFF }
    }
    return c
}

fun cobsEncode(d: ByteArray): ByteArray {
    val out = ArrayList<Byte>(d.size + d.size / 254 + 2)
    val run = ArrayList<Byte>(254)
    fun flush() { out += (run.size + 1).toByte(); out += run; run.clear() }
    for (b in d) {
        if (b != 0.toByte()) run += b
        if (b == 0.toByte() || run.size == 254) flush()
    }
    flush()
    return out.toByteArray()
}

/** Null if [d] isn't valid COBS. */
fun cobsDecode(d: ByteArray): ByteArray? {
    val out = ArrayList<Byte>(d.size)
    var i = 0
    while (i < d.size) {
        val n = d[i].toInt() and 0xFF
        if (n == 0 || i + n > d.size) return null
        for (k in i + 1 until i + n) out += d[k]
        i += n
        if (n < 255 && i < d.size) out += 0
    }
    return out.toByteArray()
}

class FerriteFrame(val type: Int, val seq: Int, val payload: ByteArray)

/** COBS(type, seq, payload, CRC LE) followed by the 0x00 delimiter. */
fun encodeFrame(type: Int, seq: Int, payload: ByteArray): ByteArray {
    val body = byteArrayOf(type.toByte(), seq.toByte()) + payload
    val c = crc16(body)
    return cobsEncode(body + byteArrayOf(c.toByte(), (c shr 8).toByte())) + 0
}

/** [coded] = the bytes between two 0x00 delimiters. Null on bad COBS, short frame or CRC mismatch. */
fun decodeFrame(coded: ByteArray): FerriteFrame? {
    val f = cobsDecode(coded) ?: return null
    if (f.size < 4) return null
    val got = (f[f.size - 2].toInt() and 0xFF) or ((f[f.size - 1].toInt() and 0xFF) shl 8)
    if (crc16(f.copyOf(f.size - 2)) != got) return null
    return FerriteFrame(f[0].toInt() and 0xFF, f[1].toInt() and 0xFF, f.copyOfRange(2, f.size - 2))
}
