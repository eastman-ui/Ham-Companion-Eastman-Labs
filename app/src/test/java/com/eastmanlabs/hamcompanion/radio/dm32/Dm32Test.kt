package com.eastmanlabs.hamcompanion.radio.dm32

import com.eastmanlabs.hamcompanion.radio.ChannelSound
import com.eastmanlabs.hamcompanion.radio.RadioError
import com.eastmanlabs.hamcompanion.radio.RadioFiles
import com.eastmanlabs.hamcompanion.radio.RadioModel
import com.eastmanlabs.hamcompanion.radio.RadioSnapshot
import com.eastmanlabs.hamcompanion.export.Channel
import com.eastmanlabs.hamcompanion.radio.WriteResult
import com.eastmanlabs.hamcompanion.radio.restoreChanges
import com.eastmanlabs.hamcompanion.staging.ChannelPlan
import com.eastmanlabs.hamcompanion.staging.NOTE_TG_GUESS
import com.eastmanlabs.hamcompanion.staging.OldChannel
import com.eastmanlabs.hamcompanion.station.DmrTarget
import com.eastmanlabs.hamcompanion.station.dmrNote
import com.eastmanlabs.hamcompanion.staging.channelsToSave
import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.Tone
import org.junit.Assert.assertNotNull
import java.time.LocalDate
import com.eastmanlabs.hamcompanion.radio.ferrite.FE_NO_ZONE
import com.eastmanlabs.hamcompanion.staging.offsetTone
import com.eastmanlabs.hamcompanion.winlink.CABLE_IN_USE
import com.eastmanlabs.hamcompanion.winlink.RadioCable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException

private fun ByteArray.put(at: Int, vararg b: Int) = apply { b.forEachIndexed { i, x -> this[at + i] = x.toByte() } }
private fun ByteArray.put(at: Int, s: String) = apply { s.toByteArray().copyInto(this, at) }
private fun ff(n: Int) = ByteArray(n) { -1 }

/** A radio on the end of a cable. [answer] gets each request whole. Its clock runs only while the app waits. */
private class FakeRadio(private val step: Int = 200, val answer: (ByteArray) -> ByteArray) : RadioCable {
    val asked = mutableListOf<ByteArray>()
    var clock = 0L
    var closed = false
    private var out = ByteArray(0)
    override fun write(bytes: ByteArray, n: Int) { bytes.copyOf(n).let { asked += it; out += answer(it) } }
    override fun read(buf: ByteArray): Int {
        if (out.isEmpty()) { clock += 100; return 0 }
        val n = minOf(step, out.size); clock += n / 11; out.copyInto(buf, 0, 0, n); out = out.copyOfRange(n, out.size); return n
    }
    override fun close() { closed = true }
}

/** Baofeng's firmware over [flash], which starts at 0. */
private class Factory(val flash: ByteArray, val status: ByteArray = byteArrayOf(0x50, 0, 0)) : (ByteArray) -> ByteArray {
    var inside = false
    /** Reads answered with a byte missing before they come out right. */
    var short = 0
    /** Reads answered whole, but for another address. */
    var astray = 0
    override fun invoke(q: ByteArray): ByteArray {
        val word = String(q, Charsets.ISO_8859_1)
        return when {
            inside && q[0] == 'R'.code.toByte() && q.size == 6 -> {
                val a = u(q[1]) or (u(q[2]) shl 8) or (u(q[3]) shl 16); val n = u(q[4]) or (u(q[5]) shl 8)
                (byteArrayOf('W'.code.toByte()) + q.copyOfRange(1, 6) + flash.copyOfRange(a, a + n)).let { if (short-- > 0) it.copyOf(it.size - 1) else if (n > 1 && astray-- > 0) it.put(1, 1) else it }
            }
            word == "PSEARCH" -> byteArrayOf(6) + "DP570UV".toByteArray()
            word == "PASSSTA" -> status
            word == "SYSINFO" -> byteArrayOf(6)
            q.contentEquals(byteArrayOf(0x56, 0, 0, 0, 1)) -> byteArrayOf(0x56, 0, 14) + "DM32.01.01.049".toByteArray()
            q.contentEquals(byteArrayOf(0x56, 0, 0, 0, 10)) -> byteArrayOf(0x56, 0, 8) + ByteArray(8).put(0, 0, 0x10, 0, 0, 0xFF, 0x8F, 0x0C, 0)
            word.endsWith("PROGRAM") && q.size == 12 -> byteArrayOf(6)
            q.contentEquals(byteArrayOf(2)) -> ff(8)
            q.contentEquals(byteArrayOf(6)) -> { inside = true; byteArrayOf(6) }
            else -> ByteArray(0)
        }
    }
}

/** RadioFoundry, which keeps its own [flash] from 0x700000 and leaves what Baofeng's firmware had ([before]) at the bottom. Writes follow its published rules. */
private class Foundry(val flash: ByteArray, val before: ByteArray = ff(0xC9000)) : (ByteArray) -> ByteArray {
    private var sector: ByteArray? = null
    private var at = 0
    val stored = mutableListOf<Int>()
    var closed = 0
    /** Sectors it stores before the cable goes dead. */
    var dies = Int.MAX_VALUE
    /** Data blocks that arrive with a wrong byte. */
    var garbled = 0
    var refuses = false

    private fun write(q: ByteArray): ByteArray {
        val ok = q.copyOf(2); val no = "-".toByteArray()
        if (stored.size >= dies) return ByteArray(0)
        when (u(q[1])) {
            1 -> {
                at = ((u(q[2]) shl 16) or (u(q[3]) shl 8) or u(q[4])) * 0x1000
                if (sector != null || refuses || at < 0x700000 || at in 0x710000 until 0x720000) { sector = null; return no }
                sector = flash.copyOfRange(at - 0x700000, at - 0x700000 + 0x1000)
            }
            2 -> {
                val s = sector ?: return no
                val a = (2..5).fold(0) { v, i -> (v shl 8) or u(q[i]) }; val n = (u(q[6]) shl 8) or u(q[7])
                assertEquals(q.size, 8 + n)
                for (i in 0 until n) if (a + i in at until at + 0x1000) s[a + i - at] = if (i == 5 && garbled-- > 0) 0x55 else q[8 + i]
            }
            3 -> { (sector ?: return no).copyInto(flash, at - 0x700000); sector = null; stored += at }
            else -> return no
        }
        return ok
    }

