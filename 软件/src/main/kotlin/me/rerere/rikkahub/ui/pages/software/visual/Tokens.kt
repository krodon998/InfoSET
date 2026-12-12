package me.rerere.rikkahub.ui.pages.software.visual

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/*
 * Infoset software-mode visual tokens.
 *
 * Values come from Claude R1/R2 `css/tokens.css` (Atlas §16.1–16.3). The same names exist for the
 * day ("life surface", cold white) and night / observation surfaces so a page can sink without
 * switching vocabulary. Everything in this `visual` package is platform-neutral Compose so it can
 * be rendered by the desktop preview harness as well as by the Android app.
 */

@Immutable
data class InfosetPalette(
    val night: Boolean,
    /** Page ground. Day #f3f6fb frost, night #04060c ink. */
    val base: Color,
    /** A sheet lifted 1 step above the ground (reading column, detail panel). */
    val paper: Color,
    /** Opaque sheet that must hide what is behind it (composer, bottom bars). */
    val sheet: Color,
    val ink: Color,
    val ink2: Color,
    val ink3: Color,
    val ink4: Color,
    /** Structural hairlines: line (26%), line2 (55%), faint (10%). */
    val line: Color,
    val line2: Color,
    val lineFaint: Color,
    /** Cobalt by day, azure by night. Also 隐's identity colour. */
    val accent: Color,
    val abyss: Color,
    val ice: Color,
    val silver: Color,
    val steel: Color,
    /** Rare: relation, history, promise, Aire's identity. Never a fill. */
    val gold: Color,
    /** Rare: a genuine human decision. At most one per screen. */
    val signal: Color,
    val glow: Color,
)

val DayPalette = InfosetPalette(
    night = false,
    base = Color(0xFFF3F6FB),
    paper = Color(0xFFF8FAFD),
    sheet = Color(0xFFFBFCFE),
    ink = Color(0xFF0C1430),
    ink2 = Color(0xFF0C1430).copy(alpha = .64f),
    ink3 = Color(0xFF0C1430).copy(alpha = .40f),
    ink4 = Color(0xFF0C1430).copy(alpha = .18f),
    line = Color(0xFF2442D6).copy(alpha = .26f),
    line2 = Color(0xFF2442D6).copy(alpha = .55f),
    lineFaint = Color(0xFF2442D6).copy(alpha = .10f),
    accent = Color(0xFF2442D6),
    abyss = Color(0xFF0A1A44),
    ice = Color(0xFFD6E1F6),
    silver = Color(0xFFC4CBD8),
    steel = Color(0xFF7C8598),
    gold = Color(0xFFB8995A),
    signal = Color(0xFFE5432D),
    glow = Color(0xFFC6D6FF),
)

val NightPalette = InfosetPalette(
    night = true,
    base = Color(0xFF04060C),
    paper = Color(0xFF070B16),
    sheet = Color(0xFF0A0F1E),
    ink = Color(0xFFE4E9F6),
    ink2 = Color(0xFFE4E9F6).copy(alpha = .66f),
    ink3 = Color(0xFFE4E9F6).copy(alpha = .42f),
    ink4 = Color(0xFFE4E9F6).copy(alpha = .18f),
    line = Color(0xFF6F93FF).copy(alpha = .24f),
    line2 = Color(0xFF8FAAFF).copy(alpha = .60f),
    lineFaint = Color(0xFF6F93FF).copy(alpha = .09f),
    accent = Color(0xFF6F93FF),
    abyss = Color(0xFF0A1A44),
    ice = Color(0xFF1B2747),
    silver = Color(0xFF8A93A8),
    steel = Color(0xFF5C6680),
    gold = Color(0xFFC9AB6C),
    signal = Color(0xFFFF6A52),
    glow = Color(0xFF6F93FF),
)

/** Paper used by archive surfaces (mailbox, letters). Warmer and printed, still on the blue skeleton. */
@Immutable
data class ArchivePaper(val ground: Color, val sheet: Color, val ink: Color, val fibre: Color)

fun archivePaper(p: InfosetPalette) = if (p.night) {
    ArchivePaper(Color(0xFF080C18), Color(0xFF0E1426), Color(0xFFDCE2F0), Color(0xFF6F93FF).copy(alpha = .08f))
} else {
    ArchivePaper(Color(0xFFF1F2F6), Color(0xFFFBFAF7), Color(0xFF151B33), Color(0xFF2442D6).copy(alpha = .06f))
}

/**
 * Font roles. 宋体 reads, 黑体 labels, mono measures, script is ceremonial (≤1 per screen),
 * display numerals carry dates and countdowns.
 */
@Immutable
data class InfosetFonts(
    val serif: FontFamily = FontFamily.Serif,
    val sans: FontFamily = FontFamily.SansSerif,
    val mono: FontFamily = FontFamily.Monospace,
    val script: FontFamily = FontFamily.Cursive,
    val display: FontFamily = FontFamily.Serif,
)

