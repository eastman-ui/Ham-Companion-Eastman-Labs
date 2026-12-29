package com.eastmanlabs.hamcompanion.sdr

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/** One receiver, several uses: a page the person is looking at goes first, and APRS listening waits until it is done. */
object SdrTurn {
    private val one = Semaphore(1)
    private val waiting = MutableStateFlow(0)
    /** How many pages use the receiver or want to; APRS listening lets go while this isn't 0. */
    val pages: StateFlow<Int> = waiting

    /** Runs [block] with the receiver, for a page. */
    fun <T> page(block: () -> T): T {
        waiting.update { it + 1 }
        try { return hold(5, block) } finally { waiting.update { it - 1 } }
    }

    /** Runs [block] with the receiver, for listening in the background. */
    fun <T> background(block: () -> T): T = hold(5, block)

    // If the last user doesn't let go in time, go ahead: opening the receiver then says what's wrong.
    private fun <T> hold(seconds: Long, block: () -> T): T {
        val mine = one.tryAcquire(seconds, TimeUnit.SECONDS)
        try { return block() } finally { if (mine) one.release() }
    }
}
