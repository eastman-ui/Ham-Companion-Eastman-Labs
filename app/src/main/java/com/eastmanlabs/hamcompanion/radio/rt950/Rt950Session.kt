// RT-950 Pro programming session, ported from Blue950 rt950.js (MIT, (c) 2026 Manny Gonzalez,
// https://github.com/gonzalu/Blue950). Protocol follows the MIT-licensed work of
// Nivin Goonesekera VK3NWG (c) 2026 and Nathan G. Barguss 2E0NBS (c) 2025.
//
// Only channel memory is ever written, one block at a time, and the radio must confirm each block
// before the next is sent: one developer's radio stopped transmitting properly after a tool sent
// blocks without waiting for confirmation.
package com.eastmanlabs.hamcompanion.radio.rt950

import com.eastmanlabs.hamcompanion.radio.RadioError
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.random.Random

/** Byte pipe to the radio: BLE in the app, a fake radio in tests. */
interface Rt950Port {
    suspend fun write(bytes: ByteArray)
    /** What the radio sends back, in whatever pieces arrive. Closed when the link drops. */
    val incoming: ReceiveChannel<ByteArray>
    /** A fresh connection after a drop. */
    suspend fun reopen()
    val log: (String) -> Unit
    /** Whether [speedUp] can work on this connection. */
    val canSpeedUp: Boolean get() = false
    /** Switches the radio's Bluetooth chip to its fast rate, until the radio is turned off. Only once the radio has agreed to it. */
    suspend fun speedUp() {}
    /** The Ferrite build that answered ("hiram", or "hiram-aprs" with the APRS engine; empty for standard Ferrite), so screens know what it can do. */
    fun flavour(name: String) {}
}

class Rt950Image(val model: String, val mem: ByteArray, val aprs: ByteArray)

internal fun hex(b: ByteArray, max: Int = 24) = b.take(max).joinToString(" ") { "%02x".format(it) }

private val ALLOWED_TEXT = setOf("PROGRAMBT9000U", "F", "M", "E")

/** The never-transmit guard: only the programming commands, and writes only inside channel memory. */
internal fun requireAllowed(b: ByteArray) {
    val s = String(b, Charsets.ISO_8859_1)
    val addr = if (b.size >= 3) (b[1].toInt() and 0xFF) shl 8 or (b[2].toInt() and 0xFF) else -1
    val ok = s in ALLOWED_TEXT ||
        (b.size == 25 && s.startsWith("SEND")) ||
        (b.size == 4 && (b[0] == 0x52.toByte() || b[0] == 0x54.toByte()) && b[3] == RT_BLOCK.toByte()) ||
        (b.size == 4 + RT_BLOCK && b[0] == 0x57.toByte() && b[3] == RT_BLOCK.toByte() && addr % RT_BLOCK == 0 && addr + RT_BLOCK <= RT_WRITABLE)
    if (!ok) throw RadioError("Refusing to send ${hex(b, 8)} to the RT-950")
}

class Rt950Session(private val port: Rt950Port, private val quietMs: Long = 3_000, private val random: Random = Random.Default) {
    private val buf = ArrayDeque<Byte>()
    private var closed = false
    private var inProgramMode = false
    private var writeProblem = false // never send E after a write failed
    private var key = RT_KEYS[0]
    private var echoes: Boolean? = null

    private suspend fun send(b: ByteArray) {
        requireAllowed(b)
        port.log("> ${hex(b, 40)}")
        port.write(b)
    }

    /** Gives up after [ms] of silence, however long the whole reply takes. */
    private suspend fun take(n: Int, ms: Long, what: String): ByteArray {
        while (buf.size < n) {
            val got = try { withTimeoutOrNull(ms) { port.incoming.receive() } }
            catch (e: ClosedReceiveChannelException) { closed = true; throw RadioError("The radio dropped the Bluetooth link.") }
                ?: throw RadioError("$what: got ${buf.size} of $n bytes (${hex(buf.toByteArray()).ifEmpty { "nothing" }})")
            port.log("< ${hex(got, 40)}")
            buf.addAll(got.toList())
        }
        return ByteArray(n) { buf.removeFirst() }
    }

    /** Waits until the radio stops talking, then discards what it said. */
    private suspend fun flush() {
        while (true) {
            val got = withTimeoutOrNull(250) { port.incoming.receiveCatching().getOrNull() } ?: break
            buf.addAll(got.toList())
        }
        buf.clear()
    }

    private suspend fun handshake(): String {
        var attempt = 1
        while (true) {
            try { return handshakeOnce() } catch (e: RadioError) {
                port.log("Handshake try $attempt: ${e.message}")
                if (attempt == 3 || closed) throw e
                attempt++
                flush()
            }
        }
    }

    private suspend fun handshakeOnce(): String {
        send("PROGRAMBT9000U".toByteArray())
        val ack = take(1, 2_500, "Programming request")
        if (ack[0] != 6.toByte()) throw RadioError("Programming request refused (${hex(ack)})")
        inProgramMode = true
        send("F".toByteArray())
        var ident = take(16, 2_500, "Radio ident")
        // A late duplicate ACK can arrive first and shift everything by a byte.
        repeat(4) { if (ident[0] == 6.toByte()) ident = ident.copyOfRange(1, 16) + take(1, 2_500, "Radio ident") }
        send("M".toByteArray())
        val model = take(12, 2_500, "Model name")
        val frame = ByteArray(25)
        "SEND".toByteArray().copyInto(frame)
        frame[4] = (((1 + random.nextInt(2)) shl 4) or random.nextInt(5)).toByte()
        for (i in 5 until 24) frame[i] = random.nextInt(20).toByte()
        send(frame)
        val ok = take(1, 2_500, "Key exchange")
        if (ok[0] != 6.toByte()) throw RadioError("Key exchange refused (${hex(ok)})")
        key = rtKeyFromFrame(frame)
        return String(model.filter { it in 32..126 }.toByteArray(), Charsets.US_ASCII).trim().ifEmpty { "(no name)" }
    }

