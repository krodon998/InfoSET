package me.rerere.rikkahub.ui.components.message

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.unit.dp
import kotlin.math.*
import me.rerere.rikkahub.ui.pages.software.visual.*

/** Chips break off each satellite's inner edge, arc back toward the star, then go dark. */
internal fun DrawScope.orbitDust(
    pole: Offset,
    points: List<Offset>,
    p: InfosetPalette,
    retreat: Float,
) {
    points.forEachIndexed { i, node ->
        val delta = node - pole
        val tangent = Offset(-delta.y, delta.x)
        repeat(9) { k ->
            val t = window(retreat, .015f * k, .76f + .03f * k)
            if (t <= 0f || t >= 1f) return@repeat
            val scatter = Offset(cos(k * 2.4f), sin(k * 2.4f)) * 24.dp.toPx()
            val at =
                pole +
                    (delta + scatter) * (1f - t) +
                    tangent * (sin(t * 3.14159f) * (.13f + .033f * k))
            val tint = if ((i + k) % 3 == 0) p.gold else p.accent
            val fade = sin(t * 3.14159f)
            drawLine(tint, at, at + delta * .075f, .92.dp.toPx(), alpha = .76f * fade)
            fourStar(at, (1.6f + k % 4).dp.toPx(), tint, fade)
        }
    }
}