    override fun invoke(q: ByteArray): ByteArray {
        if (q[0] == 'X'.code.toByte()) return write(q)
        if (q.contentEquals(byteArrayOf('C'.code.toByte(), 5))) { closed++; sector = null; return if (stored.size >= dies) ByteArray(0) else "-".toByteArray() }
        if (q.size != 8 || q[0] != 'R'.code.toByte()) return ByteArray(0)
        val a = (2..5).fold(0) { v, i -> (v shl 8) or u(q[i]) }; val n = (u(q[6]) shl 8) or u(q[7])
        val b = when (u(q[1])) {
            9 -> ByteArray(46).put(0, 3, 0, 0, 0, 4).put(8, "0.9.2").put(24, "20261220120000")
            1 -> minOf(n, 2_045).let { if (a >= 0x700000) flash.copyOfRange(a - 0x700000, a - 0x700000 + it) else before.copyOfRange(a, a + it) }
            else -> return "-".toByteArray()
        }
        return byteArrayOf('R'.code.toByte(), (b.size shr 8).toByte(), b.size.toByte()) + b
    }
}

private class WaveX(val zones: List<Pair<ByteArray, List<ByteArray>>>, val old: Boolean = false) : (ByteArray) -> ByteArray {
    override fun invoke(q: ByteArray): ByteArray {
        if (q.size < 6 || u(q[0]) != 0xAB || u(q[1]) != 0xCD || q.drop(2).dropLast(1).sum().toByte() != q.last()) return ByteArray(0)
        val p = q.copyOfRange(5, q.size - 1)
        val a = when (q[2].toInt().toChar()) {
            'I' -> ByteArray(40).put(0, "WAVEX DM-32 1.8")
            'k' -> if (old) ByteArray(1) else zones.drop(u(p[0])).take(2).let { some -> byteArrayOf(zones.size.toByte(), p[0], some.size.toByte()) + some.map { it.first }.fold(ByteArray(0), ByteArray::plus) }
            'c' -> (u(p[1]) or (u(p[2]) shl 8)).let { i -> zones[u(p[0])].second.drop(i).take(25).let { some -> p + byteArrayOf(some.size.toByte()) + some.fold(ByteArray(0), ByteArray::plus) } }
            else -> ByteArray(1)
        }
        val body = byteArrayOf((q[2].toInt() or 0x80).toByte(), a.size.toByte(), (a.size shr 8).toByte()) + a
        return byteArrayOf(0xAB.toByte(), 0xCD.toByte()) + body + body.sum().toByte()
    }
}

@RunWith(RobolectricTestRunner::class)
class Dm32Test {
    @get:Rule val tmp = TemporaryFolder()
    private val notes = mutableListOf<String>()

    private fun read(r: FakeRadio): RadioSnapshot = runBlocking {
        val (firmware, image) = Dm32Session(Dm32Line(r, { d, b -> notes += "$d ${b.size}" }, { r.clock }), { notes += it }, { r.clock += it }).read {}
        dm32Snapshot(DM32_ADDRESS, firmware, image, 1_000)
    }
    private fun problem(r: FakeRadio) = runCatching { read(r) }.exceptionOrNull().let { it as RadioError }.message!!
    private fun RadioSnapshot.ch(zone: Int, i: Int) = groups[zone].channels[i] as Dm32Channel

    private fun RadioSnapshot.used(zone: Int) = groups[zone].channels.filterNot { it.isEmpty }.map { it.nameText }

    private fun fm(name: String, rx: Double = 146.94, tx: Double = 146.34, tone: Tone = Tone.Ctcss(103.5), notes: String? = null) =
        Channel(name, Station("t", StationKind.Repeater, null, rx, tx, tone, Tone.None, "FM", 0.0, 0.0, null, notes, "t", LocalDate.of(2026, 1, 1)))
    private val files by lazy { RadioFiles(tmp.root) }
    /** Writes what [plan] does to a fresh read of [f], and checks a second read sees what the app says is there. */
    private fun write(f: Foundry, from: RadioSnapshot = read(FakeRadio(answer = f)), plan: ChannelPlan.() -> Unit): WriteResult = runBlocking {
        val r = FakeRadio(answer = f)
        Dm32Programmer({ r }, MutableStateFlow(null), { r.clock }, { r.clock += it }).write(from, ChannelPlan(from).apply(plan).changes, files)
    }.also { if (it.allOk) assertEquals(it.snapshot!!.groups, read(FakeRadio(answer = f)).groups) }

    @Test fun addsAChannelAndTouchesNothingElse() {
        val f = Foundry(foundryFlash()); val old = f.flash.copyOf()
        val r = write(f) { place(0, fm("Lookout Mtn"), 1, 2, null).getOrThrow() }
        assertNull(r.error); assertTrue(r.allOk)
        assertEquals(listOf("HOTSPOT", "SIMPLEX", "Lookout Mtn"), r.snapshot!!.used(0))
        with(r.snapshot.ch(0, 2)) { assertEquals(2, number); assertEquals(146_940_000L, rxHz); assertEquals(146_340_000L, txHz); assertEquals("103.5", toneText); assertEquals("", rxToneText); assertEquals(ChannelSound.Fm, sound); assertFalse(txDisabled) }
        // The record byte for byte, as RadioFoundry's own tools make one.
        val rec = ByteArray(56).also { it.fill(-1, 0, 16) }.put(0, "Lookout Mtn").put(0x10, 0, 0x40, 0x69, 0x14, 0, 0x40, 0x63, 0x14).put(0x20, 0xFF, 0xFF, 0x35, 0x10).put(0x28, 0x16).put(0x33, 2)
        assertArrayEquals(rec, f.flash.copyOfRange(0x3790 + 56, 0x3790 + 112))
        rec.copyInto(old, 0x3790 + 56); old.put(0x3780, 0b111).put(0x8030 + 0xB0 + 20, 2, 0)
        assertArrayEquals(old, f.flash) // and every other byte is as it was
        assertEquals(1, f.closed); assertTrue(r.backup!!.exists()); assertEquals(3, f.stored.size)
    }

