package me.rerere.rikkahub.ui.pages.software

import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.unit.dp
import kotlin.math.*
import me.rerere.rikkahub.ui.pages.software.visual.*

internal val observatoryPaper = Color(0xfff2f3f6)
internal val observatoryInk = Color(0xff21283b)
internal val observatorySteel = Color(0xff48546b)
private val silver = Color(0xffdbe5fc)
private val glint = Color(0xfff6f7ff)
private val moonlight = Color(0xffb6c8df)

private fun ray(a: Float) = Offset(cos(a), sin(a))

/** Inverse jet with addressable depth. A particle begins inside the shadow and runs outwards. */
internal fun efflux(seed: Int, u: Float): OrreryPoint {
    val d = (.34f + seed % 7 * .028f) * u + .83f * u * u
    val a = seed * 2.39996f + 1.79f * (1f - exp(-u * 3.6f))
    return OrreryPoint(d * cos(a), d * sin(a), u * (.74f + seed % 6 * .32f)).pitch(.17f).roll(-.33f)
}

internal fun DrawScope.observatory(
    hours: Float,
    event: SkyEvent?,
    time: Float,
    flight: Float,
    reveal: Float,
    settle: Float,
    quiet: Boolean,
    atlas: ObservatoryAtlas?,
) {
    val r = size.minDimension * .5f
    if (r < 1f) return
    val turn = -hours * TAU / 24f
    val arm = if (quiet) 0f else sin(flight * TAU * .5f).coerceAtLeast(0f)
    val open = if (event == null) 0f else reveal
    val rise = open.rise(.14f, .86f)
    val angle = -17f + 4f * sin(.23f * time + turn * .72f) + 12f * sin(turn) * arm - 10f * rise
    val shift = Offset(cos(turn) * .066f * arm - .27f * rise, sin(turn) * .037f * arm - .17f * rise)
    val eye = center + shift * r
    val rad = r * (1.07f + .24f * arm + .14f * sin(open * TAU * .5f) - .39f * rise)
    val bg = center + Offset(.069f * cos(time * .15f + turn * .29f), .025f * sin(time * .18f)) * r
    // An outer wash belongs to the space around the instrument; the resolved
    // image belongs inside its aperture. Neither layer is used for hit testing.
    skyMap(atlas?.dust, bg, size.width * (1.41f + .18f * arm),
        size.height * (.965f + .025f * arm), alpha = .40f)
    val holeRadius = rad / 2.69f
    val aperture = rad * .795f
    val recess = aperture * .89f
    val metal = Brush.linearGradient(
        listOf(Color(0xffe5e9f2), Color(0xff8b9aaf), Color(0xff465269), Color(0xff9ba9ba)),
        eye - Offset(aperture, aperture), eye + Offset(aperture, aperture),
    )
    val lensMask = Path().apply { addOval(Rect(eye, recess)) }
    // Cast shadow, machined outer edge, recessed optical glass: a single object.
    halo(eye + Offset(0f, aperture * .075f), aperture * 1.15f, observatorySteel, .39f)
    drawCircle(metal, aperture, eye)
    drawCircle(Color(0xff243045), aperture * .962f, eye)
    drawCircle(metal, aperture * .946f, eye, style = Stroke(max(.7.dp.toPx(), aperture * .012f)))
    clipPath(lensMask) {
        drawCircle(Brush.radialGradient(
            0f to Color(0xff151c2b), .63f to Color(0xff293750), 1f to Color(0xff0b1321),
            center = eye, radius = recess,
        ), recess, eye)
        rotate(angle, eye) {
            if (atlas != null) skyMap(atlas.lens, eye, rad * 2f)
            else {
                halo(eye, rad * .62f, moonlight, .36f)
                drawCircle(observatoryInk, holeRadius, eye)
                drawCircle(glint, holeRadius, eye, style = Stroke(.86.dp.toPx()))
            }
            // A single resolved light passes along the rim; no rotating star spikes.
            val theta = turn + time * .39f
            val index = eye + ray(theta) * holeRadius
            halo(index, holeRadius * .26f, moonlight, .35f + .36f * arm)
            drawCircle(glint, max(.65.dp.toPx(), holeRadius * .012f), index, .86f)
            for (j in 0..(if (quiet) 2 else 7)) {
                val p = theta * (.75f + .14f * (j % 5)) + j * 2.4f
                val y = (.061f + j % 6 * .008f)
                fun spot(a: Float): Offset {
                    val x = cos(a) * (.57f + .062f * (j % 7))
                    val lensed = if (sin(a) < 0f) sqrt((.261f - x * x).coerceAtLeast(0f)) else 0f
                    return eye + Offset(x, y * sin(a) - lensed) * rad
                }
                drawLine(glint, spot(p), spot(p + .025f + .064f * arm), .61.dp.toPx(), alpha = .34f)
            }
        }
        // A transparent vignette seats the image in the depth of the instrument.
        drawCircle(Brush.radialGradient(
            0f to Color.Transparent, .72f to Color.Transparent, .93f to Color(0xff131c2d).copy(.35f),
            1f to Color(0xff0a101c).copy(.82f), center = eye, radius = recess,
        ), recess, eye)
    }
    drawCircle(moonlight, recess, eye, alpha = .66f, style = Stroke(.72.dp.toPx()))
    drawArc(glint, 204f, 96f, false, eye - Offset(aperture, aperture) * .984f,
        Size(aperture * 1.968f, aperture * 1.968f), alpha = .84f,
        style = Stroke(1.05.dp.toPx(), cap = StrokeCap.Round))
    // Graduations on the solid collar provide a physical reference during scrubbing.
    for (i in 0 until 24) {
        val u = ray(turn + i * TAU / 24f)
        val from = aperture * (if (i % 6 == 0) .912f else .927f)
        drawLine(if (i % 6 == 0) glint else moonlight,
            eye + u * from, eye + u * (aperture * .941f), .65.dp.toPx(), alpha = .76f)
    }
    innerSky(eye, holeRadius, turn, time, arm, open, quiet)
    if (!quiet) {
        val jet = open.rise(.035f, .91f)
        val t = time * .16f + turn * .39f
        for (i in 0 until 30) {
            val phase = i * .41421f + if (i < 12) t else 0f
            val offset = phase - floor(phase)
            val u = if (i < 12) offset else (jet * 1.42f - offset * .43f).coerceIn(0f, 1f)
            if (u <= 0f || u >= 1f) continue
            val light = sin(u * TAU * .5f) * if (i < 12) .42f + .33f * arm else .88f
            val point = efflux(i, u)
            val at = point.project(eye, rad)
            val tail = (.013f + .035f * arm + if (i < 12) 0f else .086f) * u
            val mid = efflux(i, u - tail * .5f).project(eye, rad)
            val end = efflux(i, u - tail).project(eye, rad)
            val line = (.38f + .095f * (i % 5)).dp.toPx() * point.scale()
            drawLine(silver, end, mid, line, alpha = light * .45f)
            drawLine(glint, mid, at, line, alpha = light)
            drawCircle(glint, line * 1.19f, at, light)

        }
    }
    if (event != null && rise > .002f) {
        val arc = sin(rise * TAU * .5f)
        val destination = Offset(center.x + r * .19f, center.y + r * .123f)
        val position = eye + (destination - eye) * rise + Offset(.31f, -.08f) * (arc * r)
        val lens = r * (.539f + .085f * arc - .093f * settle) * rise
        if (lens > 1f) sampleSky(atlas, event, position, lens, eye, rad, angle, time, rise, bg, arm, quiet)
    }
}

