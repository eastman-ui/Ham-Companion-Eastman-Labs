package com.eastmanlabs.hamcompanion.radio

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicReference

/** Splits radio messages: replies go to the one waiting request, events to [events]. Nothing is drained or lost. */
class RadioRouter(scope: CoroutineScope, incoming: ReceiveChannel<ByteArray>) {
    private val _events = MutableSharedFlow<Incoming.Event>(extraBufferCapacity = 64)
    val events: SharedFlow<Incoming.Event> = _events
    private val waiter = AtomicReference<Pair<Int, CompletableDeferred<ByteArray>>?>(null)

    init {
        scope.launch {
            for (msg in incoming) when (val m = classify(msg)) {
                is Incoming.Event -> _events.tryEmit(m)
                is Incoming.Reply -> waiter.get()?.let { (cmd, d) -> if (cmd == m.command) d.complete(m.msg) }
                is Incoming.Other -> Unit
            }
        }
    }

    /** Registers for [command]'s reply, runs [send], then waits. Callers serialise requests. */
    suspend fun awaitReply(command: Int, timeoutMs: Long, send: suspend () -> Unit = {}): ByteArray {
        val d = CompletableDeferred<ByteArray>()
        val mine = command to d
        waiter.set(mine)
        try {
            send()
            return withTimeout(timeoutMs) { d.await() }
        } finally { waiter.compareAndSet(mine, null) }
    }
}
