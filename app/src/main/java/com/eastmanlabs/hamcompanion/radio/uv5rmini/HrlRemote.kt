package com.eastmanlabs.hamcompanion.radio.uv5rmini

import com.eastmanlabs.hamcompanion.radio.RadioError
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.withTimeoutOrNull

/** What the radio says about itself: which screen it shows, its frequency, and whether it is transmitting. */
data class HrlState(val screen: String, val app: String?, val hz: Long?, val transmitting: Boolean)

/** `screen APP app PACKET freq 145.05000 RX rssi -120 quiet VFO 0 …` */
fun hrlState(line: String): HrlState? {
    val w = line.trim().split(Regex("\\s+"))
    fun after(k: String) = w.indexOf(k).takeIf { it >= 0 }?.let { w.getOrNull(it + 1) }
    val screen = after("screen") ?: return null
    val at = w.indexOf("freq")
    return HrlState(screen, after("app"), after("freq")?.toBigDecimalOrNull()?.movePointRight(6)?.toLong(), at >= 0 && w.getOrNull(at + 2) == "TX")
}

/** The only commands the app sends: reading, settings, and keys. The firmware has no command for push-to-talk. */
internal fun hrlAllowed(command: String): Boolean = command in setOf("ping", "state", "screen", "set") ||
    Regex("set sec \\d+( \\d+)?|set opt \\d+( \\d+)?|set put \\d+ [0-9.]+|key ([0-9*#]|MENU|UP|DOWN|EXIT|VM|AB)( \\d{1,4})?").matches(command)

/**
 * The remote control in HRL and Open UV-5R Mini firmware: text lines on the same Bluetooth link that carries channels. `!state` is
 * answered with lines starting `@` and then `@ok` or `@err`; lines starting `#` come unasked. Written from the firmware's documentation
 * (Open UV-5R Mini, src/app/monitor.h).
 */
class HrlRemote(private val port: MiniPort, private val trace: (String) -> Unit = {}) {
    private var text = ""

    suspend fun ask(command: String, ms: Long = 3_000): List<String> {
        if (!hrlAllowed(command)) throw RadioError("Refusing to send \"$command\" to the UV-5R Mini")
        // On the PACKET screen, 0 sends a test packet.
        if (command.startsWith("key 0") && state().screen != "MAIN") throw RadioError("The radio isn't on its main screen, so the app won't press 0.")
        port.log("> !$command"); trace("> $command")
        port.write("!$command\r\n".toByteArray(Charsets.US_ASCII))
        val lines = mutableListOf<String>()
        return withTimeoutOrNull(ms) {
            while (true) {
                val l = line()
                when {
                    l == "@ok" -> return@withTimeoutOrNull lines
                    l.startsWith("@err") -> throw RadioError("The radio refused \"$command\": ${l.drop(4).trim()}")
                    l.startsWith("@") -> lines += l.drop(1)
                }
            }
            @Suppress("UNREACHABLE_CODE") lines
        } ?: throw RadioError("The radio didn't answer \"$command\".")
    }

    suspend fun state(): HrlState = ask("state").firstNotNullOfOrNull(::hrlState) ?: throw RadioError("The radio's answer wasn't understood.")

    private suspend fun line(): String {
        while (true) {
            val i = text.indexOf('\n')
            if (i >= 0) { val l = text.take(i).trimEnd('\r'); text = text.drop(i + 1); port.log("< $l"); trace("< $l"); if (l.isNotEmpty()) return l; continue }
            val got = try { port.incoming.receive() } catch (e: ClosedReceiveChannelException) { throw RadioError("The radio dropped the Bluetooth link.") }
            text += String(got, Charsets.ISO_8859_1)
        }
    }
}
