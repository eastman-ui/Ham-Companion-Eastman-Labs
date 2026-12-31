package com.eastmanlabs.hamcompanion.radio.uv5rmini

import kotlinx.coroutines.channels.Channel

/** Pretend UV-5R Mini. Replies arrive in 20-byte pieces, like BLE notifications. */
class FakeMini(
    var silentAfter: Int = Int.MAX_VALUE,
    var dieAfter: Int = Int.MAX_VALUE,
    var nakAt: Int? = null,
    /** HRL and Open firmware: known only once connected, as on the phone. */
    private val hrl: Boolean = false,
    /** HRL's link, but blocks are kept only when the whole clone was sent. */
    private val wholeOnly: Boolean = false,
    /** Doesn't answer reads of 0x80. */
    private val smallReads: Boolean = false,
) : MiniPort {
    private var ch = Channel<ByteArray>(Channel.UNLIMITED)
    override val incoming get() = ch
    override val log: (String) -> Unit = {}
    override val inPlace get() = hrl && sent.isNotEmpty()
    val reads get() = sent.filter { it.size == 4 && it[0] == 0x52.toByte() }
    val sent = mutableListOf<ByteArray>()
    val image = ByteArray(MINI_IMAGE) { 0xFF.toByte() }
    var reopenFailures = 0
    var resetAfterWrite = false
    var handshakes = 0
    var reopens = 0
    var modelReply = "5RMINI  +L00000"
    private var blocks = 0
    private var dead = false
    private var silent = false
    private val pending = mutableMapOf<Int, ByteArray>()
    var committed = false
        private set

    init {
        record(146.52, 146.52, 0, "CALL").copyInto(image, 0)
        record(443.3, 448.3, miniToneWord(com.eastmanlabs.hamcompanion.station.Tone.Ctcss(88.5)), "N6RPT").copyInto(image, 32)
        record(462.5625, null, 0, "GMRS").copyInto(image, 64)
        // Settings region bytes so a backup isn't all 0xFF.
        for (i in 0x8000 until 0x8040) image[i] = (i and 0xFF).toByte()
    }

    override suspend fun reopen() {
        reopens++
        if (reopenFailures > 0) { reopenFailures--; throw com.eastmanlabs.hamcompanion.radio.RadioError("Radio is restarting") }
        blocks = 0; dead = false; silent = false; pending.clear(); ch.close(); ch = Channel(Channel.UNLIMITED)
    }

    fun drop() { dead = true; ch.close() }

    private fun reply(bytes: ByteArray) { bytes.toList().chunked(20).forEach { ch.trySend(it.toByteArray()) } }

    override suspend fun write(bytes: ByteArray) {
        sent += bytes
        if (dead) return
        when {
            bytes.contentEquals("PROGRAMCOLORPROU".toByteArray()) -> { handshakes++; blocks = 0; silent = false; reply(byteArrayOf(6)) }
            bytes.contentEquals(byteArrayOf(0x46)) -> reply(ByteArray(16) { 0x11 })
            bytes.contentEquals(byteArrayOf(0x4D)) -> reply(modelReply.toByteArray(Charsets.US_ASCII).copyOf(15))
            bytes.size == 25 && bytes[0] == 0x53.toByte() -> reply(byteArrayOf(6))
            bytes.size == 4 && bytes[0] == 0x52.toByte() -> {
                if (blocks >= dieAfter) { dead = true; ch.close(); return }
                if (silent || blocks >= silentAfter) { silent = true; silentAfter = Int.MAX_VALUE; return }
                blocks++
                val addr = addr(bytes)
                val len = bytes[3].toInt() and 0xFF
                if (len != MINI_READ_BLOCK) {
                    check(hrl) { "stock is only known to take 0x40 reads" }
                    if (smallReads) return
                    reply(byteArrayOf(0x52, bytes[1], bytes[2], bytes[3]) + miniXor(image.copyOfRange(miniPackedOffset(addr), miniPackedOffset(addr) + len)))
                    return
                }
                val held = pending[addr] ?: pending[addr - addr % MINI_WRITE_BLOCK]?.let { block ->
                    val off = addr % MINI_WRITE_BLOCK
                    if (off + MINI_READ_BLOCK <= block.size) block.copyOfRange(off, off + MINI_READ_BLOCK) else null
                }
                val plain = held ?: image.copyOfRange(miniPackedOffset(addr), miniPackedOffset(addr) + MINI_READ_BLOCK)
                // PocketRepeater's stand-in answers a read with a W header. The real opcode is checked loosely.
                reply(byteArrayOf(0x57, bytes[1], bytes[2], bytes[3]) + miniXor(plain))
            }
            bytes[0] == 0x57.toByte() && bytes.size >= 5 -> {
                val addr = addr(bytes)
                val len = bytes[3].toInt() and 0xFF
                check(bytes.size == 4 + len && miniWriteAllowed(addr, len)) { "wrote outside the clone" }
                if (addr == nakAt) { reply(byteArrayOf(0x15)); return }
                val plain = miniXor(bytes.copyOfRange(4, 4 + len))
                val real = MINI_REGIONS.first { addr >= it.first && addr < it.first + it.second }.let { minOf(len, it.first + it.second - addr) }
                if (hrl && !wholeOnly) plain.copyInto(image, miniPackedOffset(addr), 0, real)
                else pending[addr] = plain.copyOf(real)
                reply(byteArrayOf(6))
                if (addr == MINI_UPLOAD_END) commit()
                if (resetAfterWrite) { resetAfterWrite = false; drop() }
            }
            bytes.contentEquals(byteArrayOf(0x45)) -> { pending.clear(); committed = true }
            else -> error("unknown command ${bytes.joinToString(" ") { "%02x".format(it) }}")
        }
    }

    private fun commit() {
        for ((addr, plain) in pending) plain.copyInto(image, miniPackedOffset(addr))
        pending.clear()
        committed = true
    }

    private fun addr(b: ByteArray) = (b[1].toInt() and 0xFF) shl 8 or (b[2].toInt() and 0xFF)
    val writes get() = sent.filter { it.isNotEmpty() && it[0] == 0x57.toByte() }

    companion object {
        fun record(rxMhz: Double, txMhz: Double?, tone: Int, name: String): ByteArray {
            val b = ByteArray(MINI_CH_SIZE) { 0xFF.toByte() }
            b.fill(0, 0, 16)
            miniBcd(Math.round(rxMhz * 1e6)).copyInto(b, 0)
            if (txMhz == null) b.fill(0xFF.toByte(), 4, 8) else miniBcd(Math.round(txMhz * 1e6)).copyInto(b, 4)
            b[10] = tone.toByte(); b[11] = (tone shr 8).toByte()
            b[15] = 0x04
            name.uppercase().take(MINI_NAME_MAX).toByteArray(Charsets.US_ASCII).copyInto(b, 20)
            return b
        }
    }
}
