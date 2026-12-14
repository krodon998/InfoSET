package me.rerere.rikkahub.ui.pages.software

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import me.rerere.rikkahub.data.datastore.GlassLab
import me.rerere.rikkahub.ui.components.ai.GlassSurface
import me.rerere.rikkahub.ui.components.ai.chatSurfaceGlass
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.pages.software.visual.InfosetPalette
import me.rerere.rikkahub.ui.pages.software.visual.glassSelection
import me.rerere.rikkahub.ui.pages.software.visual.hairlineGlass
import me.rerere.rikkahub.ui.theme.LocalDarkMode
import kotlin.math.abs
import kotlin.math.roundToInt

/** The spring, including its velocity, survives a change of page or toolbar. */
@Stable
internal class LensTravel(
    val finger: MutableFloatState,
    val position: State<Float>,
    val pressure: State<Float>,
    val trailing: State<Float>,
) {
    fun stretch(): Float = lensStretch(position.value, trailing.value)
}

internal fun lensStretch(leading: Float, trailing: Float): Float =
    (abs(leading - trailing) * .86f).coerceIn(0f, 1f)

@Composable
internal fun rememberLensTravel(index: Int, still: Boolean): LensTravel {
    val finger = remember { mutableFloatStateOf(Float.NaN) }
    val down = finger.floatValue.isFinite()
    val goal = if (down) finger.floatValue else index.toFloat()
    // Keep one animated position for down, movement, cancel, release and programmatic selection.
    // Do not jump to the touched slot on down or to the old selection on up.
    val position = animateFloatAsState(
        goal,
        when {
            still -> snap()
            down -> spring(.89f, 1450f, .0008f)
            else -> spring(.78f, 390f, .0008f)
        },
        label = "Glass centre",
    )
    val trailing = animateFloatAsState(
        goal,
        if (still) snap() else spring(.96f, if (down) 480f else 175f, .001f),
        label = "Glass trailing edge",
    )
    val pressure = animateFloatAsState(
        if (down && !still) 1f else 0f,
        if (still) snap() else spring(.76f, 530f),
        label = "Glass lift",
    )
    return remember(finger, position, pressure, trailing) { LensTravel(finger, position, pressure, trailing) }
}

/** The rail samples the page. The raised lens samples the rendered rail AND its single real
 * row of labels/icons. The lens is a sibling of that source, never its own backdrop. */
@Composable
internal fun GlassTabTrack(
    count: Int,
    travel: LensTravel,
    palette: InfosetPalette,
    backdrop: HazeState?,
    modifier: Modifier,
    tag: String,
    onRelease: (Int) -> Unit,
    pulse: () -> Float = { 0f },
    draft: GlassLab? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val ink = rememberHazeState()
    val shape = RoundedCornerShape(50)
    val live = backdrop != null
    val lab = draft ?: if (live) LocalSettings.current.displaySetting.glassLab else null
    val optics = lab?.resolve(GlassSurface.Lens)
    val down = travel.finger.floatValue.isFinite()
    val pad = 3.dp
    CompositionLocalProvider(LocalDarkMode provides palette.night) {
        Box(modifier.selectableGroup().glassSelection(travel.finger, count, onRelease = onRelease)) {
            Box(
                Modifier.fillMaxWidth()
                    .then(if (live) Modifier.hazeSource(ink) else Modifier)
                    .hairlineGlass(
                        shape,
                        palette,
                        tint = if (live) {
                            .04f
                        } else if (palette.night) {
                            .55f
                        } else {
                            .66f
                        },
                        elevation = if (live) 6.dp else 0.dp,
                    )
            ) {
                if (backdrop != null) {
                    Box(Modifier.matchParentSize().clip(shape).chatSurfaceGlass(
                        backdrop,
                        palette.sheet,
                        shape,
                        GlassSurface.Rail,
                        checkNotNull(lab).resolve(GlassSurface.Rail),
                    ))
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = pad), content = content)
            }
            BoxWithConstraints(Modifier.matchParentSize().padding(horizontal = pad)) {
                val stride = constraints.maxWidth.toFloat() / count
                val lens = if (live) {
                    // A very frosted custom recipe must leave the original labels readable.
                    val recipe = checkNotNull(optics)
                    Modifier.graphicsLayer {
                        alpha = if (recipe.blur <= 1f) 1f else (1f / recipe.blur).coerceAtLeast(.25f)
                    }.chatSurfaceGlass(ink, palette.sheet, shape, GlassSurface.Lens, recipe, lensPressed = down)
                } else {
                    Modifier
                }
                Box(
                    Modifier.fillMaxWidth(1f / count).fillMaxHeight()
                        .offset {
                            val at = travel.position.value.coerceIn(0f, count - 1f)
                            IntOffset((at * stride).roundToInt(), 0)
                        }
                        .padding(vertical = pad)
                        .testTag(tag)
                        .graphicsLayer {
                            val lift = (travel.pressure.value + pulse()).coerceIn(0f, 1.12f)
                            val speed = travel.stretch()
                            scaleX = 1f + .09f * lift + .23f * speed
                            scaleY = 1f + .16f * lift - .08f * speed
                        }
                        .shadow(
                            if (optics == null || palette.night) 0.dp else (optics.edgeShadow * 30f).dp,
                            shape,
                            clip = false
                        )
                        .clip(shape)
                        .then(lens)
                        .drawWithCache {
                            val rim = Brush.linearGradient(
                                0f to Color.White.copy(alpha = .90f),
                                .20f to palette.accent.copy(alpha = .34f),
                                .46f to Color.White.copy(alpha = .16f),
                                .78f to palette.accent.copy(alpha = .25f),
                                1f to Color.White.copy(alpha = .95f),
                            )
                            val innerLight = Brush.verticalGradient(
                                listOf(
                                    Color.White.copy(alpha = .18f),
                                    Color.Transparent,
                                    palette.glow.copy(alpha = .18f)
                                )
                            )
                            val luminance = optics?.light ?: .78f
                            val edge = Stroke(1.5.dp.toPx())
                            val r = androidx.compose.ui.geometry.CornerRadius(size.minDimension * .5f)
                            onDrawBehind {
                                val held = travel.pressure.value.coerceIn(0f, 1f)
                                drawRect(palette.accent, alpha =
                                    (if (palette.night) .16f else .09f) * (1f - .58f * held))
                                drawRect(innerLight, alpha = (.48f + .50f * held) * luminance)
                                drawRoundRect(rim, cornerRadius = r, style = edge, alpha = luminance)
                                val sweep = (travel.position.value - travel.trailing.value).coerceIn(-1f, 1f)
                                val x = size.width * (.36f + .23f * sweep)
                                val y = 1.dp.toPx()
                                drawLine(
                                    Color.White,
                                    Offset(x - size.width * .12f, y),
                                    Offset(x + size.width * .12f, y),
                                    y,
                                    alpha = (.33f + .5f * held) * luminance
                                )
                            }
                        }
                )
            }
        }
    }
}
