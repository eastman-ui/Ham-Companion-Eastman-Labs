package com.eastmanlabs.hamcompanion.ui.theme

import android.content.Context
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.eastmanlabs.hamcompanion.station.StationKind

/** One terrain-inspired colour scheme. Status colours (amber/green/blue/red) are tuned per scheme so they stay readable. */
data class Palette(
    val name: String, val light: Boolean,
    val background: Color, val panel: Color, val raised: Color, val border: Color,
    val text: Color, val secondary: Color,
    val amber: Color, val amberTint: Color, val red: Color, val green: Color, val blue: Color, val purple: Color,
    /** Contour-line colour for the topo background. */
    val topo: Color = Color(0xFF8A7550),
    /** Set by themes that fix the accent (night vision, NVIS, Sunlight); null = the user's Accent choice. */
    val accent: Color? = null,
    /** Text on accent-filled buttons; null = white on light themes, the background on dark ones. */
    val onAccent: Color? = null,
)

private fun c(hex: Long) = Color(0xFF000000 or hex)

val PALETTES = listOf(
    Palette("Night", false, c(0x1C1B18), c(0x24231F), c(0x2F2D28), c(0x3A3730), c(0xE6EDF3), c(0x8B949E),
        c(0xF2A33A), c(0x33281A), c(0xF85149), c(0x3FB950), c(0x58A6FF), c(0xA371F7), topo = c(0x8A7550)),
    Palette("Forest", false, c(0x0C120E), c(0x141D17), c(0x1C2A20), c(0x2A3A2E), c(0xE3EDE4), c(0x8FA394),
        c(0xE8A93E), c(0x30291A), c(0xF0614F), c(0x5CCB6E), c(0x6FB4F0), c(0xB08AE8), topo = c(0x6F8A5A)),
    Palette("Desert", false, c(0x15110C), c(0x1F1912), c(0x2A2219), c(0x3B3024), c(0xF0E6D8), c(0xA8977F),
        c(0xF0A848), c(0x3A2B18), c(0xF46A55), c(0x7CC46A), c(0x6AB0E8), c(0xB792E0), topo = c(0x9A7A4E)),
    Palette("Ocean", false, c(0x0A1018), c(0x111B26), c(0x182636), c(0x24364A), c(0xE2ECF5), c(0x8A9DB0),
        c(0xF2A33A), c(0x2E281C), c(0xF8695C), c(0x4CC38A), c(0x5FB2FF), c(0xA98AF5), topo = c(0x5A7890)),
    Palette("Alpine", true, c(0xF4F6F8), c(0xFFFFFF), c(0xE3EAF1), c(0xCBD5DF), c(0x15202B), c(0x5B6B7B),
        c(0xA65F00), c(0xFFF1DC), c(0xC0281F), c(0x1F7A35), c(0x1A63B8), c(0x6B3FC4), topo = c(0xB8A585)),
    // Deep reds only, to keep night vision in the field.
    Palette("Night vision", false, c(0x0A0000), c(0x160404), c(0x220707), c(0x3A0E0C), c(0xFF6A55), c(0xB0473C),
        c(0xFF7A72), c(0x2A0A08), c(0xFF3B30), c(0xFF9A94), c(0xFFA8A2), c(0xD9605A), topo = c(0x7A1A12), accent = c(0xFF7A72)),
    // Tactical: hex values approximate gear colours (Ranger Green ~AMS 595a 34076 #605B50, Coyote Brown ~#81613C).
    Palette("Ranger", false, c(0x161612), c(0x1E1E19), c(0x2A2A23), c(0x46443A), c(0xE8E4D6), c(0xA39E90),
        c(0xD2A35C), c(0x33291A), c(0xE5634F), c(0x8DB36A), c(0x7FA9C9), c(0xB397D6), topo = c(0x605B50)),
    Palette("Coyote", false, c(0x17120D), c(0x211A13), c(0x2E241A), c(0x4E3E2C), c(0xF1E5D1), c(0xB5A286),
        c(0xC9A066), c(0x3A2C1B), c(0xEE6A52), c(0x9DB36B), c(0x78AEDB), c(0xBE98D9), topo = c(0x81613C)),
    Palette("Wolf Grey", false, c(0x16181B), c(0x1E2125), c(0x292D33), c(0x464C54), c(0xE9ECEF), c(0x9FA7B0),
        c(0xF29B42), c(0x35281B), c(0xF2604F), c(0x5FC27A), c(0x69AEEF), c(0xAE8CF0), topo = c(0x5F666E)),
    // Blue-green only, like NVIS cockpit lighting. Colour only: real NVG compatibility needs a filtered display.
    Palette("NVIS Green", false, c(0x000A06), c(0x02140D), c(0x062418), c(0x0E4430), c(0x7CFFB2), c(0x46B07E),
        c(0x9CFFC8), c(0x06261A), c(0xD6FFE8), c(0x52E09A), c(0x6FE3D0), c(0x9FE8C4), topo = c(0x0F4A31), accent = c(0x6FFFB0)),
    // Direct sunlight: black on white, yellow accent with black text.
    Palette("Sunlight", true, c(0xFFFFFF), c(0xFFFFFF), c(0xEDEDED), c(0x4A4A4A), c(0x000000), c(0x303030),
        c(0x8A5A00), c(0xFFF2B3), c(0xB00000), c(0x006B1F), c(0x0047B3), c(0x5B2AA8), topo = c(0xC4C4C4),
        accent = c(0xFFD000), onAccent = c(0x000000)),
)