    @Test fun everyWriteIsInsideTheChannelLists() {
        assertTrue(inOpenLists(0x3780, 1)); assertTrue(inOpenLists(0x9B1B0 + 7 * 0x1C10 - 1, 1)); assertTrue(inOpenLists(0x8010, OPEN_ZONES_SIZE))
        for ((a, n) in listOf(0x377F to 1, 0x5390 to 1, 0x538F to 2, 0x800F to 1, 0xAEF0 to 1, 0x9B1AF to 1, 0xAD620 to 1, 0 to 1, -0x700000 to 1, 0x3780 to 0)) assertFalse("%x".format(a), inOpenLists(a, n))
        val f = Foundry(foundryFlash())
        val s = runCatching { runBlocking { Dm32Session(Dm32Line(FakeRadio(answer = f), { _, _ -> }), {}).change(listOf(listOf(0x7590 to ByteArray(4)))) {} } }
        assertTrue(s.isFailure); assertTrue(f.stored.isEmpty())
    }

    @Test fun renamesEditsAndDeletes() {
        val f = Foundry(foundryFlash().put(0x3790 + 0x19, 4).put(0x3790 + 0x37, 7)); val before = f.before.copyOf()
        var r = write(f) { rename(1, 0, "Hot spot"); edit(1, 1, "Calling", 146.52, 0.0, "D023").getOrThrow(); clear(FE_NO_ZONE, 0) }
        assertTrue(r.allOk); assertEquals(listOf("Mine"), r.snapshot!!.groups.map { it.name }); assertEquals(listOf("Hot spot", "Calling"), r.snapshot.used(0))
        with(r.snapshot.ch(0, 0)) { assertEquals(258, number); assertEquals("DMR · CC 7 · TS 2 · Parrot", digitalText) }
        with(r.snapshot.ch(0, 1)) { assertEquals(1, number); assertEquals("D023", toneText); assertEquals(4, u(bytes[0x19])); assertEquals(7, u(bytes[0x37])) } // its power and squelch
        assertEquals(1, u(f.flash[0x3780])) // the weather channel's mark is gone, its record isn't
        // The talkgroup list isn't read once nothing uses it, which is no change on the radio.
        r = write(f, r.snapshot) { clear(1, 0) }
        assertTrue(r.error.orEmpty(), r.allOk); assertEquals(listOf("Calling"), r.snapshot!!.used(0))
        r = write(f, r.snapshot) { place(0, fm("One more"), 1, 5, null).getOrThrow() }
        assertTrue(r.error.orEmpty(), r.allOk); assertEquals(listOf("Calling", "One more"), r.snapshot!!.used(0))
        assertArrayEquals(before, f.before)
    }

    private fun dmr(name: String, tg: Int, slot: Int, tgName: String = "", guess: Boolean = false, cc: Int = 3) = Channel(name, Station("d", StationKind.Dmr, null, 446.05, 441.05, Tone.None, Tone.None, "DMR",
        0.0, 0.0, null, dmrNote(DmrTarget(cc, slot, tg, tgName, guess)) + "\nCC$cc", "t", LocalDate.of(2026, 1, 1)))
    private fun contact(name: String, bcd: IntArray, kind: Int = 0, slot: Int = 1) = ff(24).put(0, name).put(16, *bcd).put(20, kind, 0, 0, slot)
    private fun Foundry.contactAt(n: Int) = flash.copyOfRange(0xA7620 + (n - 1) * 24, 0xA7620 + n * 24)

    @Test fun addsDmrChannelsAndTheirTalkgroups() {
        val f = Foundry(foundryFlash()); val old = f.flash.copyOf()
        val r = write(f) {
            place(0, dmr("W1AW 310564/2", 310564, 2, "Local 9 é"), 1, 2, null).getOrThrow()
            place(1, dmr("W1AW 310564/1", 310564, 1), 1, 3, null).getOrThrow() // the same talkgroup, so the same entry
            place(2, dmr("W1AW 9/2", 9, 2, "Local", guess = true), 1, 4, null).getOrThrow()
            assertEquals(NOTE_TG_GUESS, changes[2].note); assertFalse(changes[2].after.txDisabled)
        }
        assertTrue(r.error.orEmpty(), r.allOk)
        assertEquals(listOf("DMR · CC 3 · TS 2 · Local 9", "DMR · CC 3 · TS 1 · Local 9", "DMR · CC 3 · TS 2 · Local"), (2..4).map { r.snapshot!!.ch(0, it).digitalText })
        with(r.snapshot!!.ch(0, 2)) { assertEquals(446_050_000L, rxHz); assertEquals(441_050_000L, txHz); assertEquals(DmrTarget(3, 2, 310564, "Local 9", false), dmr) }
        val last = (1..1024).last { n -> old[0xA7620 + (n - 1) * 24] != 0xFF.toByte() }
        assertArrayEquals(contact("Local 9", intArrayOf(0, 0x31, 0x05, 0x64)), f.contactAt(last + 1)); assertArrayEquals(contact("Local", intArrayOf(0, 0, 0, 9)), f.contactAt(last + 2))
        val rec = ByteArray(56).also { it.fill(-1, 0, 16) }.put(0, "W1AW 310564/2").put(0x10, 0, 0x50, 0x60, 0x44, 0, 0x50, 0x10, 0x44).put(0x18, 1).also { it.fill(-1, 0x20, 0x24) }.put(0x28, 0x16).put(0x2C, 3).put(0x2E, last + 1, 0).put(0x31, 0x40)
        val n = r.snapshot.ch(0, 2).number
        assertArrayEquals(rec, f.flash.copyOfRange(0x3790 + (n - 1) * 56, 0x3790 + n * 56))
        // Talkgroups come first, and nothing else in their list changed.
        assertEquals(0x7A7000, f.stored.first() / 0x1000 * 0x1000)
        for (a in 0xA7620 until 0xAD620) if ((a - 0xA7620) / 24 !in last until last + 2) assertEquals(old[a], f.flash[a])
    }

    private fun programmer(f: Foundry) = FakeRadio(answer = f).let { r -> Dm32Programmer({ r }, MutableStateFlow(null), { r.clock }, { r.clock += it }) }
    private fun ByteArray.group(n: Int, name: String, kind: Int = 0) = apply { ff(24).put(0, name).put(16, 0, 9, 0x99, 0x99, kind, 0, 0, 1).copyInto(this, 0xA7620 + (n - 1) * 24) }

