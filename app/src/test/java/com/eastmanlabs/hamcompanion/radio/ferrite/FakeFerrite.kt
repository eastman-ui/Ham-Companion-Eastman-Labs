package com.eastmanlabs.hamcompanion.radio.ferrite

import com.eastmanlabs.hamcompanion.radio.rt950.Rt950Port
import kotlinx.coroutines.channels.Channel

/** A pretend Ferrite v0.9.18 radio speaking the link protocol, answering in 20-byte BLE pieces. */
class FakeFerrite(var pin: String? = null) : Rt950Port, AutoCloseable {
    private var ch = Channel<ByteArray>(Channel.UNLIMITED)
    override val incoming get() = ch
    override val log: (String) -> Unit = {}
    val channels = sortedMapOf(990 to FE_CH990.copyOf())
    val zones = sortedMapOf(0 to FE_ZONE0.copyOf())
    var battery = 64
    /** The build's flavour HELLO ends with ("hiram", "xl"), or null as standard Ferrite, which sends none. */
    var flavour: String? = null
    /** On Hiram: the standard build with APRS, which has no RAD950 mode and so doesn't know its COOP_RX poll. */
    var hiramAprs = false
    /** Status to answer the COOP_RX poll with instead, such as busy. */
    var coopStatus: Int? = null
    /** True: firmware that agrees to the fast Bluetooth rate. */
    var takesFast = false
    /** How many times the Bluetooth chip was switched to the fast rate. */
    var speedUps = 0
    /** Answers lost after the switch, as when it didn't take and the radio has to fall back. */
    var lostAfterSpeedUp = 0
    override val canSpeedUp get() = true
    override suspend fun speedUp() {
        speedUps++; dropAnswers = lostAfterSpeedUp
        ch.trySend("!!!!".toByteArray() + ByteArray(16) { (it * 7).toByte() }) // the chip's own answer, not a frame
    }
    var closed = false
    override fun close() { closed = true }
    val flavours = mutableListOf<String>()
    override fun flavour(name: String) { flavours += name }
    /** Slots A, B, C: A 146.520 VFO active, B channel 990, C 144.390 VFO. */
    val slotState = arrayOf(
        FerriteSlot(0, true, null, 146_520_000, 0, 2, 0, 0, 0, 0),
        FerriteSlot(1, false, 990, 162_400_000, 0, 2, 0, 0, 0, 0),
        FerriteSlot(2, false, null, 144_390_000, 0, 2, 0, 0, 0, 0))
    /** Next SLOT write is refused as invalid with this reason. */
    var refuseSlot: String? = null
    val slotWrites = mutableListOf<ByteArray>()
    /** Hybrid mode: frames held by the app, frames it sent, busy answers to give. */
    var framesHeld = false
    val sentFrames = mutableListOf<ByteArray>()
    var busyNextFrame = 0
    val subscribes = mutableListOf<Int>()
    /** APRS mode (0 5 3) is KISS on the cable: HELLO works, Hybrid mode is refused with a reason. */
    var kissOnCable = false
    /** The radio's APRS messages, newest first: to us?, state (2 pending, 3 acked, 4 retrying, 7 cancelled), station, text. */
    class Msg(val inbound: Boolean, var state: Int, val peer: String, val text: String)
    val messages = mutableListOf<Msg>()
    /** Stop requests are answered but nothing stops. */
    var ignoreStop = false
    /** False: firmware that doesn't know the message list. */
    var hasMessages = true
    private var txBuf = ByteArray(0)
    /** The APRS record (138 bytes): frequency 28878 x 5 kHz = 144.390 at bytes 0-1, top byte at 129. */
    var aprsRecord = ByteArray(138).also { it.put16(0, 28878); it[2] = 1; it[4] = 2; it[8] = 'W'.code.toByte() }
    val aprsWrites = mutableListOf<ByteArray>()
    /** Runs after each completed APRS record write. */
    var afterAprsWrite: (() -> Unit)? = null
    private var aprsBuf = ByteArray(0)
    val types = mutableListOf<Int>()
    var auths = 0
    var cutNextAnswer = false
    /** The next N requests reach the radio damaged: it answers "bad frame" and does nothing. */
    var garbled = 0
    var dropAnswers = 0
    var ignoreWriteMany = false
    /** Newer firmware: a zone record read back ends with its channel count. */
    var zoneCounts = false
    /** The radio stops answering after this many more WRITE_MANY requests. */
    var dieAfterWrites = -1
    /** Hiram JS8 screen text returned by UI/MORE, and the last free-text or answer the app sent. */
    var uiText = HUB_UI
    /** When false, UI is an unknown request, as on a radio that doesn't offer the screen readback. */
    var uiSupported = true
    var js8Sent: String? = null
    val js8Sends = mutableListOf<String>()
    var js8Band: Int? = null
    private var js8FtxtReads = 0
    var js8Answered: Int? = null
    var js8Cq = false
    var js8Halted = false
    val keys = mutableListOf<Int>()
    private var uiRest = ""
    /** The next N Live View updates lose a piece on the way (checksum fails), as over Bluetooth. */
    var breakEvents = 0
    /** Runs once, after the first READ_MANY of channels: a keypad edit between read and write. */
    var afterFirstChannelRead: (() -> Unit)? = null
    private var authed = false
    private var writing = false
    private val part = mutableListOf<Byte>()

