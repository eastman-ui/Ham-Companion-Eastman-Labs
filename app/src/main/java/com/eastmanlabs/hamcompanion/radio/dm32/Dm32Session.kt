// The factory firmware's session follows dm32uv-linux (https://github.com/fivelidz/dm32uv-linux). Baofeng's and
// RadioFoundry's memory layouts are from RadioFoundry's specifications (https://github.com/RadioFoundry/RadioFoundry). MIT. WaveX's questions were worked out
// from its published source (https://github.com/uv32-wavex/wavex-dm32); none of its code is here. See THIRD-PARTY-NOTICES.md.
package com.eastmanlabs.hamcompanion.radio.dm32

import com.eastmanlabs.hamcompanion.radio.RadioError
import com.eastmanlabs.hamcompanion.winlink.RadioCable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

private const val PAGE = 0x1000
private const val ACK = 0x06.toByte()
private const val NAK = '-'.code.toByte()
/** The most one read may ask of open firmware: its reply buffer holds no more. */
private const val PIECE = 2_045

internal const val DM32_NO_ANSWER = "The DM-32UV didn't answer. Push the cable all the way into the radio, turn the radio off and on, then tap Read again. On WaveX, first set Settings > Scan & more > Cable to PC link."

/** Bytes to and from the radio, with a time limit on every answer. */
internal class Dm32Line(private val cable: RadioCable, private val log: (String, ByteArray) -> Unit, private val now: () -> Long = System::currentTimeMillis) {
    private val chunk = ByteArray(512)
    private var early = ByteArray(0)
    /** The log keeps 400 lines, so the many alike reads stay out of it. */
    var quiet = false

    fun send(b: ByteArray) { if (!quiet) log(">", b); cable.write(b) }

    /** [n] bytes, or fewer if no more came within [ms]. */
    suspend fun take(n: Int, ms: Long): ByteArray {
        val end = now() + ms
        val got = ByteArray(n)
        var at = 0
        while (at < n) {
            if (early.isEmpty()) {
                currentCoroutineContext().ensureActive()
                val r = cable.read(chunk)
                if (r > 0) early = chunk.copyOf(r) else if (now() >= end) break else continue
            }
            val m = minOf(n - at, early.size)
            early.copyInto(got, at, 0, m); at += m
            early = early.copyOfRange(m, early.size)
        }
        return got.copyOf(at).also { if (!quiet || at < n) log("<", it.copyOf(minOf(at, 64))) }
    }

    /** Throws away whatever is still arriving, until the line has been silent for 50 ms: a whole answer takes up to 180. */
    suspend fun clear() {
        early = ByteArray(0)
        val last = now() + 1_000
        var end = now() + 50
        while (now() < minOf(end, last)) { currentCoroutineContext().ensureActive(); if (cable.read(chunk) > 0) end = now() + 50 }
    }
}

/** Everything here only reads, except [change]. */
internal class Dm32Session(private val line: Dm32Line, private val note: (String) -> Unit, private val pause: suspend (Long) -> Unit = { delay(it) }) {

    suspend fun read(progress: (String) -> Unit): Pair<String, Dm32Image> {
        progress("Looking for the DM-32UV…")
        return when (whichFirmware()) {
            Dm32Firmware.Baofeng -> factory(progress)
            Dm32Firmware.RadioFoundry -> foundry(progress)
            Dm32Firmware.WaveX -> wavex(progress)
        }
    }

    /** Baofeng's firmware answers its own question, and WaveX only hears its own. RadioFoundry refuses Baofeng's or, in newer versions, ignores it. */
    private suspend fun whichFirmware(): Dm32Firmware {
        repeat(3) {
            pause(500); line.clear(); line.send("PSEARCH".toByteArray())
            val r = line.take(8, 1_000)
            if (r.size == 8 && r[0] == ACK) {
                val name = String(r, 1, 7, Charsets.US_ASCII)
                if (name != "DP570UV") throw RadioError("This radio calls itself $name. The app only knows the DM-32UV, so it stopped there.")
                return Dm32Firmware.Baofeng
            }
            if (r.firstOrNull() == NAK) return Dm32Firmware.RadioFoundry
            line.clear()
            wavexVersion = wavexAsk('I', byteArrayOf(), 1_000)?.let { String(it, Charsets.US_ASCII).takeWhile { c -> c.code in 32..126 }.trim() }
            if (wavexVersion?.startsWith("WAVEX DM-32") == true) return Dm32Firmware.WaveX
            line.clear(); line.send(ask(9, 0, INFO))
            if (line.take(3, 1_000).firstOrNull() == 'R'.code.toByte()) { line.clear(); return Dm32Firmware.RadioFoundry }
        }
        throw RadioError(DM32_NO_ANSWER)
    }

