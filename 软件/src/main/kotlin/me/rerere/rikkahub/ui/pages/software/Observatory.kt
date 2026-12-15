package me.rerere.rikkahub.ui.pages.software

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.unit.dp
import kotlin.math.*
import me.rerere.rikkahub.ui.pages.software.visual.TAU
import me.rerere.rikkahub.ui.pages.software.visual.fourStar
import me.rerere.rikkahub.ui.pages.software.visual.halo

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
    atlas: ObservatoryAtlas?,
) {
    val r = size.minDimension * .43f
    if (r < 1f) return
    val turn = -hours * TAU / 24f
    val f = if (event == null) 0f else reveal
    val warp = sin(flight * TAU * .5f).coerceAtLeast(0f)
    val aperture = f.rise(.12f, .68f)
    val scale = 1f + .22f * warp + 1.28f * aperture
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
    val bulge = 1f + .43f * warp + .16f * aperture
    val backdrop = 1.36f * max(size.width, size.height) * bulge
    val orbit =
        center +
            Offset(sin(turn * .32f + time * .066f), cos(turn * .15f + time * .037f)) *
                r *
                (.19f + .36f * warp)
    rotate(-13f + turn * 1.31f + 1.5f * sin(time * .21f), orbit) {
        skyMap(atlas?.dust, orbit, backdrop, alpha = .84f)
    }
    halo(center, r * 1.4f, cobalt, .21f + .34f * warp)
    halo(bottom, r * 1.6f, sky, .34f * aperture)
    tidalInk(
        r,
        turn,
        time,
        warp,
        f,
        androidx.compose.ui.graphics.lerp(ice, sky, f.rise(0f, .32f)),
        quiet,
    )
    if (!quiet) transit(r, turn, time, warp, f)
    orbitDebris(r, time, turn, f, warp, false, quiet)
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
    celestialBrace(r, turn, time, aperture, opacity, false, quiet)
    val orb = r * (.61f + .18f * warp + .91f * aperture)
    if (opacity > .001f) {
        val mask = Path().apply { addOval(Rect(center, orb)) }
        clipPath(mask) {
            rotate(turn * 19f + time * 2.7f) {
                skyMap(atlas?.lens, center, orb * 2f, alpha = opacity)
            }
        }
        val edge = Brush.sweepGradient(listOf(ice, sun, cobalt, Color.White, ice), center)
        drawCircle(edge, orb, alpha = opacity, style = Stroke(1.12.dp.toPx()))
        drawCircle(edge, orb * 1.048f, alpha = opacity * .72f, style = Stroke(.83.dp.toPx()))
        drawCircle(edge, orb * 1.089f, alpha = opacity * .66f, style = Stroke(.47.dp.toPx()))
    }

    if (opacity > .002f) {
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
                Brush.linearGradient(
                    listOf(Color.Transparent, sun),
                    zenith,
                    point + Offset(0f, 1f),
                ),
                zenith,
                point,
                1.dp.toPx(),
                alpha = .68f * glint,
            )
            fourStar(point, r * .083f, Color.White, glint, sun)
        }
        val facet = 1f - f.rise(.21f, .56f)
        if (facet > 0f) {
            val c = center + Offset(0f, .027f * sin(time * 1.36f)) * r
            val shadow = center + Offset(-.06f * cos(turn), .48f) * r
            val w = .49f * r
            drawOval(
                Brush.radialGradient(listOf(Color.Black, Color.Transparent), shadow, w),
                shadow - Offset(w, .08f * r),
                Size(w * 2, .16f * r),
                alpha = facet * .67f,
            )
            sapphire(
                c,
                r * (.35f + .105f * warp + .43f * aperture),
                turn * 1.4f + time * .48f,
                .22f + .26f * sin(time * .84f + turn),
                facet,
                f.rise(.095f, .54f),
            )
        }
        celestialBrace(r, turn, time, aperture, opacity, true, quiet)
    }
    orbitDebris(r, time, turn, f, warp, true, quiet)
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
    val light = f.rise(.28f, .72f)
    val floor = if (event == SkyEvent.Aurora || event == SkyEvent.Shower) light else 0f
    if (light > .001f) {
        translate(0f, -.04f * r * aperture) {
            when (event) {
                SkyEvent.Aurora -> curtains(atlas, r, time, f, light)
                SkyEvent.Eclipse -> lunarShadow(atlas, r, f, light)
                SkyEvent.Shower -> meteors(r * 1.21f, time + f, light, quiet)
                SkyEvent.Pair -> conjunction(atlas, r * 1.31f, time, f, light)
                null -> Unit
            }
        }
    }
    if (floor > 0f) mountains(atlas, r, floor, time)
    planetLimb(r, turn, time, 1f - floor, quiet, warp)
    val flash = sin(f.rise(.12f, .64f) * TAU * .5f).coerceAtLeast(0f)
    if (flash > .001f && !quiet) {
        val intensity = flash * flash
        skyMap(atlas?.corona, center, r * (.9f + 3.2f * aperture), alpha = intensity, screen = true)
        diffraction(center, r * (.6f + 2.4f * aperture), intensity, sky, -6f)
        halo(center, r * (1.2f + aperture), Color.White, intensity * .67f)
    }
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
        Brush.verticalGradient(listOf(midnight, Color.Transparent), 0f, fade * 1.24f),
        size = Size(size.width, fade * 1.24f),
    )
}

