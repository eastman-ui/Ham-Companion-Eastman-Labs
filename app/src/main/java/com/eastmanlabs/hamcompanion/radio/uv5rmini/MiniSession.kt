// UV-5R Mini clone session: PROGRAMCOLORPROU ident, 64-byte reads (128 on HRL and Open firmware), 128-byte Bluetooth writes.
// Same serial protocol as the programming cable. Only channel memory is written.
package com.eastmanlabs.hamcompanion.radio.uv5rmini

import com.eastmanlabs.hamcompanion.radio.RadioError
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

interface MiniPort {
    suspend fun write(bytes: ByteArray)
    val incoming: ReceiveChannel<ByteArray>
    suspend fun reopen()
    /** HRL and Open firmware: takes 128-byte reads, saves each block where it belongs, and stays connected after a write. */
    val inPlace: Boolean get() = false
    val log: (String) -> Unit
}

internal fun miniHex(b: ByteArray, max: Int = 24) = b.take(max).joinToString(" ") { "%02x".format(it) }

private val IDENT = "PROGRAMCOLORPROU".toByteArray()
private val MAGIC_F = byteArrayOf(0x46)
private val MAGIC_M = byteArrayOf(0x4D)
/** CHIRP UV-17Pro family clone trailer. Last byte 0x00 is used for both read and write. */
private val MAGIC_SEND = byteArrayOf(
    0x53, 0x45, 0x4E, 0x44, 0x21, 0x05, 0x0D, 0x01, 0x01, 0x01, 0x04, 0x11, 0x08, 0x05,
    0x0D, 0x0D, 0x01, 0x11, 0x0F, 0x09, 0x12, 0x09, 0x10, 0x04, 0x00,
)

private val END = byteArrayOf(0x45)

/** Last Bluetooth write of a full clone. PocketRepeater's stock Mini saves only when this block arrives. */
internal const val MINI_UPLOAD_END = 0xA180

/** Never send a command that is not part of the clone set, and never write outside the clone regions. */
internal fun miniRequireAllowed(b: ByteArray) {
    val addr = if (b.size >= 3) (b[1].toInt() and 0xFF) shl 8 or (b[2].toInt() and 0xFF) else -1
    val len = if (b.size >= 4) b[3].toInt() and 0xFF else -1
    val ok = b.contentEquals(IDENT) || b.contentEquals(MAGIC_F) || b.contentEquals(MAGIC_M) || b.contentEquals(MAGIC_SEND) ||
        b.contentEquals(END) ||
        (b.size == 4 && b[0] == 0x52.toByte() && (len == MINI_READ_BLOCK || len == MINI_WRITE_BLOCK) && miniRegionContains(addr, len)) ||
        (b[0] == 0x57.toByte() && b.size == 4 + len && (len == MINI_WRITE_BLOCK || len == MINI_READ_BLOCK) && miniWriteAllowed(addr, len))
    if (!ok) throw RadioError("Refusing to send ${miniHex(b, 8)} to the UV-5R Mini")
}

/** A Bluetooth write starts on a 0x80 boundary inside a clone region. The tail may be padded to 0x80, or sent as 0x40. */
internal fun miniWriteAllowed(addr: Int, len: Int): Boolean = MINI_REGIONS.any { (start, size) ->
    if (addr < start || addr >= start + size || (addr - start) % MINI_WRITE_BLOCK != 0) return@any false
    val real = minOf(MINI_WRITE_BLOCK, start + size - addr)
    len == MINI_WRITE_BLOCK || (len == real && real < MINI_WRITE_BLOCK)
}

/** Every address of the clone once, in reads of up to [block]. The VFO and settings blocks are always read as 0x40. */
internal fun miniReadSpans(block: Int): List<Pair<Int, Int>> = MINI_REGIONS.flatMap { (start, size) ->
    (0 until size step block).map { start + it to minOf(block, size - it) }
}

internal fun miniRegionContains(addr: Int, len: Int) = MINI_REGIONS.any { (start, size) -> addr >= start && addr + len <= start + size }