    // ---- Baofeng's firmware

    private suspend fun factory(progress: (String) -> Unit): Pair<String, Dm32Image> {
        suspend fun ack(what: ByteArray) { line.send(what); if (line.take(1, 1_000).firstOrNull() != ACK) throw RadioError("The radio stopped answering while connecting. $AGAIN") }
        pause(100); line.send("PASSSTA".toByteArray())
        val pass = line.take(3, 1_000)
        if (pass.size < 3 || pass[0] != 'P'.code.toByte()) throw RadioError("The radio stopped answering while connecting. $AGAIN")
        // FF FF is a password that was never set.
        if (pass[1] != pass[2] || u(pass[1]) != 0 && u(pass[1]) != 0xFF) throw RadioError("This radio has a programming password. Take it off with Baofeng's software first.")
        pause(100); ack("SYSINFO".toByteArray())
        pause(100); val firmware = String(fact(1), Charsets.US_ASCII).filter { it.code in 33..126 }
        pause(100); val range = fact(10)
        pause(100); ack(byteArrayOf(-1, -1, -1, -1, 0x0c) + "PROGRAM".toByteArray())
        pause(10); line.send(byteArrayOf(2)); line.take(8, 1_000)
        pause(10); ack(byteArrayOf(ACK))

        val first = if (range.size >= 8) int32(range, 0) else 0x1000
        val last = if (range.size >= 8) int32(range, 4) else 0xC8FFF
        if (first and 0xFFF != 0 || first < 0 || last !in first..0xFFFFFF || last - first > 0x200000) throw RadioError("The radio's memory isn't laid out the way the app expects (%x to %x). Nothing was read.".format(first, last))
        return "Baofeng $firmware".trim() to baofengChannels(progress, first, last, ::mem)
    }

    /** Baofeng's channels, read with [mem] (address and size) from the pages between [first] and [last]. */
    private suspend fun baofengChannels(progress: (String) -> Unit, first: Int, last: Int, mem: suspend (Int, Int) -> ByteArray): Dm32Image {
        val pages = (first..last step PAGE).toList()
        val at = mutableMapOf<Int, Int>()
        pages.forEachIndexed { i, a ->
            if (i % 10 == 0) progress("Finding the channels… ${i * 100 / pages.size}%")
            val block = u(mem(a + PAGE - 1, 1)[0])
            if (block == 0 || block == 0xFF) return@forEachIndexed // given up, or erased
            at.put(block, a)?.let { was -> throw RadioError("The radio's memory isn't laid out the way the app expects (block %02x at %x and %x). Nothing was read.".format(block, was, a)) }
        }
        note("${at.size} blocks in use: " + at.entries.joinToString(" ") { "%02x@%x".format(it.key, it.value) })
        val parts = sortedMapOf<Int, ByteArray>()
        suspend fun block(n: Int): ByteArray? = parts[n * PAGE] ?: at[n]?.let { a -> (0 until PAGE step 1_024).map { mem(a + it, 1_024) }.reduce(ByteArray::plus).also { parts[n * PAGE] = it } }

        progress("Reading channels…")
        val head = block(CHANNELS) ?: throw RadioError("The app found no channel list on this radio.")
        for (n in 1..blockOf(factoryCount(head) - 1, 84, 85)) block(CHANNELS + n)
        progress("Reading zones…")
        block(ZONES)?.let { for (n in 1..blockOf(u(it[0]) - 1, 28, 28)) block(ZONES + n) }
        progress("Reading talkgroups…")
        block(TX_CONTACTS); if (factoryCount(head) > 2047) block(TX_CONTACTS + 1)
        val talk = Dm32Image(Dm32Firmware.Baofeng, parts).contactsUsed()
        talk.map { CONTACTS + (it - 1) / 170 }.distinct().forEach { block(it) }
        return Dm32Image(Dm32Firmware.Baofeng, parts)
    }

