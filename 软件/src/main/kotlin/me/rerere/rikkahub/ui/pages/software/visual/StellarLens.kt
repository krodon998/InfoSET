package me.rerere.rikkahub.ui.pages.software.visual

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import kotlin.math.*

/** Two staggered pentagonal belts and two poles. Project, cull and light the twenty faces. */
internal fun DrawScope.stellarLens(
    at: Offset,
    r: Float,
    spin: Float,
    tilt: Float,
    blue: Color,
    gold: Color,
    light: Float = 1f,
) {
    if (r <= 0f || light <= 0f) return
    val ct = cos(tilt)
    val st = sin(tilt)
    val vertices =
        Array(12) { i ->
            val a = spin + i * TAU / 5f + if (i >= 5) TAU / 10f else 0f
            val y =
                when (i) {
                    10 -> -1f
                    11 -> 1f
                    else -> if (i < 5) -.447214f else .447214f
                }
            val belt = if (i >= 10) 0f else .894427f
            val z = belt * sin(a)
            val scale = r * 4.4f / (4.4f - z * ct - y * st)
            at + Offset(belt * cos(a), y * ct - z * st) * scale
        }
    halo(at, 1.9f * r, blue, .46f * light)
    val path = Path()
    val dark = Color(0xFF071437)
    fun face(a: Int, b: Int, c: Int) {
        val p = vertices[a]
        val q = vertices[b]
        val v = vertices[c]
        val cross = (q.x - p.x) * (v.y - p.y) - (q.y - p.y) * (v.x - p.x)
        if (cross <= 0f) return
        val middle = (p + q + v) / 3f
        val normal = (middle - at) / r
        val diffuse = (.5f - normal.x * .46f - normal.y * .54f).coerceIn(0f, 1f)
        val gleam = (1f - ((normal - Offset(-.23f, -.34f)).getDistance() * 2.4f)).coerceIn(0f, 1f)
        val gem = lerp(lerp(dark, blue, diffuse), Color.White, gleam)
        path.reset()
        path.moveTo(p.x, p.y)
        path.lineTo(q.x, q.y)
        path.lineTo(v.x, v.y)
        path.close()
        drawPath(
            path,
            Brush.linearGradient(listOf(lerp(gem, gold, .14f), lerp(gem, dark, .49f)), p, v),
            alpha = light,
        )
        drawPath(
            path,
            Color.White,
            alpha = light * (.26f + .65f * gleam),
            style = Stroke((r * .012f).coerceAtLeast(.45f)),
        )
        drawLine(Color.White, p, middle, .45.dp.toPx(), alpha = .23f * light)
        if (gleam > .24f) fourStar(middle, r * .38f, Color.White, gleam * light)
    }
    for (i in 0 until 5) {
        val j = (i + 1) % 5
        face(10, i, j)
        face(i, 5 + i, j)
        face(j, 5 + i, 5 + j)
        face(11, 5 + j, 5 + i)
    }
    halo(at - Offset(.18f, .24f) * r, r * .67f, Color.White, .36f * light)
    fourStar(at - Offset(.18f, .24f) * r, r * .28f, Color.White, .92f * light)
}

/** A bright rim passes behind the sphere, then crosses its near face. */
internal fun DrawScope.ringedWorld(
    at: Offset,
    r: Float,
    phase: Float,
    ink: Color,
    gold: Color,
    opacity: Float,
) {
    if (r <= 0f || opacity <= 0f) return
    rotate(-24f + sin(phase) * 9f, at) {
        val rim = Offset(1.72f, .43f) * r
        val box = Size(2f * rim.x, 2f * rim.y)
        halo(at, r * 1.85f, ink, .58f * opacity)
        drawOval(gold, at - rim, box, alpha = opacity * .68f, style = Stroke(r * .064f))
        drawCircle(
            Brush.radialGradient(
                listOf(Color.White, ink, Color(0xFF081534)),
                at - Offset(.38f, .44f) * r,
                r * 1.3f,
            ),
            r,
            at,
            alpha = opacity,
        )
        for (n in 0..3) {
            val d = 1f - n * .052f
            drawArc(
                if (n == 0) Color.White else gold,
                0f,
                180f,
                false,
                at - rim * d,
                Size(box.width * d, box.height * d),
                alpha = opacity * (1f - n * .15f),
                style = Stroke(r * .039f),
            )
        }
        fourStar(
            at + Offset(rim.x * cos(phase), rim.y * abs(sin(phase))),
            r * .29f,
            Color.White,
            opacity,
        )
    }
}
