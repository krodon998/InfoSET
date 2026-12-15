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
    val aperture = f.rise(.16f, .83f)
    val scale = 1f + .11f * warp + .85f * aperture
    val opacity = 1f - aperture
    val line = .65.dp.toPx()
    val dial = r * scale
    halo(center, r * 1.3f, cobalt, .29f + .14f * warp)
    val sky =
        when (event) {
            SkyEvent.Eclipse -> Color(0xFFB64B36)
            SkyEvent.Aurora -> Color(0xFF31D7CB)
            SkyEvent.Pair -> Color(0xFFFFC774)
            else -> ice
        }
    val bottom = Offset(center.x, size.height * .75f)
    halo(bottom, r * 1.6f, sky, .31f * aperture)
    // An inclined lane of interstellar dust with three depth planes.
    rotate(-32f + .94f * sin(time * .33f) + turn * 1.7f, center) {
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
    escapement(r, turn, time, false, quiet, opacity)
    celestialSphere(r, turn, time, opacity, quiet)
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
                drawCircle(midnight, .052f * r, star, alpha = .75f * opacity)
                drawCircle(sun, .056f * r, star, alpha = .5f * opacity, style = Stroke(line))
            }
        }
    }
    val zenith = center - Offset(0f, dial)
    halo(zenith, r * .15f, sun, .5f * opacity)
    fourStar(zenith, r * .074f, Color.White, opacity, sun)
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
            r * (.349f + warp * .11f) * lens,
            turn * 1.5f + time * .56f,
            .36f + .26f * sin(time * .72f + turn),
            ice,
            sun,
            lens,
        )
    }
    escapement(r, turn, time, true, quiet, opacity)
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
    if (light > 0f) {
        // As the instrument opens, its optical plane becomes the entire sky.
        translate(0f, -.06f * r * aperture) {
            when (event) {
                SkyEvent.Eclipse -> lunarShadow(r * 1.26f, f, light)
                SkyEvent.Aurora -> polarLights(r, time, f, quiet)
                SkyEvent.Shower -> meteors(r * 1.43f, time + f, light, quiet)
                SkyEvent.Pair -> conjunction(r * 1.41f, time, f, light)
                null -> Unit
            }
        }
    }
    val terrain = if (event == SkyEvent.Aurora || event == SkyEvent.Shower) aperture else 0f
    planetLimb(r, turn, time, 1f - terrain, quiet)
    ridge(r, time, terrain, quiet)
    val fade = r * .29f
    drawRect(
        Brush.verticalGradient(
            listOf(Color.Transparent, midnight),
            size.height - fade,
            size.height,
        ),
        Offset(0f, size.height - fade),
        Size(size.width, fade),
    )
    drawRect(
        Brush.verticalGradient(listOf(midnight, Color.Transparent), 0f, fade * 1.21f),
        size = Size(size.width, fade * 1.21f),
    )
}

