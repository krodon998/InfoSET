package me.rerere.rikkahub.ui.components.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import me.rerere.rikkahub.ui.pages.software.systemReducedMotion
import me.rerere.rikkahub.ui.pages.software.visual.GlassPress
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.InfosetMotion
import me.rerere.rikkahub.ui.pages.software.visual.glassDrift
import me.rerere.rikkahub.ui.pages.software.visual.lensOverhang
import me.rerere.rikkahub.ui.pages.software.visual.switchDestination
import me.rerere.rikkahub.ui.pages.software.visual.transitDisc

@Composable
private fun glassAtRest(): Boolean {
    val env = Infoset.env
    return systemReducedMotion() || env.reducedMotion || env.lowGpu || env.thermalSevere || !env.active
}

/** Only the rim bends and glints. The lunar phase stays tied to the real model value. */
private fun DrawScope.drawThumbLight(start: Offset, bounds: Size, amount: Float, lag: Float, ink: Color) {
    if (amount <= .001f || bounds.minDimension <= 0f) return
    val radius = bounds.minDimension * .5f
    val bias = lag * bounds.width * .22f
    val upper = start + Offset(bounds.width * .44f + bias, 0f)
    val lower = start + Offset(bounds.width * .56f - bias, bounds.height)
    val rim = Stroke(1.45.dp.toPx())
    val corner = CornerRadius(radius)
    drawRoundRect(
        Brush.radialGradient(listOf(Color.White, Color.Transparent), upper, radius),
        start, bounds, corner, alpha = .93f * amount, style = rim,
    )
    drawRoundRect(
        Brush.radialGradient(listOf(ink, Color.Transparent), lower, radius),
        start, bounds, corner, alpha = .52f * amount, style = rim,
    )
}

@Composable
internal fun Modifier.setPressFeedback(interactionSource: MutableInteractionSource): Modifier =
    indication(
        interactionSource,
        GlassPress(
            glassAtRest(),
            MaterialTheme.colorScheme.primary
        ),
    )

/** One controlled value. Dragging previews the destination and only commits on release. */
@Composable
internal fun SetGlassSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    interactionSource: MutableInteractionSource? = null,
) {
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val focused by source.collectIsFocusedAsState()
    val colors = MaterialTheme.colorScheme
    val night = colors.surface.luminance() < .4f
    val still = glassAtRest()
    val sign = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
    val change by rememberUpdatedState(onCheckedChange)
    val interactive = enabled && onCheckedChange != null
    var drag by remember(checked, sign, interactive) { mutableFloatStateOf(Float.NaN) }
    var aborted by remember(checked, sign, interactive) { mutableStateOf(false) }
    val dragging = drag.isFinite()
    val target = if (checked) 1f else 0f
    val goal = if (dragging) drag else target
    val active = interactive && (pressed || dragging)
    val returning = if (aborted) InfosetMotion.cancel<Float>() else InfosetMotion.release<Float>()
    val progress by animateFloatAsState(
        goal,
        when {
            still -> snap()
            // The centre stays under the finger. Only the trailing highlight lags.
            dragging -> snap()
            else -> returning
        },
        label = "Switch lens",
    )
    val trailing by animateFloatAsState(
        goal,
        if (still) snap() else InfosetMotion.settle(),
        label = "Switch refraction",
    )
    val touch by animateFloatAsState(
        if (active) 1f else 0f,
        if (still) snap() else if (active) InfosetMotion.press() else returning,
        label = "Switch touch",
    )
    val gestures = if (onCheckedChange == null) {
        Modifier
    } else {
        Modifier
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                interactionSource = source,
                indication = null,
                onValueChange = onCheckedChange,
            )
            .then(if (!enabled) {
                Modifier
            } else {
                Modifier.pointerInput(checked, sign) {
                    val velocity = VelocityTracker()
                    val span = 20.dp.toPx()
                    detectHorizontalDragGestures(
                        onDragStart = {
                            velocity.resetTracking()
                            aborted = false
                            drag = progress.coerceIn(0f, 1f)
                        },
                        onHorizontalDrag = { pointer, delta ->
                            velocity.addPosition(pointer.uptimeMillis, pointer.position)
                            drag = (drag + sign * delta / span).coerceIn(0f, 1f)
                        },
                        onDragEnd = {
                            val next = switchDestination(drag, velocity.calculateVelocity().x * sign / density, checked)
                            drag = Float.NaN
                            if (next != checked) change?.invoke(next)
                        },
                        onDragCancel = {
                            aborted = true
                            drag = Float.NaN
                        },
                    )
                }
            })
    }
    Canvas(modifier.size(52.dp, 48.dp).then(gestures)) {
        val value = (if (dragging) drag else progress).coerceIn(0f, 1f)
        val at = if (sign < 0f) 1f - value else value
        val pressedDepth = touch.coerceIn(0f, 1f)
        val liquid = if (still) 0f else maxOf(pressedDepth, 1f - abs(2f * value - 1f))
        val opacity = if (enabled) 1f else .38f
        val height = minOf(32.dp.toPx(), size.height, size.width)
        if (height <= 0f) return@Canvas
        val radius = height / 2f
        val bounds = Size(size.width, height)
        val top = Offset(0f, center.y - radius)
        val track = lerp(lerp(colors.surface, colors.onSurface, if (night) .28f else .24f), colors.primary, value)
        drawRoundRect(track, top, bounds, CornerRadius(radius), alpha = opacity)
        drawRoundRect(
            Brush.verticalGradient(
                listOf(Color.Black.copy(alpha = .16f), Color.White.copy(alpha = .18f)),
                startY = top.y,
                endY = top.y + height
            ),
            top,
            bounds,
            CornerRadius(radius),
            alpha = opacity,
            style = Stroke(.85.dp.toPx()),
        )
        val thumb = radius - 2.5.dp.toPx() + liquid * 2.dp.toPx()
        if (thumb <= 0f) return@Canvas
        val lag = glassDrift(value, trailing, sign * 4f)
        val extra = (2.5f * liquid + 1.35f * abs(lag)).dp.toPx().coerceAtMost((size.width * .5f - thumb).coerceAtLeast(0f))
        val axis = radius + (size.width - height) * at
        val x = axis + lensOverhang(axis, thumb, size.width, extra)
        val start = Offset(x - thumb - extra, center.y - thumb)
        val extent = Size((thumb + extra) * 2f, thumb * 2f)
        val shape = CornerRadius(thumb)
        drawRoundRect(Color.Black, start + Offset(0f, 1.4.dp.toPx()), extent, shape, alpha = .18f * opacity)
        drawRoundRect(
            Brush.linearGradient(
                listOf(Color.White, Color.White.copy(alpha = 1f - .65f * liquid), Color(0xfff1f6ff)),
                start,
                start + Offset(extent.width, extent.height),
            ),
            start,
            extent,
            shape,
            alpha = opacity,
        )
        drawRoundRect(Color.White, start, extent, shape, alpha = opacity, style = Stroke(1.dp.toPx()))
        drawThumbLight(start, extent, liquid * opacity, lag, colors.primary)
        // The moon crosses the thumb in the same direction as the switch itself.
        transitDisc(Offset(x, center.y), thumb * .53f, value, colors.primary, opacity, sign)
        if (focused) {
            drawRoundRect(
                colors.primary,
                top - Offset(3.dp.toPx(), 3.dp.toPx()),
                Size(bounds.width + 6.dp.toPx(), height + 6.dp.toPx()),
                CornerRadius(radius + 3.dp.toPx()),
                style = Stroke(1.5.dp.toPx())
            )
        }
    }
}

