package me.rerere.rikkahub.ui.components.ai

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.TAU
import me.rerere.rikkahub.ui.pages.software.visual.fourStar
import me.rerere.rikkahub.ui.pages.software.visual.halo
import me.rerere.rikkahub.ui.pages.software.visual.rememberAmbientSeconds
import me.rerere.rikkahub.ui.pages.software.visual.stellarLens

/**
 * Outer sweep is measured usage. The inward spiral only indicates activity, never percent complete.
 */
@Composable
internal fun ContextOrbit(
    fraction: Float?,
    compressing: Boolean,
    modifier: Modifier,
    interactive: Boolean = false,
) {
    val p = Infoset.palette
    val quiet = Infoset.env.lowGpu || Infoset.env.thermalSevere || Infoset.env.reducedMotion
    val clock = if (!quiet) rememberAmbientSeconds() else null
    var longitude by remember { mutableFloatStateOf(0f) }
    val rotatePlanet =
        if (interactive && !compressing)
            Modifier.pointerInput(Unit) {
                detectHorizontalDragGestures { change, dx ->
                    longitude = (longitude + TAU * dx / size.width.coerceAtLeast(1)) % TAU
                    change.consume()
                }
            }
        else Modifier
    Canvas(modifier.then(rotatePlanet)) {
        val r = size.minDimension * .46f
        val used = fraction?.coerceIn(0f, 1f)
        val elapsed = clock?.value ?: 0f
        if (used != null) {
            repeat(60) { index ->
                val a = TAU * index / 60f
                val dir = Offset(sin(a), -cos(a))
                drawLine(
                    if (index / 60f < used) p.gold else p.line2,
                    center + dir * r * (if (index % 5 == 0) .87f else .93f),
                    center + dir * r * .98f,
                    .65.dp.toPx(),
                )
            }
            drawCircle(p.line, r, style = Stroke(1.55.dp.toPx()))
            drawArc(
                p.accent,
                -90f,
                used * 360f,
                false,
                center - Offset(r, r),
                Size(2 * r, 2 * r),
                style = Stroke(1.8.dp.toPx()),
            )
            if (used > 0f) {
                val tip = center + Offset(sin(used * TAU), -cos(used * TAU)) * r
                fourStar(tip, 2.7.dp.toPx(), p.accent, glow = p.glow)
            }
        }
        halo(center, r, p.accent, .29f)
        rotate(-24f) {
            val radius = r * if (used == null) 1.04f else .83f
            val h = radius * .46f
            drawOval(
                p.line2,
                center - Offset(radius, h),
                Size(2 * radius, 2 * h),
                style = Stroke(.8.dp.toPx()),
            )
            for (i in 0 until 38) {
                val distance = 1f - ((elapsed * .56f + i / 38f) % 1f)
                val angle = distance * TAU * 1.7f + (i % 2) * TAU * .5f
                val at =
                    center +
                        Offset(cos(angle), sin(angle) * .46f) * (radius * (.19f + .82f * distance))
                drawCircle(
                    p.accent,
                    (.42f + .64f * (1f - distance)).dp.toPx(),
                    at,
                    alpha = sin(distance * TAU * .5f).coerceIn(0f, 1f),
                )
            }
        }
        if (compressing) {
            // Grow the pair from the remnant, then merge them. Position, brightness and
            // angular velocity all agree across the loop boundary, including the tails.
            val phase = if (quiet) .45f else (elapsed / 5.2f) % 1f
            fun separation(t: Float) = .5f - .5f * cos(t * TAU)
            val spread = separation(phase)
            val energy = 1f - spread
            for (i in 0..1) {
                val color = if (i == 0) p.gold else p.accent
                for (j in (if (quiet) 0 else 35) downTo 0) {
                    val u = phase - j * .0048f
                    val d = separation(u)
                    val angle = u * TAU * 3f + sin(u * TAU) * .82f + i * TAU * .5f
                    val at = center + Offset(cos(angle), .63f * sin(angle)) * r * .78f * d
                    val fade = (1f - j / 36f) * d
                    if (j == 0) {
                        halo(at, r * .34f, color, .8f * fade)
                        drawCircle(color, r * .113f, at, alpha = fade)
                        fourStar(at, r * .18f, Color.White, fade)
                    } else drawCircle(color, r * .039f, at, alpha = fade)
                }
            }
            val wave = 1f - energy * energy
            drawCircle(
                p.gold,
                r * (.2f + .82f * wave),
                alpha = wave * energy * 1.8f,
                style = Stroke(1.2.dp.toPx()),
            )
            halo(center, r * .71f, p.glow, energy * .8f)
            stellarLens(
                center,
                r * (.11f + .22f * energy),
                phase * TAU * 2f,
                .36f,
                p.accent,
                p.gold,
            )
            fourStar(center, r * .68f, p.gold, energy * energy * energy)
            return@Canvas
        }
        if (used != null) {
            val tilt = sin(elapsed * .8f + longitude)
            val source = center + Offset(.22f * tilt, -.18f) * r
            val shadow = center + Offset(-.21f * tilt, .66f) * r
            drawOval(
                Brush.radialGradient(
                    listOf(p.accent.copy(.48f), Color.Transparent),
                    shadow,
                    r * .48f,
                ),
                shadow - Offset(.48f, .07f) * r,
                Size(r * .96f, r * .14f),
            )
            drawCircle(
                Brush.radialGradient(
                    listOf(Color.White, p.glow, p.accent, p.abyss),
                    source,
                    r * .68f,
                ),
                r * .53f,
            )
            drawCircle(p.abyss, r * .53f, alpha = used * .84f)
            rotate(tilt * 21f) {
                repeat(8) { i ->
                    val ratio = cos(elapsed * .64f + longitude + i * TAU / 16f)
                    val w = r * .51f * kotlin.math.abs(ratio)
                    drawOval(
                        p.glow,
                        center - Offset(w, r * .52f),
                        Size(2 * w, r * 1.04f),
                        alpha = .25f,
                        style = Stroke(.64.dp.toPx()),
                    )
                }
                val ring = Offset(.79f, .28f) * r
                drawArc(
                    p.gold,
                    0f,
                    180f,
                    false,
                    center - ring,
                    Size(ring.x * 2, ring.y * 2),
                    style = Stroke(1.3.dp.toPx()),
                )
            }
            fourStar(source, r * .11f, Color.White)
            return@Canvas
        }
        stellarLens(center, r * .52f, elapsed * .47f + longitude, .4f, p.accent, p.gold)
    }
}