val ACCENTS = listOf(
    "Amber" to c(0xF2A33A), "Green" to c(0x3FB950), "Blue" to c(0x58A6FF), "Red" to c(0xF85149), "Purple" to c(0xA371F7),
)

/** Map/list colours per station type. APRS digis, iGates and heard stations share one colour. */
data class IconPack(val name: String, val repeater: Color, val winlink: Color, val aprs: Color, val gmrs: Color, val airport: Color = Color(0xFF4FC3F7), val dmr: Color = Color(0xFFB388FF))

val ICON_PACKS = listOf(
    IconPack("Classic", c(0xF2A33A), c(0xA371F7), c(0x3FB950), c(0x8B949E)),
    IconPack("High contrast", c(0xFFD60A), c(0xFF4FD8), c(0x00E5FF), c(0xF0F0F0)),
    IconPack("Topo", c(0xC8642D), c(0x9B5DB0), c(0x8FA84A), c(0xC9B48A)),
    IconPack("Colour-blind safe", c(0xE69F00), c(0xCC79A7), c(0x56B4E9), c(0xF0E442)), // Okabe-Ito
)
private val NIGHT_VISION_ICONS = IconPack("Night vision", c(0xFF7A72), c(0xFF3B30), c(0xFFA8A2), c(0xC0504A), c(0xE06058), c(0xFF8A80))
private val NVIS_ICONS = IconPack("NVIS Green", c(0x9CFFC8), c(0x52E09A), c(0x6FE3D0), c(0x46B07E), c(0xC8FFE0), c(0x3FD08A))

/** Colour for a station type under the chosen icon pack; night vision always uses reds. */
fun kindColor(kind: StationKind): Color {
    val p = when (HamColors.palette.name) { "Night vision" -> NIGHT_VISION_ICONS; "NVIS Green" -> NVIS_ICONS; else -> HamColors.iconPack }
    return when (kind) {
        StationKind.Repeater -> p.repeater
        StationKind.WinlinkGateway -> p.winlink
        StationKind.AprsDigi, StationKind.AprsIgate, StationKind.AprsHeard -> p.aprs
        StationKind.Gmrs -> p.gmrs
        StationKind.Airport -> p.airport
        StationKind.Dmr -> p.dmr
        StationKind.PacketBbs -> p.winlink // mail, like Winlink
    }
}

