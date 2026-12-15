package me.rerere.rikkahub.ui.pages.software

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.unit.dp
import kotlin.math.*
import me.rerere.rikkahub.ui.pages.software.visual.TAU
import me.rerere.rikkahub.ui.pages.software.visual.fourStar
import me.rerere.rikkahub.ui.pages.software.visual.halo
import me.rerere.rikkahub.ui.pages.software.visual.stellarLens

internal val midnight = Color(0xFF050D21)
internal val moonlight = Color(0xFFB9DEFF)
internal val sun = Color(0xFFFFD99A)
private val cobalt = Color(0xFF4277EC)
private val ice = Color(0xFF78CAFF)

private fun ray(theta: Float) = Offset(cos(theta), sin(theta))

internal fun DrawScope.observatory(
    hours: Float,
    event: SkyEvent?,
    time: Float,
    flight: Float,
    reveal: Float,
    quiet: Boolean,
) {
    val r = size.minDimension * .43f
    if (r < 1f) return
    val turn = -hours * TAU / 24f
    val f = if (event == null) 0f else reveal
    val warp = sin(flight * TAU * .5f).coerceAtLeast(0f)
    val scale = 1f + .11f * warp + .045f * f
    val opacity = 1f - .51f * f
    val line = .65.dp.toPx()
    val dial = r * scale
    halo(center, r * 1.3f, cobalt, .29f + .14f * warp)
    // An inclined lane of interstellar dust with three depth planes.
    rotate(-32f, center) {
        for (i in 0 until (if (quiet) 110 else 370)) {
            val z = i % 3
            val x = 3.22f * ((i * 73 % 373) / 373f - .5f)
            val y = .16f * cos(3 * x) + sin(i * 8.21f) * (.12f + z * .139f)
            val at = center + Offset(x, y + .04f * sin(turn * z + time * .15f)) * r
            if (i % 9 == 0) halo(at, r * .29f, if (i % 2 == 0) ice else Color(0xFF7772EA), .155f)
            if (i % 7 == 0) {
                val d = ray(i * 1.83f) * r * .035f
                for (k in 1..6) drawCircle(
                    moonlight,
                    .44.dp.toPx(),
                    at + d * k.toFloat(),
                    alpha = .39f,
                )
            }
            val light = (.57f + .32f * sin(time * 1.6f + i)) * (1f - warp * .74f)
            drawCircle(
                if (i % 9 == 0) sun else moonlight,
                (.39f + z * .24f).dp.toPx(),
                at,
                alpha = light,
            )
        }
    }
    for (i in 1..(if (quiet) 48 else 130)) {
        val theta = i * 2.39996f + turn * .08f
        val distance = ((i * .41421356f + flight) % 1f)
        val at = center + ray(theta) * r * (.18f + 1.4f * distance)
        val strength = sin(distance * TAU * .5f)
        val ink = if (i % 5 == 0) sun else ice
        drawLine(
            ink,
            at,
            at + ray(theta) * r * (.009f + .33f * warp * distance),
            line,
            alpha = strength * .76f,
        )
        if (i % 9 == 0) fourStar(at, r * (.016f + .015f * distance), Color.White, strength, ice)
    }
    for (i in 0..3) {
        val ratio =
            when (i) {
                0 -> 1.025f
                1 -> .994f
                2 -> .884f
                else -> .71f
            }
        drawCircle(
            if (i == 1) sun else ice,
            dial * ratio,
            alpha = opacity * (if (i == 1) .62f else .34f),
            style = Stroke(line),
        )
    }
    // Brushed, segmented bezel. Its stationary highlights slide across the hour engravings.
    val bezel =
        Brush.sweepGradient(
            listOf(ice, midnight, moonlight, cobalt, moonlight, midnight, ice),
            center,
        )
    drawCircle(bezel, dial * .936f, alpha = .24f * opacity, style = Stroke(dial * .109f))
    repeat(2) { n ->
        val rad = dial * (.695f + n * .04f)
        drawCircle(bezel, rad, alpha = opacity * .77f, style = Stroke(line * 1.5f))
    }
    rotate(turn * 360f / TAU) {
        repeat(24) { i ->
            val rad = dial * .803f
            val ink = if (i % 3 == 0) sun else moonlight
            drawArc(
                ink,
                i * 15f - 96.8f,
                13.6f,
                false,
                center - Offset(rad, rad),
                Size(rad * 2, rad * 2),
                alpha = (if (i % 3 == 0) .19f else .065f) * opacity,
                style = Stroke(.125f * dial),
            )
            if (i % 3 != 0) {
                val dir = ray(i * TAU / 24f - TAU * .25f)
                drawCircle(ink, line * 1.55f, center + dir * rad, alpha = .85f * opacity)
            }
        }
        repeat(144) { i ->
            val dir = ray(i * TAU / 144f - TAU * .25f)
            val hour = i % 6 == 0
            val major = i % 18 == 0
            val d = if (major) .886f else if (hour) .91f else .966f
            drawLine(
                if (hour) sun else ice,
                center + dir * (dial * d),
                center + dir * (dial * .99f),
                if (hour) line * 1.9f else line,
                alpha = opacity * (if (hour) .94f else .55f),
            )
            if (major) {
                val star = center + dir * (dial * .823f)
                fourStar(star, .045f * r, sun, opacity)
                drawCircle(sun, .056f * r, star, alpha = .5f * opacity, style = Stroke(line))
            }
        }
    }
    val zenith = center - Offset(0f, dial)
    halo(zenith, r * .15f, sun, .5f)
    fourStar(zenith, r * .074f, Color.White, 1f, sun)
    repeat(3) { ring ->
        val a = dial * (.57f + .07f * ring)
        val b = a * (.37f + .22f * cos(turn * .41f + ring * .64f))
        rotate(-25f + 51f * ring + 11f * sin(time * .23f + turn)) {
            drawOval(
                ice,
                center - Offset(a, b),
                Size(a * 2, b * 2),
                alpha = opacity * .56f,
                style = Stroke(line),
            )
            val angle = time * .39f + turn * (1f + ring * .45f) + ring * 2.1f
            val p = center + Offset(a * cos(angle), b * sin(angle))
            halo(p, .11f * r, ice, opacity * .64f)
            fourStar(p, .044f * r, Color.White, opacity)
        }
    }
    // The lens opens along the same rays as the approaching light.
    // Catch the index mark before braking. Its reflection reaches the top facet first.
    val glint = sin(f.rise(0f, .32f) * TAU * .5f).coerceAtLeast(0f)
    if (glint > 0f) {
        val focus = center - Offset(0f, .24f * r)
        val point = zenith + (focus - zenith) * f.rise(0f, .32f)
        drawLine(
            Brush.linearGradient(listOf(Color.Transparent, sun), zenith, point + Offset(0f, 1f)),
            zenith,
            point,
            1.dp.toPx(),
            alpha = .68f * glint,
        )
        fourStar(point, r * .083f, Color.White, glint, sun)
    }
    val lens = 1f - f.rise(.08f, .45f)
    if (lens > 0f) {
        val shadow = center + Offset(.08f * sin(turn + time * .4f), .37f) * r
        drawOval(
            Brush.radialGradient(listOf(Color.Black, Color.Transparent), shadow, r * .45f),
            shadow - Offset(.44f, .075f) * r,
            Size(.88f * r, .15f * r),
            alpha = lens * .68f,
        )
        stellarLens(
            center + Offset(0f, .025f * sin(time * 1.2f)) * r,
            r * (.282f + warp * .11f) * lens,
            turn * 1.5f + time * .56f,
            .36f + .26f * sin(time * .72f + turn),
            ice,
            sun,
            lens,
        )
    }
    val shock = f.rise(.08f, .69f)
    if (shock > 0f && shock < 1f) {
        val glow = sin(shock * TAU * .5f)
        drawCircle(ice, r * shock, alpha = glow * .78f, style = Stroke(r * .018f))
        fourStar(center, r * .79f, Color.White, glow, ice)
        // Three rings of fragments peel away on successive beats, reversible from any frame.
        val shard = Path()
        repeat(if (quiet) 0 else 32) { i ->
            val burst = (f - (i % 3) * .051f).rise(.08f, .57f)
            if (burst <= 0f || burst >= 1f) return@repeat
            val dir = ray(i * 2.4f + burst * .46f)
            val p = center + dir * r * burst * (.52f + i % 9 * .084f)
            val side = Offset(-dir.y, dir.x) * r * .018f
            shard.apply {
                reset()
                moveTo(p.x + side.x, p.y + side.y)
                lineTo(p.x - side.x, p.y - side.y)
                lineTo(p.x + dir.x * r * .126f, p.y + dir.y * r * .126f)
                close()
            }
            drawPath(
                shard,
                if (i % 4 == 0) sun else moonlight,
                alpha = sin(burst * TAU * .5f) * .82f,
            )
        }
    }
    val light = f.rise(.21f, .64f)
    if (light <= 0f) return
    when (event) {
        SkyEvent.Eclipse -> lunarShadow(r, f, light)
        SkyEvent.Aurora -> polarLights(r, time, f, quiet)
        SkyEvent.Shower -> meteors(r, time + f, light, quiet)
        SkyEvent.Pair -> conjunction(r, time, f, light)
        null -> Unit
    }
}

