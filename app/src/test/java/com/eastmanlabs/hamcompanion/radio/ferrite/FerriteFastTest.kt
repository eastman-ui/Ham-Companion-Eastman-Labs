package com.eastmanlabs.hamcompanion.radio.ferrite

import com.eastmanlabs.hamcompanion.radio.RadioError
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** The RT-950's fast Bluetooth rate: asked for once the radio agrees, and never a reason to fail a read. */
class FerriteFastTest {
    private val radio = FakeFerrite()
    private fun session(quietMs: Long = 300) = FerriteSession(radio, { null }, quietMs)

    @Test fun readSpeedsUpOnce() = runBlocking {
        radio.takesFast = true
        val r = session().readAll()
        assertEquals(1, radio.speedUps); assertEquals(setOf(990), r.channels.keys)
        assertEquals("says hello again at the new rate", 2, radio.types.count { it == 0x01 })
    }

    @Test fun writeSpeedsUpToo() = runBlocking {
        radio.takesFast = true
        assertTrue(session().writeChannels(emptyMap(), emptyMap(), emptyMap()).isEmpty())
        assertEquals(1, radio.speedUps)
    }

    @Test fun olderFirmwareStaysAtTheNormalRate() = runBlocking {
        assertEquals(setOf(990), session().readAll().channels.keys)
        assertEquals("the chip is left alone unless the radio agreed", 0, radio.speedUps)
    }

    @Test fun carriesOnWhenTheSwitchDidntTake() = runBlocking {
        radio.takesFast = true; radio.lostAfterSpeedUp = 2
        assertEquals(setOf(990), session(100).readAll().channels.keys)
    }

    @Test fun onlyTheFastRateMayBeAsked() {
        try { session().guard(0x20, byteArrayOf(0, 0x4B, 0, 0)); fail("allowed") } catch (e: RadioError) { }
    }
}