    @Test fun listsTalkgroupsWithWhatUsesThem() {
        val flash = foundryFlash().group(1, "Everyone", 2).group(4, "Free").group(5, "Heard").group(6, "On VFO").group(7, "Off mode").group(8, "Friend", 1).group(1024, "Last")
        flash.fill(0, 0xAD620, 0xAD6A0); flash.put(0xAD620 + 1, 3); ff(80).put(0, "My list").put(16, 5, 0, 3, 0, 0, 0).copyInto(flash, 0xAD6A0 + 80)
        flash.put(0xAD6A0 + 16, 4, 0) // list 1 isn't in use, so what is left in it doesn't count
        flash.put(0x75C8 + 0x2E, 6, 0).put(0x3790 + 0x2E, 7, 0) // an FM channel with a talkgroup left in it
        val (_, list) = runBlocking { programmer(Foundry(flash)).talkgroups {} }
        assertEquals(listOf("Everyone", "Parrot", "Free", "Heard", "On VFO", "Off mode", "Friend", "Last"), list.map { it.name })
        assertEquals(listOf("All call", "TG 9990", "TG 99999", "TG 99999", "TG 99999", "TG 99999", "ID 99999", "TG 99999"), list.map { it.what })
        assertEquals(listOf(emptyList(), listOf("HOTSPOT", "receive list My list"), emptyList(), listOf("receive list My list"), listOf("VFO B"), listOf("SIMPLEX"), emptyList(), emptyList()), list.map { it.usedBy })
    }

    @Test fun deletesOnlyTalkgroupsNothingUses() = runBlocking {
        val f = Foundry(foundryFlash().group(4, "Free").group(5, "Other")); val old = f.flash.copyOf()
        val (_, list) = programmer(f).talkgroups {}
        val (now, left) = programmer(f).deleteTalkgroups(list.filter { it.name == "Free" }, files) {}
        old.fill(-1, 0xA7620 + 72, 0xA7620 + 96)
        assertArrayEquals(old, f.flash) // every other byte is as it was
        assertEquals(listOf("Parrot", "Other"), left.map { it.name }); assertEquals(1, f.stored.size); assertEquals(1, files.backups().size)
        // The app can go on from what it shows now.
        assertTrue(write(f, now) { rename(1, 0, "Spot") }.allOk)
        f.stored.clear()
        // In use, already gone, or put to use since the list was read.
        fun refused(g: List<Dm32Talkgroup>) = runCatching { runBlocking { programmer(f).deleteTalkgroups(g, files) {} } }.exceptionOrNull()!!.message!!
        assertEquals("Parrot is used by Spot. Nothing was written.", refused(list.filter { it.name == "Parrot" }))
        assertTrue(refused(list.filter { it.name == "Free" }).startsWith("Free isn't where it was"))
        f.flash.put(0x7590 + 0x2E, 5, 0)
        assertEquals("Other is used by VFO A. Nothing was written.", refused(left.filter { it.name == "Other" }))
        assertTrue(f.stored.isEmpty())
    }

    @Test fun usesATalkgroupTheRadioHas() {
        val b = foundryFlash()
        contact("Person", intArrayOf(0, 0, 0, 9), kind = 1).copyInto(b, 0xA7620 + 600 * 24); contact("On slot 1", intArrayOf(0, 0, 0, 9), slot = 0).copyInto(b, 0xA7620 + 601 * 24)
        contact("Nine", intArrayOf(0, 0, 0, 9), slot = 0xFF).copyInto(b, 0xA7620 + 602 * 24)
        val f = Foundry(b); val old = b.copyOf()
        val r = write(f) { place(0, dmr("Two", 9, 2, "Local"), 1, 2, null).getOrThrow(); place(1, dmr("One", 9, 1, "Local"), 1, 3, null).getOrThrow() }
        assertTrue(r.error.orEmpty(), r.allOk); assertEquals(listOf("Nine", "On slot 1"), (2..3).map { r.snapshot!!.ch(0, it).dmr!!.name })
        assertArrayEquals(old.copyOfRange(0xA7620, 0xAD620), f.flash.copyOfRange(0xA7620, 0xAD620))
    }

    @Test fun editsADmrChannel() {
        val f = Foundry(foundryFlash()); val start = read(FakeRadio(answer = f)); val hot = start.ch(0, 0)
        fun ChannelPlan.set(to: DmrTarget?, name: String = "HOTSPOT") = edit(1, 0, name, hot.rxHz / 1e6, (hot.txHz - hot.rxHz) / 1e6, "", dmr = to)
        // Setting it to what it is changes nothing, and neither does keeping what it calls.
        for (tg in listOf(hot.dmr!!.tg, 0).distinct()) assertEquals(hot, ChannelPlan(start).apply { set(hot.dmr!!.copy(tg = tg)).getOrThrow() }.current(1, 0))
        var r = write(f, start) { set(DmrTarget(1, 1, 91, "", false)).getOrThrow() }
        assertTrue(r.error.orEmpty(), r.allOk)
        with(r.snapshot!!.ch(0, 0)) { assertEquals("DMR · CC 1 · TS 1 · TG 91", digitalText); assertEquals(258, number); assertEquals(91, dmr!!.tg); assertArrayEquals(hot.bytes.copyOfRange(0x32, 56), bytes.copyOfRange(0x32, 56)) }
        r = write(f, r.snapshot) { set(null, "Now FM").getOrThrow(); edit(1, 1, "Now DMR", 446.0, 0.0, "100.0", dmr = DmrTarget(15, 2, 91, "", false)).getOrThrow() }
        assertTrue(r.error.orEmpty(), r.allOk)
        assertEquals(listOf("", "DMR · CC 15 · TS 2 · TG 91"), (0..1).map { r.snapshot!!.ch(0, it).digitalText }); assertEquals("", r.snapshot!!.ch(0, 1).toneText); assertEquals(1, r.snapshot.ch(0, 1).number)
        with(ChannelPlan(start)) {
            assertTrue("color" in edit(1, 0, "X", 446.0, 0.0, "", dmr = DmrTarget(16, 1, 9, "", false)).exceptionOrNull()!!.message!!)
            for (tg in listOf(0, 16_777_215)) assertTrue("number" in edit(1, 5, "X", 446.0, 0.0, "", dmr = DmrTarget(1, 1, tg, "", false)).exceptionOrNull()!!.message!!)
            assertEquals("DMR — no talkgroup", blocker(dmr("X", 9, 1).let { it.copy(station = it.station.copy(notes = null)) }))
        }
        val two = write(Foundry(shared())) { edit(0, 0, "S", 446.0, 0.0, "", dmr = DmrTarget(1, 1, 91, "", false)).getOrThrow(); edit(1, 1, "S", 446.0, 0.0, "", dmr = DmrTarget(1, 1, 92, "", false)).getOrThrow() }
        assertTrue(two.error!!, "two places" in two.error)
    }