private fun DrawScope.lunarShadow(atlas: ObservatoryAtlas?, r: Float, f: Float, light: Float) {
    val red = Color(0xffef6348)
    val moon = r * (.91f - .24f * f.rise(.29f, 1f))
    halo(center, moon * 1.8f, red, .84f * light)
    skyMap(
        atlas?.corona,
        center,
        moon * 6.3f,
        alpha = light * .61f,
        screen = true,
        tint = Color(0xffff6834),
    )
    val mask = Path().apply { addOval(Rect(center, moon)) }
    clipPath(mask) {
        drawCircle(Color(0xffc1683b), moon, alpha = light)
        rotate(18f - 26f * f.rise(.34f, 1f)) {
            skyMap(atlas?.moon, center, moon * 2f, alpha = light)
        }
        val shade = center + Offset(1f, -.39f) * moon * (1.95f - 1.79f * f.rise(.28f, 1f))
        drawCircle(
            Brush.radialGradient(
                0f to Color(0xff0b081a),
                .69f to Color(0xff390f21),
                .94f to Color(0x99500908),
                1f to Color.Transparent,
                center = shade,
                radius = moon * 1.11f,
            ),
            moon * 1.11f,
            shade,
            alpha = light * .86f,
        )
    }
    drawCircle(sun, moon, alpha = light * .61f, style = Stroke(.83.dp.toPx()))
    diffraction(center + ray(2.84f - .56f * f) * moon, r * .69f, light, sun, -9f)
}

private fun DrawScope.curtains(
    atlas: ObservatoryAtlas?,
    r: Float,
    t: Float,
    f: Float,
    light: Float,
) {
    val width = maxOf(size.width * 1.24f, r * 3.04f)
    val h = maxOf(width * .71f, size.height * .91f)
    val c =
        center +
            Offset(
                width * .081f * cos(t * .56f),
                r * (.12f - .45f * f.rise(.2f, 1f) + .08f * sin(.68f * t)),
            )
    skyMap(atlas?.aurora, c, width, h, alpha = light, screen = true)
    rotate(-13f + 8f * sin(t * .38f)) {
        skyMap(
            atlas?.aurora,
            center + Offset(.13f * sin(t * .57f), .12f) * r,
            width * 1.3f,
            h,
            light * .73f,
            screen = true,
            tint = Color(0xff65ffe8),
        )
    }
    halo(c + Offset(-.34f, .53f) * r, r * 1.35f, Color(0xff73fbdb), .38f * light)
    diffraction(c + Offset(.56f, -.35f) * r, .29f * r, light, ice)
}

private fun DrawScope.mountains(atlas: ObservatoryAtlas?, r: Float, v: Float, t: Float) {
    val y = size.height - .19f * r
    val w = maxOf(size.width * 1.19f, 2.76f * r)
    val h = min(w / 3f, r * .85f)
    val c = Offset(center.x + w * .034f * sin(t * .17f), y - h * .5f)
    val top = y - h
    drawRect(
        Brush.verticalGradient(listOf(Color.Transparent, Color(0xff78adf2), midnight), top, y),
        Offset(0f, top),
        Size(size.width, h),
        alpha = v * .42f,
    )
    skyMap(atlas?.horizon, c, w, h, v)
    drawRect(
        Brush.verticalGradient(listOf(Color(0xff153751), midnight), y, size.height),
        Offset(0f, y),
        Size(size.width, size.height - y),
        alpha = v,
    )
    val point = Offset(center.x + r * .07f * sin(t * .39f), y - r * .26f)
    diffraction(point, .41f * r, v, ice)
    for (i in 0..31) {
        val at = Offset(center.x + r * .31f * sin(t * .4f + i * 7.3f), y + i * .0058f * r)
        drawLine(ice, at, at + Offset(.15f * r, 0f), 1f, alpha = v * (.44f - i * .012f))
    }
}

private fun DrawScope.conjunction(
    atlas: ObservatoryAtlas?,
    r: Float,
    t: Float,
    f: Float,
    light: Float,
) {
    rotate(-24f) {
        val x = r * (.68f - .445f * f.rise(.3f, 1f) + .05f * sin(t * .86f))
        for (i in 0..1) {
            val ink = if (i == 0) sun else ice
            val p = center + Offset(if (i == 0) -x else x, 0f)
            rotate(t * (if (i == 0) 9f else -7f), p) {
                skyMap(
                    atlas?.corona,
                    p,
                    r * 1.67f,
                    alpha = light,
                    screen = true,
                    tint = if (i == 0) Color(0xffff8147) else Color(0xff4198ff),
                )
            }
            diffraction(p, r * .86f, light, ink, 18f)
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
    val origin = center + Offset(.52f, -.59f) * r
    diffraction(origin, r * .54f, light, ice, -8f)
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
        if (i % 5 == 1) diffraction(head, r * .24f, a, ink, -9f)
        fourStar(head, r * (.012f + .025f * p), Color.White, a, ink)
    }
}

private fun DrawScope.planetLimb(
    r: Float,
    turn: Float,
    t: Float,
    visible: Float,
    quiet: Boolean,
    warp: Float,
) {
    if (visible <= 0f) return
    val planet = r * (3.5f - .91f * warp)
    val c = Offset(center.x - .49f * warp * r, size.height + planet - r * (.29f + .19f * warp))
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
    diffraction(sunrise, .72f * r, .86f * visible, sun, -3f)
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