/** Keep Material's step snapping, keyboard and accessibility actions. Only the optical thumb stretches. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun SetGlassSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    val moving by source.collectIsDraggedAsState()
    val focused by source.collectIsFocusedAsState()
    val primary = MaterialTheme.colorScheme.primary
    val surface = MaterialTheme.colorScheme.surface
    val still = glassAtRest()
    val sign = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
    val active = down || moving
    val lens by animateFloatAsState(
        if (active) 1f else 0f,
        if (still) snap() else if (active) InfosetMotion.press() else InfosetMotion.release(),
        label = "Slider lens",
    )
    // Preserve the drag session across model updates. Recreate only for a different scale.
    val sliderState = remember(steps, valueRange) { SliderState(value, steps, valueRange) }
    SideEffect { sliderState.value = value }
    val spanValue = valueRange.endInclusive - valueRange.start
    val level = if (spanValue > 0f) ((sliderState.value - valueRange.start) / spanValue).coerceIn(0f, 1f) else 0f
    val trail by animateFloatAsState(
        level,
        if (still) snap() else InfosetMotion.press(),
        label = "Slider refraction",
    )
    Slider(
        state = sliderState,
        onValueChange = onValueChange,
        modifier = modifier,
        onValueChangeFinished = onValueChangeFinished,
        interactionSource = source,
        thumb = {
            Canvas(Modifier.size(28.dp, 36.dp)) {
                val amount = lens.coerceIn(0f, 1f)
                val pull = if (still) 0f else amount
                val lag = glassDrift(level, trail, sign * 8f) * pull
                val r = (11f + 1.4f * pull - 2.2f * abs(lag)).dp.toPx()
                val span = minOf(size.width * .5f - .7.dp.toPx(), (11f + 2.28f * pull).dp.toPx())
                if (span <= 0f) return@Canvas
                val start = center - Offset(span, r)
                val bounds = Size(span * 2f, r * 2f)
                val shape = CornerRadius(r)
                drawRoundRect(Color.Black.copy(alpha = .12f), start + Offset(0f, 1.5.dp.toPx()), bounds, shape)
                drawRoundRect(lerp(surface, primary, .08f + .24f * amount), start, bounds, shape)
                drawRoundRect(
                    Brush.linearGradient(listOf(
                        Color.White.copy(alpha = .68f),
                        primary.copy(alpha = .12f),
                        Color.White.copy(alpha = .41f)
                    ), start, center + Offset(span, r)),
                    start,
                    bounds,
                    shape,
                )
                drawRoundRect(
                    primary.copy(alpha = if (focused) 1f else .6f),
                    start,
                    bounds,
                    shape,
                    style = Stroke(if (focused) 2.dp.toPx() else 1.dp.toPx())
                )
                drawThumbLight(start, bounds, pull, lag, primary)
                transitDisc(center, r * .58f, level, primary, 1f, sign)
            }
        },
    )
}
