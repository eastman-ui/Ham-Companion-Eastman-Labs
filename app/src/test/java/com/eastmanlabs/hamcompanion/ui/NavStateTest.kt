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
        assertEquals(Section.Map, n.section) // the app always starts on the map
        n.open(Tab.Messages); assertEquals(Section.Winlink, n.section)
        n.open(Section.Aprs); n.open(Section.Radio); n.open(Tab.Messages)
        assertEquals(Section.Aprs, n.section); assertEquals(listOf(Section.Aprs), kept)
    }

    @Test fun packetOpensOnTopAndIsNeverReopenedByItself() {
        val kept = mutableListOf<Section>()
        val n = NavState(Section.Packet) { kept += it }
        n.open(Tab.Messages); assertEquals(Section.Aprs, n.section); assertFalse(n.packet)
        n.open(Section.Packet); assertTrue(n.packet); assertEquals(Section.Aprs, n.section); assertTrue(kept.isEmpty())
    }

    @Test fun messagesHasItsFourSections() {
        assertEquals(listOf(Section.Aprs, Section.Winlink, Section.Packet, Section.Js8), sectionsOf(Tab.Messages))
    }

    @Test fun tappingMapLeavesATripAndAnyTabLeavesSettings() {
        val n = NavState()
        n.open(Section.Trip); n.open(Tab.Radio); n.open(Tab.Map); assertEquals(Section.Trip, n.section)
        n.settings = true; n.open(Tab.Map); assertFalse(n.settings); assertEquals(Section.Trip, n.section)
        n.open(Tab.Map); assertEquals(Section.Map, n.section)
    }

    @Test fun turningThePhoneKeepsEverything() {
        val n = NavState(); n.open(Section.Trip); n.open(Section.Winlink); n.open(Section.Contacts); n.settings = true
        val s = NavState.saver {}
        val back = s.restore(with(s) { SaverScope { true }.save(n) }!!)!!
        assertTrue(back.settings); assertEquals(Section.Contacts, back.section)
        back.open(Tab.Messages); assertEquals(Section.Winlink, back.section); back.open(Tab.Map); assertEquals(Section.Trip, back.section)
    }
}
