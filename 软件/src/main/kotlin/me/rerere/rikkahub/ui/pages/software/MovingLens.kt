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
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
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
    val scrubbing: MutableState<Boolean>,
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
    val scrubbing = remember { mutableStateOf(false) }
    val down = finger.floatValue.isFinite()
    val goal = if (down) finger.floatValue else index.toFloat()
    // Keep one animated position for down, movement, cancel, release and programmatic selection.
    // Do not jump to the touched slot on down or to the old selection on up.
    val position = animateFloatAsState(
        goal,
        when {
            still -> snap()
            scrubbing.value -> spring(.89f, 1450f, .0008f)
            // A tap should still cross the intervening slots after a quick finger-up.
            else -> spring(.76f, 218f, .0008f)
        },
        label = "Glass centre",
    )
    val trailing = animateFloatAsState(
        goal,
        if (still) snap() else spring(.96f, if (scrubbing.value) 480f else 108f, .001f),
        label = "Glass trailing edge",
    )
    val pressure = animateFloatAsState(
        if (down && !still) 1f else 0f,
        if (still) snap() else spring(.76f, 530f),
        label = "Glass lift",
    )
    return remember(
        finger,
        position,
        pressure,
        trailing
    ) { LensTravel(finger, scrubbing, position, pressure, trailing) }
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
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
    val pad = 3.dp
    CompositionLocalProvider(LocalDarkMode provides palette.night) {
        Box(
            modifier.selectableGroup().glassSelection(
                travel.finger,
                count,
                scrubbing = travel.scrubbing,
                onRelease = onRelease
            )
        ) {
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
                    val recipe = checkNotNull(optics)
                    Modifier.clearLensCentre(recipe.rim)
                        .chatSurfaceGlass(ink, palette.sheet, shape, GlassSurface.Lens, recipe, lensPressed = down)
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
                            // Let the rear surface linger. Anchor the advancing edge as it stretches.
                            val lag = (travel.position.value - travel.trailing.value).coerceIn(-1f, 1f)
                            translationX = -direction * lag * size.width * .13f
                            scaleX = 1f + .10f * lift + .42f * speed
                            scaleY = 1f + .16f * lift - .13f * speed
                        }
                        .shadow(
                            if (optics == null || palette.night) 0.dp else (optics.edgeShadow * 30f).dp,
                            shape,
                            clip = false
                        )
                        .clip(shape)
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
                            val gleamRadius = (size.width * .32f).coerceAtLeast(1f)
                            val caustic = Brush.radialGradient(
                                listOf(palette.glow, Color.Transparent),
                                center = Offset.Zero,
                                radius = gleamRadius
                            )
                            val luminance = optics?.light ?: .78f
                            val edge = Stroke(1.9.dp.toPx())
                            val r = androidx.compose.ui.geometry.CornerRadius(size.minDimension * .5f)
                            onDrawWithContent {
                                drawContent()
                                val held = travel.pressure.value.coerceIn(0f, 1f)
                                drawRect(palette.accent, alpha =
                                    (if (palette.night) .15f else .075f) * (1f - .58f * held))
                                drawRect(innerLight, alpha = (.48f + .50f * held) * luminance)
                                drawRoundRect(rim, cornerRadius = r, style = edge, alpha = luminance)
                                val sweep = (travel.position.value - travel.trailing.value).coerceIn(-1f, 1f)
                                val x = size.width * (.36f + .23f * sweep)
                                val flare = (.18f + .48f * held + .26f * abs(sweep)) * luminance
                                translate(size.width - x, size.height) {
                                    drawCircle(caustic, radius = gleamRadius, center = Offset.Zero, alpha = flare)
                                }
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
                        .then(lens)
                )
            }
        }
    }
}

// The underlying row is the only ink. Composite the optical copy only over the curved
// edge, even when the selected lab recipe deliberately frosts the entire sampled layer.
internal fun clearInset(rim: Float, shortSide: Float): Float =
    minOf(rim, shortSide * .105f).coerceAtLeast(0f)

private fun Modifier.clearLensCentre(rimDp: Float): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithCache {
            val limit = clearInset(rimDp.dp.toPx(), size.minDimension)
            onDrawWithContent {
                drawContent()
                // Feather only the inner boundary. Never erase the original rail or its text.
                for (i in 1..3) {
                    val inset = limit * (.4f + .2f * i)
                    val r = (size.minDimension * .5f - inset).coerceAtLeast(0f)
                    drawRoundRect(
                        Color.Black,
                        topLeft = Offset(inset, inset),
                        size = Size(size.width - inset * 2, size.height - inset * 2),
                        cornerRadius = CornerRadius(r),
                        alpha = i / 3f,
                        blendMode = BlendMode.DstOut,
                    )
                }
            }
        }