/** A mobile glass lens. Both sky and disk are reprojected around its moving optical centre. */
private fun DrawScope.sampleSky(
    atlas: ObservatoryAtlas?,
    event: SkyEvent,
    c: Offset,
    r: Float,
    eye: Offset,
    rad: Float,
    angle: Float,
    time: Float,
    light: Float,
    field: Offset,
    drive: Float,
    quiet: Boolean,
) {
    val mask = Path().apply { addOval(Rect(c, r)) }
    halo(c + Offset(.05f, .13f) * r, r * 1.25f, observatoryInk, .55f * light)
    clipPath(mask) {
        // The meniscus samples the same sky position as the main view.
        // Successive annuli have a shorter optical path near the edge.
        fun plate(zoom: Float) {
            skyMap(atlas?.dust, c + (field - c) * zoom,
                size.width * (1.41f + .18f * drive) * zoom, size.height * (.965f + .025f * drive) * zoom)
            val sample = c + (eye - c) * zoom
            rotate(angle, sample) { skyMap(atlas?.lens, sample, rad * 2f * zoom) }
        }
        if (quiet) plate(1.23f) else {
            val glass = Path().apply { addOval(Rect(c, r * .92f)) }
            clipPath(glass) { plate(1.23f) }
            clipPath(glass, ClipOp.Difference) { plate(1.08f) }
        }
        drawCircle(
            Brush.radialGradient(
                0f to Color(0xff182339),
                .64f to Color(0xeb242f45),
                .87f to Color(0xd64d5a74),
                .956f to Color(0x6fbdcce2),
                1f to Color(0xdceaf2ff),
                center = c,
                radius = r,
            ),
            r,
            c,
        )
        for (i in 0..(if (quiet) 8 else 18)) {
            val a = i * 2.39996f + time * .047f
            val p = c + ray(a) * r * sqrt((i + .5f) / 19f)
            drawCircle(silver, (.42f + i % 3 * .22f).dp.toPx(), p, .67f)
        }
        when (event) {
            SkyEvent.Eclipse -> {
                val m = r * .68f
                if (atlas != null) skyMap(atlas.moon, c, m * 2)
                else drawCircle(Brush.radialGradient(listOf(moonlight, observatorySteel),
                    center = c - Offset(m * .36f, m * .25f), radius = m * 1.5f), m, c)
                val lunar = Path().apply { addOval(Rect(c, m)) }
                clipPath(lunar) {
                    val off = c + Offset(.61f + (1f - light) * .85f, -.25f) * m
                    drawCircle(
                        Brush.radialGradient(
                            listOf(Color(0xff0a0f20), Color(0xff241f2c), Color.Transparent),
                            off,
                            m * 1.37f,
                        ),
                        m * 1.37f,
                        off,
                    )
                }
                fourStar(c + ray(2.37f) * m, r * .124f, glint, .96f)
            }
            SkyEvent.Aurora -> {
                val count = if (quiet) 28 else 76
                for (j in 0..2) {
                    val path = Path()
                    val ink = when (j) {
                        0 -> Color(0xFFB1B7FC)
                        1 -> Color(0xFF86E2E7)
                        else -> Color(0xFFA1F5CF)
                    }
                    // One spectral ramp per veil. The filament endpoints ripple
                    // independently without building a shader for every strand.
                    val veil = Brush.verticalGradient(listOf(ink.copy(0f), ink.copy(.18f), ink),
                        c.y - r * .91f + j * r * .20f, c.y + r * j * .20f)
                    for (i in 0..count) {
                        val x = 2f * i / count - 1f
                        val y = .16f * sin(4.7f * x + .87f * time - j * .62f) +
                            .092f * cos(8 * x + .41f * time) - .15f + j * .23f
                        val p = c + Offset(x, y) * r
                        if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
                        val height = .51f + .22f * sin(x * 6.4f + time) + .065f * sin(i * 2.4f)
                        val q = p + Offset(-x * .18f, -height) * r
                        drawLine(veil, p, q, 2.4f * r / count, alpha = .39f + .16f * cos(i * 1.45f - time))
                    }
                    drawPath(path, ink, .15f, style = Stroke(3.8.dp.toPx()))
                    drawPath(path, ink, .81f, style = Stroke(.74.dp.toPx()))
                }
            }
            SkyEvent.Pair -> {
                val near = binaryPosition(time, light)
                // Both bodies share a barycentre. Draw the far component first.
                val first = if (near.z < 0f) 0 else 1
                for (layer in 0..1) {
                    val warm = layer == first
                    val point = if (warm) near else OrreryPoint(-near.x, -near.y, -near.z)
                    val star = point.project(c, r)
                    val opacity = (.79f + .43f * point.z).coerceIn(.45f, 1f)
                    val ink = if (warm) Color(0xFFFFDBAA) else Color(0xFFA4D1FF)
                    val radius = r * point.scale()
                    halo(star, radius * .68f, ink, .60f * opacity)
                    halo(star, radius * .24f, glint, opacity)
                    drawCircle(ink, radius * .054f, star, alpha = opacity)
                    fourStar(star, radius * .235f, glint, opacity)
                }
            }
            SkyEvent.Shower -> {
                repeat(15) { i ->
                    val phase = time * (.45f + .08f * (i % 4)) + i * .618f
                    val u = phase - floor(phase)
                    val p = c + Offset(.72f + sin(i * 3.94f) * .63f, -.83f) * r
                    val d = Offset(-.93f, .86f) * r
                    val at = p + d * (u * 1.91f)
                    drawLine(
                        Brush.linearGradient(listOf(glint, Color.Transparent), at, at - d * .48f),
                        at,
                        at - d * .48f,
                        1.dp.toPx(),
                        alpha = sin(u * TAU * .5f),
                    )
                    fourStar(at, r * .043f, glint, sin(u * TAU * .5f))
                }
            }
        }
        val h = c + Offset(-.39f, -.84f) * r
        halo(h, r * .48f, glint, .5f)
    }
    drawCircle(
        Brush.sweepGradient(
            listOf(silver, observatorySteel, glint, moonlight, Color.White, silver),
            c,
        ),
        r,
        c,
        style = Stroke(1.dp.toPx()),
    )
    drawArc(
        Color.White,
        213f,
        59f,
        false,
        c - Offset(r, r) * .936f,
        Size(r * 1.872f, r * 1.872f),
        alpha = .77f,
        style = Stroke(1.14.dp.toPx()),
    )
}