class MiniSession(private val port: MiniPort, private val quietMs: Long = 3_000) {
    private val buf = ArrayDeque<Byte>()
    private var closed = false
    var writeAttempted = false
        private set
    /** Null until connected: only then is the firmware known. */
    private var bigReads: Boolean? = null

    private suspend fun send(b: ByteArray) {
        miniRequireAllowed(b)
        port.log("> ${miniHex(b, 40)}")
        port.write(b)
    }

    private suspend fun take(n: Int, ms: Long, what: String): ByteArray {
        while (buf.size < n) {
            val got = try { withTimeoutOrNull(ms) { port.incoming.receive() } }
            catch (e: ClosedReceiveChannelException) { closed = true; throw RadioError("The radio dropped the Bluetooth link.") }
                ?: throw RadioError("$what: got ${buf.size} of $n bytes (${miniHex(buf.toByteArray()).ifEmpty { "nothing" }})")
            port.log("< ${miniHex(got, 40)}")
            buf.addAll(got.toList())
        }
        return ByteArray(n) { buf.removeFirst() }
    }

    private suspend fun flush() {
        while (true) {
            val got = withTimeoutOrNull(200) { port.incoming.receiveCatching().getOrNull() } ?: break
            buf.addAll(got.toList())
        }
        buf.clear()
    }

    suspend fun handshake(): String {
        var attempt = 1
        while (true) {
            try { return handshakeOnce().also { if (bigReads == null) bigReads = port.inPlace } } catch (e: RadioError) {
                port.log("Handshake try $attempt: ${e.message}")
                if (attempt == 3 || closed || e.status == NO_RETRY) throw RadioError(
                    (e.message ?: "The UV-5R Mini didn't answer.").let { if (MINI_READY in it || e.status != null) it else "$it $MINI_READY" }, e.status,
                )
                attempt++
                flush()
            }
        }
    }

    private suspend fun handshakeOnce(): String {
        flush()
        send(IDENT)
        val ack = take(1, 2_500, "Programming request")
        if (ack[0] != 6.toByte()) throw RadioError("Programming request refused (${miniHex(ack)})")
        send(MAGIC_F)
        take(16, 2_500, "Radio ident")
        send(MAGIC_M)
        val model = take(15, 2_500, "Model name")
        val name = String(model.filter { it in 32..126 }.toByteArray(), Charsets.US_ASCII).trim()
        if (!name.startsWith("5RMINI")) throw RadioError("This radio doesn't answer as a UV-5R Mini ($name). Nothing was written.")
        send(MAGIC_SEND)
        val ok = take(1, 2_500, "Clone start")
        if (ok[0] != 6.toByte()) throw RadioError("Clone start refused (${miniHex(ok)})")
        return name.ifEmpty { "5RMINI" }
    }

    /** [len] is 0x40 or 0x80. A radio that doesn't answer a 0x80 read gets 0x40 reads from then on. */
    private suspend fun read(addr: Int, len: Int): ByteArray {
        if (len == MINI_READ_BLOCK) return readBlock(addr)
        if (bigReads == true) try { return readOnce(addr, len) } catch (e: RadioError) {
            port.log("${e.message}. Reading smaller blocks from here")
            bigReads = false
            if (!closed) flush()
        }
        return readBlock(addr) + readBlock(addr + MINI_READ_BLOCK)
    }

    private suspend fun readOnce(addr: Int, len: Int): ByteArray {
        send(byteArrayOf(0x52, (addr shr 8).toByte(), addr.toByte(), len.toByte()))
        val r = take(4 + len, quietMs, "Block %04x".format(addr))
        // CHIRP documents the reply opcode as R. PocketRepeater's radio stand-in answers W. Accept either.
        if ((r[0] != 0x52.toByte() && r[0] != 0x57.toByte()) || r[3] != len.toByte())
            throw RadioError("Block %04x: unexpected reply (${miniHex(r, 4)})".format(addr))
        val echoed = ((r[1].toInt() and 0xFF) shl 8 or (r[2].toInt() and 0xFF)) == addr
        if (!echoed) throw RadioError("Block %04x: reply is for another address (${miniHex(r, 4)})".format(addr))
        return miniXor(r.copyOfRange(4, 4 + len))
    }

