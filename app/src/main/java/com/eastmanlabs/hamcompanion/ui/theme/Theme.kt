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
import androidx.compose.ui.graphics.lerp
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
    /** Set by themes that fix the accent (night vision, NVIS, Sunlight, Eastman Labs); null = the user's Accent choice. */
    val accent: Color? = null,
    /** Text on accent-filled buttons; null = white on light themes, the background on dark ones. */
    val onAccent: Color? = null,
)

private fun c(hex: Long) = Color(0xFF000000 or hex)

val PALETTES = listOf(
    Palette("Night", false, c(0x1C1B18), c(0x24231F), c(0x2F2D28), c(0x3A3730), c(0xE6EDF3), c(0x8B949E),
        c(0xF2A33A), c(0x33281A), c(0xF85149), c(0x3FB950), c(0x58A6FF), c(0xA371F7), topo = c(0x8A7550)),
    // The website's navy, cream, compass blue and amber button (eastman-labs css/site.css); raised is the app icon's background.
    Palette("Eastman Labs", false, c(0x0A1730), c(0x0D1D3B), c(0x122951), c(0x2E4363), c(0xF3F0E6), c(0xC3CBD9),
        c(0xF4A63A), c(0x2E281C), c(0xF8695C), c(0x4CC38A), c(0x4FB0FF), c(0xA98AF5), topo = c(0x145795), accent = c(0xF4A63A), onAccent = c(0x060E1F)),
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
data class IconPack(val name: String, val repeater: Color, val winlink: Color, val aprs: Color, val gmrs: Color, val airport: Color = Color(0xFF4FC3F7), val dmr: Color = Color(0xFFB388FF), val packet: Color = winlink)

val ICON_PACKS = listOf(
    IconPack("Classic", c(0xF2A33A), c(0xA371F7), c(0x3FB950), c(0x8B949E)),
    IconPack("High contrast", c(0xFFD60A), c(0xFF4FD8), c(0x00E5FF), c(0xF0F0F0)),
    IconPack("Topo", c(0xC8642D), c(0x9B5DB0), c(0x8FA84A), c(0xC9B48A)),
    IconPack("Colour-blind safe", c(0xE69F00), c(0xCC79A7), c(0x56B4E9), c(0xF0E442)), // Okabe-Ito
)

/** Icon colours that belong with one theme: a pack for the fixed stations, and one colour each for what moves. */
class ThemeIcons(val stations: IconPack, val aircraft: Color, val ship: Color, val balloon: Color, val drone: Color)

private fun icons(theme: String, repeater: Long, gmrs: Long, dmr: Long, winlink: Long, packet: Long, aprs: Long, airport: Long, aircraft: Long, ship: Long, balloon: Long, drone: Long) =
    theme to ThemeIcons(IconPack(theme, c(repeater), c(winlink), c(aprs), c(gmrs), c(airport), c(dmr), c(packet)), c(aircraft), c(ship), c(balloon), c(drone))

/**
 * Hand-picked per theme, for the dark map every theme has. Each kind keeps its family of hue everywhere (repeaters orange, APRS green…).
 * Kinds that share a badge shape also differ in lightness, so they stay apart for colour-blind eyes and in the one-hue themes.
 */
val THEME_ICONS = mapOf(
    //                    repeater  GMRS      DMR       Winlink   packet    APRS      airport   aircraft  ship      balloon   drone
    icons("Night",        0xF2A33A, 0xF3E3B3, 0x7C93FF, 0xD96BC8, 0x8FE3D0, 0x52C462, 0x4DB8F0, 0xF2F6FA, 0x2FD0DC, 0xFF9DB0, 0xE6E04A),
    icons("Eastman Labs", 0xF4A63A, 0xF3F0E6, 0x8493FF, 0xD46FC4, 0x93EBDA, 0x4CC98A, 0x4FB0FF, 0xFFFFFF, 0x2BD4E0, 0xFFA3A8, 0xF0E04E),
    icons("Forest",       0xE0983C, 0xE6DDB0, 0x7F9CE6, 0xC77FB8, 0xA9DEC4, 0x63C05A, 0x62B6D6, 0xE9F2E4, 0x3FC9B8, 0xF0A898, 0xD4DE4E),
    icons("Desert",       0xE58A3C, 0xF2DCA6, 0x8C9AE8, 0xCF6F9E, 0xA5DCCB, 0x8DB84E, 0x58B4CC, 0xFAF0E0, 0x35C4B5, 0xF5AF9A, 0xEBD03F),
    icons("Ocean",        0xFFA64D, 0xF5E6C0, 0x7F8FFF, 0xD676D8, 0x8CF0DC, 0x3FC98A, 0x45AEFF, 0xEAF4FF, 0x22D3EE, 0xFFA0AE, 0xF2E25A),
    icons("Alpine",       0xF59A23, 0xFFE9B8, 0x6F92FF, 0xE065C0, 0x86E8D4, 0x45C25A, 0x38B6FF, 0xFFFFFF, 0x1FD1E0, 0xFF9CB4, 0xF0E53C),
    icons("Night vision", 0xF0685E, 0xFFA8A2, 0xD24C44, 0xD8524A, 0xFFA098, 0xE0605A, 0xF07F78, 0xFFA8A2, 0xF28A82, 0xFF9A94, 0xFF7A72),
    icons("Ranger",       0xD2924A, 0xE3D9B4, 0x8A9FC8, 0xB87FA6, 0xA8CDBB, 0x8DB05A, 0x7FB4C6, 0xEDE9DC, 0x5DBDB2, 0xDDA698, 0xCFCB5A),
    icons("Coyote",       0xD08F48, 0xEFDDB0, 0x869FD6, 0xC27C9C, 0xA9D3BC, 0x9DB24F, 0x6FB3CF, 0xF7ECDA, 0x4FC0B4, 0xE8AC98, 0xDCC94C),
    icons("Wolf Grey",    0xF29B42, 0xDDE1D2, 0x7E9BEA, 0xBE7FD0, 0x9ADBD2, 0x68BE78, 0x5FB0EA, 0xF1F4F7, 0x45C6D8, 0xF0A6B4, 0xDED65C),
    icons("NVIS Green",   0x52E09A, 0xB4F8D2, 0x2A9C6C, 0x2FA574, 0x9CFFC8, 0x6FE3B0, 0x3DBE86, 0xA8F5CC, 0x5CD8A8, 0x9CFFC8, 0x7CFFB2),
    icons("Sunlight",     0xFF9A00, 0xFFF0A8, 0x6A8CFF, 0xFF5CCB, 0x70F5DC, 0x2FD04A, 0x1FB6FF, 0xFFFFFF, 0x00E0F0, 0xFF9AB8, 0xFFEA00),
)

/** Quiet choices for any theme, moving things included. The shapes tell kinds apart, and kinds that share one differ in lightness. */
val MUTED_ICONS = mapOf(
    //              repeater  GMRS      DMR       Winlink   packet    APRS      airport   aircraft  ship      balloon   drone
    icons("Muted",  0xC2A27A, 0xD8D2C0, 0x8C98A8, 0xA08A96, 0xBFCBC2, 0x9AA87A, 0x94AAB4, 0xE4E2DC, 0x9DBDB8, 0xCFB0A4, 0xC9C08A),
    icons("Grey",   0xA8ADB3, 0xD5D8DB, 0x82888F, 0x8E949B, 0xCDD1D5, 0xB5BABF, 0x9BA1A7, 0xE6E8EA, 0xB9BEC3, 0xD0D4D8, 0xC4C8CC),
    icons("White",  0xEDEDEB, 0xFFFFFF, 0xCFCFCD, 0xDADAD8, 0xFAFAF8, 0xF2F2F0, 0xE4E4E2, 0xFFFFFF, 0xEEEEEC, 0xFAFAF8, 0xE6E6E4),
    icons("Olive",  0x9BA36B, 0xD2D6AE, 0x7C8455, 0x868E5C, 0xC5CB98, 0xACB47A, 0x929A66, 0xE2E5CC, 0xB9C08C, 0xCFD4A8, 0xBEC56F),
    icons("Tan",    0xC6A77C, 0xE8D9BC, 0x987D58, 0xA58862, 0xDCC9A4, 0xCDB48C, 0xB39770, 0xF1E8D6, 0xD6C09A, 0xE3CFAE, 0xD0B67E),
    icons("Slate",  0x8FA3B5, 0xD0DAE3, 0x6F8498, 0x7B90A3, 0xC0CDD8, 0x9DB0C0, 0x879BAD, 0xE3EAF0, 0xACBDCB, 0xC8D4DE, 0xBACAD6),
)

/** Every set that can be picked instead of matching the theme. */
val ICON_CHOICES = MUTED_ICONS.values.map { it.stations } + ICON_PACKS

/** Colour for a station type under the chosen [pack], or the theme's own without one. Night vision and NVIS always use their own. */
fun kindColor(kind: StationKind, pack: IconPack? = HamColors.iconPack): Color {
    val p = pack.takeUnless { HamColors.fixedIcons } ?: HamColors.themeIcons.stations
    return when (kind) {
        StationKind.Repeater -> p.repeater
        StationKind.WinlinkGateway -> p.winlink
        StationKind.AprsDigi, StationKind.AprsIgate, StationKind.AprsHeard -> p.aprs
        StationKind.Gmrs -> p.gmrs
        StationKind.Airport -> p.airport
        StationKind.Dmr -> p.dmr
        StationKind.PacketBbs -> p.packet
    }
}

/** [kindColor] for words on a card: icon colours are made for the dark map, so light themes darken them. */
fun kindTextColor(kind: StationKind): Color = kindColor(kind).let { if (HamColors.palette.light) lerp(it, Color.Black, 0.45f) else it }

object HamColors {
    /** The icon colours picked in Settings; null = match the theme. */
    var iconPack by mutableStateOf<IconPack?>(null)
    var palette by mutableStateOf(PALETTES.first())
    var accentChoice by mutableStateOf(ACCENTS.first().second)
    /** Faint topo contour lines behind screens. */
    var contours by mutableStateOf(true)

    /** Colours for what we draw on the map itself: the map is dark in every theme, so the light themes borrow Night's. */
    val onMap get() = if (palette.light) PALETTES.first() else palette

    val themeIcons get() = THEME_ICONS.getValue(palette.name)
    /** Colours for what moves: a muted set brings its own, the others leave them to the theme. */
    val movingIcons get() = iconPack?.takeUnless { fixedIcons }?.let { MUTED_ICONS[it.name] } ?: themeIcons
    /** One-hue themes keep their own icon colours whatever pack is picked, to protect night vision. */
    val fixedIcons get() = palette.name == "Night vision" || palette.name == "NVIS Green"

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
    /** Buttons, chips, sliders and header actions. Night vision, NVIS, Sunlight and Eastman Labs fix their own. */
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
        HamColors.iconPack = ICON_CHOICES.firstOrNull { it.name == p.getString("icons", null) }
    }
    /** Null = match the theme. */
    fun saveIcons(pack: String?) { p.edit().putString("icons", pack).apply(); load() }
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