    @Test fun aRestoredChannelKeepsItsTalkgroupWhenTheListWasReordered() {
        val f = Foundry(foundryFlash()); val start = read(FakeRadio(answer = f)); val hot = start.ch(0, 0); val was = u(hot.bytes[0x2E]) or (u(hot.bytes[0x2F]) shl 8)
        val gone = write(f) { clear(1, 0) }.snapshot!!
        // Another program puts something else in its place.
        val moved = f.contactAt(was); contact("Wrong", intArrayOf(0, 0, 0x12, 0x34)).copyInto(f.flash, 0xA7620 + (was - 1) * 24)
        val now = read(FakeRadio(answer = f)); assertEquals(gone.groups, now.groups)
        val cable = FakeRadio(answer = f)
        val r = runBlocking { Dm32Programmer({ cable }, MutableStateFlow(null), { cable.clock }, { cable.clock += it }).write(now, restoreChanges(dm32SameSize(now, start), dm32SameSize(start, now)), files) }
        assertTrue(r.error.orEmpty(), r.allOk); assertEquals(hot.digitalText, r.snapshot!!.ch(0, 0).digitalText); assertEquals(hot, r.snapshot.ch(0, 0))
        val at = r.snapshot.ch(0, 0).bytes.let { u(it[0x2E]) or (u(it[0x2F]) shl 8) }; assertTrue(at != was); assertArrayEquals(moved, f.contactAt(at))
    }

    @Test fun aFullTalkgroupListStopsBeforeWriting() {
        val b = foundryFlash(); for (n in 0 until 1024) contact("P$n", intArrayOf(0x99, 0, n / 100 % 10 * 16 + n / 10 % 10, n / 1000 * 16 + n % 10)).copyInto(b, 0xA7620 + n * 24)
        val f = Foundry(b)
        write(f) { place(0, dmr("New", 3100, 1), 1, 2, null).getOrThrow() }.let { assertTrue(it.error!!, "full" in it.error); assertNull(it.backup) }
        assertTrue(f.stored.isEmpty())
    }

    /** Channel 1 also in a second zone. */
    private fun shared() = foundryFlash().also { b -> b.put(0x8010, 0b11); ff(0xB0).also { it.fill(0, 16) }.put(0, "Other").put(16, 1, 0).copyInto(b, 0x8030) }

    @Test fun aChannelInTwoZones() {
        var r = write(Foundry(shared())) { clear(0, 0) }
        assertEquals(emptyList<String>(), r.snapshot!!.used(0)); assertEquals(listOf("HOTSPOT", "SIMPLEX"), r.snapshot.used(1)) // still in the other
        r = write(Foundry(shared())) { rename(0, 0, "Same") }
        assertEquals(listOf("Same"), r.snapshot!!.used(0)); assertEquals(listOf("HOTSPOT", "Same"), r.snapshot.used(1))
        r = write(Foundry(shared())) { place(0, fm("New"), 0, 0, OldChannel.Delete).getOrThrow() }
        assertEquals(listOf("New"), r.snapshot!!.used(0)); assertEquals(listOf("HOTSPOT", "SIMPLEX"), r.snapshot.used(1))
        r = write(Foundry(shared())) { place(0, fm("New"), 0, 0, OldChannel.MoveTo(1)).getOrThrow() }
        assertEquals(listOf("New", "SIMPLEX"), r.snapshot!!.used(0)); assertEquals(1, r.snapshot.ch(0, 1).number)
        val f = Foundry(shared()); r = write(f) { rename(0, 0, "This"); rename(1, 1, "That") }
        assertTrue("two places" in r.error!!); assertTrue(f.stored.isEmpty()); assertNull(r.backup)
    }

    @Test fun fillsAZoneIntoAnEmptyBank() {
        val b = foundryFlash().also { it.fill(-1, 0x3780, 0x3790) } // bank 1 is full
        for (i in 0 until 128) b.copyOfRange(0x3790, 0x3790 + 56).put(0, "CH $i  ").copyInto(b, 0x3790 + i * 56)
        val f = Foundry(b)
        var r = write(f) { for (i in 2 until 80) place(i, fm("N$i"), 1, i, null).getOrThrow() }
        assertTrue(r.error.orEmpty(), r.allOk); assertEquals(80, r.snapshot!!.used(0).size); assertEquals(129, r.snapshot.ch(0, 2).number)
        r = write(f, r.snapshot) { rename(1, 2, "Again") }
        assertTrue(r.error.orEmpty(), r.allOk)
    }

    @Test fun oldCodeplugsWithSixteenToAZone() {
        val b = foundryFlash().also { it.fill(-1, 0x8030, 0xAEF0) }; b.put(0x8010, 0b11)
        ff(48).also { it.fill(0, 16) }.put(0, "First").put(16, 1, 0).copyInto(b, 0x8030); ff(48).also { it.fill(0, 16) }.put(0, "Second").put(16, 3, 0).copyInto(b, 0x8060)
        val f = Foundry(b); val old = b.copyOf()
        val r = write(f) { place(0, fm("New"), 0, 15, null).getOrThrow() }
        assertTrue(r.allOk); assertEquals(listOf("SIMPLEX", "New"), r.snapshot!!.used(0)); assertEquals(16, r.snapshot.groups[0].channels.size)
        assertArrayEquals(old.copyOfRange(0x8060, 0xAEF0), f.flash.copyOfRange(0x8060, 0xAEF0))
    }