    private suspend fun readBlock(addr: Int): ByteArray {
        val steps = ArrayDeque(listOf("resend", "handshake", "reconnect", "reconnect"))
        while (true) {
            try {
                return readOnce(addr, MINI_READ_BLOCK)
            } catch (e: RadioError) {
                port.log(e.message ?: "read error")
                var step = steps.removeFirstOrNull()
                if (step != null && closed) step = "reconnect"
                if (step == null) throw e
                port.log("Recovering: $step")
                try {
                    if (step == "reconnect") { port.reopen(); closed = false }
                    flush()
                    if (step != "resend") handshake()
                } catch (e2: RadioError) { port.log("Recovery failed: ${e2.message}") }
            }
        }
    }

    suspend fun readAll(progress: (Int, Int) -> Unit): Pair<String, ByteArray> {
        val model = handshake()
        val image = readImage(progress)
        return model to image
    }

    /** Writes the channels the quickest way the connected firmware allows. */
    suspend fun write(before: ByteArray, after: ByteArray, progress: (Int, Int) -> Unit) {
        writeAttempted = false
        handshake()
        if (port.inPlace) writeChanged(before, after, progress) else upload(before, after, progress)
    }

    /**
     * HRL and Open firmware save each block in place, so only the 0x80 blocks that change are read, checked and written.
     * Nothing is written unless every one of them still holds what was last read from it.
     */
    private suspend fun writeChanged(before: ByteArray, after: ByteArray, progress: (Int, Int) -> Unit) {
        val blocks = (0 until MINI_CHANNEL_BYTES step MINI_WRITE_BLOCK).filter { a -> !spanFromImage(before, a).contentEquals(spanFromImage(after, a)) }
        val frames = blocks.mapIndexedNotNull { i, addr ->
            val live = read(addr, MINI_WRITE_BLOCK)
            val used = minOf(MINI_WRITE_BLOCK, MINI_CHANNEL_BYTES - addr)
            requireKnown(live, spanFromImage(before, addr), spanFromImage(after, addr), used)
            progress(i + 1, blocks.size * 2)
            val plain = live.copyOf().also { after.copyInto(it, 0, addr, addr + used) }
            if (plain.contentEquals(live)) null else addr to plain
        }
        frames.forEachIndexed { i, (addr, plain) ->
            writeFrame(addr, plain)
            progress(blocks.size + i + 1, blocks.size * 2)
        }
        runCatching { send(END) } // saves the last block at once; without it the radio saves after half a second of quiet
    }

    /** Every channel in the first [bytes] of [live] must be as it was before, or already as wanted. */
    private fun requireKnown(live: ByteArray, before: ByteArray, after: ByteArray, bytes: Int) {
        val known = (0 until bytes step MINI_CH_SIZE).all { at ->
            val now = live.copyOfRange(at, at + MINI_CH_SIZE)
            now.contentEquals(before.copyOfRange(at, at + MINI_CH_SIZE)) || now.contentEquals(after.copyOfRange(at, at + MINI_CH_SIZE))
        }
        if (!known) throw RadioError("The radio's channels have changed since they were last read, so nothing was written. Read the radio again.")
    }

    /**
     * Uploads the whole clone with [after]'s channel bytes. PocketRepeater found that a stock Mini
     * ignores a partial upload and saves only when the last block (0xA180) arrives. Settings are
     * written back as just read, so Wireless CPS stays on. The session ends with E.
     */
    suspend fun writeChannels(before: ByteArray, after: ByteArray, progress: (Int, Int) -> Unit) {
        writeAttempted = false
        handshake()
        upload(before, after, progress)
    }