private fun DrawScope.lunarShadow(r: Float, f: Float, light: Float) {
    val red = Color(0xFFEA663C)
    val moon = r * .43f
    halo(center, r * .76f, red, .78f * light)
    drawCircle(
        Brush.radialGradient(
            listOf(Color.White, sun, red),
            center - Offset(.22f, .25f) * r,
            r * .75f,
        ),
        moon,
        alpha = light,
    )
    val mask = Path().apply { addOval(androidx.compose.ui.geometry.Rect(center, moon)) }
    clipPath(mask) {
        val shadow = center + Offset(1f, -.23f) * r * (1.39f - 1.22f * f.rise(.22f, 1f))
        drawCircle(
            Brush.radialGradient(
                0f to midnight,
                .69f to Color(0xFF311F38),
                .91f to red,
                1f to Color.Transparent,
                center = shadow,
                radius = r * .62f,
            ),
            r * .62f,
            shadow,
            alpha = light,
        )
        for (i in 1..80) {
            val p = center + ray(i * 2.39996f) * moon * sqrt(i / 81f)
            drawCircle(
                if (i % 4 == 0) sun else midnight,
                moon * (.012f + .072f * abs(sin(i * 3.125f + i * i))),
                p,
                alpha = .14f * light,
            )
        }
    }
    drawCircle(sun, moon, alpha = .85f * light, style = Stroke(.86.dp.toPx()))
    fourStar(center + ray(2.68f) * moon, r * .092f, sun, light, sun)
}

