package me.rerere.rikkahub.ui.pages.software.visual

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp

/** The finger and the object it samples stay coincident even when the lens reaches a screen edge. */
internal fun lensCenter(x: Float, width: Float, half: Float): Float {
    val margin = half.coerceIn(0f, width * .5f)
    return x.coerceIn(margin, width - margin)
}

/** Inspect the live orbit plane. Record the original scene once, outside its own optical pass. */
@Composable
internal fun Modifier.skyLoupe(top: Float): Modifier {
    val p = Infoset.palette
    val env = Infoset.env
    if (env.lowGpu || env.thermalSevere) return this
    val layer = rememberGraphicsLayer()
    val feedback = LocalHapticFeedback.current
    var active by remember { mutableStateOf(false) }
    val sample = remember { mutableStateOf(Offset.Zero) }
    val lift = animateFloatAsState(
        if (active) 1f else 0f,
        if (env.reducedMotion) snap() else spring(.78f, if (active) 670f else 510f),
        label = "Orbital loupe",
    )
    return pointerInput(top) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (down.position.y < top) return@awaitEachGesture
            val held = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
            if (held.id != down.id) return@awaitEachGesture
            try {
                sample.value = held.position
                active = true
                feedback.performHapticFeedback(HapticFeedbackType.LongPress)
                // After acquisition the inspection owns release, including on a planet label.
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val point = event.changes.firstOrNull { it.id == down.id } ?: break
                    val at = point.position
                    if (event.changes.size > 1 || point.isConsumed ||
                        at.x !in 0f..size.width.toFloat() || at.y !in top..size.height.toFloat()) {
                        active = false
                    }
                    point.consume()
                    if (!point.pressed) break
                    if (active) sample.value = at
                }
            } finally {
                active = false
            }
        }
    }.drawWithContent {
        val amount = lift.value.coerceIn(0f, 1f)
        if (amount < .005f || size.minDimension < 94.dp.toPx()) {
            drawContent()
            return@drawWithContent
        }
        layer.record { this@drawWithContent.drawContent() }
        drawLayer(layer)
        val at = sample.value
        val half = minOf(size.width * .26f, 65.dp.toPx()) * amount
        val high = 40.dp.toPx() * amount
        val x = lensCenter(at.x, size.width, half + 3.dp.toPx())
        val y = maxOf(high + 4.dp.toPx(), at.y - 83.dp.toPx() * amount)
        val lens = Offset(x, y)
        val extent = Size(half * 2, high * 2)
        val start = lens - Offset(half, high)
        val corner = CornerRadius(high * .89f)
        val tilt = ((at.x - x) / half).coerceIn(-1f, 1f)
        drawLine(p.line2, at, lens, .85.dp.toPx(), alpha = .57f * amount)
        drawCircle(p.accent, 7.dp.toPx(), at, style = Stroke(.85.dp.toPx()), alpha = amount)
        drawRoundRect(p.abyss, start + Offset(0f, 3.dp.toPx()), extent, corner, alpha = .14f * amount)
        val rim = Path()
        // The outer annulus bends the image more steeply. The inner field keeps type legible.
        for (pass in 0..2) {
            val d = pass * 2.25.dp.toPx() * amount
            rim.reset()
            rim.addRoundRect(
                RoundRect(start.x + d, start.y + d, x + half - d, y + high - d, CornerRadius(corner.x - d))
            )
            clipPath(rim) {
                drawRect(p.base)
                val zoom = 1f + amount * (.84f - .13f * pass)
                withTransform({
                    translate(lens.x - at.x, lens.y - at.y)
                    scale(zoom, zoom, pivot = at)
                }) {
                    drawLayer(layer)
                }
                if (pass == 0) drawRect(p.accent, alpha = .19f)
                if (pass == 1) drawRect(Color.White, alpha = .16f)
            }
        }
        val light = Brush.linearGradient(
            listOf(Color.White, p.ice, p.steel, p.accent, Color.White, p.gold),
            start,
            start + Offset(extent.width, extent.height),
        )
        drawRoundRect(light, start, extent, corner, alpha = amount * .84f, style = Stroke(1.05.dp.toPx()))
        val glint = Size(half * 1.04f, high * .105f)
        drawOval(Color.White, lens - Offset(half * (.52f + .17f * tilt), high * .94f), glint, alpha = .92f * amount)
        drawOval(Color.White, lens + Offset(half * (-.52f + .17f * tilt), high * .825f), glint, alpha = .82f * amount)
    }
}