/** The same depth envelope drives both the small inner field and its curved pilot stream. */
private fun DrawScope.innerSky(
    eye: Offset,
    r: Float,
    turn: Float,
    time: Float,
    arm: Float,
    open: Float,
    quiet: Boolean,
) {
    val motion = turn * .52f + time * .32f
    val origin = eye - Offset(0f, .17f * r)
    val mask = Path().apply { addOval(Rect(eye, r * .944f)) }
    val brightness = 1f - .35f * open
    clipPath(mask) {
        halo(origin, r * .86f, Color(0xff546a9e), .25f * brightness)
        val base = origin + Offset(-.079f, .132f) * r
        for (i in 0 until (if (quiet) 12 else 30)) {
            val weight = sqrt((i + 1) / 30f)
            val a = 2.39996f * i + motion * (1.14f - .9f * weight)
            val p = OrreryPoint(cos(a) * weight, sin(a) * weight, .16f * sin(3 * a)).pitch(.34f)
            val at = p.project(eye, r)
            drawCircle(
                silver,
                (.34f + i % 5 * .115f).dp.toPx(),
                at,
                (.32f + .18f * sin(i * 5f + time)) * brightness,
            )
        }
        for (i in 0..1) {
            val rad = (.28f + i * .119f) * r
            val h = rad * (.22f + .064f * cos(time * .4f + turn))
            drawOval(
                silver,
                base - Offset(rad, h),
                Size(rad * 2, h * 2),
                alpha = .24f * brightness,
                style = Stroke(.44.dp.toPx()),
            )
        }
        halo(base, .38f * r, moonlight, .45f * brightness)
        halo(base, .166f * r, Color.White, .82f * brightness)
        val trail = Path()
        fun carrier(t: Float): Offset {
            val a = motion + t * 4.88f
            val d = (.09f + .44f * t) * (1f - .27f * open)
            return base +
                Offset(cos(a) * d + .24f * t, (.31f * sin(a) - .09f) * d - .68f * t * t) * r
        }
        val head = .59f + .18f * sin(motion) + .18f * arm
        for (i in 0..40) {
            val p = carrier(head * i / 40)
            if (i == 0) trail.moveTo(p.x, p.y) else trail.lineTo(p.x, p.y)
        }
        for (i in 0..3) drawPath(
            trail,
            silver,
            brightness * (if (i == 0) .86f else .17f / i),
            style = Stroke((.86f + i * 1.57f).dp.toPx(), cap = StrokeCap.Round),
        )
        val point = carrier(head)
        halo(point, .21f * r, glint, .69f * brightness)
        drawCircle(glint, max(.7.dp.toPx(), .018f * r), point, brightness)
    }
}
