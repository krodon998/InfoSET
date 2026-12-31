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
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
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
import kotlin.math.abs
import kotlin.math.roundToInt
import me.rerere.rikkahub.data.datastore.GlassLab
import me.rerere.rikkahub.ui.components.ai.GlassSurface
import me.rerere.rikkahub.ui.components.ai.chatSurfaceGlass
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.InfosetMotion
import me.rerere.rikkahub.ui.pages.software.visual.InfosetPalette
import me.rerere.rikkahub.ui.pages.software.visual.glassDrift
import me.rerere.rikkahub.ui.pages.software.visual.glassSelection
import me.rerere.rikkahub.ui.pages.software.visual.hairlineGlass
import me.rerere.rikkahub.ui.pages.software.visual.lensHighlights
import me.rerere.rikkahub.ui.theme.LocalDarkMode

/** The spring, including its velocity, survives a change of page or toolbar. */
@Stable
internal class LensTravel(
    val finger: MutableFloatState,
    val scrubbing: MutableState<Boolean>,
    val aborted: MutableState<Boolean>,
    val position: State<Float>,
    val pressure: State<Float>,
    val trailing: State<Float>,
    val crossAxis: MutableFloatState,
    val lean: State<Float>,
) {
    fun stretch(): Float = lensStretch(position.value, trailing.value)
}

internal fun lensStretch(leading: Float, trailing: Float): Float =
    (abs(leading - trailing) * .86f).coerceIn(0f, 1f)

