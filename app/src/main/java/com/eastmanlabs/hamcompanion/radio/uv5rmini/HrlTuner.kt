package com.eastmanlabs.hamcompanion.radio.uv5rmini

import com.eastmanlabs.hamcompanion.radio.RadioError
import com.eastmanlabs.hamcompanion.radio.RadioLog
import com.eastmanlabs.hamcompanion.radio.RadioSnapshot
import com.eastmanlabs.hamcompanion.radio.RfChannel
import com.eastmanlabs.hamcompanion.radio.TunePlan
import com.eastmanlabs.hamcompanion.radio.Tuner
import com.eastmanlabs.hamcompanion.radio.packetBandProblem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale

/** One row of a settings section: `set 21 dec 18 1300 FREQUENCY|162.55 MHZ`. [at]: which choice is set, for a list. */
internal data class HrlRow(val id: Int, val kind: String, val at: Int?, val name: String, val value: String)

internal fun hrlRow(line: String): HrlRow? {
    val m = Regex("set (\\d+) (\\S+) (-?\\d+) (-?\\d+) ([^|]*)\\|(.*)").matchEntire(line.trim()) ?: return null
    val (id, kind, _, b, name, value) = m.destructured
    return HrlRow(id.toInt(), kind, b.toInt().takeIf { kind == "list" }, name.trim(), value.trim())
}

/** A row of text on the radio's screen: `58| PACKET              |`. */
internal fun hrlText(line: String): String? = Regex("[0-9A-F]{2}\\|(.*)\\|").matchEntire(line.trim())?.groupValues?.get(1)?.trim()

/**
 * Tunes a UV-5R Mini on HRL firmware by remote control: puts the frequency in the VFO, which changes no saved channel, and opens the
 * radio's PACKET screen, which uses it. [open] connects for remote control; that link is closed again each time, because the radio
 * then offers its packet link. No key is pressed without reading the screen first.
 */
class HrlTuner(private val open: suspend () -> MiniPort, private val stepMs: Long = 120) : Tuner {
    private class Was(val channels: Boolean, val hz: Long)
    @Volatile private var was: Was? = null
    @Volatile private var nowHz: Long? = null
    override val beforeLink get() = true
    override val how get() = "Puts the radio's VFO on this frequency and opens its PACKET screen. Takes about 20 seconds, and the radio must be on its main screen with Bluetooth on. Your saved channels don't change. Experimental."

    /** What the app last set. The packet link can't ask the radio, so a change made by hand since isn't seen. */
    override suspend fun mhz() = nowHz?.div(1e6)

    override suspend fun plan(hz: Long, saved: RadioSnapshot?): TunePlan =
        packetBandProblem(hz, 2_500, "UV-5R Mini")?.let { TunePlan.Cannot(it) } ?: TunePlan.Set(hz)

    override suspend fun go(plan: TunePlan, learned: (Int, List<RfChannel>) -> Unit, trace: (String) -> Unit): String {
        val hz = when (plan) { is TunePlan.Set -> plan.hz; is TunePlan.Cannot -> throw RadioError(plan.why); else -> throw RadioError("That isn't a plan for the UV-5R Mini.") }
        return remote(trace) { r ->
            r.toMain()
            val memory = r.row(SCAN, "MEMORY"); val before = memory.at == 1
            try {
                if (before) r.put(memory.id, "0")
                val f = r.row(CHANNEL, "FREQUENCY")
                if (was == null) was = Was(before, hzOf(f.value) ?: throw RadioError("The radio's frequency wasn't understood (${f.value})."))
                if (r.row(CHANNEL, "TX POWER").value == "OFF") throw RadioError("Transmitting is turned off on the radio's VFO. Set TX POWER on the radio first.")
                r.put(f.id, mhzText(hz))
                if (hzOf(r.row(CHANNEL, "FREQUENCY").value) != hz) throw RadioError("The radio didn't go to ${mhzText(hz)} MHz.")
                r.openPacket()
                val s = r.state()
                if (s.app != PACKET || s.hz == null || Math.abs(s.hz - hz) > 600) throw RadioError("The radio's PACKET screen isn't on ${mhzText(hz)} MHz.")
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                nowHz = null
                val w = was ?: Was(before, 0)
                val back = runCatching { r.restore(w) }.isSuccess
                if (back) was = null
                throw RadioError((e.message ?: "Radio error") + if (back) "" else " Check which frequency the radio is on.")
            }
            nowHz = hz
            "${mhzText(hz)} MHz with its PACKET screen open"
        }
    }

    override suspend fun back(): String? {
        val w = was ?: return null
        nowHz = null
        return try { remote({}) { it.restore(w) }; was = null; null } catch (e: CancellationException) { throw e } catch (e: Exception) {
            RadioLog.note("Mini not put back: ${e.message}")
            "Press EXIT on the UV-5R Mini until it shows its main screen" + if (w.channels) ", then V/M for your channel." else "."
        }
    }

