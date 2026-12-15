package me.rerere.rikkahub.ui.components.message

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.unit.dp
import kotlin.math.*
import me.rerere.rikkahub.ui.pages.software.visual.*

/** The pressed message is represented by one core. All previews can retreat without committing. */
internal fun DrawScope.projectOrbit(
    kind: OrbitEffect,
    from: Offset,
    to: Offset,
    finger: Offset,
    p: InfosetPalette,
    time: Float,
    approach: Float,
    exit: Float,
    still: Boolean,
) {
    val strength = approach * (1f - exit)
    if (strength <= 0f) return
    val radius = 31.dp.toPx()
    val delta = to - from
    val dir = delta / delta.getDistance().coerceAtLeast(1f)
    val side = Offset(-dir.y, dir.x)
    val bend = ((finger - to).x * side.x + (finger - to).y * side.y).coerceIn(-radius, radius)
    val color =
        when (kind) {
            OrbitEffect.Remove -> p.signal
            OrbitEffect.Save,
            OrbitEffect.React -> p.gold
            else -> p.accent
        }
    val progress = approach * (.32f + .68f * exit)
    val carrier = from + delta * progress
    val pulse = if (still) .5f else .5f + .5f * sin(time * 4.5f)
    for (j in 0..(if (still) 15 else 55)) {
        val u = (j / (if (still) 16f else 56f) + time * .33f) % 1f
        val h = sin(u * TAU * .5f)
        val wave = sin(2f * TAU * u - time * 3.1f) * radius * .22f
        val point = from + delta * u + side * ((bend + wave) * h)
        drawCircle(
            if (j % 3 == 0) p.gold else color,
            (.6f + 1.1f * u).dp.toPx(),
            point,
            alpha = h * strength,
        )
    }
    when (kind) {
        OrbitEffect.Remove -> {
            val r = radius * (1.23f + .16f * pulse)
            rotate(-23f, to) {
                halo(to, r * 2f, color, .6f * strength)
                drawCircle(Color(0xFF01030D), r * .82f, to, alpha = strength)
                repeat(6) { k ->
                    val a = r * (1f + k * .093f)
                    val b = a * .32f
                    drawArc(
                        if (k % 2 == 0) p.gold else color,
                        time * 165f + k * 41f,
                        226f,
                        false,
                        to - Offset(a, b),
                        Size(2f * a, 2f * b),
                        alpha = strength * (.92f - k * .117f),
                        style = Stroke((2.6f - k * .28f).dp.toPx()),
                    )
                }
            }
            repeat(19) { i ->
                val u = (time * .73f + i / 19f) % 1f
                val at = from + delta * u + side * (r * sin(u * TAU * 1.7f + i) * .25f)
                drawCircle(
                    p.gold,
                    (1.5f - .85f * u).dp.toPx(),
                    at,
                    alpha = strength * sin(u * TAU * .5f),
                )
            }
        }
        OrbitEffect.Quote -> {
            rotate(-26f, from) {
                repeat(3) { i ->
                    val a = radius * (1.2f + .19f * i + .12f * pulse)
                    val b = a * .36f
                    drawArc(
                        p.gold,
                        time * 47f + i * 120f,
                        245f,
                        false,
                        from - Offset(a, b),
                        Size(a * 2, b * 2),
                        alpha = strength,
                        style = Stroke((1.74f - .47f * i).dp.toPx()),
                    )
                }
            }
        }
        OrbitEffect.Copy,
        OrbitEffect.Fork -> {
            if (kind == OrbitEffect.Fork) {
                val d = dir * radius * 1.5f
                drawLine(
                    Brush.linearGradient(
                        listOf(Color.Transparent, p.gold, Color.Transparent),
                        carrier - d,
                        carrier + d,
                    ),
                    carrier - d,
                    carrier + d,
                    2.dp.toPx(),
                    alpha = strength,
                )
            }
            for (sign in listOf(-1f, 1f)) {
                val twin = carrier + side * (radius * sign * (.85f + .22f * pulse) * approach)
                val hue = if (sign > 0f) p.gold else p.accent
                if (kind == OrbitEffect.Copy)
                    ringedWorld(twin, 13.dp.toPx(), time * sign, hue, p.gold, strength)
                else stellarLens(twin, 17.dp.toPx(), time * sign, .45f, hue, p.gold, strength)
            }
        }
        OrbitEffect.React -> {
            val a = time * 2.7f
            val pos = from + Offset(cos(a), sin(a)) * radius * 1.3f
            drawCircle(
                color,
                radius * 1.3f,
                from,
                alpha = .55f * strength,
                style = Stroke(1.dp.toPx()),
            )
            ringedWorld(pos, 10.dp.toPx(), a, p.gold, p.accent, strength)
        }
        OrbitEffect.Translate ->
            stellarLens(from, radius * .91f, time * 1.7f, .76f, Color(0xFFA389FF), p.gold, strength)
        OrbitEffect.Renew ->
            repeat(2) { n ->
                val a = radius * 1.32f
                drawArc(
                    color,
                    time * 167f + n * 180f,
                    136f,
                    false,
                    from - Offset(a, a),
                    Size(2f * a, 2f * a),
                    alpha = strength,
                    style = Stroke(2.dp.toPx()),
                )
            }
        OrbitEffect.Save -> fourStar(from, radius * (.9f + pulse * .54f), p.gold, strength, p.gold)
        OrbitEffect.Select ->
            repeat(4) { i ->
                val theta = i * TAU * .25f + time * .25f
                fourStar(
                    from + Offset(cos(theta), sin(theta)) * radius * 1.19f,
                    radius * .24f,
                    color,
                    strength,
                    p.glow,
                )
            }
        OrbitEffect.Edit -> fourStar(carrier, radius * .55f, color, strength, p.glow)
    }
}
