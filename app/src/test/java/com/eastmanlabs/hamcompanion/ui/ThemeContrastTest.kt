package com.eastmanlabs.hamcompanion.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.eastmanlabs.hamcompanion.ui.theme.ACCENTS
import com.eastmanlabs.hamcompanion.ui.theme.PALETTES
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeContrastTest {
    private fun ratio(a: Color, b: Color): Double {
        val (hi, lo) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (hi + 0.05) / (lo + 0.05)
    }

    // Solid buttons: text on the raised fill must read (WCAG AA, 4.5:1) in every theme.
    @Test fun buttonTextReadsInEveryTheme() = PALETTES.forEach { p ->
        assertTrue("${p.name}: ${ratio(p.text, p.raised)}", ratio(p.text, p.raised) >= 4.5)
    }

    // Accent-filled buttons: text on the accent must read where the theme fixes its accent.
    @Test fun fixedAccentButtonsRead() = PALETTES.filter { it.accent != null }.forEach { p ->
        val on = p.onAccent ?: if (p.light) Color.White else p.background
        assertTrue("${p.name}: ${ratio(on, p.accent!!)}", ratio(on, p.accent!!) >= 4.5)
    }

    @Test fun newTacticalThemesExist() {
        val names = PALETTES.map { it.name }
        listOf("Ranger", "Coyote", "Wolf Grey", "NVIS Green", "Sunlight").forEach { assertTrue(it, it in names) }
        assertTrue(ACCENTS.isNotEmpty())
    }
}
