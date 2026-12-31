package com.eastmanlabs.hamcompanion.radio

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PacketReceiveTest {
    private fun radio() = FakeRadio(listOf(listOf(ch(0))))
    private val busy = MutableStateFlow<String?>(null)
    private fun FakeRadio.registered() = sent.any { it.contentEquals(encodeRegisterEvent(EVENT_HT_STATUS_CHANGED)) }

    @Test fun kissOnListensBothWays() = runTest {
        val r = radio().apply { kissOn = true }
        assertTrue(r.startPacketReceive())
        assertTrue(r.registered()); assertTrue(r.kissReceive)
    }

    @Test fun kissOffLeavesTheKissServiceAlone() = runTest {
        val r = radio()
        assertFalse(r.startPacketReceive())
        assertTrue(r.registered()); assertFalse(r.kissReceive)
    }

    @Test fun unreadableSettingsDontStopListening() = runTest {
        val r = radio().apply { settingsFail = true }
        assertFalse(r.startPacketReceive())
        assertTrue(r.registered())
    }

    @Test fun kissTurnedOnLaterIsNoticed() = runTest {
        val r = radio()
        val job = launch { r.followKiss(r.startPacketReceive(), busy) }
        advanceTimeBy(61_000); assertFalse(r.kissReceive)
        r.kissOn = true; busy.value = "reading radio"
        advanceTimeBy(60_000); assertFalse(r.kissReceive) // the Radio tab has the radio
        busy.value = null
        advanceTimeBy(60_000); assertTrue(r.kissReceive)
        assertTrue(job.isCompleted) // and stops asking
    }

    @Test fun otherRadiosArentAsked() = runTest {
        val fake = radio().apply { kissOn = true }
        val r = object : RadioLink by fake { override val hasKissSetting = false }
        val before = fake.sent.size
        assertFalse(r.startPacketReceive())
        launch { r.followKiss(false, busy) }; runCurrent()
        assertEquals(before + 1, fake.sent.size); assertFalse(fake.kissReceive)
    }
}
