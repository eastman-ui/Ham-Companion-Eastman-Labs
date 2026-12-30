// The mail exchange is adapted from PocketPacket WinlinkEngine.java (MIT, Copyright (c) 2026 Bub's Garage,
// https://github.com/BubsGarage/PocketPacket). See THIRD-PARTY-NOTICES.md.
package com.eastmanlabs.hamcompanion.winlink

import com.eastmanlabs.hamcompanion.radio.Radio
import com.eastmanlabs.hamcompanion.winlink.core.B2fSession
import com.eastmanlabs.hamcompanion.winlink.core.ByteStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Client name sent in the B2F handshake. The CMS refuses unregistered names ("Unknown client types are not allowed
 * on production servers"); the app chose to identify as Pat, as PocketPacket does, rather than register Ham Companion.
 * shortcut: borrowed identity, Winlink could block it; register "HamCompanion" with the Winlink Development Team to fix properly.
 */
const val CLIENT_NAME = "Pat"

/** How long the page has to come back after the phone was turned. */
private const val BACK_MS = 3_000L

sealed interface SessionState {
    data object Idle : SessionState
    data class Running(val target: String) : SessionState
    data class Done(val summary: String, val ok: Boolean) : SessionState
}

/**
 * One Winlink mail exchange at a time: connect, B2F (send outbox, receive mail), disconnect, log it.
 * Radio sessions hold Radio.busy so APRS listening and the Radio tab leave the radio alone, and always let go.
 */
class WinlinkSession(
    private val dao: WinlinkDao,
    private val password: () -> String?,
    private val log: SessionLog,
    private val busy: MutableStateFlow<String?> = Radio.busy,
    private val uaVersion: String = "1.0",
) {
    private val _state = MutableStateFlow<SessionState>(SessionState.Idle)
    val state: StateFlow<SessionState> = _state.asStateFlow()
    @Volatile private var stream: ByteStream? = null
    @Volatile private var stopRequested = false

    private val active = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile private var current: Pair<Transport, CoroutineScope>? = null

    /**
     * Starts one exchange, or returns null if one is already running (claimed atomically, before any logging).
     * [prepare] runs after the radio is claimed and before connecting (e.g. open Bluetooth); [restore] after the last frame, before the radio is let go.
     */
    fun start(
        transport: Transport, myCall: String, target: String, locator: String, scope: CoroutineScope, usesRadio: Boolean,
        prepare: suspend () -> Unit = {}, receiveOnly: Boolean = false,
        restore: suspend () -> Unit = {},
    ): Job? {
        if (!active.compareAndSet(false, true)) return null
        stopRequested = false
        current = transport to scope // before anyone can see it running, so Stop and leaving the page always reach it
        _state.value = SessionState.Running(target)
        return scope.launch { try {
            log.start(target)
            val summary: Pair<String, Boolean> = try { run {
                if (myCall.isBlank()) return@run com.eastmanlabs.hamcompanion.aprs.NO_CALLSIGN to false
                val pw = password()
                if (pw.isNullOrEmpty()) return@run "Set your Winlink password in Settings first." to false
                if (usesRadio) {
                    busy.value?.let { return@run "The radio is busy ($it). Try again in a moment." to false }
                    if (!busy.compareAndSet(null, "winlink")) return@run "The radio is busy. Try again in a moment." to false
                }
                try {
                    val input = try {
                        prepare()
                        if (stopRequested) throw IOException("Stopped") // before anything goes on the air
                        transport.connect(myCall, target)
                    } catch (e: CancellationException) { throw e
                    } catch (e: Exception) {
                        return@run (if (stopRequested) "Stopped" else "Couldn't connect: ${e.message}") to false
                    }
                    if (stopRequested) return@run "Stopped" to false
                    stream = input
                    withContext(Dispatchers.IO) { exchange(transport, input, myCall, target, locator, pw, receiveOnly) }
                } finally {
                    // Still reachable while it hangs up, which can transmit.
                    withContext(NonCancellable) { runCatching { transport.close() }; runCatching { restore() } }
                    stream = null
                    if (usesRadio) busy.value = null
                }
            } } catch (e: CancellationException) { throw e
            } catch (e: Exception) { "Stopped early: ${e.message ?: e.javaClass.simpleName}" to false }
            log.finish(summary.first)
            _state.value = SessionState.Done(summary.first, summary.second)
        } finally {
            current = null
            if (_state.value is SessionState.Running) _state.value = SessionState.Done("Stopped", false)
            active.set(false)
        } }
    }

    /** Ends the session: stops calling or closes the link. Mail not yet confirmed stays in the outbox. */
    fun stop() {
        stopRequested = true
        stream?.close("Stopped")
        current?.let { (t, scope) -> scope.launch { runCatching { t.abort() } } }
    }

    /** True while a session runs that ends when the Winlink page is hidden. */
    val needsPage: Boolean get() = current?.first?.stopWhenHidden == true
    @Volatile private var onPage = false

    fun shown() { onPage = true }

    /**
     * The Winlink page was closed or hidden: ends a session that mustn't transmit unseen. When the phone is only [turning],
     * the page is about to be drawn again, so the session ends only if it doesn't come back.
     */
    fun hidden(turning: Boolean = false) {
        onPage = false
        val (t, scope) = current ?: return
        if (!t.stopWhenHidden) return
        if (!turning) return stop()
        scope.launch { kotlinx.coroutines.delay(BACK_MS); if (!onPage && current?.first === t) stop() }
    }

    private fun exchange(t: Transport, input: ByteStream, myCall: String, target: String, locator: String, pw: String, receiveOnly: Boolean): Pair<String, Boolean> {
        val session = B2fSession(myCall, target, locator, CLIENT_NAME, uaVersion, pw, input, object : B2fSession.Io {
            override fun write(data: ByteArray) = t.write(data)
            override fun trace(line: String, out: Boolean) = log.add(if (out) '>' else '<', line)
            override fun status(text: String) = log.add('*', text)
        }, RoomMailbox(dao, myCall, sendOutbox = !receiveOnly))
        session.timeoutMs = t.replyTimeoutMs
        return try {
            val r = session.run()
            if (r.received.isEmpty()) log.add('*', "No incoming messages were offered in this session. Service replies may arrive on a later connection.")
            buildString {
                append("Done: ${r.sent.size} sent, ${r.received.size} received")
                if (r.pending.isNotEmpty()) append(", ${r.pending.size} still waiting")
            } to true
        } catch (e: B2fSession.RemoteError) {
            (if (e.isLoginFailure) "Login failed: " else "Gateway said: ") + e.message to false
        } catch (e: IOException) {
            (if (stopRequested) "Stopped" else "Stopped early: ${e.message}") to false
        } catch (e: RuntimeException) {
            (if (stopRequested) "Stopped" else "Stopped early: ${e.message ?: e.javaClass.simpleName}") to false
        }
    }
}