    private suspend fun upload(before: ByteArray, after: ByteArray, progress: (Int, Int) -> Unit) {
        val live = readImage { i, n -> progress(i, n * 2) }
        requireKnown(live, before, after, MINI_CHANNEL_BYTES)
        val upload = live.copyOf()
        after.copyInto(upload, 0, 0, MINI_CHANNEL_BYTES)
        val frames = miniUploadFrames(upload)
        frames.forEachIndexed { i, (addr, plain) ->
            writeFrame(addr, plain)
            progress(frames.size + i + 1, frames.size * 2)
        }
        // Stock firmware may already be restarting; Open firmware saves when it sees E.
        runCatching { send(END) }
    }

    private suspend fun readImage(progress: (Int, Int) -> Unit): ByteArray {
        val image = ByteArray(MINI_IMAGE)
        val spans = miniReadSpans(if (bigReads == true) MINI_WRITE_BLOCK else MINI_READ_BLOCK)
        spans.forEachIndexed { i, (addr, len) ->
            read(addr, len).copyInto(image, miniPackedOffset(addr))
            progress(i + 1, spans.size)
        }
        return image
    }

    private suspend fun writeFrame(addr: Int, plain: ByteArray) {
        val frame = byteArrayOf(0x57, (addr shr 8).toByte(), addr.toByte(), plain.size.toByte()) + miniXor(plain)
        writeAttempted = true
        send(frame)
        val ack = take(1, quietMs * 3, "Writing %04x".format(addr))
        if (ack[0] == 6.toByte()) return
        // Open-UV5R-Mini refuses a padded 0x40 settings block. Stock wants the pad. Retry the real length once.
        if (ack[0] == 0x15.toByte() && plain.size == MINI_WRITE_BLOCK) {
            val real = MINI_REGIONS.firstNotNullOfOrNull { (start, size) ->
                if (addr >= start && addr < start + size) minOf(MINI_WRITE_BLOCK, start + size - addr) else null
            }
            if (real != null && real < MINI_WRITE_BLOCK) {
                writeFrame(addr, plain.copyOf(real))
                return
            }
        }
        throw RadioError("Writing %04x: the radio answered ${miniHex(ack)}".format(addr))
    }

    suspend fun verify(want: ByteArray, blocks: List<Int>): Set<Int> {
        handshake()
        return blocks.filter { a -> !read(a, MINI_WRITE_BLOCK).contentEquals(spanFromImage(want, a)) }.toSet()
    }

    /** Checks over the same link; reconnects only if the radio went away. */
    suspend fun verifyNow(want: ByteArray, blocks: List<Int>): Set<Int> = try { verify(want, blocks) } catch (e: RadioError) {
        port.log("Reconnecting to check: ${e.message}")
        verifyAfterRestart(want, blocks)
    }

    suspend fun verifyAfterRestart(want: ByteArray, blocks: List<Int>): Set<Int> {
        var last: RadioError? = null
        for (pause in listOf(2_000L, 4_000L, 8_000L, 12_000L)) {
            delay(pause)
            try {
                port.reopen(); buf.clear(); closed = false
                return verify(want, blocks)
            } catch (e: RadioError) {
                last = e
                port.log("Waiting for the radio to restart: ${e.message}")
            }
        }
        throw last ?: RadioError("The radio did not reconnect.")
    }
}

/** 128 bytes at radio [addr] in the first clone region (packed offset equals the radio address there). */
internal fun spanFromImage(image: ByteArray, addr: Int): ByteArray = image.copyOfRange(addr, addr + MINI_WRITE_BLOCK)

/** Bluetooth upload frames: each clone region in 0x80 steps, short tails padded with 0xFF. */
internal fun miniUploadFrames(image: ByteArray): List<Pair<Int, ByteArray>> = buildList {
    for ((start, size) in MINI_REGIONS) {
        var off = 0
        while (off < size) {
            val real = minOf(MINI_WRITE_BLOCK, size - off)
            val plain = ByteArray(MINI_WRITE_BLOCK) { 0xFF.toByte() }
            image.copyInto(plain, 0, miniPackedOffset(start + off), miniPackedOffset(start + off) + real)
            add((start + off) to plain)
            off += MINI_WRITE_BLOCK
        }
    }
}