    /** One of the radio's facts about itself, or nothing if it didn't say. */
    private suspend fun fact(id: Int): ByteArray {
        line.send(byteArrayOf('V'.code.toByte(), 0, 0, 0, id.toByte()))
        val h = line.take(3, 1_000)
        return if (h.size == 3 && h[0] == 'V'.code.toByte()) line.take(u(h[2]), 1_000) else ByteArray(0)
    }

    private suspend fun mem(address: Int, n: Int): ByteArray = tried {
        line.send(byteArrayOf('R'.code.toByte(), address.toByte(), (address shr 8).toByte(), (address shr 16).toByte(), n.toByte(), (n shr 8).toByte()))
        val h = line.take(6, 1_500)
        if (h.size < 6 || h[0] != 'W'.code.toByte() || int32(h, 1) and 0xFFFFFF != address || u(h[4]) or (u(h[5]) shl 8) != n) null
        else line.take(n, 1_500).takeIf { it.size == n }
    }

    // ---- RadioFoundry. Control requests are left out: the app has no need to change the radio's screen or save its settings.

    private suspend fun foundry(progress: (String) -> Unit): Pair<String, Dm32Image> {
        val info = open(9, 0, INFO)
        if (int32(info, 0) != 3) throw RadioError("The radio's firmware isn't one the app knows. It answered as version ${int32(info, 0)}.")
        val version = String(info, 8, 16, Charsets.US_ASCII).takeWhile { it.code in 33..126 }
        val parts = sortedMapOf<Int, ByteArray>()
        suspend fun part(address: Int, n: Int) { parts[address] = open(1, OPEN_START + address, n) }
        progress("Reading channels…")
        part(OPEN_BANK_1, OPEN_BANK)
        for (bank in 1..7) {
            val a = OPEN_BANKS + (bank - 1) * OPEN_BANK
            if (open(1, OPEN_START + a, 16).any { it != 0.toByte() }) { progress("Reading channels ${bank * 128 + 1}–${bank * 128 + 128}…"); part(a, OPEN_BANK) }
        }
        // Until RadioFoundry gets channels, whatever Baofeng's firmware kept there is still in their place. Baofeng's channels are further down, untouched.
        if (!Dm32Image(Dm32Firmware.RadioFoundry, parts).hasChannels()) {
            note("RadioFoundry has no channels of its own here")
            return "RadioFoundry $version, with the channels Baofeng's firmware left" to baofengChannels(progress, 0x1000, 0xC8FFF) { a, n -> open(1, a, n) }
        }
        progress("Reading zones…")
        part(OPEN_ZONES, OPEN_ZONES_SIZE)
        progress("Reading talkgroups…")
        Dm32Image(Dm32Firmware.RadioFoundry, parts).contactsUsed().maxOrNull()?.let { part(OPEN_CONTACTS, it * 24) }
        return "RadioFoundry $version".trim() to Dm32Image(Dm32Firmware.RadioFoundry, parts)
    }

    /** RadioFoundry's whole talkgroup list. */
    suspend fun contacts(): ByteArray = open(1, OPEN_START + OPEN_CONTACTS, OPEN_CONTACTS_MAX * OPEN_CONTACT)

    /** Its two VFOs, then its lists of talkgroups to hear. */
    suspend fun talkgroupUsers(): Pair<ByteArray, ByteArray> = open(1, OPEN_START + OPEN_VFOS, 2 * OPEN_RECORD) to open(1, OPEN_START + OPEN_LISTS, OPEN_LISTS_SIZE)

    /** True once something may have been stored on the radio. */
    var touched = false
        private set

