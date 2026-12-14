package me.rerere.rikkahub.ui.pages.software.visual

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

/** A single touch light. Click, long press, focus and scroll arbitration stay with the caller. */
internal data class GlassPress(val still: Boolean, val tint: Color, val lift: Boolean = true) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = GlassPressNode(interactionSource, this)
}

private class GlassPressNode(
    private val source: InteractionSource,
    private val style: GlassPress,
) : Modifier.Node(), DrawModifierNode, PointerInputModifierNode {
    private val depth = Animatable(0f)
    private var transition: Job? = null
    private var press: PressInteraction.Press? = null
    private var pointer: PointerId? = null
    private var focus by mutableStateOf(false)
    private var point by mutableStateOf(Offset.Unspecified)
    private var origin = Offset.Unspecified

    override fun onAttach() {
        coroutineScope.launch {
            source.interactions.collect { event ->
                when (event) {
                    is FocusInteraction.Focus -> focus = true
                    is FocusInteraction.Unfocus -> focus = false
                    is PressInteraction.Press -> {
                        press = event
                        origin = event.pressPosition.takeIf { it.isSpecified } ?: Offset.Zero
                        point = origin
                        respond(true)
                    }
                    is PressInteraction.Release -> if (event.press === press) respond(false)
                    is PressInteraction.Cancel -> if (event.press === press) respond(false)
                }
            }
        }
    }

    private fun respond(down: Boolean) {
        if (!down) press = null
        transition?.cancel()
        transition = coroutineScope.launch {
            if (style.still) {
                depth.snapTo(if (down) 1f else 0f)
            } else if (down) {
                depth.animateTo(1f, spring(.78f, 730f))
            } else {
                // A scrollable can emit Press and Release together for a very fast tap.
                if (depth.value < .35f) depth.snapTo(.35f)
                depth.animateTo(0f, spring(.69f, 540f))
            }
        }
    }

    // Never consume changes or implement a second gesture recognizer.
    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) {
        if (pass != PointerEventPass.Initial || style.still) return
        for (change in pointerEvent.changes) {
            if (!change.previousPressed && change.pressed && pointer == null) pointer = change.id
            if (change.id != pointer) continue
            if (!change.pressed) {
                pointer = null
            } else if (press != null) {
                point = change.position
            }
        }
    }

    override fun onCancelPointerInput() {
        pointer = null
    }

    override fun onDetach() {
        transition?.cancel()
        pointer = null
        press = null
        focus = false
        point = Offset.Unspecified
    }

    override fun ContentDrawScope.draw() {
        val amount = if (point.isSpecified) depth.value.coerceIn(0f, 1f) else 0f
        val radiusLimit = if (size.width > 3f * size.height) 16.dp.toPx() else 32.dp.toPx()
        val round = CornerRadius(minOf(size.minDimension * .5f, radiusLimit))
        if (amount <= .001f || size.minDimension <= 0f) {
            drawContent()
            if (focus) drawRoundRect(style.tint, cornerRadius = round, style = Stroke(1.5.dp.toPx()))
            return
        }
        val light = Offset(point.x.coerceIn(0f, size.width), point.y.coerceIn(0f, size.height))
        val lift = if (style.still || !style.lift || size.height > 96.dp.toPx()) 0f else amount
        val dx = glassPull(point.x - origin.x, 8.dp.toPx()) * lift
        val dy = glassPull(point.y - origin.y, 6.dp.toPx()) * lift
        val compact = size.maxDimension <= 64.dp.toPx()
        val growth = if (compact) {
            size.minDimension * .105f * lift
        } else {
            minOf(size.minDimension * .048f, 2.4.dp.toPx()) *
                lift
        }
        val row = !compact && style.lift && size.width > size.height * 2f
        // Adjacent settings surfaces paint over anything outside the item. Reserve the
        // stroke and the entire pull inside the row while the light follows the finger.
        val room = if (row) minOf(size.minDimension * .10f, 2.dp.toPx()) else 0f
        val pressX = (light.x / size.width - .5f) * 2f
        val pressY = (light.y / size.height - .5f) * 2f
        val shiftX = if (row) dx * .22f else dx + pressX * 1.8.dp.toPx() * lift
        val shiftY = if (row) dy * .19f else dy + pressY * 1.4.dp.toPx() * lift
        val insetX = room + if (row) abs(shiftX) else 0f
        val insetY = room + if (row) abs(shiftY) else 0f
        val face = Size(size.width - 2f * insetX, size.height - 2f * insetY)
        withTransform({
            translate(shiftX, shiftY)
            if (!row) {
                // The side under the finger leads. Preserve volume across the short axis.
                val pullX = abs(dx) / size.width
                val pullY = abs(dy) / size.height
                val pivot = center - Offset(size.width * pressX, size.height * pressY) * .27f
                scale(
                    1f + growth / size.width + pullX - .35f * pullY,
                    1f + growth / size.height + pullY - .35f * pullX,
                    pivot,
                )
            } else {
                scale(1f - .009f * lift, 1f - .035f * lift, light)
            }
        }) {
            this@draw.drawContent()
            // Small controls own their silhouette. A 48dp indication must not paint
            // another button around a 32dp circle, a hexagonal glyph or a clear icon.
            if (compact) {
                // A small glint tracks the finger over the existing silhouette.
                val radius = size.minDimension * .32f
                val at = center + (light - center) * .46f
                drawCircle(
                    Brush.radialGradient(listOf(Color.White, style.tint, Color.Transparent), at, radius),
                    radius,
                    at,
                    alpha = .21f * amount,
                )
                return@withTransform
            }
            val radius = minOf(size.maxDimension, 138.dp.toPx()).coerceAtLeast(28.dp.toPx()) *
                (.18f + .82f * amount)
            drawRoundRect(
                Brush.radialGradient(listOf(
                    Color.White.copy(alpha = .26f),
                    style.tint.copy(alpha = .12f),
                    style.tint.copy(alpha = .035f)
                ), light, radius),
                topLeft = Offset(insetX, insetY),
                size = face,
                cornerRadius = round,
                alpha = amount,
            )
            if (style.lift && size.height <= 96.dp.toPx()) {
                val travel = if (style.still) 0f else (1f - amount) * radius
                val caustic = light - Offset(travel * .56f, 0f)
                val edge = Brush.radialGradient(
                    0f to Color.White,
                    .24f to Color(0xFF89DFFF),
                    .55f to style.tint.copy(alpha = .54f),
                    .73f to Color(0xFFAFA2FF),
                    1f to Color.Transparent,
                    center = caustic,
                    radius = radius,
                )
                drawRoundRect(
                    edge,
                    Offset(insetX, insetY),
                    face,
                    round,
                    alpha = .53f * amount,
                    style = Stroke(2.2.dp.toPx()),
                )
                drawRoundRect(
                    Brush.radialGradient(
                        listOf(Color.White.copy(alpha = .93f), style.tint.copy(alpha = .20f)),
                        light,
                        radius
                    ),
                    topLeft = Offset(insetX, insetY),
                    size = face,
                    cornerRadius = round,
                    alpha = amount,
                    style = Stroke(.9.dp.toPx()),
                )
            }
        }
    }
}
