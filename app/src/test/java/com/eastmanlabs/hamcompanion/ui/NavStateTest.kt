package com.eastmanlabs.hamcompanion.ui

import androidx.compose.runtime.saveable.SaverScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavStateTest {
    @Test fun messagesReopenWhereTheyWereLeft() {
        val kept = mutableListOf<Section>()
        val n = NavState(Section.Winlink) { kept += it }
        assertEquals(Section.Map, n.section(false)) // the app always starts on the map
        n.open(Tab.Messages); assertEquals(Section.Winlink, n.section(false))
        n.open(Section.Aprs); n.open(Section.Radio); n.open(Tab.Messages)
        assertEquals(Section.Aprs, n.section(false)); assertEquals(listOf(Section.Aprs), kept)
    }

    @Test fun packetOpensOnTopAndIsNeverReopenedByItself() {
        val kept = mutableListOf<Section>()
        val n = NavState(Section.Packet) { kept += it }
        n.open(Tab.Messages); assertEquals(Section.Aprs, n.section(false)); assertFalse(n.packet)
        n.open(Section.Packet); assertTrue(n.packet); assertEquals(Section.Aprs, n.section(false)); assertTrue(kept.isEmpty())
    }

    @Test fun packetHidesWithTheRt950() {
        assertEquals(listOf(Section.Aprs, Section.Winlink, Section.Packet, Section.Js8), sectionsOf(Tab.Messages, rt950 = false))
        assertEquals(listOf(Section.Aprs, Section.Winlink, Section.Js8), sectionsOf(Tab.Messages, rt950 = true))
        val n = NavState(Section.Js8); n.open(Tab.Messages)
        assertEquals(Section.Js8, n.section(true)); assertEquals(Section.Js8, n.section(false)) // works with any radio
    }

    @Test fun tappingMapLeavesATripAndAnyTabLeavesSettings() {
        val n = NavState()
        n.open(Section.Trip); n.open(Tab.Radio); n.open(Tab.Map); assertEquals(Section.Trip, n.section(false))
        n.settings = true; n.open(Tab.Map); assertFalse(n.settings); assertEquals(Section.Trip, n.section(false))
        n.open(Tab.Map); assertEquals(Section.Map, n.section(false))
    }

    @Test fun turningThePhoneKeepsEverything() {
        val n = NavState(); n.open(Section.Trip); n.open(Section.Winlink); n.open(Section.Contacts); n.settings = true
        val s = NavState.saver {}
        val back = s.restore(with(s) { SaverScope { true }.save(n) }!!)!!
        assertTrue(back.settings); assertEquals(Section.Contacts, back.section(false))
        back.open(Tab.Messages); assertEquals(Section.Winlink, back.section(false)); back.open(Tab.Map); assertEquals(Section.Trip, back.section(false))
    }
}