    @Test fun restoresABackupExactly() {
        val f = Foundry(shared()); val start = read(FakeRadio(answer = f)); val flash = f.flash.copyOf()
        val changed = write(f) { clear(0, 0); clear(1, 1); clear(FE_NO_ZONE, 0); place(0, fm("New"), 1, 0, OldChannel.Delete).getOrThrow() }.snapshot!!
        assertEquals(listOf("Other", "Mine"), changed.groups.map { it.name }); assertFalse(dm32ZonesMoved(start, changed))
        val now = dm32SameSize(changed, start); val list = restoreChanges(now, dm32SameSize(start, now))
        val cable = FakeRadio(answer = f)
        val r = runBlocking { Dm32Programmer({ cable }, MutableStateFlow(null), { cable.clock }, { cable.clock += it }).write(changed, list, files) }
        assertTrue(r.error.orEmpty(), r.allOk); assertEquals(start.groups.map { g -> g.channels.filterNot { it.isEmpty } }, r.snapshot!!.groups.map { g -> g.channels.filterNot { it.isEmpty } })
        for (part in listOf(0x3780 until 0x3790, 0x8010 until 0xAEF0, 0x9B1B0 until 0xA7620)) assertArrayEquals(flash.copyOfRange(part.first, part.last + 1), f.flash.copyOfRange(part.first, part.last + 1))
    }

    @Test fun stopsBeforeWritingWhenSomethingIsOff() {
        val f = Foundry(foundryFlash()); val s = read(FakeRadio(answer = f)); val add: ChannelPlan.() -> Unit = { place(0, fm("New"), 1, 2, null).getOrThrow() }
        f.flash.put(0x3790, "CHANGED")
        write(f, s, add).let { assertTrue(it.error!!, "changed since" in it.error); assertNull(it.backup) }
        f.refuses = true
        write(f, plan = add).let { assertTrue(it.error!!, "refused" in it.error && "Nothing was written" in it.error); assertNull(it.backup) }
        assertTrue(f.stored.isEmpty())
        val baofeng = read(FakeRadio(answer = Factory(factoryFlash())))
        assertEquals(DM32_READ_ONLY, runBlocking { Dm32Programmer({ error("no") }, MutableStateFlow(null)).write(baofeng, emptyList(), files) }.error)
    }

    @Test fun mendsWhatArrivesWrongAndReportsWhatStopsHalfway() {
        val add: ChannelPlan.() -> Unit = { place(0, fm("New"), 1, 2, null).getOrThrow() }
        assertTrue(write(Foundry(foundryFlash()).also { it.garbled = 2 }, plan = add).allOk)
        write(Foundry(foundryFlash()).also { it.garbled = 99 }, plan = add).let { assertTrue(it.error!!, "didn't match" in it.error); assertNotNull(it.backup); assertFalse(it.allOk) }
        val f = Foundry(foundryFlash()).also { it.dies = 2 } // the channel and its mark are there, the zone isn't
        write(f, plan = add).let { assertTrue(it.error!!, "Some changes may be on the radio" in it.error); assertNotNull(it.backup) }
        f.dies = Int.MAX_VALUE
        assertEquals(listOf("HOTSPOT", "SIMPLEX"), read(FakeRadio(answer = f)).used(0)) // still whole
    }

    private fun factoryRecord(name: String, rx: IntArray, tx: IntArray, mode: Int, wide: Int, rest: ByteArray.() -> Unit = {}) =
        ByteArray(48).put(0, name + "\u0000left over").also { it[16] = 0 }.put(0x10, *rx).put(0x14, *tx).put(0x18, mode, wide).apply(rest)

    /** Block [n] kept at page [page]. */
    private fun ByteArray.block(page: Int, n: Int, fill: ByteArray.() -> Unit) = ff(0x1000).apply { fill(); this[0xFFF] = n.toByte() }.copyInto(this, page * 0x1000)

    private fun factoryFlash() = ff(0xC9000).apply {
        for (p in 1..0xC8) this[p * 0x1000 + 0xFFF] = 0
        block(3, 2) { fill(0x11) } // factory calibration
        block(9, 0x12) {
            put(0, 86, 0)
            factoryRecord("REPEATER", intArrayOf(0x00, 0x40, 0x69, 0x14), intArrayOf(0x00, 0x40, 0x63, 0x14), 0x04, 0x80) { put(0x21, 0xFF, 0xFF, 0x35, 0x10) }.copyInto(this, 0x10)
            factoryRecord("TALK", intArrayOf(0x00, 0x00, 0x10, 0x44), intArrayOf(0x00, 0x00, 0x60, 0x44), 0x14, 0) { put(0x1D, 0x13) }.copyInto(this, 0x40)
            for (i in 2 until 84) ff(48).copyInto(this, 0x10 + i * 48)
        }
        block(7, 0x13) {
            factoryRecord("WEATHER", intArrayOf(0x00, 0x50, 0x25, 0x16), intArrayOf(0xFF, 0xFF, 0xFF, 0xFF), 0, 0) { put(0x21, 0x23, 0x80, 0, 0) }.copyInto(this, 0)
            factoryRecord("LOOSE", intArrayOf(0x00, 0x00, 0x52, 0x14), intArrayOf(0x00, 0x00, 0x52, 0x14), 0, 0x80).copyInto(this, 48)
        }
        block(20, 0x42) { put(2, 0x0F, 2) }
        block(21, 0x44) { put(24, ByteArray(24).put(2, "Colorado").let { String(it, Charsets.ISO_8859_1) }) }
        block(30, 0x5C) {
            put(0, 1); ByteArray(145).put(0, "Denver").put(0x10, 3).put(0x11, 85, 0, 1, 0, 2, 0).copyInto(this, 0x10)
        }
    }

