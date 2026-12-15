package me.rerere.rikkahub.ui.pages.software

import me.rerere.rikkahub.ui.pages.software.visual.LocalInfosetType
import me.rerere.rikkahub.ui.pages.software.visual.LocalInfosetFonts
import me.rerere.rikkahub.ui.pages.software.visual.LocalInfosetEnv
import me.rerere.rikkahub.ui.pages.software.visual.LocalInfosetPalette
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import me.rerere.rikkahub.ui.pages.software.visual.DayPalette
import me.rerere.rikkahub.ui.pages.software.visual.GlassPress
import me.rerere.rikkahub.ui.pages.software.visual.InfosetFonts
import me.rerere.rikkahub.ui.pages.software.visual.InfosetPalette
import me.rerere.rikkahub.ui.pages.software.visual.InfosetType
import me.rerere.rikkahub.ui.pages.software.visual.NightPalette
import me.rerere.rikkahub.ui.theme.LocalDarkMode
import me.rerere.rikkahub.ui.theme.boldened
import me.rerere.rikkahub.utils.getActivity

internal val LocalSoftwareSurface = staticCompositionLocalOf { false }

private val paperShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(26.dp),
    largeIncreased = RoundedCornerShape(22.dp),
    extraLargeIncreased = RoundedCornerShape(28.dp),
    extraExtraLarge = RoundedCornerShape(32.dp),
)

private fun InfosetPalette.controlColors() = (if (night) darkColorScheme() else lightColorScheme()).copy(
    primary = accent, onPrimary = base, primaryContainer = ice, onPrimaryContainer = ink,
    secondary = ink2.compositeOver(base), onSecondary = base, secondaryContainer = ice, onSecondaryContainer = ink,
    tertiary = accent, onTertiary = base, tertiaryContainer = paper, onTertiaryContainer = ink,
    background = base, onBackground = ink, surface = base, onSurface = ink,
    surfaceVariant = paper, onSurfaceVariant = ink2.compositeOver(paper),
    surfaceContainerLowest = base, surfaceContainerLow = paper, surfaceContainer = paper,
    surfaceContainerHigh = sheet, surfaceContainerHighest = ice, surfaceBright = sheet, surfaceDim = ice,
    inverseSurface = ink, inverseOnSurface = base, inversePrimary = if (night) DayPalette.accent else NightPalette.accent,
    outline = ink2.compositeOver(base), outlineVariant = line.compositeOver(base), surfaceTint = accent,
    error = if (night) signal else Color(0xFFAD301E), onError = if (night) base else sheet,
    errorContainer = signal.copy(alpha = .10f).compositeOver(sheet), onErrorContainer = ink,
)

