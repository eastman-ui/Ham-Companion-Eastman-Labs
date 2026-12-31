package com.eastmanlabs.hamcompanion.winlink

import android.os.SystemClock
import com.eastmanlabs.hamcompanion.radio.RadioLink
import com.eastmanlabs.hamcompanion.radio.startPacketReceive
import com.eastmanlabs.hamcompanion.radio.transmit
import com.eastmanlabs.hamcompanion.winlink.core.Ax25Frame
import com.eastmanlabs.hamcompanion.winlink.core.Ax25Link
import com.eastmanlabs.hamcompanion.winlink.core.ByteStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.first
import com.eastmanlabs.hamcompanion.radio.LinkState
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

/**
 * AX.25 connected mode over the UV-Pro: frames out through transmit() (KISS service when KISS TNC is on, else HT_SEND_DATA), frames in from the
 * radio's received-data events. Ax25Link (PocketPacket) does the protocol; this only moves bytes and logs.
 */
class RadioTransport(
    private val link: RadioLink,
    private val scope: CoroutineScope,
    private val log: SessionLog,
    private val via: List<String> = emptyList(),
    /** False: a frame the radio won't send (channel busy) counts as lost and is retried, instead of ending the link. */
    private val refusalEndsLink: Boolean = true,
    /** Checks that the radio really transmits each call, and logs it if not. */
    private val confirmCalls: Boolean = false,
    /** Waits longer after each unanswered try, up to double. */
    private val backOff: Boolean = false,
    setup: Ax25Link.() -> Unit = {},
    private val onSent: (ByteArray) -> Unit = {},
    private val onEnd: (String) -> Unit = {},
    /** Gets received data as it arrives, in place of the returned stream. */
    private val onData: ((ByteArray) -> Unit)? = null,
    private val now: () -> Long = SystemClock::elapsedRealtime,
) : Transport {
    private val out = Channel<ByteArray>(Channel.UNLIMITED)
    private val inbound = ByteStream()
    private val up = CompletableDeferred<Unit>()
    private val jobs = mutableListOf<Job>()
    @Volatile private var endReason: String? = null // overrides Ax25Link's reason when we end the link ourselves

    private val unsent = java.util.concurrent.atomic.AtomicInteger()

    private fun end(reason: String) { endReason = endReason ?: reason; ax.abort() }

    private val ax = Ax25Link(object : Ax25Link.Io {
        override fun send(frame: ByteArray) { unsent.incrementAndGet(); if (!out.trySend(frame).isSuccess) unsent.decrementAndGet() }
        override fun now() = this@RadioTransport.now()
    }, object : Ax25Link.Events {
        override fun onConnected(remote: String) { log.add('*', "Connected to $remote"); up.complete(Unit) }
        override fun onDisconnected(remote: String, reason: String) {
            val why = endReason ?: reason
            log.add('*', "Link to $remote ended: $why")
            inbound.close(why)
            up.completeExceptionally(IOException(why))
            onEnd(why)
        }
        override fun onData(data: ByteArray) { this@RadioTransport.onData?.invoke(data) ?: inbound.feed(data) }
        override fun onStateChanged(s: Ax25Link.State) { if (backOff) slowDown() }
    }).apply(setup)
    private val frack = ax.frackMs
    private fun slowDown() { ax.frackMs = frack + frack * minOf(ax.retryCount(), 5) / 5 }

    fun state(): Ax25Link.State = ax.state()
    fun isUp(): Boolean = ax.isConnected
    fun tries(): Int = ax.retryCount()
    fun queuedBytes(): Int = ax.queuedBytes()
    /** Asks the other station to disconnect, or stops calling; [onEnd] follows. */
    fun hangUp() = ax.disconnect()

    override suspend fun connect(myCall: String, gateway: String): ByteStream {
        jobs += scope.launch {
            for (f in out) {
                var broken = false
                val err = try { link.transmit(f).also { if (it == null) onSent(f) } } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { broken = true; "Radio error: ${e.message}" } finally { unsent.decrementAndGet() }
                if (err != null) { log.add('*', err); if (broken || refusalEndsLink) end(err) }
                // A call that never leaves the radio looks just like no answer: check, and say so.
                else if (confirmCalls && ax.state() == Ax25Link.State.CONNECTING) {
                    val silent = try { link.confirmKeyed() } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
                    if (silent != null) log.add('*', silent)
                }
            }
        }
        jobs += scope.launch {
            link.connectionState.first { it == LinkState.Off }
            log.add('*', "Bluetooth connection lost"); end("Bluetooth connection lost")
        }
        jobs += scope.launch { link.frames.collect { raw -> Ax25Frame.parse(raw)?.let { ax.onFrame(it) } } } // others' frames ignored by Ax25Link
        jobs += scope.launch {
            var lastTry = -1
            while (isActive) {
                ax.tick()
                if (ax.state() == Ax25Link.State.CONNECTING && ax.retryCount() != lastTry) {
                    lastTry = ax.retryCount()
                    log.add('*', "Calling $gateway, try $lastTry of ${ax.retries}") // Ax25Link counts tries from 1
                }
                delay(TICK_MS)
            }
        }
        // The radio only forwards received packets after this registration (normally done by APRS listening).
        try { link.startPacketReceive() } catch (e: CancellationException) { throw e } catch (e: Exception) {
            stopJobs(); log.add('*', "Radio error: ${e.message}"); throw IOException("Radio error: ${e.message}")
        }
        ax.connect(myCall, gateway, via.toTypedArray())
        try { up.await() } catch (e: IOException) { stopJobs(); throw e }
        return inbound
    }

    override fun write(bytes: ByteArray) = ax.send(bytes)

    override suspend fun close() {
        if (!up.isCompleted) { // still calling: stop the SABM retries now
            end("Stopped"); up.completeExceptionally(IOException("Stopped")); inbound.close("Stopped"); stopJobs(); return
        }
        if (ax.isConnected) { ax.disconnect(); withTimeoutOrNull(15_000) { while (!ax.isIdle) delay(TICK_MS) } }
        ax.abort()
        withTimeoutOrNull(10_000) { while (unsent.get() > 0) delay(TICK_MS) } // e.g. our answer to the other station's disconnect
        stopJobs()
    }

    private fun stopJobs() { jobs.forEach { it.cancel() }; jobs.clear(); out.close(); unsent.set(0) }

    private companion object { const val TICK_MS = 250L }
}
