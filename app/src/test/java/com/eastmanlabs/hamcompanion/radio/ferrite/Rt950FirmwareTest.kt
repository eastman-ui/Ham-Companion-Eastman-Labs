package com.eastmanlabs.hamcompanion.radio.ferrite

import com.eastmanlabs.hamcompanion.radio.RadioModel
import com.eastmanlabs.hamcompanion.radio.rt950.FakeRt950
import com.eastmanlabs.hamcompanion.radio.rt950.Rt950Programmer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class Rt950FirmwareTest {
    private val memory = object : FirmwareMemory {
        val m = mutableMapOf<String, String>()
        override fun get(address: String) = m[address]
        override fun set(address: String, firmware: String?) { if (firmware == null) m.remove(address) else m[address] = firmware }
    }
    private var probes = 0
    private val ferriteRadio = FakeFerrite()
    private fun auto(probe: Boolean, ferriteFails: Boolean = false) = Rt950Auto("50:F8", memory,
        probeFerrite = { probes++; probe },
        ferrite = { FerriteProgrammer(if (ferriteFails) FakeFerrite().also { it.dropAnswers = 1000 } else ferriteRadio, "50:F8", MutableStateFlow(null), { null }, quietMs = 100) },
        stock = { Rt950Programmer(FakeRt950(), "50:F8", MutableStateFlow(null)) })

    @Test fun ferriteRemembered() = runBlocking {
        memory.set("50:F8", FW_FERRITE)
        assertEquals(RadioModel.Ferrite, auto(probe = false).readAll {}.model)
        assertEquals(0, probes)
    }

    @Test fun unknownProbesFerriteFirst() = runBlocking {
        assertEquals(RadioModel.Ferrite, auto(probe = true).readAll {}.model)
        assertEquals(1, probes); assertEquals(FW_FERRITE, memory.get("50:F8"))
    }

    @Test fun js8RechecksARememberedStockRadio() = runBlocking {
        memory.set("50:F8", FW_STOCK)
        val radio = auto(probe = true)
        radio.js8Open()
        assertEquals(FW_FERRITE, memory.get("50:F8"))
        assertEquals(1, probes)
        radio.js8Close()
    }

    @Test fun stockRadioFallsBack() = runBlocking {
        assertEquals(RadioModel.Rt950, auto(probe = false).readAll {}.model)
        assertEquals(FW_STOCK, memory.get("50:F8"))
    }

    @Test fun failedRememberedReadForgets() = runBlocking {
        memory.set("50:F8", FW_FERRITE)
        try { auto(probe = false, ferriteFails = true).readAll {}; fail() } catch (e: Exception) { }
        assertNull(memory.get("50:F8"))
    }

    @Test fun probeAnswersForFerriteOnly() = runBlocking {
        assertTrue(probeFerrite(FakeFerrite(), quietMs = 100))
        val locked = FakeFerrite(pin = "2468")
        assertTrue(probeFerrite(locked, quietMs = 100)); assertEquals(0, locked.auths)
        assertFalse(probeFerrite(FakeFerrite().also { it.dropAnswers = 1000 }, quietMs = 100))
    }
}
