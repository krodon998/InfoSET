package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/**
 * One presentation identity for a persisted galaxy. Geometry, morphology, depth,
 * playback and event kind are independent visual dimensions, not color selectors.
 * Keep the existing six saved-key families and stable custom-key fallback.
 */
internal const val GALAXY_COLOR_BUCKETS = 6
private val identityColors = listOf(
    Color(0xFF6F9CFF), Color(0xFF75B6D7), Color(0xFFA5B8E8),
    Color(0xFFC8AE6A), Color(0xFF586DE6), Color(0xFFB0A7D5),
)

internal fun galaxyColorBucket(colorKey: String?, fallbackKey: String): Byte =
    when (colorKey?.trim()?.lowercase()) {
        "gold", "amber", "金" -> 3
        "ice", "cyan", "冰" -> 1
        "violet", "purple", "紫" -> 5
        "silver", "银" -> 2
        "blue", "蓝" -> 0
        "cobalt", "钴蓝" -> 4
        else -> ((colorKey ?: fallbackKey).hashCode().ushr(1) % GALAXY_COLOR_BUCKETS).toByte()
    }

internal fun galaxyColor(bucket: Int, fallback: Color): Color =
    identityColors.getOrElse(bucket) { fallback }

internal fun galaxyColor(bucket: Int, palette: UniverseRenderPalette): Color =
    galaxyColor(bucket, palette.accent)

internal fun galaxyIdentityColor(colorKey: String?, galaxyId: String): Color =
    identityColors[galaxyColorBucket(colorKey, galaxyId).toInt()]

/** Neutral light/occlusion can change perceived brightness without substituting another identity. */
internal fun galaxyNeutralShade(identity: Color, tone: Float, amount: Float): Color =
    lerp(identity, Color(tone, tone, tone), amount)

internal fun catalogueBodyTint(identity: Color, night: Boolean): Color =
    if (night) identity else galaxyNeutralShade(identity, .12f, .44f)

internal fun galaxySelectionTint(identity: Color, night: Boolean): Color =
    if (night) identity else galaxyNeutralShade(identity, 0f, .46f)
