package com.eastmanlabs.hamcompanion.winlink

import com.eastmanlabs.hamcompanion.radio.TunePlan
import com.eastmanlabs.hamcompanion.station.Station
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.station.Tone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class WinlinkViewModelTest {
    private val gw = Station("wl:W8ABC-10", StationKind.WinlinkGateway, "W8ABC-10", 145.05, 145.05, Tone.None, Tone.None, "PACKET",
        41.7, -83.6, "Toledo", "Packet 1200 baud", "winlink", LocalDate.of(2026, 12, 1))

    private fun vm(password: Boolean = true) = WinlinkPrompts({ password })

    @Test fun promptNamesFrequencyAndGateway() {
        val p = vm().connectPrompt(ConnectTarget.Gateway(gw))
        assertEquals("Key up on 145.050 MHz and connect to W8ABC-10?", p.text)
        assertNull(p.warning); assertTrue(p.canConnect)
    }

    @Test fun internetPromptHasNoRadio() {
        val p = vm().connectPrompt(ConnectTarget.Internet)
        assertFalse(p.text, p.text.contains("Key up") || p.text.contains("MHz"))
        assertTrue(p.canConnect)
    }

    @Test fun hfPromptNamesTheDialFrequencyAndSaysItTransmits() {
        val p = vm().connectPrompt(ConnectTarget.Hf(HfGateway("W1AW", 7_101_000, 2300, 41.7, -72.7, "00-23")))
        assertTrue(p.text, p.text.contains("7.1010 MHz, upper sideband") && p.text.contains("W1AW") && p.text.contains("will transmit"))
        assertTrue(p.canConnect); assertFalse(vm(password = false).connectPrompt(ConnectTarget.Hf(HfGateway("W1AW", 7_101_000, 2300, 41.7, -72.7, ""))).canConnect)
    }

    @Test fun builtInHfPromptWarnsAboutTheCable() {
        val p = vm().connectPrompt(ConnectTarget.Hf(HfGateway("W1AW", 7_101_000, 2300, 41.7, -72.7, "00-23"), builtIn = true))
        assertTrue(p.text, p.text.contains("The app sets the radio to 7.1010 MHz") && p.text.contains("will transmit") && p.text.contains("power switch in reach"))
        assertTrue(p.canConnect)
    }

    @Test fun noPasswordBlocksConnect() {
        val p = vm(password = false).connectPrompt(ConnectTarget.Gateway(gw))
        assertEquals("Set your Winlink password in Settings first", p.warning)
        assertFalse(p.canConnect)
    }

    @Test fun saysWhatHappensToTheChannel() {
        fun text(p: TunePlan) = vm().tuneText(p, 145.05)
        assertEquals("The app switches the radio to channel 5 PKT in group 2, 145.050 MHz for this session and puts it back after.", text(TunePlan.Use(145_050_000, 1, 4, "PKT")))
        assertTrue(text(TunePlan.Add(145_050_000, 0, 31)).contains("adds it as channel 32 in group 1, which stays on the radio"))
        assertEquals("The radio is busy (x). Put the radio on 145.050 yourself first.", text(TunePlan.Cannot("The radio is busy (x).")))
    }
}