/** Keep the same composition path across unlock, axis changes and Back. */
@Composable
internal fun SoftwareRouteTheme(
    enabled: Boolean,
    observation: Boolean,
    bold: Boolean,
    lowerFloor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val outerDark = LocalDarkMode.current
    val night = outerDark || (enabled && observation)
    val palette = if (night) NightPalette else DayPalette
    val inherited = MaterialTheme.colorScheme
    val colors = remember(palette, inherited, outerDark, observation) {
        val controls = palette.controlColors()
        // The instrument keeps its cobalt identity. Appearance preferences still tint adjustable controls.
        if (observation && !outerDark) {
            controls
        } else {
            controls.copy(
                secondary = inherited.secondary,
                onSecondary = inherited.onSecondary,
                secondaryContainer = lerp(palette.ice, inherited.secondaryContainer, .36f),
                onSecondaryContainer = palette.ink,
                background = if (outerDark && inherited.background == Color.Black) Color.Black else palette.base,
                surface = if (outerDark && inherited.surface == Color.Black) Color.Black else palette.base,
            )
        }
    }
    val view = LocalView.current
    if (enabled && (observation || lowerFloor) && !outerDark && !view.isInEditMode) {
        val window = view.context.getActivity()?.window
        DisposableEffect(window, view) {
            val controller = window?.let { WindowCompat.getInsetsController(it, view) }
            val navigation = controller?.isAppearanceLightNavigationBars
            controller?.isAppearanceLightNavigationBars = false
            onDispose {
                if (navigation != null) controller?.isAppearanceLightNavigationBars = navigation
            }
        }
    }
    val parentType = MaterialTheme.typography
    val type = remember(parentType, bold) {
        val t = InfosetType(InfosetFonts(), Color.Unspecified, Color.Unspecified, Color.Unspecified, Color.Unspecified)
        parentType.copy(
            displayLarge = t.display, displayMedium = t.heading, displaySmall = t.heading,
            displayLargeEmphasized = t.display, displayMediumEmphasized = t.heading, displaySmallEmphasized = t.heading,
            headlineLargeEmphasized = t.heading, headlineMediumEmphasized = t.section, headlineSmallEmphasized = t.section,
            headlineLarge = t.heading, headlineMedium = t.section,
            headlineSmall = t.section, titleLarge = t.section, titleMedium = t.title, titleSmall = t.label,
            titleLargeEmphasized = t.section, titleMediumEmphasized = t.title, titleSmallEmphasized = t.title,
            bodyLarge = t.body.copy(
                fontFamily = androidx.compose.ui.text.font.FontFamily.SansSerif
            ), bodyMedium = t.bodySmall.copy(
                fontFamily = androidx.compose.ui.text.font.FontFamily.SansSerif
            ), bodySmall = t.label,
            labelLarge = t.action, labelMedium = t.label, labelSmall = t.label,
            bodyLargeEmphasized = t.body, bodyMediumEmphasized = t.bodySmall, bodySmallEmphasized = t.label,
            labelLargeEmphasized = t.action, labelMediumEmphasized = t.label, labelSmallEmphasized = t.mono,
        ).let { if (bold) it.boldened() else it }
    }
    // Include routes that do not install their own SoftwareVisualHost (reading, settings, chat).
    val fonts = LocalInfosetFonts.current
    val textStyles = remember(fonts, palette) {
        InfosetType(fonts, palette.ink, palette.ink2, palette.ink3, palette.accent)
    }
    val parentEnv = LocalInfosetEnv.current
    val reduced = enabled && (systemReducedMotion() || parentEnv.reducedMotion)
    val limited = enabled && (dockPowerLimited() || parentEnv.lowGpu || parentEnv.thermalSevere)
    val env = if (enabled) parentEnv.copy(
        reducedMotion = reduced,
        active = parentEnv.active && !limited,
        lowGpu = limited,
        fontScale = LocalDensity.current.fontScale,
    ) else parentEnv
    CompositionLocalProvider(
        LocalSoftwareSurface provides enabled, LocalDarkMode provides night,
        LocalInfosetEnv provides env,
        LocalInfosetType provides if (enabled) textStyles else LocalInfosetType.current,
        LocalInfosetPalette provides if (enabled) palette else LocalInfosetPalette.current,
    ) {
        MaterialTheme(
            colorScheme = if (enabled) colors else MaterialTheme.colorScheme,
            typography = if (enabled) type else parentType,
            shapes = if (enabled) paperShapes else MaterialTheme.shapes,
            motionScheme = when {
                !enabled -> MaterialTheme.motionScheme
                reduced || limited -> SoftwareMotion.Still
                else -> SoftwareMotion.Live
            },
        ) {
            val indication = if (enabled) {
                GlassPress(reduced || limited, palette.accent)
            } else {
                LocalIndication.current
            }
            CompositionLocalProvider(LocalIndication provides indication, content = content)
        }
    }
}

/** The departing core stays dark while its parent already owns the next route's theme and bars. */
@Composable
internal fun ObservationRoute(enabled: Boolean, content: @Composable () -> Unit) {
    if (enabled) {
        val colors = remember { NightPalette.controlColors() }
        CompositionLocalProvider(LocalDarkMode provides true) {
            MaterialTheme(colorScheme = colors, content = content)
        }
    } else {
        content()
    }
}