    /** The radio hears [frame]: pushed as EVENT kind 9 parts of [part] bytes; [cut] drops the parts after the first. */
    fun hear(frame: ByteArray, part: Int = 200, cut: Boolean = false) {
        var off = 0
        while (off < frame.size) {
            val n = minOf(part, frame.size - off)
            push(0x51, 0, byteArrayOf(9) + le(frame.size) + le(off) + frame.copyOfRange(off, off + n))
            off += n
            if (cut) return
        }
    }

    override suspend fun reopen() { ch.close(); ch = Channel(Channel.UNLIMITED); authed = false }

    override suspend fun write(bytes: ByteArray) {
        kotlinx.coroutines.yield() // like a BLE write: a cancelled caller stops here
        for (b in bytes) {
            if (b != 0.toByte()) { part += b; continue }
            val f = if (part.isEmpty()) null else decodeFrame(part.toByteArray())
            part.clear()
            if (f != null) answer(f)
        }
    }

    private fun push(type: Int, seq: Int, p: ByteArray) {
        var out = encodeFrame(type, seq, p)
        if (cutNextAnswer) { cutNextAnswer = false; out = out.copyOf(out.size / 2) }
        out.toList().chunked(20).forEach { ch.trySend(it.toByteArray()) }
    }

    private fun le(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte())
    /** Zones are numbered from 0 with no gaps, so the list length is one past the last zone. */
    private fun zoneCount() = (zones.keys.maxOrNull() ?: -1) + 1

