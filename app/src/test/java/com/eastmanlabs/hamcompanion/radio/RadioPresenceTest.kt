package com.eastmanlabs.hamcompanion.radio

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RadioPresenceTest {
    private val reachable = MutableStateFlow(true)
    private val idle = MutableStateFlow(true)

    /** A UV-Pro that can be switched off. */
    private class Switchable(val radio: FakeRadio = FakeRadio(listOf(listOf(ch(0))))) : RadioLink by radio {
        var on = true
        var connects = 0
        override suspend fun connect(address: String) { connects++; if (!on) throw RadioError("No answer"); radio.connect(address) }
        fun off() { on = false; radio.close() }
    }

    @Test fun uvProSwitchedOffIsNoticedAndComesBack() = runTest {
        val r = Switchable()
        val job = launch { watchLink(r, "A", idle, reachable) }
        runCurrent()
        assertTrue(reachable.value)
        r.off(); advanceTimeBy(5_000)
        assertTrue(reachable.value) // could be a short dropout
        advanceTimeBy(1_001)
        assertFalse(reachable.value)
        r.on = true; advanceTimeBy(3_001)
        assertTrue(reachable.value)
        job.cancel()
    }

    @Test fun uvProIsLeftAloneWhileBusy() = runTest {
        val r = Switchable().apply { off() }
        idle.value = false
        val job = launch { watchLink(r, "A", idle, reachable) }
        advanceTimeBy(60_000)
        assertEquals(0, r.connects)
        assertTrue(reachable.value)
        job.cancel()
    }

    @Test fun silentRadioIsGoneAfterAWhileAndSignalFollows() = runTest {
        val adverts = MutableSharedFlow<Int>()
        val signal = mutableListOf<Int>()
        val job = launch { watchAdverts(adverts, { false }, reachable, now = { currentTime }) { signal += it } }
        runCurrent(); adverts.emit(-60); runCurrent()
        advanceTimeBy(14_000); assertTrue(reachable.value)
        advanceTimeBy(3_000); assertFalse(reachable.value)
        adverts.emit(-71); runCurrent()
        assertTrue(reachable.value)
        assertEquals(listOf(-60, -71), signal)
        job.cancel()
    }

    @Test fun neverHeardStaysReachable() = runTest {
        val job = launch { watchAdverts(emptyFlow(), { false }, reachable, now = { currentTime }) }
        advanceTimeBy(120_000)
        assertTrue(reachable.value)
        job.cancel()
    }

    @Test fun aHeldRadioCountsAsHeardThenGoesSilent() = runTest {
        var held = true
        val job = launch { watchAdverts(emptyFlow(), { held }, reachable, now = { currentTime }) }
        advanceTimeBy(60_000); assertTrue(reachable.value)
        held = false; advanceTimeBy(17_000)
        assertFalse(reachable.value)
        job.cancel()
    }

    @Test fun unpluggedCableIsNoticed() = runTest {
        var plugged = true
        val job = launch { watchCable(reachable) { plugged } }
        runCurrent(); assertTrue(reachable.value)
        plugged = false; advanceTimeBy(2_001)
        assertFalse(reachable.value)
        job.cancel()
    }
}
