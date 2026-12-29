package com.eastmanlabs.hamcompanion.radio.ferrite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Js8Test {
    @Test fun readsJs8RowsAndIgnoresFt8Title() {
        val js8 = parseJs8Ui(JS8_UI)
        assertTrue(js8.onJs8)
        assertTrue(js8.hiram)
        assertEquals("idle", js8.stage)
        assertEquals(4200, js8.slotMs)
        assertEquals(Js8Heard(0, -8, 1480, "N0CALL HELLO"), js8.heard.single())
        assertEquals(14_078_000L, js8.dialHz)
        assertTrue(js8.utcReady)
        assertEquals("gps", js8.clock)
        assertEquals("20m", js8BandFor(js8.dialHz)?.name)
        assertEquals("20m · 14.078 MHz", js8BandLabel(js8.dialHz))
        assertEquals("40m · 7.078 MHz", js8BandLabel(7_078_000))
        assertEquals("2m · 144.178 MHz", js8BandLabel(144_178_000))
        assertEquals("Band not reported", js8BandLabel(0))

        val ft8 = parseJs8Ui("screen rad950.operate \"FT8\" title=\"FT8\"\nft8 on=1 stage=cq hz=1500 rows=0 slot_ms=10 tries=0 par=0 auto=0\n")
        assertFalse(ft8.onJs8)
        assertTrue(ft8.hiram)

        val hub = parseJs8Ui(HUB_UI)
        assertFalse(hub.onJs8)
        assertTrue(hub.onHub)
        assertTrue(hub.hiram)

        val home = parseJs8Ui("screen home \"Home\" title=\"Home\"\n")
        assertFalse(home.hiram)
    }

    @Test fun freeTextKeepsTheRadioCharset() {
        assertEquals("HELLO N0CALL", js8Text("hello n0call!"))
        assertEquals("A+B-C.D/E?", js8Text("a+b-c.d/e?"))
        assertEquals("1234567890123", js8Text("123456789012345"))
        assertEquals("", js8Text("!!!"))
    }

    @Test fun longerDraftSplitsOnSpaces() {
        assertEquals(listOf("HELLO THERE", "FRIEND"), js8Chunks("hello there friend"))
        assertEquals(listOf("ABCDEFGHIJKLM", "NOPQRSTUVWXYZ"), js8Chunks("abcdefghijklmnopqrstuvwxyz"))
        assertEquals(36, js8Draft("x".repeat(40)).length)
    }
}