    @Test fun readsBaofengsFirmware() {
        val radio = FakeRadio(answer = Factory(factoryFlash()))
        val s = read(radio)
        assertEquals("Baofeng DM32.01.01.049", s.firmware); assertEquals(RadioModel.Dm32, s.model); assertFalse(s.writable)
        assertEquals(listOf("Denver", "No zone"), s.groups.map { it.name }); assertEquals(FE_NO_ZONE, s.groups[1].index)
        // In the zone's order, not the radio's list order.
        assertEquals(listOf("WEATHER", "REPEATER", "TALK"), s.groups[0].channels.map { it.nameText })
        assertEquals(listOf("LOOSE"), s.groups[1].channels.map { it.nameText })
        with(s.ch(0, 1)) { assertEquals(146_940_000L, rxHz); assertEquals(146_340_000L, txHz); assertEquals("103.5", toneText); assertEquals("", rxToneText); assertEquals(ChannelSound.Fm, sound); assertEquals("−0.6 · 103.5", offsetTone(this)) }
        with(s.ch(0, 2)) { assertEquals(441_000_000L, rxHz); assertEquals("DMR · CC 3 · TS 2 · Colorado", digitalText); assertEquals(ChannelSound.Other, sound) }
        with(s.ch(0, 0)) { assertEquals(162_550_000L, rxHz); assertTrue(txDisabled); assertEquals("D023", rxToneText); assertEquals(ChannelSound.NarrowFm, sound) }
        // It asks and reads, and nothing else: no write, and the calibration page is only looked at for its number.
        val words = radio.asked.filter { it.size == 7 }.map { String(it) }.toSet()
        assertEquals(setOf("PSEARCH", "PASSSTA", "SYSINFO"), words)
        assertTrue(radio.asked.none { it[0] == 'W'.code.toByte() })
        assertEquals(1, radio.asked.count { it.size == 6 && it[0] == 'R'.code.toByte() && u(it[2]) shr 4 == 3 && it[3] == 0.toByte() })
        assertTrue("the log keeps room for the start: ${notes.size}", notes.size < 40)
    }

    @Test fun asksAgainAfterACutShortReadAndGivesUpAfterThree() {
        val f = Factory(factoryFlash()); f.short = 2
        assertEquals(3, read(FakeRadio(answer = f)).groups[0].channels.size)
        assertTrue("stopped answering" in problem(FakeRadio(answer = Factory(factoryFlash()).also { it.short = 99 })))
    }

    @Test fun anAnswerForAnotherAddressIsThrownAwayWhole() {
        val f = Factory(factoryFlash()); f.astray = 2
        assertEquals(3, read(FakeRadio(answer = f)).groups[0].channels.size)
    }

    @Test fun passwordsAndStrangeMemoryStopIt() {
        assertTrue("password" in problem(FakeRadio(answer = Factory(factoryFlash(), byteArrayOf(0x50, 1, 0)))))
        read(FakeRadio(answer = Factory(factoryFlash(), byteArrayOf(0x50, -1, -1)))) // never set
        assertTrue("block 12" in problem(FakeRadio(answer = Factory(factoryFlash().also { it.block(50, 0x12) {} }))))
        assertTrue("no channel list" in problem(FakeRadio(answer = Factory(factoryFlash().also { it[0x9FFF] = 0 }))))
        assertTrue("doesn't look like channels" in problem(FakeRadio(answer = Factory(factoryFlash().also { it.fill(0x3B, 0x9010, 0x9FF0); it.fill(-1, 0x7000, 0x7FFF) }))))
        assertTrue("calls itself DP999XX" in problem(FakeRadio { byteArrayOf(6) + "DP999XX".toByteArray() }))
    }

    private fun foundryFlash() = ff(0xB0000).apply {
        fun rec(at: Int, name: String, vararg rx: Int, rest: ByteArray.() -> Unit) = ff(56).put(0, name).put(0x10, *rx).put(0x14, *rx).put(0x18, 0, 0).put(0x20, 0xFF, 0xFF, 0xFF, 0xFF).put(0x33, 0).apply(rest).copyInto(this, at)
        put(0x3780, 0b101).fill(0, 0x3781, 0x3790)
        rec(0x3790, "SIMPLEX", 0, 0, 0x52, 0x14) { put(0x22, 0x85, 0x08).put(0x33, 2) }
        rec(0x3790 + 56, "DELETED", 0, 0, 0x53, 0x14) {}
        rec(0x3790 + 112, "WX", 0, 0x50, 0x25, 0x16) { put(0x20, 0x23, 0xC0).put(0x33, 4) }
        for (b in 0..6) fill(0, 0x9B1B0 + b * 0x1C10, 0x9B1C0 + b * 0x1C10)
        put(0x9B1B0 + 0x1C10, 2) // bank 2: channel 258
        rec(0x9B1C0 + 0x1C10 + 56, "HOTSPOT", 0, 0, 0x30, 0x43) { put(0x18, 1).put(0x2C, 7).put(0x2E, 3, 0).put(0x31, 0x40) }
        ff(24).put(0, "Parrot").put(16, 0, 0, 0x99, 0x90, 0, 0, 0, 1).copyInto(this, 0xA7620 + 48)
        fill(0, 0x8010, 0x8030); put(0x8010, 0b10)
        ff(0xB0).put(0, "Mine").put(16, 2, 1, 1, 0, 0, 0, 0, 0).copyInto(this, 0x8030 + 0xB0)
        put(0x806F, 0)
    }

    @Test fun readsRadioFoundry() {
        val radio = FakeRadio(answer = Foundry(foundryFlash()))
        val s = read(radio)
        assertEquals("RadioFoundry 0.9.2", s.firmware); assertTrue(s.writable)
        assertEquals(listOf("Mine", "No zone"), s.groups.map { it.name }); assertEquals(80, s.groups[0].channels.size)
        assertEquals(listOf("HOTSPOT", "SIMPLEX"), s.used(0)); assertEquals(listOf("WX"), s.used(1))
        with(s.ch(0, 0)) { assertEquals(258, number); assertEquals(433_000_000L, rxHz); assertEquals("DMR · CC 7 · TS 2 · Parrot", digitalText) }
        with(s.ch(0, 1)) { assertEquals("88.5", toneText); assertEquals(ChannelSound.Fm, sound); assertEquals(145_200_000L, rxHz) }
        with(s.ch(1, 0)) { assertTrue(txDisabled); assertEquals("D023I", rxToneText); assertEquals(ChannelSound.NarrowFm, sound) }
        // Only reads after the two questions it ignored: no control request, which can change the radio, and no write.
        assertTrue(radio.asked.drop(2).all { it.size == 8 && it[0] == 'R'.code.toByte() && u(it[1]) in setOf(1, 9) })
    }

