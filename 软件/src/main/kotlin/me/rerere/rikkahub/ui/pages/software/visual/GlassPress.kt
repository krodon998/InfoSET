package me.rerere.rikkahub.ui.pages.software.visual

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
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
internal data class GlassPress(
    val still: Boolean,
    val tint: Color,
    val lift: Boolean = true,
    val edgeToEdge: Boolean = false,
    val bubbleClip: Boolean = false,
    val restrainedPull: Boolean = false,
) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = GlassPressNode(interactionSource, this)
}

private class GlassPressNode(
    private val source: InteractionSource,
    private val style: GlassPress,
) : Modifier.Node(), DrawModifierNode, PointerInputModifierNode {
    private var depth = Animatable(0f)
    private var transition: Job? = null
    private var navigationPull = Animatable(Offset.Zero, Offset.VectorConverter)
    private var pullTransition: Job? = null
    private var press: PressInteraction.Press? = null
    private var pointer: PointerId? = null
    private var focus by mutableStateOf(false)
    private var point by mutableStateOf(Offset.Unspecified)
    private var origin = Offset.Unspecified
    private var collector: Job? = null

    override fun onAttach() {
        collector = coroutineScope.launch {
            source.interactions.collect { event ->
                when (event) {
                    is FocusInteraction.Focus -> focus = true
                    is FocusInteraction.Unfocus -> focus = false
                    is PressInteraction.Press -> {
                        press = event
                        origin = event.pressPosition.takeIf { it.isSpecified } ?: Offset.Zero
                        point = origin
                        pullTransition?.cancel()
                        navigationPull = Animatable(Offset.Zero, Offset.VectorConverter)
                        respond(true)
                    }
                    is PressInteraction.Release -> if (event.press === press) respond(false)
                    is PressInteraction.Cancel -> if (event.press === press) respond(false, cancelled = true)
                }
            }
        }
    }

    private fun respond(down: Boolean, cancelled: Boolean = false) {
        if (!down) press = null
        val spring = when {
            down -> InfosetMotion.press<Float>()
            cancelled -> InfosetMotion.cancel<Float>()
            else -> InfosetMotion.release<Float>()
        }
        // Capture momentum before cancelling: Animatable resets its velocity at cancellation.
        val target = if (down) 1f else 0f
        val velocity = if (down) depth.velocity else glassReleaseVelocity(depth.value, depth.velocity, cancelled)
        transition?.cancel()
        transition = coroutineScope.launch {
            if (style.still) depth.snapTo(target)
            else depth.animateTo(target, spring, initialVelocity = velocity)
        }
    }

    private fun trackPull(position: Offset) {
        if (!style.restrainedPull || style.still || !origin.isSpecified) return
        val target = position - origin
        val animation = navigationPull
        val velocity = animation.velocity
        pullTransition?.cancel()
        pullTransition = coroutineScope.launch {
            // The finger's optical highlight is immediate; only the solid face lags.
            // This avoids a rigid icon tracking every pointer event.
            animation.animateTo(target, spring(dampingRatio = .88f, stiffness = 320f), initialVelocity = velocity)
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
                trackPull(change.position)
            }
        }
    }

    override fun onCancelPointerInput() {
        if (pointer != null && press != null && isAttached) respond(false, cancelled = true)
        pointer = null
    }

    override fun onDetach() {
        collector?.cancel()
        collector = null
        transition?.cancel()
        transition = null
        pullTransition?.cancel()
        pullTransition = null
        navigationPull = Animatable(Offset.Zero, Offset.VectorConverter)
        depth = Animatable(0f)
        pointer = null
        press = null
        focus = false
        point = Offset.Unspecified
        origin = Offset.Unspecified
    }

    override fun ContentDrawScope.draw() {
        val displacement = if (point.isSpecified) depth.value.coerceIn(-.11f, 1.1f) else 0f
        // A small overshoot is useful for the silhouette, never for an opacity.
        val amount = displacement.coerceIn(0f, 1f)
        if (style.bubbleClip) {
            // The bubble already clips its fill, rim and content to the same animated path.
            // Painting a second rounded rectangle here would leave the tail and corners dark.
            drawContent()
            if (amount > 0f && size.minDimension > 0f) {
                val at = Offset(point.x.coerceIn(0f, size.width), point.y.coerceIn(0f, size.height))
                val radius = minOf(size.maxDimension, 142.dp.toPx()).coerceAtLeast(32.dp.toPx()) *
                    (.48f + .52f * amount)
                drawRect(Brush.radialGradient(listOf(
                    Color.White.copy(alpha = .13f), style.tint.copy(alpha = .07f),
                    Color.Transparent,
                ), at, radius), alpha = amount)
                // The finger displaces light towards the nearest lip of the existing
                // bubble. One cyan leading line, a warm underside seen obliquely;
                // never draw a second bubble/rim or move the text under a held finger.
                if (!style.still && size.width > 4.dp.toPx()) {
                    val top = at.y <= center.y
                    val edge = if (top) 1.65.dp.toPx() else size.height - 1.65.dp.toPx()
                    val proximity = (1f - abs(at.y-edge)/radius).coerceIn(0f,1f)
                    if (proximity > 0f) {
                        val r = minOf(radius*.49f, size.width*.36f)
                        val start = Offset(at.x-r,edge)
                        val end = Offset(at.x+r,edge)
                        val lift = if(top) .85.dp.toPx() else -.85.dp.toPx()
                        val spectral = Brush.linearGradient(
                            0f to Color.Transparent, .27f to style.tint.copy(.09f),
                            .49f to Color(0xffeefaff).copy(.65f), .63f to Color(0xffffdfb7).copy(.29f),
                            1f to Color.Transparent, start=start,end=end)
                        drawLine(spectral,start,end,1.dp.toPx(),alpha=amount*proximity)
                        drawLine(spectral,start+Offset(0f,lift),end+Offset(0f,lift),.8.dp.toPx(),
                            alpha=amount*proximity*.32f)
                    }
                }
            }
            if (focus) drawRect(style.tint.copy(alpha = .10f))
            return
        }
        if (style.edgeToEdge) {
            drawContent()
            if (amount > 0f && point.isSpecified && size.minDimension > 0f) {
                val radius = size.maxDimension * (.22f + .70f * amount)
                drawRect(Brush.radialGradient(listOf(style.tint.copy(.26f), style.tint.copy(.08f), Color.Transparent),
                    point, radius), alpha = amount)
                drawLine(style.tint, Offset(0f, point.y - size.height * amount),
                    Offset(0f, point.y + size.height * amount), 3.dp.toPx(), alpha = amount)
            }
            if (focus) drawRect(style.tint, style = Stroke(1.5.dp.toPx()))
            return
        }
        val radiusLimit = if (size.width > 3f * size.height) 16.dp.toPx() else 32.dp.toPx()
        val round = CornerRadius(minOf(size.minDimension * .5f, radiusLimit))
        if (abs(displacement) <= .001f || size.minDimension <= 0f) {
            drawContent()
            if (focus) drawRoundRect(style.tint, cornerRadius = round, style = Stroke(1.5.dp.toPx()))
            return
        }
        val light = Offset(point.x.coerceIn(0f, size.width), point.y.coerceIn(0f, size.height))
        val lift = if (style.still || !style.lift || size.height > 96.dp.toPx()) 0f else displacement
        val dx = (if (style.restrainedPull) navigationGlassPull(navigationPull.value.x, 8.dp.toPx())
            else glassPull(point.x - origin.x, 8.dp.toPx())) * lift
        val dy = (if (style.restrainedPull) navigationGlassPull(navigationPull.value.y, 6.dp.toPx())
            else glassPull(point.y - origin.y, 6.dp.toPx())) * lift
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
        val shiftX = if (row) (dx * .22f).coerceIn(-room * .35f, room * .35f) else dx + pressX * 1.8.dp.toPx() * lift
        val shiftY = if (row) (dy * .19f).coerceIn(-room * .35f, room * .35f) else dy + pressY * 1.4.dp.toPx() * lift
        // Translate the rim with the content. A second inset by the drag distance cuts into the labels.
        val insetX = room
        val insetY = room
        val face = Size(size.width - 2f * insetX, size.height - 2f * insetY)
        withTransform({
            translate(shiftX, shiftY)
            if (!row) {
                // The side under the finger leads. Preserve volume across the short axis.
                val pullX = (abs(dx) / size.width).coerceAtMost(.12f)
                val pullY = (abs(dy) / size.height).coerceAtMost(.12f)
                val pivot = center - Offset(size.width * pressX, size.height * pressY) * .27f
                scale(
                    1f + growth / size.width + pullX - .35f * pullY,
                    1f + growth / size.height + pullY - .35f * pullX,
                    pivot,
                )
            } else {
                scale(1f - .006f * lift, 1f - .012f * lift, center)
            }
        }) {
            this@draw.drawContent()
            if (amount <= .001f || face.minDimension <= 0f) return@withTransform
            // Small controls own their silhouette. A 48dp indication must not paint
            // another button around a 32dp circle, a hexagonal glyph or a clear icon.
            if (compact) {
                // A small glint tracks the finger over the existing silhouette.
                val radius = size.minDimension * .32f
                val at = center + (light - center) * .46f
                val opposite = center - (light - center) * .36f
                val thickness = radius * (.25f + .14f * amount)
                drawOval(
                    Brush.radialGradient(listOf(style.tint, Color.Transparent), opposite, radius),
                    opposite - Offset(radius, thickness),
                    Size(radius * 2f, thickness * 2f),
                    alpha = .15f * amount,
                )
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
                // A moving leading glint and a dimmer counter-reflection on the opposite rim.
                val breathe = if (style.still) 0f else (depth.velocity / 18f).coerceIn(-1f, 1f)
                val caustic = light + Offset(dx * 1.4f, dy) - Offset(radius * .28f * breathe, 0f)
                val counter = center - (caustic - center) * .78f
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
                        listOf(Color.White.copy(alpha = .88f), style.tint.copy(alpha = .16f)),
                        counter,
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
