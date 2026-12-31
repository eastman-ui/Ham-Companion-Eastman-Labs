package com.eastmanlabs.hamcompanion.radio

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

/** Scripted UV-Pro for tests: answers the programming commands from in-memory groups. */
class FakeRadio(
    groups: List<List<RfChannel>>,
    var current: Int = 0,
    var reportsGroup: Boolean = true,
    var switchDelayPolls: Int = 1,
) : RadioLink {
    val groups: MutableList<MutableList<ByteArray>> = groups.map { g -> g.map { it.encode() }.toMutableList() }.toMutableList()
    val sent = mutableListOf<ByteArray>()
    val writes = mutableListOf<Pair<Int, Int>>()
    var corruptWriteAt: Int? = null   // 1-based write number whose stored bytes differ from what was sent
    var dropAfterWrites: Int? = null  // throw "Disconnected" on the write after this many
    var rawOverride: MutableMap<Pair<Int, Int>, ByteArray> = mutableMapOf() // (group, slot) → raw record bytes returned
    var batteryPercent = 82
    var sendDataStatus = 0                    // HT_SEND_DATA reply status the fake answers with
    val transmitted = mutableListOf<ByteArray>() // HT_SEND_DATA bodies, in order
    var rssi: Int? = -65
    val groupNames = mutableMapOf<Int, String>()
    var kissOn = false                       // radio's KISS TNC setting, as READ_SETTINGS reports it
    var squelch = 2
    var keys = true                          // false: accepts packets but never transmits
    var pttLock = false
    private var justSent = false
    /** Settings that choose the channel: A and B, dual watch (0 off, 1 = A, 2 = B selected), scan. 252 = VFO. */
    var chA = 0; var chB = 0; var dual = 0; var scan = false
    /** The real status keeps the old channel number after a change until a signal is heard. Null: up to date. */
    var staleChannel: Int? = null
    private val shown get() = staleChannel ?: selected
    val selected get() = if (dual == 2) chB else chA
    var ignoresChannelWrites = false
    var forcesFlag = false                   // the real one has flag 0x40 set in every slot, whatever was written
    var ignoresSettings = false              // says yes to WRITE_SETTINGS and changes nothing
    val settingsWrites = mutableListOf<ByteArray>()
    val settingsBody get() = BitWriter().put((chA and 15).toLong(), 4).put((chB and 15).toLong(), 4).put(if (scan) 1 else 0, 1).put(1, 1).put(dual.toLong(), 2)
        .put(squelch.toLong(), 4).put(0, 45).put(if (pttLock) 1 else 0, 1).put(0, 8).put(if (kissOn) 1 else 0, 1).put(0, 1)
        .put((chA shr 4).toLong(), 4).put((chB shr 4).toLong(), 4).bytes() + ByteArray(12) { (it + 1).toByte() }
    var settingsFail = false                 // READ_SETTINGS gets no answer
    val kissWrites = mutableListOf<ByteArray>() // bytes written to the KISS service
    override suspend fun writeKiss(bytes: ByteArray) { kissWrites += bytes; justSent = true }
    var kissReceive = false
    override val hasKissSetting = true
    override suspend fun startKissReceive() { kissReceive = true }
    override suspend fun readRssi(): Int? = rssi
    var onCall: (() -> Unit)? = null  // runs before every call(); lets tests observe or inject failures
    private var pending: Int? = null
    private var pollsLeft = 0

    override val frames = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64)
    override val connectionState = MutableStateFlow(LinkState.Connected)
    override var connectedAddress: String? = "AA:BB"
    val connects = mutableListOf<String>()
    override suspend fun connect(address: String) { connects += address; connectedAddress = address; connectionState.value = LinkState.Connected }
    override suspend fun startAprsReceive() = send(encodeRegisterEvent(EVENT_HT_STATUS_CHANGED))
    override suspend fun position(): Pair<Double, Double>? = null
    override fun close() { connectionState.value = LinkState.Off; connectedAddress = null }

    fun channel(group: Int, slot: Int) = decodeRfChannel(groups[group][slot])!!

    private fun reply(cmd: Int, body: ByteArray) = byteArrayOf(0, 2, (0x80 or (cmd shr 8)).toByte(), cmd.toByte()) + body
    private fun command(msg: ByteArray) = ((msg[2].toInt() and 0x7F) shl 8) or (msg[3].toInt() and 0xFF)

    override suspend fun send(msg: ByteArray) {
        sent += msg
        if (command(msg) == 60) { pending = msg[4].toInt(); pollsLeft = switchDelayPolls }
    }

    override suspend fun call(msg: ByteArray, replyCommand: Int, timeoutMs: Long): ByteArray {
        onCall?.invoke()
        sent += msg
        val c = command(msg)
        return when (c) {
            4 -> reply(4, BitWriter().put(0, 8).put(1, 8).put(0x0102, 16).put(1, 8).put(0x0105, 16).put(0, 6)
                .put(groups.size.toLong(), 6).put(0, 4).put(groups[0].size.toLong(), 8).put(0, 8).bytes())
            20 -> {
                pending?.let { if (--pollsLeft <= 0) { current = it; pending = null } }
                val base = BitWriter().put(0, 8).put(if (justSent && keys) 0xC0 else 0x80, 8).put((shown and 15).toLong(), 4).put(0, 4)
                justSent = false
                reply(20, if (reportsGroup) base.put(0, 4).put(current.toLong(), 6).put((shown shr 4).toLong(), 4).put(0, 2).bytes() else base.bytes())
            }
            31 -> { justSent = true; transmitted += msg.copyOfRange(4, msg.size); reply(31, byteArrayOf(sendDataStatus.toByte())) }
            5 -> reply(5, byteArrayOf(0, 0, 4, batteryPercent.toByte()))
            10 -> if (settingsFail) throw RadioError("No reply") else
                reply(10, byteArrayOf(0) + settingsBody)
            11 -> {
                val b = msg.copyOfRange(4, msg.size); settingsWrites += b
                if (!ignoresSettings) {
                    // Like the real one: with dual watch on, only the selected side's channel changes.
                    val d = (b[1].toInt() shr 4) and 3
                    if (d != 2) chA = (b[9].toInt() and 0xF0) or ((b[0].toInt() and 0xF0) shr 4)
                    if (d != 1) chB = ((b[9].toInt() and 0x0F) shl 4) or (b[0].toInt() and 0x0F)
                    dual = d; scan = b[1].toInt() and 0x80 != 0
                }
                reply(11, byteArrayOf(0))
            }
            39 -> reply(39, byteArrayOf(0) + band(136, 174) + band(400, 520) + ByteArray(4))
            73 -> reply(73, byteArrayOf(0, msg[4]) + (groupNames[msg[4].toInt()] ?: "G${msg[4] + 1}").toByteArray().copyOf(10))
            59 -> { groupNames[msg[4].toInt()] = String(msg.copyOfRange(5, 15)).trimEnd('\u0000'); reply(59, byteArrayOf(0)) }
            13 -> {
                val slot = msg[4].toInt()
                val raw = rawOverride[current to slot] ?: groups[current].getOrNull(slot) ?: return reply(13, byteArrayOf(5))
                reply(13, byteArrayOf(0) + raw)
            }
            14 -> {
                dropAfterWrites?.let { if (writes.size >= it) { connectionState.value = LinkState.Off; throw RadioError("Disconnected") } }
                val rec = msg.copyOfRange(4, msg.size)
                val slot = rec[0].toInt() and 0xFF
                if (forcesFlag) rec[13] = (rec[13].toInt() or 0x04).toByte()
                writes += current to slot
                if (!ignoresChannelWrites) groups[current][slot] = if (corruptWriteAt == writes.size) rec.copyOf().also { it[20] = (it[20] + 1).toByte() } else rec
                reply(14, byteArrayOf(0, slot.toByte()))
            }
            else -> throw RadioError("No reply from the radio. Sent ${msg.joinToString("") { "%02x".format(it) }}")
        }
    }

    private fun band(lo: Int, hi: Int) =
        byteArrayOf(((2 shl 6) or (lo shr 8)).toByte(), lo.toByte(), (hi shr 8).toByte(), hi.toByte())
}

/** Test channel: [slot] in a group; empty when [rxHz] is 0. */
fun ch(slot: Int, name: String = "CH${slot + 1}", rxHz: Long = 146_520_000, txHz: Long = rxHz): RfChannel =
    decodeRfChannel(record(id = slot, rxHz = rxHz, txHz = txHz, txSub = 0, name = name))!!

fun emptyCh(slot: Int) = ch(slot, name = "", rxHz = 0)
