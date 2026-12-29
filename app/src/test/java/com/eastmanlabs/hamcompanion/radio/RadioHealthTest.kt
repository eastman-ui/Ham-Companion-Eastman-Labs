package com.eastmanlabs.hamcompanion.radio

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RadioHealthTest {
    private val radio = FakeRadio(listOf(listOf(ch(0))))
    private val busy = MutableStateFlow<String?>(null)
    private val health = MutableStateFlow<RadioHealth?>(null)

    @Test fun pollsBatteryAndSignal() = runTest {
        val job = launch { pollRadioHealth(radio, busy, health, intervalMs = 30_000) }
        runCurrent()
        assertEquals(RadioHealth(82, -65), health.value)
        radio.batteryPercent = 81; radio.rssi = -90
        advanceTimeBy(30_001)
        assertEquals(RadioHealth(81, -90), health.value)
        job.cancel()
    }

    @Test fun skipsWhileProgramming() = runTest {
        busy.value = "writing radio"
        val job = launch { pollRadioHealth(radio, busy, health, intervalMs = 30_000) }
        advanceTimeBy(60_000)
        assertEquals(0, radio.sent.size)
        job.cancel()
    }

    @Test fun clearsWhenDisconnectedAndSurvivesErrors() = runTest {
        val job = launch { pollRadioHealth(radio, busy, health, intervalMs = 30_000) }
        runCurrent()
        radio.onCall = { throw RadioError("The radio didn't answer.") }
        advanceTimeBy(30_001)
        assertEquals(RadioHealth(null, -65), health.value) // battery unknown, signal still read
        radio.close()
        advanceTimeBy(30_001)
        assertNull(health.value)
        job.cancel()
    }
}
