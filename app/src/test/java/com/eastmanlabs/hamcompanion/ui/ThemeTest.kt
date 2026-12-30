package com.eastmanlabs.hamcompanion.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.test.core.app.ApplicationProvider
import com.eastmanlabs.hamcompanion.ui.theme.ACCENTS
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import com.eastmanlabs.hamcompanion.ui.theme.ICON_CHOICES
import com.eastmanlabs.hamcompanion.ui.theme.THEME_ICONS
import com.eastmanlabs.hamcompanion.ui.theme.kindColor
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.ui.theme.PALETTES
import com.eastmanlabs.hamcompanion.ui.theme.ThemePrefs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ThemeTest {
    @After fun reset() { HamColors.palette = PALETTES.first(); HamColors.accentChoice = ACCENTS.first().second; HamColors.contours = true; HamColors.iconPack = null }

    private fun contrast(a: Color, b: Color): Double {
        val (hi, lo) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (hi + 0.05) / (lo + 0.05)
    }

    @Test fun defaultIsNightWithAmber() {
        assertEquals("Night", HamColors.palette.name)
        assertEquals(Color(0xFF1C1B18), HamColors.Background) // warm charcoal, like a printed topo sheet
        assertEquals(Color(0xFFF2A33A), HamColors.Amber)
        assertEquals(Color(0xFFF2A33A), HamColors.Accent)
    }

    @Test fun palettesIncludingLightNightVisionAndTactical() {
        assertEquals(listOf("Night", "Eastman Labs", "Forest", "Desert", "Ocean", "Alpine", "Night vision", "Ranger", "Coyote", "Wolf Grey", "NVIS Green", "Sunlight"),
            PALETTES.map { it.name })
        assertTrue(PALETTES.single { it.name == "Sunlight" }.light)
        assertTrue(PALETTES.single { it.name == "Alpine" }.light)
    }

    @Test fun nightVisionAccentIsLightRedNotOrange() {
        HamColors.palette = PALETTES.single { it.name == "Night vision" }
        listOf(HamColors.Accent, HamColors.Amber, HamColors.Green, HamColors.Blue).forEach { c ->
            assertTrue("$c not red", c.red > 0.9f && kotlin.math.abs(c.green - c.blue) < 0.05f && c.green < 0.7f)
        }
        assertTrue(HamColors.Accent.luminance() > HamColors.Red.luminance()) // lighter than the plain red
    }

    @Test fun eastmanLabsUsesTheBrandColors() {
        HamColors.accentChoice = ACCENTS.first { it.first == "Green" }.second
        HamColors.palette = PALETTES.single { it.name == "Eastman Labs" }
        assertEquals(listOf(Color(0xFF0A1730), Color(0xFFF3F0E6), Color(0xFF4FB0FF), Color(0xFFF4A63A), Color(0xFF060E1F)),
            listOf(HamColors.Background, HamColors.Text, HamColors.Blue, HamColors.Accent, HamColors.OnAccent))
        listOf(HamColors.Text, HamColors.Secondary, HamColors.Accent, HamColors.Red, HamColors.Green, HamColors.Blue, HamColors.Purple).forEach {
            assertTrue("$it", contrast(it, HamColors.Raised) >= 4.5) // raised is the lightest surface
        }
    }

    @Test fun nightVisionTopoIsRed() {
        val t = PALETTES.single { it.name == "Night vision" }.topo
        assertTrue(t.red > 0.3f && t.green < 0.15f && t.blue < 0.15f)
    }

    @Test fun everyPaletteIsReadable() = PALETTES.forEach { p ->
        assertTrue("${p.name} text", contrast(p.text, p.background) >= 7.0)
        assertTrue("${p.name} secondary", contrast(p.secondary, p.panel) >= 3.0)
        listOf(p.amber, p.green, p.blue).forEach { assertTrue("${p.name} status colour", contrast(it, p.panel) >= 3.0) }
    }

    @Test fun choicesPersist() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        ThemePrefs(ctx).apply { save("Desert", "Blue", contours = false) }
        ThemePrefs(ctx).load()
        assertEquals("Desert", HamColors.palette.name)
        assertEquals(ACCENTS.first { it.first == "Blue" }.second, HamColors.accentChoice)
        assertEquals(false, HamColors.contours)
    }
    @Test fun iconPacksCoverEveryKindWithDistinctColours() {
        assertEquals(listOf("Muted", "Grey", "White", "Olive", "Tan", "Slate", "Classic", "High contrast", "Topo", "Colour-blind safe"), ICON_CHOICES.map { it.name })
        assertEquals(Color(0xFFF2A33A), ICON_CHOICES.single { it.name == "Classic" }.repeater) // Classic keeps today's amber repeaters
        ICON_CHOICES.forEach { p ->
            val groups = listOf(StationKind.Repeater, StationKind.WinlinkGateway, StationKind.AprsHeard, StationKind.Gmrs)
            HamColors.iconPack = p
            assertEquals(p.name, 4, groups.map { kindColor(it) }.toSet().size)
            assertEquals(kindColor(StationKind.AprsHeard), kindColor(StationKind.AprsDigi))
            groups.forEach { assertTrue("${p.name} $it on map", contrast(kindColor(it), Color(0xFF1C1B18)) >= 3.0) }
        }
    }

    @Test fun nightVisionIconsAreRed() {
        HamColors.iconPack = ICON_CHOICES.single { it.name == "High contrast" }
        HamColors.palette = PALETTES.single { it.name == "Night vision" }
        StationKind.entries.forEach { val c = kindColor(it); assertTrue("$it", c.red > 0.6f && c.green < 0.7f && kotlin.math.abs(c.green - c.blue) < 0.1f) }
    }

    @Test fun iconPackPersists() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        ThemePrefs(ctx).saveIcons("Topo")
        HamColors.iconPack = null
        ThemePrefs(ctx).load()
        assertEquals("Topo", HamColors.iconPack?.name)
        ThemePrefs(ctx).saveIcons("Classic") // picked on purpose: stays, though it was once the default
        assertEquals(Color(0xFFF2A33A), kindColor(StationKind.Repeater)); assertEquals("Classic", HamColors.iconPack?.name)
        ThemePrefs(ctx).saveIcons(null)
        assertEquals(null, HamColors.iconPack)
    }

    @Test fun iconsMatchTheThemeUntilAPackIsPicked() {
        ThemePrefs(ApplicationProvider.getApplicationContext()).load()
        assertEquals(null, HamColors.iconPack)
        PALETTES.forEach { p -> HamColors.palette = p; StationKind.entries.forEach { assertEquals(kindColor(it, THEME_ICONS.getValue(p.name).stations), kindColor(it)) } }
        assertEquals(PALETTES.size, PALETTES.map { THEME_ICONS.getValue(it.name).stations.copy(name = "") }.toSet().size)
    }
}