@Composable
internal fun rememberLensTravel(index: Int, still: Boolean): LensTravel {
    val finger = remember { mutableFloatStateOf(Float.NaN) }
    val scrubbing = remember { mutableStateOf(false) }
    val aborted = remember { mutableStateOf(false) }
    LaunchedEffect(index) { aborted.value = false }
    val env = Infoset.env
    val quiet = still || !env.active || env.reducedMotion || env.lowGpu || env.thermalSevere
    val down = finger.floatValue.isFinite()
    val returnSpring = if (aborted.value) InfosetMotion.cancel<Float>() else InfosetMotion.release<Float>()
    val cross = remember { mutableFloatStateOf(0f) }
    val lean = animateFloatAsState(
        if (down && !quiet) cross.floatValue else 0f,
        if (quiet) snap() else if (down) InfosetMotion.press() else returnSpring,
        label = "Lens cross-axis pull",
    )
    val goal = if (down) finger.floatValue else index.toFloat()
    // Keep one animated position for down, movement, cancel, release and programmatic selection.
    // Do not jump to the touched slot on down or to the old selection on up.
    val position = animateFloatAsState(
        goal,
        when {
            quiet -> snap()
            aborted.value -> InfosetMotion.cancel()
            scrubbing.value -> spring(.96f, 2550f, .0008f)
            // A tap should still cross the intervening slots after a quick finger-up.
            else -> InfosetMotion.share(.0008f)
        },
        label = "Glass centre",
    )
    val trailing = animateFloatAsState(
        goal,
        when {
            quiet -> snap()
            aborted.value -> InfosetMotion.cancel()
            else -> spring(.96f, if (scrubbing.value) 480f else 108f, .001f)
        },
        label = "Glass trailing edge",
    )
    val pressure = animateFloatAsState(
        if (down && !quiet) 1f else 0f,
        if (quiet) snap() else if (down) InfosetMotion.press() else returnSpring,
        label = "Glass lift",
    )
    return remember(
        finger,
        position,
        pressure,
        trailing
    ) { LensTravel(finger, scrubbing, aborted, position, pressure, trailing, cross, lean) }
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
    val shape = RoundedCornerShape(50)
    val live = backdrop != null
    // Sample the finished rail at the moving lens, never the page or the lens itself.
    val railInk = if (live) rememberHazeState() else null
    val lab = draft ?: if (live) LocalSettings.current.displaySetting.glassLab else null
    val optics = lab?.resolve(GlassSurface.Lens)
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
    val pad = 3.dp
    CompositionLocalProvider(LocalDarkMode provides palette.night) {
        Box(
            modifier.selectableGroup().glassSelection(
                travel.finger,
                count,
                scrubbing = travel.scrubbing,
                crossAxis = travel.crossAxis,
                aborted = travel.aborted,
                onRelease = onRelease
            )
        ) {
            Box(
                Modifier.fillMaxWidth()
                    .then(if (railInk != null) Modifier.hazeSource(railInk) else Modifier)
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
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = pad),
                    content = content,
                )
            }
            BoxWithConstraints(Modifier.matchParentSize().padding(horizontal = pad)) {
                val stride = constraints.maxWidth.toFloat() / count
                val refraction = if (railInk != null && optics != null) {
                    Modifier.clearLensCentre(optics.rim).chatSurfaceGlass(
                        railInk,
                        palette.sheet,
                        shape,
                        GlassSurface.Lens,
                        optics,
                        lensPressed = travel.finger.floatValue.isFinite(),
                    )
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
                            val lift = (travel.pressure.value + pulse()).coerceIn(-.08f, 1.12f)
                            val speed = travel.stretch()
                            // Let the rear surface linger. Anchor the advancing edge as it stretches.
                            val lag = glassDrift(travel.position.value, travel.trailing.value)
                            translationX = -direction * lag * size.width * .082f
                            val lean = travel.lean.value
                            translationY = lean * 7.dp.toPx()
                            rotationX = -lean * 10f
                            rotationY = direction * lag * 6f
                            rotationZ = direction * lag * lean * 5f
                            cameraDistance = 18f * density
                            scaleX = 1f + .10f * lift + .42f * speed - .045f * abs(lean)
                            scaleY = 1f + .16f * lift - .13f * speed + .09f * abs(lean)
                        }
                        .clip(shape)
                        .drawWithCache {
                            val rim = Brush.linearGradient(
                                0f to Color.White.copy(alpha = .90f),
                                .20f to palette.accent.copy(alpha = .34f),
                                .46f to Color.White.copy(alpha = .16f),
                                .78f to palette.accent.copy(alpha = .25f),
                                1f to Color.White.copy(alpha = .95f),
                            )
                            val luminance = optics?.light ?: .78f
                            val edge = Stroke(if (live) 1.2.dp.toPx() else 1.9.dp.toPx())
                            val r = CornerRadius(size.minDimension * .5f)
                            val glint = Brush.radialGradient(
                                listOf(Color.White, palette.glow.copy(alpha = .48f), Color.Transparent),
                                center = Offset.Zero,
                                radius = (size.width * .32f).coerceAtLeast(1f),
                            )
                            val band = clearInset((optics?.rim ?: 6f).dp.toPx(), size.minDimension)
                            val bevel = Stroke(minOf(4.2.dp.toPx(), 2f * band))
                            onDrawWithContent {
                                drawContent()
                                drawRoundRect(rim, cornerRadius = r, style = edge, alpha = luminance)
                                val held = travel.pressure.value.coerceIn(0f, 1f)
                                val sweep = glassDrift(travel.position.value, travel.trailing.value, direction)
                                val x = size.width * (.5f + .27f * sweep + .07f * travel.lean.value)
                                val shine = (.42f + .45f * held + .13f * abs(sweep)) * luminance
                                if (live) {
                                    // Move the light along the curved boundary without tinting the aperture.
                                    translate(x, 0f) {
                                        drawRoundRect(glint, Offset(-x, 0f), size, r, alpha = shine, style = bevel)
                                    }
                                    val opposite = size.width - x
                                    translate(opposite, size.height) {
                                        drawRoundRect(glint, Offset(-opposite, -size.height), size, r, alpha = shine * .82f, style = bevel)
                                    }
                                } else {
                                    lensHighlights(x, shine)
                                }
                            }
                        }
                        .then(refraction)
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
    drawWithCache {
        val d = clearInset(rimDp.dp.toPx(), size.minDimension)
        val aperture = Path().apply {
            addRoundRect(
                RoundRect(
                    d,
                    d,
                    size.width - d,
                    size.height - d,
                    CornerRadius((size.minDimension * .5f - d).coerceAtLeast(0f)),
                )
            )
        }
        onDrawWithContent {
            // Only draw refraction on the rim. Never mask or shadow the transparent centre.
            if (d > 0f) clipPath(aperture, ClipOp.Difference) { this@onDrawWithContent.drawContent() }
        }
    }
