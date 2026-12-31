package com.eastmanlabs.hamcompanion.bands

import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.eastmanlabs.hamcompanion.bands.OpClass.*
import com.eastmanlabs.hamcompanion.bands.Use.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Against 47 CFR 97.301, 97.305 and 97.307 as amended in January 2026. */
@RunWith(RobolectricTestRunner::class)
class BandGuideTest {
    @get:Rule val rule = createComposeRule()
    private fun band(n: String) = HAM_BANDS.first { it.name == n }
    private fun text(n: String, c: OpClass) = pieces(band(n), c).filter { it.uses.isNotEmpty() }.joinToString("; ") { "${edge(it.from)}-${edge(it.to)} ${usesText(it.uses)}" }

    @Test fun twentyMeters() {
        assertEquals("", text("20 m", Technician))
        assertEquals("14.025-14.15 CW, data; 14.225-14.35 CW, voice, image", text("20 m", General))
        assertEquals("14.025-14.15 CW, data; 14.175-14.35 CW, voice, image", text("20 m", Advanced))
        assertEquals("14.0-14.15 CW, data; 14.15-14.35 CW, voice, image", text("20 m", Extra))
    }

    @Test fun eightyFortyAndFifteen() {
        assertEquals("3.525-3.6 CW, data; 3.8-4.0 CW, voice, image", text("80 m", General)); assertEquals("3.5-3.6 CW, data; 3.6-4.0 CW, voice, image", text("80 m", Extra))
        assertEquals("7.025-7.125 CW, data; 7.175-7.3 CW, voice, image", text("40 m", General)); assertEquals("7.025-7.125 CW, data; 7.125-7.3 CW, voice, image", text("40 m", Advanced))
        assertEquals("21.025-21.2 CW, data; 21.275-21.45 CW, voice, image", text("15 m", General))
        assertEquals("3.525-3.6 CW", text("80 m", Technician)); assertEquals("7.025-7.125 CW", text("40 m", Technician)); assertEquals("21.025-21.2 CW", text("15 m", Technician))
    }

    @Test fun technicianOnTenAndUp() {
        assertEquals("28.0-28.3 CW, data; 28.3-28.5 CW, voice", text("10 m", Technician)); assertEquals("28.0-28.3 CW, data; 28.3-29.7 CW, voice, image", text("10 m", General))
        for (c in OpClass.entries) {
            assertEquals("50.0-50.1 CW; 50.1-54.0 CW, data, voice, image", text("6 m", c)); assertEquals("144.0-144.1 CW; 144.1-148.0 CW, data, voice, image", text("2 m", c))
            assertEquals("219.0-220.0 data; 222.0-225.0 CW, data, voice, image", text("1.25 m", c)); assertEquals("420.0-450.0 CW, data, voice, image", text("70 cm", c))
        }
        assertEquals("200 W at most.", powerNote(band("40 m"), Technician)); assertNull(powerNote(band("2 m"), Technician)); assertNull(powerNote(band("20 m"), Technician)); assertNull(powerNote(band("40 m"), General))
    }

    @Test fun sixtyMeterChannels() {
        assertEquals("", text("60 m", Technician))
        assertEquals("5.3305-5.3335 CW, data, voice; 5.3465-5.3495 CW, data, voice; 5.3515-5.3665 CW, data, voice; 5.3715-5.3745 CW, data, voice; 5.4035-5.4065 CW, data, voice", text("60 m", General))
        assertTrue("the dial for a channel", Voice in allowed(5.3305, General)); assertTrue("between channels", allowed(5.34, Extra).isEmpty())
    }

    @Test fun moreLicenseNeverAllowsLess() {
        for (b in HAM_BANDS) { var f = b.from; while (f < b.to) { OpClass.entries.zipWithNext { x, y -> assertTrue("$f $x $y", allowed(f, y).containsAll(allowed(f, x))) }; f += (b.to - b.from) / 211 } }
    }

    @Test fun lines() {
        assertEquals("20 m · General: CW, data", bandLine(14.074, General)); assertEquals("20 m · outside General. Needs Extra", bandLine(14.01, General))
        assertEquals("20 m · outside Technician. Needs General or higher", bandLine(14.074, Technician)); assertNull(bandLine(162.55, Extra))
        assertEquals("60 m · not a frequency hams may use", bandLine(5.34, General))
        assertNull(channelLimit(146.52, Technician)); assertNull("GMRS isn't a ham channel", channelLimit(462.5625, Technician)); assertNotNull(channelLimit(144.05, Technician)); assertNotNull(channelLimit(28.6, Technician)); assertNull(channelLimit(29.6, General))
    }

    @Test fun classFromTheCallsignUntilPicked() {
        val p = LicensePrefs(ApplicationProvider.getApplicationContext<Context>())
        assertNull(p.current); p.found("G"); assertEquals(General, p.current); p.found("P"); assertEquals(Technician, p.current); p.found(null); assertNull(p.current)
        p.pick(Extra); p.found("T"); assertEquals(Extra, p.current)
    }

    @Test fun page() {
        val p = LicensePrefs(ApplicationProvider.getApplicationContext<Context>()).apply { found("G") }
        rule.setContent { BandGuidePage(p) }
        rule.onNodeWithText("From the FCC list, for your callsign.").assertExists(); rule.onNodeWithText("14.225 – 14.35 MHz").assertExists()
        rule.onNodeWithText("Check a frequency, MHz").performTextInput("14.010"); rule.onNodeWithText("20 m · outside General. Needs Extra").assertExists()
        rule.onNodeWithText("20 m").assertExists(); rule.onNodeWithText("40 m").assertDoesNotExist()
        rule.onNodeWithText("Technician").performClick(); rule.onNodeWithText("Not with a Technician license.").assertExists()
        rule.onNodeWithText("Extra").performClick(); rule.onNodeWithText("20 m · Extra: CW, data").assertExists(); assertEquals(Extra, p.current)
        rule.onNodeWithContentDescription("Clear and show all bands").performClick(); rule.onNodeWithText("40 m").assertExists(); assertFalse(allowed(14.01, Extra).isEmpty())
    }
}