    @Test fun aNewRadioFoundryShowsWhatBaofengsFirmwareLeft() {
        // Its own place is erased, or still full of something else.
        for (own in listOf(ff(0xB0000), ByteArray(0xB0000) { (it * 7 + it / 256).toByte() })) {
            val s = read(FakeRadio(answer = Foundry(own, factoryFlash())))
            assertEquals("RadioFoundry 0.9.2, with the channels Baofeng's firmware left", s.firmware); assertFalse(s.writable); assertTrue(s.ch(0, 0).locked)
            assertEquals(listOf("WEATHER", "REPEATER", "TALK"), s.groups[0].channels.map { it.nameText })
            assertEquals("DMR · CC 3 · TS 2 · Colorado", s.ch(0, 2).digitalText)
        }
        assertTrue("no channel list" in problem(FakeRadio(answer = Foundry(ff(0xB0000)))))
    }

    private fun zone(kind: Int, flags: Int, count: Int, name: String) = ByteArray(22).put(0, kind, flags, count, 0).put(4, name)
    private fun wavexRecord(name: String, rx: Int, tx: Int, rest: ByteArray.() -> Unit = {}) = ByteArray(40).put(0, name.take(14)).apply {
        for (i in 0..3) { this[14 + i] = (rx shr 8 * i).toByte(); this[18 + i] = (tx shr 8 * i).toByte() }; put(26, 1); rest()
    }

    @Test fun readsWaveX() {
        val many = List(30) { wavexRecord("HOME $it", 146_000_000 + it * 5_000, 146_000_000 + it * 5_000) }
        val s = read(FakeRadio(answer = WaveX(listOf(
            zone(0, 0, 1, "WaveX") to listOf(wavexRecord("BUILT IN", 146_520_000, 146_520_000)),
            zone(3, 1, 30, "Home") to many,
            zone(3, 0, 3, "Digital") to listOf(
                wavexRecord("A long name of ", 441_000_000, 446_000_000) { put(26, 2, 1, 0x15).put(30, 0x1C, 0x0C).put(35, "16") },
                wavexRecord("TOWER", 118_300_000, 0) { put(26, 5) },
                wavexRecord("CODE", 147_000_000, 147_600_000) { put(22, 0xE8, 0x03, 0x13, 0x80) }),
        ))))
        assertEquals("WaveX 1.8", s.firmware)
        assertEquals(listOf("Home", "Digital"), s.groups.map { it.name }) // the hidden built-in one is left out
        assertEquals(30, s.groups[0].channels.size); assertEquals("HOME 29", s.ch(0, 29).nameText)
        with(s.ch(1, 0)) { assertEquals("A long name of16", nameText); assertEquals("DMR · CC 5 · TS 2 · TG 3100", digitalText); assertEquals(ChannelSound.Other, sound) }
        with(s.ch(1, 1)) { assertTrue(txDisabled); assertEquals(ChannelSound.Am, sound) }
        with(s.ch(1, 2)) { assertEquals("100.0", rxToneText); assertEquals("D023", toneText); assertEquals(147_600_000L, txHz) }
        assertTrue("1.4.1" in problem(FakeRadio(answer = WaveX(emptyList(), old = true))))
    }

    @Test fun aSilentRadioSaysWhatToCheck() {
        val r = FakeRadio { ByteArray(0) }
        assertEquals(DM32_NO_ANSWER, problem(r)); assertTrue("${r.clock}", r.clock < 20_000)
    }

    @Test fun backupsHoldEveryFirmware() {
        val files = RadioFiles(tmp.root)
        for (r in listOf(Factory(factoryFlash()), Foundry(foundryFlash()), WaveX(listOf(zone(3, 1, 1, "Z") to listOf(wavexRecord("A", 146_520_000, 146_520_000)))))) {
            val s = read(FakeRadio(answer = r))
            assertEquals(s, files.loadBackup(files.saveBackup(s)))
            files.saveSnapshot(s); assertEquals(s, files.loadSnapshot(RadioModel.Dm32))
        }
        assertTrue(runCatching { Dm32Image.unpack(byteArrayOf(0, 0, 0, 0, 1, 0, 0, 9, 9, 1)) }.exceptionOrNull() is IOException)
        assertTrue(runCatching { Dm32Image.unpack(byteArrayOf(7)) }.exceptionOrNull() is IOException)
    }

    @Test fun presetsTakeTheAnalogChannels() {
        val saved = channelsToSave(read(FakeRadio(answer = Factory(factoryFlash()))).groups[0].channels)
        assertEquals(listOf("WEATHER", "REPEATER"), saved.channels.map { it.name }); assertEquals(listOf("TALK: not an FM or AM channel"), saved.leftOut)
    }

    @Test fun theProgrammerTakesTheCableAndGivesItBack() = runBlocking {
        val cable = FakeRadio(answer = Foundry(foundryFlash())); val busy = MutableStateFlow<String?>(null)
        assertEquals(DM32_ADDRESS, Dm32Programmer({ cable }, busy).readAll().address)
        assertTrue(cable.closed); assertFalse(CABLE_IN_USE.get()); assertNull(busy.value)
        val gone = runCatching { Dm32Programmer({ throw IOException("the USB cable came unplugged") }, busy).readAll() }.exceptionOrNull()
        assertEquals("The USB cable came unplugged.", gone!!.message); assertFalse(CABLE_IN_USE.get()); assertNull(busy.value)
        CABLE_IN_USE.set(true)
        try { assertTrue("Winlink or JS8" in runCatching { Dm32Programmer({ cable }, busy).readAll() }.exceptionOrNull()!!.message!!); assertTrue(CABLE_IN_USE.get()) } finally { CABLE_IN_USE.set(false) }
    }

    @Test fun setsUpAnFtdiCableAndDropsItsStatusBytes() {
        val sent = mutableListOf<Triple<Int, Int, Int>>()
        setUpFtdi(false) { r, v, i -> sent += Triple(r, v, i); true }
        assertTrue(Triple(1, 0x0302, 1) in sent); assertTrue(Triple(3, 26, 0) in sent); assertTrue(Triple(4, 8, 1) in sent)
        assertTrue(runCatching { setUpFtdi(true) { r, _, _ -> r != 3 } }.exceptionOrNull() is IOException)
        val b = ByteArray(8).put(0, 1, 0x60, 10, 11, 1, 0x60, 12, 0)
        assertEquals(3, dropStatus(b, 7, 4)); assertArrayEquals(byteArrayOf(10, 11, 12), b.copyOf(3))
        assertEquals(0, dropStatus(ByteArray(2), 2, 64)); assertEquals(0, dropStatus(ByteArray(0), 0, 64))
    }
}