@Immutable
class InfosetType(private val f: InfosetFonts, ink: Color, ink2: Color, ink3: Color, accent: Color) {
    val body = TextStyle(fontFamily = f.serif, fontSize = 15.sp, lineHeight = 27.sp, color = ink)
    val bodyLong = TextStyle(fontFamily = f.serif, fontSize = 17.sp, lineHeight = 34.sp, color = ink, letterSpacing = .02.em)
    val bodyDetail = TextStyle(fontFamily = f.serif, fontSize = 17.sp, lineHeight = 33.sp, color = ink, letterSpacing = .02.em)
    val bodySmall = TextStyle(fontFamily = f.serif, fontSize = 13.5.sp, lineHeight = 22.sp, color = ink2)
    val heading = TextStyle(fontFamily = f.serif, fontSize = 34.sp, lineHeight = 42.sp, color = ink, fontWeight = FontWeight.Medium)
    val section = TextStyle(fontFamily = f.serif, fontSize = 23.sp, lineHeight = 30.sp, color = ink, fontWeight = FontWeight.Medium)
    val title = TextStyle(fontFamily = f.sans, fontSize = 15.sp, lineHeight = 21.sp, color = ink, fontWeight = FontWeight.Medium, letterSpacing = .04.em)
    val label = TextStyle(fontFamily = f.sans, fontSize = 12.5.sp, lineHeight = 17.sp, color = ink2, letterSpacing = .06.em)
    val action = TextStyle(fontFamily = f.sans, fontSize = 13.5.sp, lineHeight = 18.sp, color = accent, fontWeight = FontWeight.Medium, letterSpacing = .06.em)
    val mono = TextStyle(fontFamily = f.mono, fontSize = 10.5.sp, lineHeight = 14.sp, color = ink3, letterSpacing = .08.em)
    val micro = TextStyle(fontFamily = f.mono, fontSize = 9.sp, lineHeight = 12.sp, color = ink3, letterSpacing = .1.em)
    val number = TextStyle(fontFamily = f.mono, fontSize = 9.sp, lineHeight = 12.sp, color = accent, letterSpacing = .08.em)
    val display = TextStyle(fontFamily = f.display, fontSize = 40.sp, lineHeight = 44.sp, color = ink, fontWeight = FontWeight.Light)
    val countdown = TextStyle(fontFamily = f.display, fontSize = 22.sp, lineHeight = 26.sp, color = ink, fontWeight = FontWeight.Light)
    val script = TextStyle(fontFamily = f.script, fontSize = 28.sp, lineHeight = 34.sp, color = accent)
}

/** Runtime capabilities that change how much we draw, never what is reachable. */
@Immutable
data class InfosetEnv(
    /** System animator scale is 0 or the user asked for less motion. Spectacle jumps to its end. */
    val reducedMotion: Boolean = false,
    /** The surface is visible and resumed. Ambient clocks stop otherwise. */
    val active: Boolean = true,
    /** Old GPU / power saver / moderate thermal: fewer particles, no shaders, single-layer shadows. */
    val lowGpu: Boolean = false,
    /** Severe thermal pressure asks renderers for a stronger budget reduction and 30fps cap. */
    val thermalSevere: Boolean = false,
    /** Large font: stacked compositions, hide decorative leaders, never hide information. */
    val fontScale: Float = 1f,
    /** Optional AGSL brushes. Null on desktop, < API 33 or when compilation failed. */
    val shaders: ShaderFactory? = null,
)

/** Platform hook for RuntimeShader brushes. Implementations return null to request the fallback. */
fun interface ShaderFactory {
    fun brush(kind: ShaderKind, left: Float, top: Float, width: Float, height: Float, time: Float, night: Boolean): Brush?
}

enum class ShaderKind { CoreGlobe, WaxSeal, Ribbon, Nebula }

val LocalInfosetPalette = staticCompositionLocalOf { DayPalette }
val LocalInfosetFonts = staticCompositionLocalOf { InfosetFonts() }
val LocalInfosetEnv = staticCompositionLocalOf { InfosetEnv() }
val LocalInfosetType = staticCompositionLocalOf {
    InfosetType(InfosetFonts(), DayPalette.ink, DayPalette.ink2, DayPalette.ink3, DayPalette.accent)
}

object Infoset {
    val palette: InfosetPalette @Composable @ReadOnlyComposable get() = LocalInfosetPalette.current
    val type: InfosetType @Composable @ReadOnlyComposable get() = LocalInfosetType.current
    val env: InfosetEnv @Composable @ReadOnlyComposable get() = LocalInfosetEnv.current
    val fonts: InfosetFonts @Composable @ReadOnlyComposable get() = LocalInfosetFonts.current
}

@Composable
fun InfosetVisualTheme(
    night: Boolean,
    env: InfosetEnv = InfosetEnv(),
    fonts: InfosetFonts = InfosetFonts(),
    content: @Composable () -> Unit,
) {
    val palette = if (night) NightPalette else DayPalette
    CompositionLocalProvider(
        LocalInfosetPalette provides palette,
        LocalInfosetFonts provides fonts,
        LocalInfosetEnv provides env,
        LocalInfosetType provides InfosetType(fonts, palette.ink, palette.ink2, palette.ink3, palette.accent),
        content = content,
    )
}

/** Sink a subtree into the observation surface (Daddy Home, machine room) without leaving the page. */
@Composable
fun ObservationSurface(content: @Composable () -> Unit) {
    val fonts = LocalInfosetFonts.current
    CompositionLocalProvider(
        LocalInfosetPalette provides NightPalette,
        LocalInfosetType provides InfosetType(fonts, NightPalette.ink, NightPalette.ink2, NightPalette.ink3, NightPalette.accent),
        content = content,
    )
}
