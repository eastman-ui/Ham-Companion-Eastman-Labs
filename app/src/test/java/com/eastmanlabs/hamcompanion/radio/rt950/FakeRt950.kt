package com.eastmanlabs.hamcompanion.radio.rt950

import kotlinx.coroutines.channels.Channel

/**
 * A pretend RT-950 for tests, after Blue950's sim.js (MIT). Replies arrive 20 bytes at a time like BLE.
 * Faults: [silentAfter] blocks then silent until a new handshake; [dieAfter] blocks then silent until reopen();
 * [nakAt] answers a write to that address with 0x15; [noAckAt] accepts the write but never acknowledges and goes silent.
 */
class FakeRt950(var silentAfter: Int = Int.MAX_VALUE, var dieAfter: Int = Int.MAX_VALUE, var nakAt: Int? = null,
                var noAckAt: Int? = null) : Rt950Port {
    private var ch = Channel<ByteArray>(Channel.UNLIMITED)
    override val incoming get() = ch
    override val log: (String) -> Unit = {}
    val sent = mutableListOf<ByteArray>()
    val mem = ByteArray(RT_MEMORY) { 0xFF.toByte() }
    val aprs = ByteArray(128) { it.toByte() }
    var reopenFailures = 0
    var resetAfterWrite = false
    var acknowledgeBeforeReset = true
    var handshakes = 0; var reopens = 0
    private var key = RT_KEYS[0]
    private var blocks = 0
    private var dead = false

    init {
        simRecord(146.52, 146.52, 0, 0, 0x06, "2M CALL").copyInto(mem, 0)
        simRecord(443.3, 448.3, 1230, 885, 0x06, "N2NSA").copyInto(mem, 32)
        simRecord(462.5625, null, 0, 0, 0x44, "LISTEN").copyInto(mem, 64)
        for (i in 0xE000 until 0x10000) mem[i] = (i * 7).toByte() // calibration
        for (i in 0 until 256) mem[0xA000 + i] = i.toByte() // every byte value
    }

    override suspend fun reopen() {
        reopens++
        if (reopenFailures > 0) {
            reopenFailures--
            throw com.eastmanlabs.hamcompanion.radio.RadioError("Radio is restarting")
        }
        blocks = 0; dead = false; ch.close(); ch = Channel(Channel.UNLIMITED)
    }

    fun drop() { dead = true; ch.close() }

    private fun reply(bytes: ByteArray) { bytes.toList().chunked(20).forEach { ch.trySend(it.toByteArray()) } }

    override suspend fun write(bytes: ByteArray) {
        sent += bytes
        if (dead) return
        val s = String(bytes, Charsets.ISO_8859_1)
        when {
            s == "PROGRAMBT9000U" -> { handshakes++; blocks = 0; silent = false; reply(byteArrayOf(6)) }
            s == "F" -> reply(ByteArray(16) { 0x31 })
            s == "M" -> reply("RT-950      ".toByteArray())
            s.startsWith("SEND") && bytes.size == 25 -> { key = rtKeyFromFrame(bytes); reply(byteArrayOf(6)) }
            s == "E" -> Unit
            bytes.size == 132 && bytes[0] == 0x57.toByte() -> {
                val addr = addr(bytes)
                check(addr < RT_WRITABLE) { "wrote outside channel memory" }
                if (addr == nakAt) { reply(byteArrayOf(0x15)); return }
                if (addr == noAckAt) { flash(addr, rtXor(bytes.copyOfRange(4, 132), key)); dead = true; return }
                flash(addr, rtXor(bytes.copyOfRange(4, 132), key))
                if (!resetAfterWrite || acknowledgeBeforeReset) reply(byteArrayOf(6))
                if (resetAfterWrite) { resetAfterWrite = false; drop() }
            }
            bytes.size == 4 && (bytes[0] == 0x52.toByte() || bytes[0] == 0x54.toByte()) -> {
                if (blocks >= dieAfter) { dead = true; return }
                if (silent || blocks >= silentAfter) { silent = true; silentAfter = Int.MAX_VALUE; return }
                blocks++
                val addr = addr(bytes)
                val data = if (bytes[0] == 0x54.toByte()) aprs else mem.copyOfRange(addr, addr + 128)
                reply(bytes + if (bytes[0] == 0x52.toByte() && addr >= RT_PLAIN) data else rtXor(data, key))
            }
            else -> error("unknown command ${bytes.joinToString(" ") { "%02x".format(it) }}")
        }
    }
    private var silent = false
    /** Like the real radio's flash (Dec 23 logs): a write to a 4 KB section's first block erases the section;
     *  any other write can only clear bits, so the result is old AND new. */
    private fun flash(addr: Int, data: ByteArray) {
        if (addr % RT_SECTOR == 0) mem.fill(0xFF.toByte(), addr, addr + RT_SECTOR)
        for (i in data.indices) mem[addr + i] = (mem[addr + i].toInt() and data[i].toInt()).toByte()
    }

    private fun addr(b: ByteArray) = (b[1].toInt() and 0xFF) shl 8 or (b[2].toInt() and 0xFF)
    val writes get() = sent.filter { it.size == 132 && it[0] == 0x57.toByte() }
}
