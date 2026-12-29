package com.eastmanlabs.hamcompanion.packet

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

private val CALL = Regex("^[A-Z0-9]{2,6}(-([1-9]|1[0-5]))?$")

/** A station or node alias as typed, cleaned up ("ke6onv-2 " → "KE6ONV-2"), or null if it can't be an AX.25 address. */
fun packetCall(raw: String): String? = raw.trim().uppercase().removeSuffix("-0").takeIf { CALL.matches(it) }

/** The Via field ("N6BFG-1, W6XYZ") as digipeaters in order; null if one isn't valid or there are more than AX.25's 8. */
fun packetVia(raw: String): List<String>? {
    val parts = raw.split(Regex("[,\\s]+")).filter { it.isNotBlank() }
    return parts.map { packetCall(it) ?: return null }.takeIf { it.size <= 8 }
}

/** Text as a node expects it: each line ends in CR, and the phone keyboard's curly quotes and dashes become plain ones. */
fun outgoingLines(text: String): ByteArray {
    val plain = text.replace("\r\n", "\n").replace('\r', '\n').removeSuffix("\n")
        .replace('\u2018', '\'').replace('\u2019', '\'').replace('\u201C', '"').replace('\u201D', '"')
        .replace('\u2013', '-').replace('\u2014', '-').replace("\u2026", "...")
    return (plain.replace('\n', '\r') + "\r").toByteArray(Charsets.UTF_8)
}

/** Turns the byte stream of a session into lines. A line may arrive split over several frames. */
class LineAssembler {
    private val cur = ByteArrayOutputStream()
    private var afterCr = false
    private var escape = 0 // 1 after ESC, 2 inside "ESC [ …"

    /** The line so far, e.g. a prompt that ends without a line end. */
    val partial: String get() = decode(cur.toByteArray())

    fun feed(data: ByteArray): List<String> {
        val out = mutableListOf<String>()
        fun end() { out += partial; cur.reset() }
        for (b in data) {
            val c = b.toInt() and 0xFF
            val wasCr = afterCr; afterCr = false
            when {
                escape == 1 -> escape = if (c == '['.code) 2 else 0
                escape == 2 -> if (c in 0x40..0x7E) escape = 0 // the letter that ends a colour or cursor code
                c == 0x0D -> { end(); afterCr = true }
                c == 0x0A -> if (!wasCr) end()
                c == 0x1B -> escape = 1
                c == 0x09 -> cur.write("    ".toByteArray())
                c < 0x20 || c == 0x7F -> {}
                else -> { cur.write(c); if (cur.size() >= MAX_LINE) end() }
            }
        }
        return out
    }

    /** What's left when the session ends, or null. */
    fun flush(): String? = partial.takeIf { it.isNotEmpty() }.also { cur.reset(); escape = 0; afterCr = false }

    private fun decode(b: ByteArray): String = try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(b)).toString()
    } catch (e: CharacterCodingException) { String(b, Charsets.ISO_8859_1) } // older BBSes use 8-bit text

    private companion object { const val MAX_LINE = 2_000 }
}

/** Why a call or session ended, in words. [reason] is Ax25Link's, or our own sentence. */
fun endText(remote: String, reason: String, tries: Int): String = when (reason) {
    "NO ANSWER" -> "No answer from $remote after $tries tries"
    "BUSY" -> "$remote refused the connection"
    "REMOTE" -> "$remote disconnected"
    "DISCONNECTED" -> "Disconnected from $remote"
    "LINK FAILED" -> "Lost $remote: no reply after $tries tries"
    "RESET" -> "$remote reset the link"
    "CANCELLED", "Stopped", "ABORTED" -> "Stopped"
    else -> reason
}