    private fun answer(f: FerriteFrame) {
        if (garbled > 0) { garbled--; push(f.type or 0x80, f.seq, byteArrayOf(1)); return }
        types += f.type
        if (dropAnswers > 0) { dropAnswers--; return }
        if (ignoreWriteMany && f.type == 0x18) return
        val p = f.payload
        fun ok(body: ByteArray = byteArrayOf()) = push(f.type or 0x80, f.seq, byteArrayOf(0) + body)
        fun status(s: Int) = push(f.type or 0x80, f.seq, byteArrayOf(s.toByte()))
        val locked = pin != null && !authed
        when (f.type) {
            0x01 -> ok(byteArrayOf(1, 0xF0.toByte(), if (locked) 0 else 1, 7) + "v0.9.18".toByteArray() + byteArrayOf(1, 2, 3, 3) +
                // the lists generation (u32), then only on a flavoured build: the model, and the flavour (length, text)
                (flavour?.let { byteArrayOf(9, 0, 0, 0, 1, it.length.toByte()) + it.toByteArray() } ?: byteArrayOf(9, 0, 0, 0)))
            0x04 -> { auths++; if (String(p, Charsets.US_ASCII) == pin) { authed = true; ok() } else status(4) }
            else -> if (locked) status(5) else when (f.type) {
                0x15 -> {
                    val m = if (p[0].toInt() == 2) channels else zones
                    // Firmware USED count is 4000 channels, or the zone count (zones 0 .. count-1).
                    val total = if (p[0].toInt() == 2) FE_MAX_CHANNELS else zoneCount()
                    val first = p.u16(1)
                    if (first > total) { status(3); return }
                    val n = minOf(total - first, 1600)
                    val bits = ByteArray(n / 8 + 1)
                    for (k in m.keys) if (k in first until first + n) bits[(k - first) / 8] = (bits[(k - first) / 8].toInt() or (1 shl ((k - first) % 8))).toByte()
                    ok(le(total) + le(first) + bits)
                }
                0x17 -> {
                    val m = if (p[0].toInt() == 2) channels else zones
                    val total = if (p[0].toInt() == 2) FE_MAX_CHANNELS else zoneCount()
                    val first = p.u16(1); val count = p.u16(3)
                    // Past the last index the radio answers ok with next = first and no records (LINK-40).
                    val end = minOf(first + count, total)
                    val next = if (first >= total) first else end
                    var body = le(next)
                    for ((k, r) in m) if (k in first until end) {
                        val v = if (m === zones && zoneCounts) r.copyOf(26) + le(channels.values.count { it.u16(2) == k }) else r
                        body += le(k) + byteArrayOf(v.size.toByte()) + v
                    }
                    ok(body)
                    if (p[0].toInt() == 2) afterFirstChannelRead?.let { afterFirstChannelRead = null; it() }
                }
                0x16 -> {
                    val n = p[0].toInt()
                    if (p.size > 1) {
                        slotWrites += p
                        val why = refuseSlot
                        if (why != null) { refuseSlot = null; push(f.type or 0x80, f.seq, byteArrayOf(9, 0) + why.toByteArray()); return }
                        if (p[1].toInt() != 0x61) { push(f.type or 0x80, f.seq, byteArrayOf(9, 0) + "mask".toByteArray()); return }
                        val hz = (p.u16(2).toLong() or (p.u16(4).toLong() shl 16)) * 10
                        for (i in slotState.indices) slotState[i] = slotState[i].copy(active = i == n)
                        slotState[n] = slotState[n].copy(hz = hz, channel = null, active = true)
                    }
                    ok(encodeSlot(slotState[n]))
                }
                0x10 -> {
                    if (p[0].toInt() != 5) { status(3); return }
                    val off = p.u16(3); val max = p[5].toInt() and 0xFF
                    ok(le(aprsRecord.size) + aprsRecord.copyOfRange(off, minOf(off + max, aprsRecord.size)))
                }
                0x11 -> {
                    if (p[0].toInt() != 5) { status(3); return }
                    val off = p.u16(3); val total = p.u16(5)
                    if (off == 0) aprsBuf = ByteArray(total)
                    p.copyOfRange(7, p.size).copyInto(aprsBuf, off)
                    if (off + p.size - 7 >= total) { aprsRecord = aprsBuf.copyOf(); aprsWrites += aprsRecord.copyOf(); afterAprsWrite?.invoke() }
                    ok()
                }
                0x3B -> {
                    check(framesHeld) { "FRAME without holding the frames" }
                    if (busyNextFrame > 0) { busyNextFrame--; status(7); return }
                    val total = p.u16(0); val off = p.u16(2)
                    if (off == 0) txBuf = ByteArray(0)
                    if (off != txBuf.size) { status(9); return }
                    txBuf += p.copyOfRange(4, p.size)
                    if (txBuf.size >= total) { sentFrames += txBuf.copyOf(total); txBuf = ByteArray(0) }
                    ok(le(minOf(off + p.size - 4, total)))
                }
                0x53 -> {
                    if (!hasMessages) { status(2); return }
                    var body = le(messages.size)
                    for (m in messages.drop(p.u16(0))) {
                        val rec = byteArrayOf(if (m.inbound) 1 else 0, m.state.toByte(), 1, 9, 0, 0, 0, m.peer.length.toByte()) + m.peer.toByteArray() +
                            byteArrayOf(m.text.length.toByte()) + m.text.toByteArray()
                        if (body.size + rec.size > 200) break
                        body += rec
                    }
                    ok(body)
                }
                0x55 -> {
                    val n = p[0].toInt(); val to = String(p, 1, n); val text = String(p, 2 + n, p[1 + n].toInt())
                    val m = messages.firstOrNull { !it.inbound && it.state in setOf(2, 4) && it.peer == to && it.text == text }
                    if (m == null) { push(f.type or 0x80, f.seq, byteArrayOf(9) + "not being sent".toByteArray()); return }
                    if (!ignoreStop) m.state = 7
                    ok()
                }
                0x20 -> if (takesFast && p.contentEquals(byteArrayOf(0, 0xC2.toByte(), 1, 0))) ok() else status(4)
                0x13 -> { writing = true; ok() }
                0x14 -> { writing = false; ok() }
                0x12 -> {
                    check(writing) { "DELETE outside BEGIN/END" }
                    check(p[0].toInt() == 3) { "only zones are deleted this way" }
                    val z = p.u16(1)
                    if (z >= zoneCount()) { status(8); return }
                    zones.remove(z) // an earlier zone leaves a gap; its channels go to no zone
                    channels.values.filter { it.u16(2) == z }.forEach { it.put16(2, FE_NO_ZONE) }
                    ok()
                }
                0x18 -> {
                    if (dieAfterWrites == 0) return
                    if (dieAfterWrites > 0) dieAfterWrites--
                    check(writing) { "WRITE_MANY outside BEGIN/END" }
                    val m = if (p[0].toInt() == 2) channels else zones
                    var i = 1
                    while (i < p.size) {
                        val n = p.u16(i); val len = p[i + 2].toInt() and 0xFF
                        val rec = p.copyOfRange(i + 3, i + 3 + len)
                        if (m === channels && len > 0) {
                            val z = rec.u16(2)
                            check(z == FE_NO_ZONE || z in zones) { "channel $n into missing zone $z" }
                            check(z == FE_NO_ZONE || channels.count { (k, v) -> k != n && v.u16(2) == z } < FE_ZONE_MAX) { "zone $z full" }
                        }
                        if (len == 0) m.remove(n) else m[n] = rec
                        i += 3 + len
                    }
                    ok()
                }
                0x50 -> if (kissOnCable && p[0].toInt() and 0x80 != 0) push(f.type or 0x80, f.seq, byteArrayOf(9) + "KISS on: one engine at a time".toByteArray()) else {
                    subscribes += p[0].toInt() and 0xFF
                    framesHeld = p[0].toInt() and 0x80 != 0
                    ok(byteArrayOf(p[0], 1))
                    if (p[0].toInt() and 4 != 0) {
                        val text = byteArrayOf(0x18) + "0 scan=0".toByteArray() + byteArrayOf(0x1B) + "$battery low=0".toByteArray() + byteArrayOf(0x12) + "0".toByteArray()
                        if (breakEvents > 0) {
                            breakEvents--
                            val bad = encodeFrame(0x51, 1, byteArrayOf(4, 1, 1, 0, 0, 1, 0, text.size.toByte()) + text)
                            bad[5] = if (bad[5] == 0x41.toByte()) 0x42 else 0x41
                            bad.toList().chunked(20).forEach { ch.trySend(it.toByteArray()) }
                        } else push(0x51, 1, byteArrayOf(4, 1, 1, 0, 0, 1, 0, text.size.toByte()) + text)
                    }
                }
                0x33 -> {
                    if (!uiSupported) { status(2); return }
                    if (uiText.contains("stage=ftxt")) {
                        js8FtxtReads++
                        if (js8FtxtReads > 1) uiText = uiText.replace("stage=ftxt", "stage=idle")
                    }
                    uiRest = uiText
                    val chunk = uiRest.take(180)
                    uiRest = uiRest.drop(chunk.length)
                    ok(byteArrayOf(if (uiRest.isEmpty()) 0 else 1) + chunk.toByteArray(Charsets.ISO_8859_1))
                }
                0x32 -> {
                    val chunk = uiRest.take(180)
                    uiRest = uiRest.drop(chunk.length)
                    ok(byteArrayOf(if (uiRest.isEmpty()) 0 else 1) + chunk.toByteArray(Charsets.ISO_8859_1))
                }
                0x30 -> {
                    if (p.size < 2 || p[1].toInt() != 2) { status(3); return }
                    keys += p[0].toInt() and 0xFF
                    when (p[0].toInt() and 0xFF) {
                        14 -> if (uiText.contains("HUB") || uiText.contains("Hub")) uiText = JS8_UI
                        9 -> uiText = if (uiText.contains("JS8")) HUB_UI else HUB_UI
                        10 -> if (uiText.contains("JS8")) js8Cq = true
                        17 -> if (uiText.contains("JS8")) { js8Halted = true; uiText = uiText.replace("stage=ftxt", "stage=idle") }
                    }
                    ok()
                }
                0x67 -> {
                    if (!uiText.contains("JS8")) { status(3); return }
                    if (p.size == 2 && p[0].toInt() == 18) {
                        val idx = p[1].toInt() and 0xFF
                        val band = JS8_BANDS.getOrNull(idx) ?: run { status(3); return }
                        js8Band = idx
                        uiText = uiText.replace(Regex("dial=\\d+"), "dial=${band.hz / 10}")
                        val hz = band.hz
                        ok(byteArrayOf(hz.toByte(), (hz shr 8).toByte(), (hz shr 16).toByte(), (hz shr 24).toByte()))
                        return
                    }
                    if (p.size < 2 || p[0].toInt() != 14) { status(3); return }
                    when (p[1].toInt()) {
                        3 -> {
                            js8Sent = String(p, 2, p.size - 2, Charsets.US_ASCII)
                            js8Sends += js8Sent!!
                            js8FtxtReads = 0
                            uiText = uiText.replace("stage=idle", "stage=ftxt")
                            ok()
                        }
                        4 -> { js8Answered = p[2].toInt() and 0xFF; ok() }
                        else -> status(3)
                    }
                }
                0x65 -> coopStatus?.let { status(it) } ?: if (flavour == "hiram" && !hiramAprs) ok(ByteArray(15).also { it[0] = 1 }) else status(2)
                else -> status(2)
            }
        }
    }
}

