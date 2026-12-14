package me.rerere.rikkahub.ui.components.ai

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.TAU
import me.rerere.rikkahub.ui.pages.software.visual.fourStar
import me.rerere.rikkahub.ui.pages.software.visual.halo
import me.rerere.rikkahub.ui.pages.software.visual.rememberAmbientSeconds
import kotlin.math.cos
import kotlin.math.sin

/** Outer sweep is measured usage. The inward spiral only indicates activity, never percent complete. */
@Composable
internal fun ContextOrbit(fraction: Float?, compressing: Boolean, modifier: Modifier) {
    val p = Infoset.palette
    val quiet = Infoset.env.lowGpu || Infoset.env.thermalSevere || Infoset.env.reducedMotion
    val clock = if (compressing && !quiet) rememberAmbientSeconds() else null
    Canvas(modifier) {
        val r = size.minDimension * .46f
        val used = fraction?.coerceIn(0f, 1f)
        val elapsed = clock?.value ?: 0f
        if (used != null) {
            drawCircle(p.line, r, style = Stroke(1.55.dp.toPx()))
            drawArc(p.accent, -90f, used * 360f, false, center - Offset(r, r), Size(2 * r, 2 * r), style = Stroke(1.8.dp.toPx()))
            if (used > 0f) {
                val tip = center + Offset(sin(used * TAU), -cos(used * TAU)) * r
                fourStar(tip, 2.7.dp.toPx(), p.accent, glow = p.glow)
            }
        }
        halo(center, r, p.accent, .29f)
        rotate(-24f) {
            val radius = r * if (used == null) 1.04f else .83f
            val h = radius * .46f
            drawOval(p.line2, center - Offset(radius, h), Size(2 * radius, 2 * h), style = Stroke(.8.dp.toPx()))
            for (i in 0 until 38) {
                val distance = 1f - ((elapsed * .56f + i / 38f) % 1f)
                val angle = distance * TAU * 1.7f + (i % 2) * TAU * .5f
                val at = center + Offset(cos(angle), sin(angle) * .46f) * (radius * (.19f + .82f * distance))
                drawCircle(p.accent, (.42f + .64f * (1f - distance)).dp.toPx(), at, alpha = 1f - .68f * distance)
            }
        }
        drawCircle(p.abyss, r * .235f)
        fourStar(center, r * (.19f + .042f * sin(elapsed * 6f)), Color.White)
    }
}
