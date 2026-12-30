package com.eastmanlabs.hamcompanion.map

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.eastmanlabs.hamcompanion.station.StationKind
import com.eastmanlabs.hamcompanion.ui.theme.HamColors
import com.eastmanlabs.hamcompanion.ui.theme.ICON_CHOICES
import com.eastmanlabs.hamcompanion.ui.theme.MUTED_ICONS
import com.eastmanlabs.hamcompanion.ui.theme.PALETTES
import com.eastmanlabs.hamcompanion.ui.theme.kindColor
import com.eastmanlabs.hamcompanion.ui.theme.kindTextColor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.pow
import kotlin.math.sqrt

/** Icon colours are checked for every theme and pack, on the lightest thing the dark base map draws: its major roads. */
class IconColorsTest {
    private val road = Color(0xFF2A2A2A)
    private val moving get() = HamColors.movingIcons.run { mapOf("aircraft" to aircraft, "ship" to ship, "balloon" to balloon, "drone" to drone) }

    @After fun reset() { HamColors.palette = PALETTES.first(); HamColors.iconPack = null }

    private fun everyChoice(check: (String) -> Unit) = PALETTES.forEach { p -> (listOf(null) + ICON_CHOICES).forEach { HamColors.palette = p; HamColors.iconPack = it; check("${p.name}/${it?.name}") } }
    private fun atLeast(min: Double, what: String, a: Color, b: Color) {
        val (hi, lo) = listOf(a.luminance(), b.luminance()).sortedDescending(); val r = (hi + 0.05) / (lo + 0.05)
        assertTrue("$what: $r", r >= min)
    }

    @Test fun badgesStandOutAndGlyphsRead() = everyChoice { at ->
        StationKind.entries.forEach { k ->
            atLeast(3.0, "$at $k on the map", kindColor(k), road); atLeast(4.5, "$at $k glyph", onBadge(kindColor(k)), kindColor(k))
            atLeast(3.0, "$at $k as text", kindTextColor(k), HamColors.Panel)
        }
    }

    @Test fun movingIconsStandOut() = everyChoice { at ->
        // The darker half of the shape must stand out too.
        moving.forEach { (name, c) -> atLeast(3.0, "$at $name", shade(c), road) }
        atLeast(3.0, "$at emergency", HamColors.onMap.red, road)
    }

    /** How far apart two colours look (OKLab), for normal sight or through a colour-blindness [m]atrix (Machado 2009). */
    private fun apart(a: Color, b: Color, m: List<Double>): Double {
        fun lab(c: Color): List<Double> {
            val l = listOf(c.red, c.green, c.blue).map { v -> if (v <= 0.04045f) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4) }
            val (r, g, bl) = List(3) { i -> (0..2).sumOf { m[3 * i + it] * l[it] }.coerceAtLeast(0.0) }
            val x = cbrt(.4122214708 * r + .5363325363 * g + .0514459929 * bl); val y = cbrt(.2119034982 * r + .6806995451 * g + .1073969566 * bl); val z = cbrt(.0883024619 * r + .2817188376 * g + .6299787005 * bl)
            return listOf(.2104542553 * x + .793617785 * y - .0040720468 * z, 1.9779984951 * x - 2.428592205 * y + .4505937099 * z, .0259040371 * x + .7827717662 * y - .808675766 * z)
        }
        return sqrt(lab(a).zip(lab(b)).sumOf { (p, q) -> (p - q) * (p - q) })
    }

    @Test fun mutedSetsStayQuietAndTellKindsApart() = MUTED_ICONS.forEach { (name, set) ->
        val s = set.stations
        listOf(s.repeater, s.gmrs, s.dmr, s.winlink, s.packet, s.aprs, s.airport, set.aircraft, set.ship, set.balloon, set.drone).forEach { c ->
            val (lo, hi) = listOf(c.red, c.green, c.blue).sorted().let { it.first() to it.last() }; assertTrue("$name $c", hi - lo < 0.36f)
        }
        listOf(s.repeater to s.gmrs, s.repeater to s.dmr, s.gmrs to s.dmr, s.winlink to s.packet).forEach { (a, b) -> assertTrue("$name $a $b", apart(a, b, listOf(1.0, .0, .0, .0, 1.0, .0, .0, .0, 1.0)) >= 0.05) }
        HamColors.iconPack = s; assertEquals(set.drone, HamColors.movingIcons.drone)
        HamColors.palette = PALETTES.single { it.name == "Night vision" }; assertEquals(HamColors.themeIcons.drone, HamColors.movingIcons.drone); HamColors.palette = PALETTES.first()
    }

    @Test fun kindsThatShareAShapeDifferForColourBlindEyes() {
        val sight = mapOf("normal" to listOf(1.0, .0, .0, .0, 1.0, .0, .0, .0, 1.0),
            "protanopia" to listOf(.152286, 1.052583, -.204868, .114503, .786281, .099216, -.003882, -.048116, 1.051998),
            "deuteranopia" to listOf(.367322, .860646, -.227968, .280085, .672501, .047413, -.011820, .042940, .968881),
            "tritanopia" to listOf(1.255528, -.076749, -.178779, -.078411, .930809, .147602, .004733, .691367, .303900))
        PALETTES.forEach { p ->
            HamColors.palette = p
            val pairs = listOf(StationKind.Repeater to StationKind.Gmrs, StationKind.Repeater to StationKind.Dmr, StationKind.Gmrs to StationKind.Dmr, StationKind.WinlinkGateway to StationKind.PacketBbs)
                .map { (a, b) -> "$a/$b" to (kindColor(a) to kindColor(b)) } + ("drone/emergency" to (HamColors.movingIcons.drone to HamColors.onMap.red))
            // One-hue themes have less room, and rely more on the glyphs and the emergency's ring.
            sight.forEach { (name, m) -> pairs.forEach { (what, c) -> val d = apart(c.first, c.second, m); assertTrue("${p.name} $what $name: $d", d >= if (HamColors.fixedIcons) 0.06 else 0.14) } }
        }
    }

    @Test fun nightThemesKeepToOneHue() {
        HamColors.palette = PALETTES.single { it.name == "Night vision" }
        moving.forEach { (n, c) -> assertTrue(n, c.red > 0.6f && c.green < 0.7f && abs(c.green - c.blue) < 0.1f) }
        HamColors.palette = PALETTES.single { it.name == "NVIS Green" }
        (moving.values + StationKind.entries.map { kindColor(it) }).forEach { assertTrue("$it", it.green > it.blue && it.green > it.red) }
    }
}