    private suspend fun readBlock(cmd: Int, addr: Int): ByteArray {
        val steps = ArrayDeque(listOf("resend", "handshake", "reconnect", "reconnect"))
        while (true) {
            try {
                send(byteArrayOf(cmd.toByte(), (addr shr 8).toByte(), addr.toByte(), RT_BLOCK.toByte()))
                val r = take(4 + RT_BLOCK, quietMs, "Block %04x".format(addr))
                val echoed = r[1] == (addr shr 8).toByte() && r[2] == addr.toByte() && r[3] == RT_BLOCK.toByte()
                if (echoes == null) echoes = echoed
                if (echoes == true && !echoed) throw RadioError("Block %04x: reply is for another address (${hex(r, 4)})".format(addr))
                val data = r.copyOfRange(4, 4 + RT_BLOCK)
                return if (cmd == 0x52 && addr >= RT_PLAIN) data else rtXor(data, key)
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

    /** Runs one job in programming mode and takes the radio back out of it afterwards. */
    private suspend fun <T> session(job: suspend (String) -> T): T {
        try { return job(handshake()) } finally {
            if (inProgramMode && !closed && !writeProblem) runCatching { send("E".toByteArray()) }
        }
    }

    /** The radio can restart after a write. Open a fresh link before reading back. */
    suspend fun reconnectForVerify() {
        port.reopen()
        buf.clear()
        closed = false
        inProgramMode = false
        writeProblem = false
        echoes = null
    }

    /** A write can reboot the radio. Retry only the connection and read-back, never the write. */
    suspend fun verifyAfterRestart(want: ByteArray, blocks: List<Int>): Set<Int> {
        var last: RadioError? = null
        for (pause in listOf(2_000L, 4_000L, 8_000L, 12_000L)) {
            delay(pause)
            try {
                reconnectForVerify()
                return verify(want, blocks)
            } catch (e: RadioError) {
                last = e
                port.log("Waiting for the radio to restart: ${e.message}")
            }
        }
        throw last ?: RadioError("The radio did not reconnect.")
    }

    var writeAttempted = false
        private set

    /** Reads everything, calibration included, so a backup is complete. */
    suspend fun readAll(progress: (Int, Int) -> Unit): Rt950Image = session { model ->
        val mem = ByteArray(RT_MEMORY)
        val total = RT_MEMORY / RT_BLOCK + 1
        for (a in 0 until RT_MEMORY step RT_BLOCK) {
            readBlock(0x52, a).copyInto(mem, a)
            progress(a / RT_BLOCK + 1, total)
        }
        val aprs = readBlock(0x54, 0)
        progress(total, total)
        Rt950Image(model, mem, aprs)
    }

    /**
     * Writes what differs between [before] (what was read) and [after], as [rtWritePlan] lays it out. Nothing is written unless the
     * radio still holds one or the other in every such block; stops at the first problem and sends nothing more.
     */
    suspend fun writeChannels(model: String, before: ByteArray, after: ByteArray, progress: (Int, Int) -> Unit) {
        writeAttempted = false
        session { found ->
            if (found != model) throw RadioError("These channels are from \"$model\" but the radio says it is \"$found\". Nothing was written.")
            val addrs = rtWritePlan(before, after)
            val total = addrs.size * 2
            addrs.forEachIndexed { i, a ->
                val now = readBlock(0x52, a)
                if (!now.contentEquals(before.copyOfRange(a, a + RT_BLOCK)) && !now.contentEquals(after.copyOfRange(a, a + RT_BLOCK)))
                    throw RadioError("The radio's channels have changed since they were last read, so nothing was written. Read the radio again.")
                progress(i + 1, total)
            }
            flush()
            // A radio that missed part of a block would take whatever came next as the rest of it.
            inProgramMode = false
            addrs.forEachIndexed { i, a ->
                val what = "Writing %04x".format(a)
                if (buf.isNotEmpty()) throw RadioError("$what: unexpected data from the radio (${hex(buf.toByteArray())})")
                val frame = byteArrayOf(0x57, (a shr 8).toByte(), a.toByte(), RT_BLOCK.toByte()) + rtXor(after.copyOfRange(a, a + RT_BLOCK), key)
                writeAttempted = true
                send(frame)
                val ack = take(1, quietMs * 3, what)
                if (ack[0] != 6.toByte()) { writeProblem = true; throw RadioError("$what: the radio answered ${hex(ack + buf.toByteArray())}") }
                progress(addrs.size + i + 1, total)
            }
            inProgramMode = true
        }
    }

    /** Re-reads every 4 KB flash sector that holds one of [blocks]; returns the blocks that differ from [want]. */
    suspend fun verify(want: ByteArray, blocks: List<Int>): Set<Int> = session {
        val all = blocks.map { it - it % RT_SECTOR }.distinct()
            .flatMap { s -> (s until s + RT_SECTOR step RT_BLOCK) }.filter { it < RT_WRITABLE }
        all.filter { a -> !readBlock(0x52, a).contentEquals(want.copyOfRange(a, a + RT_BLOCK)) }.toSet()
    }
}