object HamColors {
    var iconPack by mutableStateOf(ICON_PACKS.first())
    var palette by mutableStateOf(PALETTES.first())
    var accentChoice by mutableStateOf(ACCENTS.first().second)
    /** Faint topo contour lines behind screens. */
    var contours by mutableStateOf(true)

    /** Colours for what we draw on the map itself: the map is dark in every theme, so the light themes borrow Night's. */
    val onMap get() = if (palette.light) PALETTES.first() else palette

    val Background get() = palette.background
    val Panel get() = palette.panel
    val Raised get() = palette.raised // selected chip / nav pill
    val Border get() = palette.border
    val Text get() = palette.text
    val Secondary get() = palette.secondary
    val Amber get() = palette.amber
    val AmberTint get() = palette.amberTint // background of alert cards
    val Red get() = palette.red
    val Purple get() = palette.purple
    val Green get() = palette.green
    val Blue get() = palette.blue
    /** Buttons, chips, sliders and header actions. Night vision, NVIS and Sunlight fix their own. */
    val Accent get() = palette.accent ?: accentChoice
    /** Accent used for words: bright accents are too pale to read on light themes. */
    val AccentText get() = if (palette.light) palette.text else Accent
    val OnAccent get() = palette.onAccent ?: if (palette.light) Color.White else palette.background
}

/** Saves and restores the Appearance choices. */
class ThemePrefs(ctx: Context) {
    private val p = ctx.getSharedPreferences("theme", Context.MODE_PRIVATE)
    fun load() {
        HamColors.palette = PALETTES.firstOrNull { it.name == p.getString("palette", null) } ?: PALETTES.first()
        HamColors.accentChoice = ACCENTS.firstOrNull { it.first == p.getString("accent", null) }?.second ?: ACCENTS.first().second
        HamColors.contours = p.getBoolean("contours", true)
        HamColors.iconPack = ICON_PACKS.firstOrNull { it.name == p.getString("icons", null) } ?: ICON_PACKS.first()
    }
    fun saveIcons(pack: String) { p.edit().putString("icons", pack).apply(); load() }
    fun save(palette: String, accent: String, contours: Boolean) {
        p.edit().putString("palette", palette).putString("accent", accent).putBoolean("contours", contours).apply()
        load()
    }
    val accentName: String get() = p.getString("accent", ACCENTS.first().first)!!
}

private val shapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp), large = RoundedCornerShape(18.dp),
)

@Composable
fun HamTheme(content: @Composable () -> Unit) {
    val p = HamColors.palette
    val accent = HamColors.Accent
    val onAccent = HamColors.OnAccent
    val scheme = if (p.light) lightColorScheme(
        primary = accent, onPrimary = onAccent, secondary = p.blue, background = p.background, onBackground = p.text,
        surface = p.panel, onSurface = p.text, surfaceVariant = p.panel, onSurfaceVariant = p.secondary,
        surfaceContainer = p.panel, surfaceContainerHigh = p.panel, surfaceContainerLow = p.panel,
        secondaryContainer = p.raised, onSecondaryContainer = p.text, outline = p.border, outlineVariant = p.border, error = p.red,
    ) else darkColorScheme(
        primary = accent, onPrimary = onAccent, secondary = p.blue, background = p.background, onBackground = p.text,
        surface = p.panel, onSurface = p.text, surfaceVariant = p.panel, onSurfaceVariant = p.secondary,
        surfaceContainer = p.panel, surfaceContainerHigh = p.panel, surfaceContainerLow = p.panel,
        secondaryContainer = p.raised, onSecondaryContainer = p.text, outline = p.border, outlineVariant = p.border, error = p.red,
    )
    // Material spaces every button 48 dp apart; 40 keeps them easy to hit and fits more on screen.
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalMinimumInteractiveComponentSize provides 40.dp) {
        MaterialTheme(colorScheme = scheme, shapes = shapes, content = content)
    }
}
