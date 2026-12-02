package me.rerere.rikkahub.ui.pages.software

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.ui.pages.software.visual.DayPalette
import me.rerere.rikkahub.ui.pages.software.visual.InfosetFonts
import me.rerere.rikkahub.ui.pages.software.visual.InfosetPalette
import me.rerere.rikkahub.ui.pages.software.visual.InfosetType
import me.rerere.rikkahub.ui.pages.software.visual.NightPalette
import me.rerere.rikkahub.ui.theme.LocalDarkMode
import me.rerere.rikkahub.ui.theme.boldened

internal val LocalSoftwareSurface = staticCompositionLocalOf { false }

private val paperShapes = Shapes(
    extraSmall = RoundedCornerShape(2.dp),
    small = RoundedCornerShape(4.dp),
    medium = RoundedCornerShape(6.dp),
    large = RoundedCornerShape(8.dp),
    extraLarge = RoundedCornerShape(12.dp),
    largeIncreased = RoundedCornerShape(9.dp),
    extraLargeIncreased = RoundedCornerShape(14.dp),
    extraExtraLarge = RoundedCornerShape(16.dp),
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
    content: @Composable () -> Unit,
) {
    val night = LocalDarkMode.current || (enabled && observation)
    val palette = if (night) NightPalette else DayPalette
    val colors = remember(palette) { palette.controlColors() }
    val parentType = MaterialTheme.typography
    val type = remember(parentType, bold) {
        val t = InfosetType(InfosetFonts(), Color.Unspecified, Color.Unspecified, Color.Unspecified, Color.Unspecified)
        parentType.copy(
            displaySmall = t.heading, headlineLarge = t.heading, headlineMedium = t.section,
            headlineSmall = t.section, titleLarge = t.section, titleMedium = t.title, titleSmall = t.label,
            titleLargeEmphasized = t.section, titleMediumEmphasized = t.title, titleSmallEmphasized = t.title,
            bodyLarge = t.body, bodyMedium = t.bodySmall, bodySmall = t.label,
            labelLarge = t.action, labelMedium = t.label, labelSmall = t.mono,
        ).let { if (bold) it.boldened() else it }
    }
    CompositionLocalProvider(LocalSoftwareSurface provides enabled, LocalDarkMode provides night) {
        MaterialTheme(
            colorScheme = if (enabled) colors else MaterialTheme.colorScheme,
            typography = if (enabled) type else parentType,
            shapes = if (enabled) paperShapes else MaterialTheme.shapes,
            motionScheme = if (enabled) MotionScheme.standard() else MaterialTheme.motionScheme,
            content = content,
        )
    }
}
