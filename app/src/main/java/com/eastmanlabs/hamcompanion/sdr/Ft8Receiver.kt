package com.eastmanlabs.hamcompanion.sdr

import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** Where people use FT8 on each band, for receivers that start at 24 MHz. */
val FT8_DIALS = listOf("12 m" to 24_915_000L, "10 m" to 28_074_000L, "6 m" to 50_313_000L, "2 m" to 144_174_000L)
fun isFt8(hz: Long, mode: SdrMode) = mode == SdrMode.Ssb && FT8_DIALS.any { it.second == hz }

/** A station heard, with the [grid] it gave now or earlier, and the last thing it sent. */
data class Ft8Station(val call: String, val grid: String?, val db: Int, val text: String, val at: Long)

/** [old] with what one turn brought, latest first. Stations keep the grid they gave before. */
internal fun ft8Stations(old: List<Ft8Station>, heard: List<Ft8Decode>, at: Long): List<Ft8Station> {
    val before = old.associateBy { it.call }
    val now = heard.filter { it.message.from != null }.sortedByDescending { it.db }.distinctBy { it.message.from }
        .map { d -> val call = d.message.from!!; Ft8Station(call, d.message.grid ?: before[call]?.grid, d.db, d.message.text, at) }
    val calls = now.mapTo(HashSet()) { it.call }
    return (now + old.filter { it.call !in calls }).take(500)
}

/**
 * Cuts sound into turns of [seconds] by the phone's clock and gives each to [decode] on its own thread, so listening never waits.
 * [found] gets what a turn brought, even when that is nothing, and when the turn began.
 */
internal class TurnCutter<T>(seconds: Int, private val clock: () -> Long, private val run: (() -> Unit) -> Unit, private val decode: (FloatArray) -> List<T>, private val found: (List<T>, Long) -> Unit) {
    private val length = FT8_RATE * seconds; private val ms = seconds * 1_000L
    private val slower = Decimator(lowPass(257, 3_150.0 / AUDIO_RATE), BY)
    private val wait = FloatArray(PART * BY); private var waiting = 0
    private val part = FloatArray(PART)
    /** The last turn's worth of sound and a bit more, newest at the end. */
    private val kept = FloatArray(length + PART); private var have = 0
    private var turn = -1L
    private val busy = AtomicBoolean()
    @Volatile private var round = 0
    private var mine = 0

    /** Forgets the sound so far, for a new frequency. Can be called from any thread. */
    fun reset() { round++ }

    /** Takes [n] samples of sound at [AUDIO_RATE]. */
    fun process(x: FloatArray, n: Int) {
        if (mine != round) { mine = round; have = 0; waiting = 0; turn = -1 }
        for (i in 0 until n) { wait[waiting++] = x[i]; if (waiting == wait.size) { waiting = 0; add() } }
    }

    private fun add() {
        slower.run(wait, wait.size, part)
        System.arraycopy(kept, PART, kept, 0, length); part.copyInto(kept, length); have = minOf(have + PART, kept.size)
        val now = clock(); val t = now / ms
        if (t == turn) return
        val before = turn; turn = t
        val over = (now % ms * FT8_RATE / 1000).toInt().coerceAtMost(PART)
        // Less than half a turn can't hold a message.
        if (before < 0 || have - over < length / 2 || !busy.compareAndSet(false, true)) return
        val sound = kept.copyOfRange(PART - over, PART - over + length); val r = mine
        run { try { val l = decode(sound); if (r == round) found(l, (t - 1) * ms) } finally { busy.set(false) } }
    }
    private companion object { const val BY = AUDIO_RATE / FT8_RATE; const val PART = 1_024 }
}

internal fun ft8Receiver(clock: () -> Long = System::currentTimeMillis, run: (() -> Unit) -> Unit = { thread(name = "ft8", priority = Thread.NORM_PRIORITY - 1) { it() } },
    found: (List<Ft8Decode>, Long) -> Unit): TurnCutter<Ft8Decode> { val d = Ft8Decoder(); return TurnCutter(15, clock, run, d::decode, found) }
