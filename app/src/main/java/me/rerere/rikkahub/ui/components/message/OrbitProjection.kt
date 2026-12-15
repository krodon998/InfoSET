package me.rerere.rikkahub.ui.components.message

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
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
    val progress = approach * (.26f + .74f * exit)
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
    fun polar(a: Float) = Offset(cos(a), sin(a))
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
            // Locking brackets and a short series of azimuth marks on the capture plane.
            repeat(4) { i ->
                val a = TAU * (.125f + i * .25f)
                val v = polar(a)
                val pin = from + v * radius * (1.41f - .23f * approach)
                drawLine(color, pin, pin - Offset(v.x, 0f) * radius * .38f, 1.6.dp.toPx(), alpha = strength)
                drawLine(color, pin, pin - Offset(0f, v.y) * radius * .38f, 1.6.dp.toPx(), alpha = strength)
            }
            rotate(-26f, from) {
                repeat(24) { j ->
                    val a = j * TAU / 24f
                    val tick = Offset(cos(a), .36f * sin(a)) * radius
                    drawLine(color, from + tick * 1.71f, from + tick * if (j % 3 == 0) 1.93f else 1.79f,
                        1.dp.toPx(), alpha = strength)
                }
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
                val d = dir * radius * 1.55f
                for (sign in listOf(-1f, 1f)) {
                    val edge = side * (sign * radius * .34f * approach)
                    val plane = Path().apply {
                        moveTo(carrier.x - d.x, carrier.y - d.y)
                        lineTo(carrier.x + edge.x, carrier.y + edge.y)
                        lineTo(carrier.x + d.x, carrier.y + d.y)
                        close()
                    }
                    val hue = if (sign < 0f) p.glow else p.gold
                    drawPath(plane, hue, alpha = .45f * strength)
                    drawPath(plane, hue, alpha = strength, style = Stroke(.75.dp.toPx()))
                }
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
            repeat(8) { i ->
                val tail = from + polar(a - .12f * (i + 1)) * radius * 1.3f
                drawCircle(p.gold, (2f - i * .2f).dp.toPx(), tail, alpha = strength * (1f - i / 8f))
            }
            ringedWorld(pos, 10.dp.toPx(), a, p.gold, p.accent, strength)
        }
        OrbitEffect.Translate -> {
            // A moving terminator refracts the original body into a second atmosphere.
            val boundary = radius * (.54f * sin(time * 2f) + 1.2f * (1f - approach))
            rotate(-21f, from) {
                val disk = Path().apply { addOval(androidx.compose.ui.geometry.Rect(from, radius)) }
                clipPath(disk) {
                    clipRect(from.x + boundary, from.y - radius, from.x + radius * 2f, from.y + radius) {
                        stellarLens(from, radius * .93f, time * 1.7f, .76f, Color(0xFFA389FF), p.gold, strength)
                    }
                }
                for (i in -1..1) {
                    val slice = from + Offset(boundary + i * 2.dp.toPx(), 0f)
                    val h = Offset(0f, radius * 1.1f)
                    val tint = when (i) {
                        -1 -> p.gold
                        0 -> Color.White
                        else -> Color(0xFF9D83F7)
                    }
                    drawLine(tint, slice - h, slice + h, 1.15.dp.toPx(), alpha = strength * .87f)
                }
            }
        }
        OrbitEffect.Renew ->
            repeat(2) { n ->
                val a = radius * 1.32f
                val heading = (time * 167f + n * 180f + 136f) * TAU / 360f
                val radial = polar(heading)
                val tip = from + radial * a
                val stem = tip - Offset(-radial.y, radial.x) * radius * .29f
                for (k in listOf(-1f, 1f)) {
                    drawLine(p.gold, tip, stem + radial * radius * (.18f * k), 2.dp.toPx(),
                        cap = StrokeCap.Round, alpha = strength)
                }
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
        OrbitEffect.Save -> {
            repeat(8) { i ->
                val axis = polar(i * TAU / 8f + time * .25f)
                val point = from + axis * radius * (1.28f + pulse * .18f)
                drawLine(color, from + axis * radius * .9f, point, 1.dp.toPx(), alpha = strength)
                fourStar(point, 3.dp.toPx(), p.gold, strength)
            }
            fourStar(from, radius * (.63f + pulse * .42f), p.gold, strength, p.gold)
        }
        OrbitEffect.Select ->
            repeat(4) { i ->
                val theta = i * TAU * .25f + time * .25f
                val vertex = from + polar(theta) * radius * 1.19f
                drawLine(p.gold, vertex, from + polar(theta + TAU * .25f) * radius * 1.19f,
                    1.25.dp.toPx(), alpha = strength)
                drawCircle(color, 6.dp.toPx(), vertex, alpha = strength, style = Stroke(1.dp.toPx()))
                fourStar(
                    vertex,
                    radius * .24f,
                    color,
                    strength,
                    p.glow,
                )
            }
        OrbitEffect.Edit -> {
            val end = .52f + .46f * sin(time * 2.1f)
            fun trace(f: Float) = from + Offset(2f * f - 1f, .67f - 1.15f * f + .23f * sin(f * TAU * 2f)) * radius
            repeat(26) { i ->
                drawLine(p.gold, trace(i * end / 26f), trace((i + 1) * end / 26f), 2.dp.toPx(),
                    cap = StrokeCap.Round, alpha = strength * (.35f + .65f * i / 26f))
            }
            val head = trace(end)
            drawLine(color, head, head + Offset(.6f, -.83f) * radius, 3.dp.toPx(), alpha = strength)
            fourStar(head, radius * .45f, Color.White, strength, p.glow)
        }
    }
}


/** Chips break off each satellite's inner edge, arc back toward the star, then go dark. */
internal fun DrawScope.orbitDust(pole: Offset, points: List<Offset>, p: InfosetPalette, retreat: Float) {
    points.forEachIndexed { i, node ->
        val delta = node - pole
        val tangent = Offset(-delta.y, delta.x)
        repeat(9) { k ->
            val t = window(retreat, .015f * k, .76f + .03f * k)
            if (t <= 0f || t >= 1f) return@repeat
            val scatter = Offset(cos(k * 2.4f), sin(k * 2.4f)) * 24.dp.toPx()
            val at = pole + (delta + scatter) * (1f - t) + tangent * (sin(t * 3.14159f) * (.13f + .033f * k))
            val tint = if ((i + k) % 3 == 0) p.gold else p.accent
            val fade = sin(t * 3.14159f)
            drawLine(tint, at, at + delta * .075f, .92.dp.toPx(), alpha = .76f * fade)
            fourStar(at, (1.6f + k % 4).dp.toPx(), tint, fade)
        }
    }
}