    /** Never left halfway: once connected, [block] runs to its end. */
    private suspend fun <T> remote(trace: (String) -> Unit, block: suspend (HrlRemote) -> T): T {
        val port = open()
        try {
            if (!port.inPlace) throw RadioError("The app can only tune a UV-5R Mini on HRL firmware.")
            return withContext(NonCancellable) { block(HrlRemote(port, trace)) }
        } finally { (port as? AutoCloseable)?.close() }
    }

    private suspend fun HrlRemote.restore(w: Was) {
        toMain()
        val memory = row(SCAN, "MEMORY")
        if (w.hz > 0) {
            if (memory.at == 1) put(memory.id, "0")
            put(row(CHANNEL, "FREQUENCY").id, mhzText(w.hz))
            if (hzOf(row(CHANNEL, "FREQUENCY").value) != w.hz) throw RadioError("The radio's frequency wasn't put back.")
        }
        if (w.channels) { put(memory.id, "1"); if (row(SCAN, "MEMORY").at != 1) throw RadioError("The radio's channel wasn't put back.") }
    }

    private suspend fun HrlRemote.put(id: Int, value: String) { ask("set put $id $value") }

    /** The setting called [name], looked up each time: its number may differ between versions. */
    private suspend fun HrlRemote.row(section: String, name: String): HrlRow {
        val sec = ask("set").firstNotNullOfOrNull { Regex("sec (\\d+) \\d+ (.*)").matchEntire(it.trim())?.takeIf { m -> m.groupValues[2].trim() == section }?.groupValues?.get(1) }
            ?: throw RadioError("This version of the radio's firmware has no $section settings the app knows.")
        var from = 0
        while (from < 60) {
            val got = ask(if (from == 0) "set sec $sec" else "set sec $sec $from")
            val rows = got.mapNotNull(::hrlRow)
            rows.firstOrNull { it.name == name }?.let { return it }
            if (rows.isEmpty() || got.none { it.trim() == "more" }) break
            from += rows.size
        }
        throw RadioError("This version of the radio's firmware has no $name setting the app knows.")
    }

    /** Leaves menus and apps. */
    private suspend fun HrlRemote.toMain() {
        repeat(8) {
            val s = state()
            if (s.transmitting) throw RadioError("The radio is transmitting. Try again when it's done.")
            if (s.screen == "MAIN") return
            key("EXIT"); delay(3 * stepMs)
        }
        throw RadioError("The radio didn't go back to its main screen. Press EXIT on it, then try again.")
    }

    /**
     * Opens PACKET from the menu. The menu comes up where it was left and the screen's text doesn't show which line is picked, but its
     * bottom line says what that line holds: "15 ITEMS" for a section of 15, "OPEN" for an app. So: up to the first section, which its
     * count gives away, then down by as many lines as PACKET is below it.
     */
    private suspend fun HrlRemote.openPacket() {
        key("MENU"); delay(3 * stepMs)
        if (state().screen != "MENU") throw RadioError("The radio's menu didn't open.")
        var rows = lines()
        var ups = 0
        var down = fromFirst(rows)
        while (down == null) {
            if (++ups > 20) throw RadioError("The app couldn't find its way in the radio's menu.")
            key("UP"); delay(2 * stepMs); rows = lines(); down = fromFirst(rows)
        }
        if (down < 1) throw RadioError("The radio's menu has no PACKET entry where the app looks for it.")
        repeat(down) { key("DOWN"); delay(2 * stepMs) }
        if (lines().none { it.filterNot(Char::isWhitespace) == "OPEN" }) throw RadioError("The app lost its place in the radio's menu.")
        key("MENU")
        repeat(15) { delay(stepMs); if (state().app == PACKET) return }
        throw RadioError("The radio's PACKET screen didn't open.")
    }

    /** How far PACKET is below CHANNEL, the first section, when that one is picked; else null. Under 1: PACKET isn't there. */
    private fun fromFirst(rows: List<String>): Int? {
        val first = rows.indexOfFirst { Regex("$CHANNEL\\s+\\d+-\\d+").matches(it) }.takeIf { it >= 0 } ?: return null
        val (from, to) = rows[first].substringAfter(CHANNEL).trim().split('-').map { it.toInt() }
        if (rows.none { it.filterNot(Char::isWhitespace) == "${to - from + 1}ITEMS" }) return null
        return rows.indexOf(PACKET) - first
    }

    private suspend fun HrlRemote.lines() = ask("screen").mapNotNull(::hrlText).ifEmpty { throw RadioError("The radio's screen couldn't be read.") }
    private suspend fun HrlRemote.key(k: String) { ask("key $k") }

    private companion object {
        const val CHANNEL = "CHANNEL"; const val SCAN = "SCAN"; const val PACKET = "PACKET"
        fun hzOf(value: String) = value.substringBefore(' ').toBigDecimalOrNull()?.movePointRight(6)?.toLong()
        fun mhzText(hz: Long) = String.format(Locale.US, "%.4f", hz / 1e6).let { if (it.endsWith("0")) it.dropLast(1) else it }
    }
}
