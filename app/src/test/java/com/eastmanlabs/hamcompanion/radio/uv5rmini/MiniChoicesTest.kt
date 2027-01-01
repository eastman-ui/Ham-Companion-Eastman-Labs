package com.eastmanlabs.hamcompanion.radio.uv5rmini

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MiniChoicesTest {
    @Test fun namelessRadioIsListedByItsServiceAndRadiosComeFirst() {
        val list = miniChoices(listOf(
            MiniSeen("Headphones", "A", false, -30), MiniSeen(null, "B", false, -20), MiniSeen(null, "C", true, -80),
            MiniSeen("walkie-talkie", "D", false, -70), MiniSeen("UV5R-MINI", "E", false, -60)))
        assertEquals(listOf("E", "D", "C", "A"), list.map { it.second })
        assertEquals("UV-5R Mini, HRL firmware", list[2].first)
    }

    @Test fun changedAddressIsFoundAgainWhenThereIsOnlyOneRadio() {
        val now = MiniSeen("KIND CROW 90", "5A:00", true, -50)
        assertTrue(miniChangingAddress("45:00:00:00:00:12")); assertFalse(miniChangingAddress("C0:00"))
        assertEquals("5A:00", miniResolve("45:C7", listOf(now, MiniSeen("Lamp", "B", false, -20))))
        assertEquals("45:C7", miniResolve("45:C7", listOf(now, MiniSeen(null, "45:C7", true, -90))))
        assertEquals("45:C7", miniResolve("45:C7", listOf(now, now.copy(address = "6B:00"))))
        assertEquals("45:C7", miniResolve("45:C7", emptyList()))
    }

    @Test fun whereTheRadioLastAnsweredSettlesItAmongSeveral() {
        val mine = MiniSeen(null, "5A:00", true, -50); val other = mine.copy(address = "6B:00")
        assertEquals("5A:00", miniResolve("45:C7", listOf(other, mine), "5A:00"))
        assertEquals("45:C7", miniResolve("45:C7", listOf(MiniSeen(null, "45:C7", true, -90), mine), "5A:00"))
        // It has moved on since: the only radio is taken, two are not guessed between.
        assertEquals("6B:00", miniResolve("45:C7", listOf(other), "5A:00"))
        assertEquals("45:C7", miniResolve("45:C7", listOf(other, other.copy(address = "7C:00")), "5A:00"))
    }

    /** Seen on HRL 1.5.21 with its PACKET screen open: only the packet link is heard at first. */
    @Test fun searchWaitsForTheControlLinkNotThePacketOne() {
        val packet = MiniSeen("HRL-TNC", "C6:2E", false, -60); val control = MiniSeen(null, "C6:74", true, -60)
        assertFalse(miniSearched("65:58", null, listOf(packet), 12_000))
        assertFalse(miniSearched("65:58", null, listOf(packet, control), 1_000))
        assertTrue(miniSearched("65:58", null, listOf(packet, control), 12_000))
        assertTrue(miniSearched("65:58", "C6:74", listOf(packet, control), 1_000))
        assertEquals("C6:74", miniResolve("65:58", listOf(packet, control)))
    }

    @Test fun searchGoesOnWhenNoRadioHasAnsweredYet() {
        // The scan's own kind of set, which throws when asked about null.
        val heard = java.util.concurrent.ConcurrentHashMap<String, Int>().apply { put("5A:00", 1) }.keys
        assertFalse(miniHeard(heard, "45:C7", null)); assertFalse(miniHeard(heard, "45:C7", "6B:00"))
        assertTrue(miniHeard(heard, "45:C7", "5A:00")); assertTrue(miniHeard(heard, "5A:00", null))
    }

    @Test fun randomStaticAddress() {
        assertTrue(miniRandomAddress("C4:00:00:00:00:13")); assertFalse(miniRandomAddress("50:F8:00:00:00:11"))
    }
}