    /**
     * Writes [steps] to RadioFoundry, a 4 KB sector at a time: the radio copies the sector, takes the changed bytes, and stores it. Every sector is
     * read back whole and written again if it isn't right. Ends by having the radio load its channels anew.
     */
    suspend fun change(steps: List<List<Pair<Int, ByteArray>>>, progress: (String) -> Unit) {
        val sectors = steps.map { step ->
            step.forEach { (a, b) -> check(inOpenLists(a, b.size)) { "outside the channel list: %x".format(a) } }
            step.flatMap { (a, b) -> b.mapIndexed { i, x -> a + i to x } }.groupBy({ it.first / PAGE * PAGE }, { it.first % PAGE to it.second }).toSortedMap()
        }
        val total = sectors.sumOf { it.size }; var done = 0
        try {
            for (step in sectors) for ((at, bytes) in step) {
                progress("Writing… ${done++ * 100 / total}%")
                sector(at, bytes)
            }
        } finally {
            line.quiet = false; line.clear()
            line.send(byteArrayOf('C'.code.toByte(), 5)); line.take(1, 3_000)
        }
    }

    private suspend fun sector(at: Int, bytes: List<Pair<Int, Byte>>) {
        var now = open(1, OPEN_START + at, PAGE)
        val want = now.copyOf().also { w -> bytes.forEach { (i, b) -> w[i] = b } }
        repeat(3) {
            if (now.contentEquals(want)) return
            if (!store(at, now, want)) { pause(100); line.clear() }
            now = open(1, OPEN_START + at, PAGE)
        }
        if (!now.contentEquals(want)) throw RadioError(if (touched) "What the radio stored didn't match what was sent." else "The radio refused the change.")
    }

    /** One try at making sector [at] hold [want]. */
    private suspend fun store(at: Int, now: ByteArray, want: ByteArray): Boolean {
        line.quiet = false
        val n = (OPEN_START + at) / PAGE
        val prepare = byteArrayOf('X'.code.toByte(), 1, (n shr 16).toByte(), (n shr 8).toByte(), n.toByte())
        // A refusal also drops a sector left over from a try that went wrong, so the second one counts.
        if (!told(prepare, 2_000) && !told(prepare, 2_000)) return false
        line.quiet = true
        for (i in 0 until PAGE step BLOCK) {
            val b = want.copyOfRange(i, i + BLOCK)
            if (b.contentEquals(now.copyOfRange(i, i + BLOCK))) continue
            val a = OPEN_START + at + i
            if (!told(byteArrayOf('X'.code.toByte(), 2, (a shr 24).toByte(), (a shr 16).toByte(), (a shr 8).toByte(), a.toByte(), 0, BLOCK.toByte()) + b, 2_000)) return false
        }
        line.quiet = false
        touched = true
        return told(byteArrayOf('X'.code.toByte(), 3), 6_000)
    }

    /** Sends [what]. True if the radio repeats its first two bytes, which means done. */
    private suspend fun told(what: ByteArray, ms: Long): Boolean {
        line.send(what)
        return line.take(1, ms).firstOrNull() == what[0] && line.take(1, 1_000).firstOrNull() == what[1]
    }

    private fun ask(area: Int, a: Int, n: Int) = byteArrayOf('R'.code.toByte(), area.toByte(), (a shr 24).toByte(), (a shr 16).toByte(), (a shr 8).toByte(), a.toByte(), (n shr 8).toByte(), n.toByte())

    private suspend fun open(area: Int, address: Int, n: Int): ByteArray {
        val all = ByteArray(n)
        var at = 0
        while (at < n) {
            val want = minOf(PIECE, n - at)
            val got = tried {
                line.send(ask(area, address + at, want))
                val h = line.take(3, 1_500)
                val size = if (h.size == 3 && h[0] == 'R'.code.toByte()) (u(h[1]) shl 8) or u(h[2]) else 0
                if (size !in 1..want) null else line.take(size, 1_500).takeIf { it.size == size }
            }
            got.copyInto(all, at); at += got.size
        }
        return all
    }

    // ---- WaveX, which lists its zones and their channels itself.

    private var wavexVersion: String? = null