private fun DrawScope.lunarShadow(r: Float, f: Float, light: Float) {
    val red = Color(0xFFEA663C)
    val moon = r * .435f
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
            val diameter = moon * (.009f + .074f * abs(sin(i * 3.125f + i * i)))
            val point = p + ray(i * 3.8f) * moon * .093f
            drawCircle(midnight, diameter, point, alpha = .26f * light)
            drawArc(
                sun,
                40f,
                115f,
                false,
                point - Offset(diameter, diameter),
                Size(diameter * 2, diameter * 2),
                alpha = .27f * light,
                style = Stroke(.5.dp.toPx()),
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
            for (j in 0..2) {
                val rx = r * (.36f + j * .13f)
                val ry = rx * (.28f + j * .036f)
                drawOval(
                    ink,
                    center - Offset(rx, ry),
                    Size(rx * 2f, ry * 2f),
                    alpha = .49f * light,
                    style = Stroke(.8.dp.toPx()),
                )
            }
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
            repeat(42) { j ->
                val a = j * 2.4f + t * .15f
                val size = r * (.125f + .23f * abs(sin(j * 3.18f + t * .58f)))
                drawLine(
                    ink,
                    p + ray(a) * (.103f * r),
                    p + ray(a) * size,
                    .77.dp.toPx(),
                    alpha = light * .25f,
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
    // Fold the curtains in depth. Lower edges are bright, emission trails towards the zenith.
    val path = Path()
    val n = if (quiet) 32 else 114
    repeat(4) { layer ->
        val come = (f - layer * .073f).rise(.17f, .68f)
        if (come <= 0f) return@repeat
        val ink =
            when (layer) {
                0 -> Color(0xFF8358EA)
                1 -> Color(0xFF41AFFB)
                2 -> Color(0xFF38CDB2)
                else -> Color(0xFF89ECBA)
            }
        val brush =
            Brush.verticalGradient(
                listOf(Color.Transparent, ink.copy(.2f), ink),
                center.y - r * .89f,
                center.y + r * .13f,
            )
        path.reset()
        for (i in 0..n) {
            val u = i.toFloat() / n
            val a = .67f * layer + t * (.41f + layer*.071f)
            val x = size.width * (u * 1.26f - .13f + .062f * sin(u * 19f + a) + .006f*sin(i*5.14f+layer))
            val y =
                -.26f +
                    layer * .148f +
                    .186f * sin(u * 8f + a) +
                    .06f * cos(u * 17f - t * .33f) +
                    .035f * sin(27f * u + layer)
            val start = Offset(x, center.y + r * y)
            if (i == 0) path.moveTo(x, start.y) else path.lineTo(x, start.y)
            val wave = (.63f + .28f*sin(u*18f-t*.86f+layer) + .17f*cos(u*39f+a) + .11f*sin(i*4.51f+a)).coerceIn(.11f,1f)
            val height=.56f+.27f*wave+.17f*sin(17f*u+a)+.09f*sin(i*2.97f+layer*3.22f)
            val end =
                start + Offset((u - .59f) * .52f - .18f, -height) * r * come
            drawLine(brush, start, end, size.width * (1.72f + wave) / n, alpha = .49f * wave * come)
            if (wave>.69f) drawLine(brush, start, end, .63.dp.toPx(), alpha = .59f * wave * come)
            if (i % (if (quiet) 12 else 9) == 0) halo(start, r * .38f, ink, .18f * come * wave)
        }
        drawPath(path, ink, alpha = .22f * come, style = Stroke(1.15.dp.toPx()))

    }
}

// One inclined brass ring, projected from two flat faces. Divide at the equator so the
// far edge passes behind the crystal while the front edge carries its own reflection.
private fun DrawScope.escapement(
    r: Float,
    turn: Float,
    time: Float,
    front: Boolean,
    quiet: Boolean,
    opacity: Float,
) {
    if (opacity <= 0f) return
    val pitch = .26f + .09f * sin(turn * .52f + time * .16f)
    val metal =
        Brush.linearGradient(
            listOf(
                Color(0xFFEADAAC),
                Color(0xFF395475),
                Color(0xFFBCCDDF),
                Color.White,
                Color(0xFF5F80A1),
                Color(0xFFFFE9C0),
            ),
            center - Offset(r, r * .52f),
            center + Offset(r, r * .52f),
        )
    val start = if (front) 0f else 180f
    rotate(-19f + 9f * cos(turn * .71f + time * .24f)) {
        repeat(4) { j ->
            val a = r * (1.19f - j * .087f)
            val b = a * pitch
            val size = Size(a * 2f, b * 2f)
            val edge = center - Offset(a, b)
            if (j == 2) {
                drawArc(
                    midnight,
                    start,
                    180f,
                    false,
                    edge,
                    size,
                    alpha = .72f * opacity,
                    style = Stroke(r * .044f),
                )
                drawArc(
                    metal,
                    start,
                    180f,
                    false,
                    edge,
                    size,
                    alpha = .83f * opacity,
                    style = Stroke(r * .019f),
                )
            } else
                drawArc(
                    metal,
                    start,
                    180f,
                    false,
                    edge,
                    size,
                    alpha = .7f * opacity,
                    style = Stroke(.65.dp.toPx()),
                )
        }
        val count = if (quiet) 48 else 192
        repeat(count) { i ->
            val a = turn * 1.15f + time * .072f + TAU * i / count
            val depth = sin(a)
            if ((depth >= 0f) != front) return@repeat
            val dir = Offset(cos(a), depth * pitch)
            val length = if (i % 8 == 0) .09f else .035f
            val near = .66f + .33f * depth
            val p = center + dir * r * 1.10f
            drawLine(
                if (i % 8 == 0) sun else ice,
                p,
                p - dir * (r * length),
                (.55f + near * .59f).dp.toPx(),
                alpha = opacity * near,
            )
            if (i % (if (quiet) 8 else 32) == 0) {
                val gem = r * (.019f + .036f * near)
                halo(p, gem * 2.5f, ice, .42f * opacity)
                drawCircle(
                    Brush.radialGradient(
                        listOf(Color.White, ice, midnight),
                        p - Offset(.28f, .38f) * gem,
                        gem * 1.25f,
                    ),
                    gem,
                    p,
                    alpha = opacity,
                )
                drawCircle(sun, gem, p, alpha = opacity * .8f, style = Stroke(.71.dp.toPx()))
                fourStar(p - Offset(.4f, .55f) * gem, gem * .55f, Color.White, opacity)
            }
        }
    }
}

private fun DrawScope.celestialSphere(
    r: Float,
    turn: Float,
    time: Float,
    opacity: Float,
    quiet: Boolean,
) {
    if (opacity <= 0f) return
    val rim =
        Brush.sweepGradient(
            listOf(ice, midnight, sun, Color.White, cobalt, moonlight, midnight, ice),
            center,
        )
    val a = r * .56f
    drawCircle(
        Brush.radialGradient(
            0f to midnight.copy(.49f),
            .71f to midnight.copy(.76f),
            .94f to cobalt.copy(.38f),
            1f to moonlight.copy(.47f),
            center = center,
            radius = a,
        ),
        a,
        alpha = opacity,
    )
    drawCircle(rim, a, alpha = opacity, style = Stroke(1.35.dp.toPx()))
    rotate(23f + sin(turn) * 11f) {
        repeat(if (quiet) 4 else 11) { i ->
            val theta = turn * .52f + i * TAU / 22f + time * .071f
            val w = (a * abs(cos(theta))).coerceAtLeast(.1f)
            drawOval(
                ice,
                center - Offset(w, a),
                Size(w * 2, a * 2),
                alpha = .28f * opacity,
                style = Stroke(.51.dp.toPx()),
            )
        }
        for (i in -3..3) {
            val h = i * .24f * a
            val w = sqrt(a * a - h * h)
            drawOval(
                moonlight,
                center + Offset(-w, h - .14f * w),
                Size(2f * w, .28f * w),
                alpha = opacity * (if (i == 0) .48f else .19f),
                style = Stroke(.58.dp.toPx()),
            )
        }
        drawLine(
            sun,
            center - Offset(0f, a * 1.25f),
            center + Offset(0f, a * 1.25f),
            .8.dp.toPx(),
            alpha = opacity * .8f,
        )
        for (sign in listOf(-1f, 1f)) {
            val point = center + Offset(0f, a * 1.16f * sign)
            drawCircle(midnight, .048f * r, point, alpha = opacity)
            drawCircle(sun, .046f * r, point, alpha = opacity, style = Stroke(.84.dp.toPx()))
            fourStar(point, r * .071f, Color.White, opacity, ice)
        }
    }
    repeat(3) { i ->
        val a = r * (.57f + i * .033f)
        val deg = turn * 57.296f * (if (i % 2 == 0) 1f else -.74f) + i * 127f
        drawArc(
            rim,
            deg,
            103f,
            false,
            center - Offset(a, a),
            Size(a * 2, a * 2),
            alpha = .81f * opacity,
            style = Stroke((.76f + i * .33f).dp.toPx()),
        )
    }
}

private fun DrawScope.planetLimb(r: Float, turn: Float, t: Float, visible: Float, quiet: Boolean) {
    if (visible <= 0f) return
    val planet = r * 3.5f
    val c = Offset(center.x, size.height + planet - r * .29f)
    drawCircle(
        Brush.radialGradient(
            0f to midnight,
            .82f to midnight,
            .89f to Color(0xFF0A1B40),
            .96f to Color(0xFF294F87),
            .993f to Color(0xFF91CAFA),
            1f to Color(0xFFF8F1DF),
            center = c,
            radius = planet,
        ),
        planet,
        c,
        alpha = visible,
    )
    val sunrise = c + ray(-1.68f + .13f * sin(turn * .3f)) * planet
    halo(sunrise, .69f * r, cobalt, .62f * visible)
    halo(sunrise, .27f * r, sun, .47f * visible)
    drawCircle(ice, planet * 1.005f, c, alpha = .62f * visible, style = Stroke(1.2.dp.toPx()))
    repeat(if (quiet) 18 else 125) { i ->
        val q = planet - r * .22f * ((i * 17 % 131) / 131f)
        val a = 235f + ((i * 47 % 127) / 127f * 70f + sin(t * .12f + i) * 2f + 5f * sin(turn * .2f))
        drawArc(
            if (i % 3 == 0) Color.White else moonlight,
            a,
            .3f + 1.6f * abs(sin(i * 3.42f)),
            false,
            c - Offset(q, q),
            Size(q * 2, q * 2),
            alpha = .33f * visible,
            style = Stroke((.42f + .44f * (i % 4)).dp.toPx()),
        )
    }
    fourStar(sunrise, r * .069f, Color.White, visible, sun)
    val dx = Offset(r * .62f, 0f)
    drawLine(
        Brush.horizontalGradient(
            listOf(Color.Transparent, sun, Color.White, ice, Color.Transparent),
            sunrise.x - dx.x,
            sunrise.x + dx.x,
        ),
        sunrise - dx,
        sunrise + dx,
        .9.dp.toPx(),
        alpha = visible,
    )
}

private fun DrawScope.ridge(r: Float, t: Float, alpha: Float, quiet: Boolean) {
    if (alpha <= 0f) return
    val base = size.height - r * .26f
    val field = Path()
    val light = Path()
    repeat(3) { j ->
        val n = if (quiet) 54 else 155
        fun contour(i: Int): Offset {
            val x = i / n.toFloat()
            val high =
                abs(cos(x * 4.22f + j * 1.78f)) * .23f +
                    .08f * sin(x * 35f + j) +
                    .04f * cos(x * 76f + j) +
                    .024f * sin(x * 161f + j)
            return Offset(size.width * x, base - r * (high + .14f - j * .094f))
        }
        field.reset()
        light.reset()
        field.moveTo(0f, base)
        var prev = contour(0)
        for (i in 0..n) {
            val p = contour(i)
            field.lineTo(p.x, p.y)
            if (p.y < prev.y) {
                light.moveTo(prev.x, prev.y)
                light.lineTo(p.x, p.y)
                light.lineTo(p.x - r * .033f, p.y + r * (.023f + .084f * abs(sin(i * 31f))))
                light.close()
            }
            prev = p
        }
        field.lineTo(size.width, base)
        field.close()
        drawPath(
            field,
            when (j) {
                0 -> Color(0xFF3F6092)
                1 -> Color(0xFF20375D)
                else -> midnight
            },
            alpha = alpha,
        )
        drawPath(light, moonlight, alpha = (.29f - .09f * j) * alpha)
    }
    drawRect(
        Brush.verticalGradient(listOf(Color(0xFF376588), midnight), base, size.height),
        Offset(0f, base),
        Size(size.width, size.height - base),
        alpha = alpha,
    )
    repeat(if (quiet) 14 else 72) { i ->
        val u = (i % 16) / 16f
        val p =
            Offset(
                center.x + size.width * (.12f * sin(i * 1.24f + t * .55f) + .073f * sin(i * 4f)),
                base + r * .26f * u,
            )
        val d = Offset((.014f + .079f * abs(sin(i * 1.42f))) * r, 0f)
        drawLine(
            if (i % 3 == 0) Color(0xFF72F7D8) else Color(0xFFA998FC),
            p - d,
            p + d,
            .84.dp.toPx(),
            alpha = .59f * alpha * (1f - u),
        )
    }
}
