package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.sin

/** Cached radial falloffs in the local frame of a short piece of spiral arm.
 * No particle here is a memory or a hit target. */
internal class SpiralClouds(identity: Color) {
    private fun halo(center: Color, rim: Color): Brush = Brush.radialGradient(
        0f to center,
        .36f to rim.copy(alpha = .58f),
        .72f to rim.copy(alpha = .15f),
        1f to rim.copy(alpha = 0f),
        center = Offset.Zero,
        radius = 1f,
    )

    private val ionized = halo(lerp(identity, Color.White, .70f), identity)
    private val rose = halo(Color(0xFFFFEDDB), Color(0xFFDA648F))
    private val shadow = halo(Color(0xFF000419), Color(0xFF14142F))

    fun draw(
        scope: DrawScope,
        previous: Offset,
        at: Offset,
        nucleus: Offset,
        extent: Float,
        opening: Float,
        opacity: Float,
        step: Int,
        arm: Int,
        phase: Float,
        seconds: Float,
        focused: Boolean,
    ) = with(scope) {
        val tangent = at - previous
        val length = tangent.getDistance()
        if (length < .15f) return@with
        val u = step / 96f
        val seed = phase * 6.2831855f + step * 1.197f + arm * 2.713f
        val shimmer = cloudLuminance(seconds, seed, u)
        val drift = .21f * sin(seconds * .39f + seed)
        val point = at + tangent * drift
        val angle = atan2(tangent.y, tangent.x) * (180f / PI.toFloat())
        val radius = (extent * (.051f + .08f * u) + length * 1.35f).coerceIn(1f, 50.dp.toPx())
        val width = radius * (.15f + .40f * opening)
        val intensity = opacity * shimmer
        val warm = sin(seed * 3.7f) > .49f
        // Stack cool reflection clouds and rose knots on alternate stretches.
        withTransform({
            translate(point.x, point.y)
            rotate(angle, Offset.Zero)
            scale(radius, width, Offset.Zero)
        }) {
            drawCircle(if (warm) rose else ionized, 1f, Offset.Zero, alpha = intensity * if (focused) .36f else .26f)
        }
        if (!focused) return@with
        val lane = point + (nucleus - point) * (.07f + .03f * sin(seed))
        withTransform({
            translate(lane.x, lane.y)
            rotate(angle, Offset.Zero)
            scale(radius * 1.13f, width * .34f, Offset.Zero)
        }) {
            drawCircle(shadow, 1f, Offset.Zero, alpha = intensity * .57f)
        }
        if (warm) {
            val knot = point - tangent * .63f
            withTransform({
                translate(knot.x, knot.y)
                scale(width * .4f, width * .4f, Offset.Zero)
            }) {
                drawCircle(rose, 1f, Offset.Zero, alpha = intensity * .6f)
            }
        }
    }
}

// A density wave brightens the inner arm first. The fine structure drifts on a
// second period so neighbouring knots never turn on and off as a single stripe.
internal fun cloudLuminance(seconds: Float, seed: Float, radius: Float): Float {
    val wave = sin(seconds * .96f - radius * 13f)
    val eddy = sin(seconds * (.43f + .41f * radius) + seed)
    return (.60f + .23f * wave + .17f * eddy).coerceIn(0f, 1f)
}