    private suspend fun wavex(progress: (String) -> Unit): Pair<String, Dm32Image> {
        suspend fun page(ask: Char, what: ByteArray, head: Int, record: Int): Pair<ByteArray, ByteArray> {
            val a = tried { wavexAsk(ask, what, 2_000) }
            if (a.size < head) throw RadioError("This version of WaveX can't list its channels. Update it to 1.4.1 or newer.")
            val n = u(a[head - 1])
            if (a.size != head + n * record) throw RadioError("WaveX answered in a way the app doesn't know, so it stopped there.")
            return a to a.copyOfRange(head, a.size)
        }
        progress("Reading zones…")
        val parts = sortedMapOf<Int, ByteArray>()
        var zones = ByteArray(0)
        while (true) {
            val (a, more) = page('k', byteArrayOf((zones.size / WAVEX_ZONE).toByte()), 3, WAVEX_ZONE)
            zones += more
            if (more.isEmpty() || zones.size / WAVEX_ZONE >= u(a[0])) break
        }
        parts[0] = zones
        for (z in 0 until zones.size / WAVEX_ZONE) {
            val at = z * WAVEX_ZONE
            val size = u(zones[at + 2]) or (u(zones[at + 3]) shl 8)
            // Zones hidden on the radio stay hidden here, unless they are the user's own.
            if (size == 0 || u(zones[at]) != WAVEX_MINE && u(zones[at + 1]) and 1 == 0) continue
            progress("Reading zone ${z + 1} of ${zones.size / WAVEX_ZONE}…")
            var channels = ByteArray(0)
            while (channels.size / WAVEX_RECORD < size) {
                val i = channels.size / WAVEX_RECORD
                val (_, more) = page('c', byteArrayOf(z.toByte(), i.toByte(), (i shr 8).toByte()), 4, WAVEX_RECORD)
                if (more.isEmpty()) break
                channels += more
            }
            parts[z + 1] = channels
        }
        return "WaveX " + wavexVersion.orEmpty().removePrefix("WAVEX DM-32").trim() to Dm32Image(Dm32Firmware.WaveX, parts)
    }

    /** What WaveX answers to [ask], or null if nothing whole came. */
    private suspend fun wavexAsk(ask: Char, what: ByteArray, ms: Long): ByteArray? {
        val body = byteArrayOf(ask.code.toByte(), what.size.toByte(), (what.size shr 8).toByte()) + what
        line.send(byteArrayOf(0xAB.toByte(), 0xCD.toByte()) + body + body.sum().toByte())
        val h = line.take(5, ms)
        if (h.size < 5 || u(h[0]) != 0xAB || u(h[1]) != 0xCD || u(h[2]) != ask.code or 0x80) return null
        val n = u(h[3]) or (u(h[4]) shl 8)
        if (n > 1_030) return null
        val r = line.take(n + 1, 1_500)
        return if (r.size == n + 1 && (h.drop(2).sum() + r.take(n).sum()).toByte() == r[n]) r.copyOf(n) else null
    }

    /** A read changes nothing, so one that goes wrong can be asked again. */
    private suspend fun tried(read: suspend () -> ByteArray?): ByteArray {
        repeat(3) {
            read()?.let { line.quiet = true; return it }
            line.quiet = false; line.clear()
        }
        throw RadioError("The radio stopped answering partway. $AGAIN")
    }

    private companion object {
        const val INFO = 46
        /** The kind of zone the user made. */
        const val WAVEX_MINE = 3
        const val AGAIN = "Turn it off and on, then tap Read again."
    }
}

/** What RadioFoundry's own tools send at once. */
private const val BLOCK = 32

/** The only places the app writes: RadioFoundry's channels, zones and talkgroups. Everything else on the radio, Baofeng's channels and the factory calibration included, is outside. */
internal fun inOpenLists(at: Int, n: Int): Boolean = n > 0 && listOf(OPEN_BANK_1 until OPEN_BANK_1 + OPEN_BANK, OPEN_BANKS until OPEN_BANKS + 7 * OPEN_BANK, OPEN_ZONES until OPEN_ZONES + OPEN_ZONES_SIZE,
    OPEN_CONTACTS until OPEN_CONTACTS + OPEN_CONTACTS_MAX * OPEN_CONTACT)
    .any { at in it && at + n - 1 in it }

/** Which block of a list record [i] (from 0) is in, when the first block holds [first] and the rest [rest]. */
internal fun blockOf(i: Int, first: Int, rest: Int) = if (i < first) 0 else 1 + (i - first) / rest