/** Hiram Hub, as UI readback prints it. */
const val HUB_UI = "screen hiram.hub \"Hiram Hub\" title=\"HIRAM HUB\"\n"

/** A Hiram JS8 operate screen, as UI readback prints it. */
const val JS8_UI = """screen rad950.operate "JS8" title="JS8"
rad950 operate utc=1 clk=gps unc=20 dial=1407800 pwr=1
ft8 on=1 stage=idle hz=1500 rows=1 slot_ms=4200 tries=0 par=0 auto=0
ft8_row 0 -8dB 1480Hz "N0CALL HELLO"
"""

/** The 19-byte SLOT answer body for [s]. */
fun encodeSlot(s: FerriteSlot): ByteArray {
    val b = ByteArray(19)
    b[0] = s.slot.toByte(); b[1] = if (s.active) 1 else 0
    b.put16(2, s.channel ?: 0xFFFF)
    val f = (s.hz / 10).toInt(); b.put16(4, f and 0xFFFF); b.put16(6, f ushr 16)
    b[8] = s.mode.toByte(); b[9] = s.power.toByte()
    b.put16(10, s.rxTone); b.put16(12, s.txTone)
    val o = (s.offsetHz / 10).toInt(); b.put16(14, o and 0xFFFF); b.put16(16, o ushr 16)
    b[18] = s.flags.toByte()
    return b
}