private fun DrawScope.conjunction(r: Float, t: Float, f: Float, light: Float) {
    rotate(-24f) {
        val x = r * (.57f - .45f * f.rise(.3f, 1f) + .045f * sin(t * .86f))
        for (i in 0..1) {
            val ink = if (i == 0) sun else ice
            val p = center + Offset(if (i == 0) -x else x, 0f)
            halo(p, r * .57f, ink, .92f * light)
            repeat(5) { j ->
                val a = r * (.14f + j * .055f)
                drawArc(
                    ink,
                    t * 24f + j * 68f,
                    149f,
                    false,
                    p - Offset(a, a),
                    Size(2 * a, 2 * a),
                    alpha = .53f * light,
                    style = Stroke(.8.dp.toPx()),
                )
            }
            drawCircle(
                Brush.radialGradient(listOf(Color.White, ink), p, r * .113f),
                r * .107f,
                p,
                alpha = light,
            )
            fourStar(p, r * .31f, Color.White, light)
        }
        val d = Offset(r * .81f, 0f)
        drawLine(
            Brush.horizontalGradient(
                listOf(Color.Transparent, sun, Color.White, ice, Color.Transparent),
                center.x - d.x,
                center.x + d.x,
            ),
            center - d,
            center + d,
            1.2.dp.toPx(),
            alpha = light,
        )
    }
}

private fun DrawScope.meteors(r: Float, t: Float, light: Float, quiet: Boolean) {
    val origin = center + Offset(.44f, -.56f) * r
    halo(origin, r * .44f, ice, .67f * light)
    fourStar(origin, r * .092f, Color.White, light)
    repeat(if (quiet) 12 else 33) { i ->
        val p = (t * (.32f + i % 5 * .07f) + i * .618034f) % 1f
        val velocity = ray(1.59f + .054f * (i % 27)) * r
        val head = origin + velocity * (.08f + 1.47f * p * p)
        val tail = head - velocity * (.06f + .48f * p * p)
        val a = light * sin(p * TAU * .5f)
        val ink = if (i % 4 == 0) sun else ice
        drawLine(
            Brush.linearGradient(listOf(Color.Transparent, ink, Color.White), tail, head),
            tail,
            head,
            (.51f + i % 5 * .33f).dp.toPx(),
            alpha = a,
        )
        fourStar(head, r * (.012f + .025f * p), Color.White, a, ink)
    }
}

private fun DrawScope.polarLights(r: Float, t: Float, f: Float, quiet: Boolean) {
    val light = f.rise(.21f, .64f)
    rotate(-13f) {
        val n = if (quiet) 40 else 100
        repeat(3) { layer ->
            val curtain = (f - layer * .091f).rise(.21f, .64f)
            if (curtain <= 0f) return@repeat
            val ink = listOf(Color(0xFF9772FC), ice, Color(0xFF52FFCD))[layer]
            val brush =
                Brush.verticalGradient(
                    listOf(Color.Transparent, ink, ink),
                    center.y - r * .62f,
                    center.y + r * .22f,
                )
            var last = center
            for (i in 0..n) {
                val x = i.toFloat() / n
                val a = sin(x * TAU * .5f).coerceAtLeast(0f) * curtain
                val y =
                    .1f * layer +
                        .12f * sin(x * 8f + t * .84f + layer) +
                        .042f * cos(x * 17f - t * .51f)
                val p = center + Offset((x - .5f) * 1.53f, y) * r
                val height = .54f + .16f * sin(t + 23f * x) + .09f * sin(47f * x - t)
                drawLine(brush, p, p + Offset(.12f, -height) * r, r * 1.98f / n, alpha = a * .49f)
                if (i > 0) drawLine(ink, last, p, 1.48.dp.toPx(), alpha = a)
                last = p
            }
        }
        val globe = center + Offset(0f, 1.85f) * r
        drawArc(
            ice,
            239f,
            62f,
            false,
            globe - Offset(1.4f, 1.4f) * r,
            Size(2.8f * r, 2.8f * r),
            alpha = light,
            style = Stroke(1.7.dp.toPx()),
        )
    }
}
