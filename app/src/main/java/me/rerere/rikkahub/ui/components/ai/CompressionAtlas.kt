package me.rerere.rikkahub.ui.components.ai

import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.unit.*
import kotlin.math.*
import me.rerere.rikkahub.ui.pages.software.visual.*

private val frost = Color(0xFFB9EAFF)
private val iridescent = Color(0xFF91A0FF)
private val amber = Color(0xFFFFDCA0)
private val deepSky = Color(0xFF07152F)
private val white = Color.White
internal const val PRISM_PERIOD = 5.6f

internal class PrismGlass(
    val sky: ImageBitmap?,
    val views: List<ImageBitmap>,
    val ink: ImageBitmap?,
) {
    // Three projected meshes share a single scratch buffer and submit one draw per depth plane.
    internal val dots = FloatArray(81 * 11 * 2)
    internal val dotPaint = Paint().apply { strokeCap = StrokeCap.Round }
}

internal data class PrismPhase(
    val angle: Float,
    val bind: Float,
    val flare: Float,
    val shock: Float,
    val radius: Float,
    val roll: Float,
    val sweep: Float,
    val day: Float,
    val recoil: Float,
)

/** One periodic clock for the cloth of dust, paths, shards and stone. No progress is fabricated. */
internal fun prismPhase(
    seconds: Float,
    longitude: Float,
    pitch: Float,
    held: Float,
    quiet: Boolean,
): PrismPhase {
    val p = if (quiet) 0f else seconds / PRISM_PERIOD
    val t = p - floor(p)
    // Spend the longest interval suspended in the facets, accelerate into the aperture,
    // freeze at the point of compression, then break through into the backlit ink.
    val drift =
        .19f * t +
            .17f * window(t, .034f, .347f) +
            .24f * window(t, .311f, .474f) +
            .318f * window(t, .50f, .711f) +
            .082f * window(t, .70f, .984f)
    val a = drift * TAU
    val charge = .24f * window(t, .18f, .378f) + .76f * window(t, .34f, .467f)
    val release = window(t, .503f, .662f)
    val pulse = window(t, .436f, .488f) * (1f - window(t, .502f, .597f))
    val wave = window(t, .483f, .798f)
    val contraction = charge - release
    val turn = drift + .229f * (charge - window(t, .53f, .84f))
    val yaw = turn + longitude / (PI.toFloat())
    return PrismPhase(
        a,
        contraction,
        pulse,
        wave,
        .619f + .072f * cos(a) - contraction * .424f +
            .161f * window(t, .517f, .65f) * (1f - window(t, .654f, .869f)) +
            .036f * held,
        -9f + 10f * sin(a) + pitch * 19f + 5f * sin(longitude) + 21f * contraction,
        yaw - floor(yaw),
        .11f +
            .24f * window(t, .13f, .31f) * (1f - window(t, .31f, .46f)) +
            .87f * window(t, .464f, .573f) * (1f - window(t, .663f, .952f)),
        window(t, .49f, .636f) * (1f - window(t, .636f, .789f)),
    )
}

private fun DrawScope.flare(at: Offset, r: Float, color: Color, alpha: Float) {
    if (alpha < .007f || r < .25f) return
    halo(at, r * 1.5f, color, alpha * .75f)
    fourStar(at, r, white, alpha)
    drawLine(
        color,
        at - Offset(r * 1.86f, 0f),
        at + Offset(r * 1.86f, 0f),
        r * .023f,
        alpha = alpha * .75f,
    )
    drawCircle(white, .103f * r, at, alpha)
    if (r > 7.dp.toPx()) {
        rotate(37f, at) {
            drawLine(
                frost,
                at - Offset(r * .71f, 0f),
                at + Offset(r * .71f, 0f),
                r * .013f,
                alpha = .71f * alpha,
            )
            drawLine(
                amber,
                at - Offset(0f, r * .42f),
                at + Offset(0f, r * .42f),
                r * .014f,
                alpha = .67f * alpha,
            )
        }
        drawCircle(frost, r * .32f, at, .39f * alpha, style = Stroke(r * .011f))
    }
}

internal fun DrawScope.cutStone(at: Offset, r: Float, pose: PrismPhase, glass: PrismGlass?) {
    val count = glass?.views?.size ?: 0
    val a = pose.angle
    rotate(pose.roll, at) {
        if (glass == null || count == 0) {
            stellarLens(at, r * .7f, a, .28f, frost, amber)
            return@rotate
        }
        val n = if (count == 1) 1 else count * 12
        val frametime = pose.sweep * n
        val current = frametime.toInt() % n
        val phase = frametime - floor(frametime)
        val d = max(1, (r * 2f).roundToInt())
        val origin = IntOffset((at.x - r).roundToInt(), (at.y - r).roundToInt())
        fun frame(index: Int, opacity: Float) {
            val sheet = glass.views[index / 12]
            val square = sheet.width / 4
            drawImage(
                sheet,
                IntOffset(index % 4 * square, index % 12 / 4 * square),
                IntSize(square, square),
                origin,
                IntSize(d, d),
                alpha = opacity,
                filterQuality = FilterQuality.Low,
            )
        }
        // Crossfade over the last quarter of the view spacing to keep sharp facet edges.
        frame(current, 1f)
        if (n > 1 && phase > .65f) frame((current + 1) % n, window(phase, .65f, 1f))
        val highlight = at + Offset(-.54f + .21f * cos(2 * a), -.48f + .16f * sin(a)) * r
        val shimmer = .5f + .5f * sin(TAU * pose.sweep * 3f)
        halo(at, r * .83f, Color(0xFF659AFF), .19f)
        flare(highlight, r * (.14f + .27f * shimmer), frost, .61f + .39f * shimmer)
        flare(
            at + Offset(.48f, .54f) * r,
            r * (.08f + .19f * (1f - shimmer)),
            amber,
            .96f - .45f * shimmer,
        )
        flare(at + Offset(-.21f, .883f) * r, .112f * r, white, .65f)
        repeat(9) { j ->
            val t = j * 2.399963f
            val glint = (.5f + .5f * cos(4f * a + t)).pow(13f)
            if (glint > .08f) {
                val xy = at + Offset(.55f * cos(t), .79f * sin(t)) * r
                flare(xy, r * (.08f + .19f * glint), if (j % 3 == 0) amber else frost, glint)
            }
        }
    }
}

private fun DrawScope.sky(
    at: Offset,
    r: Float,
    glass: PrismGlass?,
    phase: PrismPhase,
    longitude: Float,
    pitch: Float,
    quiet: Boolean,
) {
    val a = phase.angle
    drawRect(deepSky)
    glass?.sky?.let { cloud ->
        val w = (max(size.width, size.height * .94f) * 1.11f)
        val h = w * cloud.height / cloud.width
        val delta = Offset(r * .045f * sin(longitude + a), r * (.033f * cos(a) + pitch * .041f))
        drawImage(
            cloud,
            dstOffset =
                IntOffset(
                    (at.x - w * .5f + delta.x).roundToInt(),
                    (at.y - h * .5f + delta.y).roundToInt(),
                ),
            dstSize = IntSize(w.roundToInt(), h.roundToInt()),
            alpha = .87f,
        )
    }
    halo(at + Offset(-.65f, .39f) * r, r * 1.34f, Color(0xff1685FF), .45f)
    halo(at + Offset(.51f, -.43f) * r, r * 1.12f, Color(0xff8662FB), .5f)
    // The bright side rotates out from behind the collapsing core.
    glass?.ink?.let { ink ->
        val dim = hypot(size.width, size.height) * (1.12f + .23f * phase.bind + .21f * phase.recoil)
        val roll = -57.29578f * (a - .28f * sin(a) + .27f * sin(longitude)) - .8f * phase.roll
        val delta = Offset(sin(a + longitude), cos(a) + pitch * .2f) * r * .09f
        rotate(roll, at) {
            drawImage(
                ink,
                dstOffset =
                    IntOffset(
                        (at.x - dim * .5f + delta.x).roundToInt(),
                        (at.y - dim * .5f + delta.y).roundToInt(),
                    ),
                dstSize = IntSize(dim.roundToInt(), dim.roundToInt()),
                alpha = phase.day,
            )
        }
    }
    if (glass != null && !quiet) printedLight(glass, at, r, phase, longitude, pitch)
    // Far objects rotate more slowly than material in the focal plane.
    val specks = if (quiet) 90 else 358
    for (i in 1..specks) {
        val orbital = (i * 2.399963f) + .07f * sin(a + i * .008f) + .062f * sin(longitude)
        val radius = r * (.38f + 1.53f * sqrt(((i * 317) % 373) / 373f)) * (1 - .21f * phase.bind)
        val xy = at + Offset(cos(orbital), sin(orbital)) * radius
        val brightness = .57f + .42f * sin(a * (1 + (i % 3)) + i * .69f)
        val color =
            when (i % 6) {
                0 -> amber
                1 -> iridescent
                else -> frost
            }
        if (i % 27 == 0) flare(xy, r * (.009f + .034f * brightness), color, brightness)
        else drawCircle(color, r * (.0016f + .0033f * brightness), xy, brightness)
    }
}

/** A halftone ribbon wraps around the optical axis. View-space depth determines dot pitch. */
private fun DrawScope.printedLight(
    glass: PrismGlass,
    at: Offset,
    r: Float,
    phase: PrismPhase,
    longitude: Float,
    pitch: Float,
) {
    val angle = phase.angle
    val points = glass.dots
    val paint = glass.dotPaint
    rotate(-25f + 12f * sin(angle) + pitch * 8f, at) {
        for (layer in 0..2) {
            val z0 = 1.36f - layer * .197f
            val b = angle + longitude + layer * .24f
            val eccentricity = .39f + .113f * sin(b)
            var ix = 0
            for (i in -40..40) {
                val u = i * .046f
                val x0 = u + .025f * sin(b + u * 5f)
                val z = z0 + .14f * cos(u * 3f + b)
                val projection = 1f / (z - .109f * phase.bind)
                val arch = sin(u * 2.91f + b) * .074f + cos(5f * u - b) * .035f
                val shadow = sin(2f * b + .48f * u) * .058f
                val y0 = (if (layer == 1) -1f else 1f) * eccentricity + arch + shadow
                for (j in -5..5) {
                    val y = y0 + j * .046f * (1f + .35f * u * u)
                    val lens = projection * (1f + .116f / (x0 * x0 + y * y + .48f))
                    points[ix++] = at.x + r * x0 * lens
                    points[ix++] = at.y + r * y * lens
                }
            }
            paint.strokeWidth = max(.63f, r * (.0055f + .0021f * layer))
            paint.color =
                if (phase.day > .6f) deepSky.copy(.32f * (phase.day - .6f) / .4f)
                else frost.copy((.34f + .074f * layer) * (1f - phase.day / .6f))
            drawContext.canvas.drawRawPoints(PointMode.Points, points, paint)
        }
    }
}

/** Foreshortened ellipses recede into the same focus while each near rim passes the viewer. */
private fun DrawScope.lensWell(
    at: Offset,
    r: Float,
    phase: PrismPhase,
    tilt: Float,
    longitude: Float,
) {
    val a = phase.angle
    val axis = Offset(sin(a + longitude), cos(2f * a) + tilt * .45f) * r * .18f
    val azimuth = cos(a + longitude) * 19f + tilt * 9f
    rotate(azimuth, at) {
        for (i in 0 until 13) {
            val s = (i / 13f + a / TAU) % 1f
            val scale = .17f / (1.08f - s)
            val anchor = at + axis * (1f - s)
            val w = r * scale
            val h = w * (.8f + .12f * cos(a))
            val box = anchor - Offset(w, h)
            val extent = Size(w * 2, h * 2)
            val fade = (sin(s * PI.toFloat()).coerceIn(0f, 1f) * (.39f + .44f * phase.bind))
            val tone = if (i % 3 == 0) amber else frost
            drawOval(tone, box, extent, alpha = fade, style = Stroke(r * .0028f))
            drawArc(
                tone,
                i * 27f + a * 57.29578f,
                49f,
                false,
                box,
                extent,
                fade,
                style = Stroke(r * .009f),
            )
        }
    }
}

/** Transparent fragments use one three-dimensional rotation before perspective division. */
private fun DrawScope.shards(
    center: Offset,
    r: Float,
    pose: PrismPhase,
    longitude: Float,
    pitch: Float,
    front: Boolean,
    kept: Float,
) {
    val a = pose.angle
    val count = if (r < 80.dp.toPx()) 23 else 89
    val contour = Path()
    val light = Path()
    for (i in 0 until count) {
        val seed = i * 2.399963f
        val amberShard = i < round(kept * count)
        val collapse = if (amberShard) 0f else pose.bind
        val t = seed + a + longitude + collapse * 2.86f
        val spin = seed * .92f + a * (2 + i % 3) + longitude
        val z = sin(t)
        if ((z >= 0f) != front) continue
        val depth = 1f / (1.5f - .75f * z)
        val span =
            (.74f + (i * 71 % 23) * .039f) * (1 - .885f * collapse) * (1f + .45f * pose.recoil)
        val y = sin(t) * (.21f + .16f * pitch) + cos(seed * 2.05f) * .54f
        val q = center + Offset(cos(t), y) * r * (span * depth)
        val size =
            r *
                (.027f + .012f * (i % 5)) *
                (if (i % 7 == 0) 2.62f else 1f) *
                depth *
                (1 - .5f * collapse)
        val long = Offset(cos(spin), sin(spin)) * size
        val across =
            Offset(-sin(spin), cos(spin)) * (size * .62f * (.22f + .72f * abs(cos(t * 3 + seed))))
        val tip = q + long
        val base = q - long * .78f
        val side = q + across
        val tint =
            when {
                amberShard -> amber
                i % 4 == 0 -> iridescent
                else -> frost
            }
        val alpha = (.74f + .22f * z) * (1 - collapse * .67f)
        contour.rewind()
        contour.moveTo(tip.x, tip.y)
        contour.lineTo(side.x, side.y)
        contour.lineTo(base.x, base.y)
        contour.lineTo(q.x - across.x * .72f, q.y - across.y * .72f)
        contour.close()
        drawPath(contour, deepSky, alpha * .79f)
        light.rewind()
        light.moveTo(tip.x, tip.y)
        light.lineTo(side.x, side.y)
        light.lineTo(base.x, base.y)
        light.close()
        drawPath(light, tint, alpha * (.57f + .43f * cos(spin)))
        val ridge = q + across * .19f + long * .31f
        light.rewind()
        light.moveTo(tip.x, tip.y)
        light.lineTo(ridge.x, ridge.y)
        light.lineTo(q.x - across.x * .72f, q.y - across.y * .72f)
        light.close()
        drawPath(light, if (amberShard) amber else white, alpha * (.54f + .44f * sin(spin)))
        drawPath(contour, tint, alpha, style = Stroke(max(.33f, r * .00298f)))
        if (i % 5 == 0) flare(tip, size * .72f, tint, alpha * (.5f + .5f * cos(3 * a + seed)))
    }
}

internal fun DrawScope.archiveLens(
    time: Float,
    longitude: Float,
    tilt: Float,
    kept: Float,
    usage: Float?,
    strength: Float,
    quiet: Boolean,
    glass: PrismGlass? = null,
) {
    val r = min(size.width * .433f, size.height * .436f)
    if (r < 1f) return
    val f = prismPhase(time, longitude, tilt, strength, quiet)
    val at = center + Offset(sin(longitude + f.angle), sin(f.angle * 2f) + tilt * .5f) * r * .04f
    val a = f.angle
    val heat = f.flare
    val collapse = f.bind
    sky(at, r, glass, f, longitude, tilt, quiet)
    if (!quiet) lensWell(at, r, f, tilt, longitude)
    // Uncompressed objects stay on the outer orbit. The other filaments sink into the caustic.
    rotate(-26f + sin(a) * 9f + tilt * 13f, at) {
        shards(at, r, f, longitude, tilt, false, kept)
        for (i in 0..4) {
            val h = .23f + .14f * sin(a + i * .17f + longitude)
            val w = r * (.99f + i * .109f) * (1 - .64f * collapse)
            drawOval(
                if (i == 0) amber else frost,
                at - Offset(w, w * h),
                Size(2 * w, 2 * w * h),
                if (i == 0) .53f else .24f,
                style = Stroke(max(.38f, r * .00212f)),
            )
        }
    }
    val ring = r * (.88f - .417f * collapse)
    drawCircle(frost, ring, at, .63f, style = Stroke(r * .0031f))
    drawCircle(frost, ring * .977f, at, .32f, style = Stroke(r * .002f))
    drawCircle(iridescent, ring * 1.09f, at, .48f, style = Stroke(r * .002f))
    val sweeps = if (quiet) 24 else 96
    for (i in 0 until sweeps) {
        val t = i * TAU / sweeps + a + longitude
        val extent = if (i % 8 == 0) .068f else if (i % 2 == 0) .021f else .012f
        val dir = Offset(cos(t), sin(t))
        drawLine(
            if (i % 8 == 0) amber else frost,
            at + dir * ring,
            at + dir * ring * (1 + extent),
            r * .003f,
            alpha = .68f,
        )
    }
    usage
        ?.takeIf { it.isFinite() }
        ?.let {
            val span = it.coerceIn(0f, 1f)
            drawArc(
                amber,
                -90f,
                360f * span,
                false,
                at - Offset(ring, ring),
                Size(ring * 2, ring * 2),
                .76f,
                style = Stroke(r * .006f),
            )
            flare(at + Offset(sin(span * TAU), -cos(span * TAU)) * ring, .073f * r, amber, .9f)
        }
    val fan = r * (1f - .8f * collapse)
    val rays = if (quiet) 24 else 144
    for (i in 1..rays) {
        val u = (i * .6180339f + a / TAU * (if (i % 2 == 0) 1 else 2)) % 1f
        val t = i * 2.399963f + longitude + .71f * sin(a) + u * 1.78f
        val k = Offset(cos(t), sin(t))
        val radius = fan * (1.68f - u * 1.44f)
        val len = r * (.028f + .24f * collapse + .06f * sin(t)) * sin(u * 3.141593f)
        val tang = Offset(-k.y, k.x)
        val opacity = sin(u * 3.141593f).coerceIn(0f, 1f)
        drawLine(
            if (i % 5 == 0) amber else frost,
            at + k * radius,
            at + k * (radius + len) - tang * (len * .44f),
            r * (.0019f + .002f * sin(t).absoluteValue),
            alpha = opacity * (.19f + .49f * collapse),
        )
    }
    if (f.day > .2f) halo(at, r * 1.1f, deepSky, f.day * .64f)
    halo(at, r * .98f, Color(0xff84DAFF), .39f + .35f * collapse)
    halo(at, r * .61f, white, .28f + .6f * collapse)
    cutStone(at, r * f.radius, f, glass)
    // Thin double caustics cross the foreground as the outer facets close.
    if (!quiet) {
        rotate(31f - tilt * 16f + sin(a) * 12f, at) {
            for (i in 0..2) {
                val rx = r * (1.16f - .34f * collapse + i * .043f)
                val ry = rx * (.18f + .092f * sin(a + longitude))
                val point = at - Offset(rx, ry)
                val extent = Size(rx * 2, ry * 2)
                drawArc(
                    frost,
                    11f,
                    151f,
                    false,
                    point,
                    extent,
                    alpha = .18f,
                    style = Stroke(r * .0023f),
                )
                val theta = TAU * (i / 3f) + a + longitude
                val pulse = sin(theta).coerceAtLeast(0f)
                if (pulse > 0f) {
                    val pos = at + Offset(rx * cos(theta), ry * sin(theta))
                    drawArc(
                        frost,
                        theta * 57.296f - 28f,
                        28f,
                        false,
                        point,
                        extent,
                        .71f * pulse,
                        style = Stroke(r * .0032f),
                    )
                    flare(pos, r * (.067f + .035f * collapse), if (i == 1) amber else frost, pulse)
                }
            }
        }
    }
    rotate(-26f + sin(a) * 9f + tilt * 13f, at) { shards(at, r, f, longitude, tilt, true, kept) }
    if (f.shock in 0.0001f..0.9999f) {
        val v = f.shock
        val alpha = (4 * v * (1 - v)).coerceIn(0f, 1f)
        drawCircle(frost, r * (.27f + 1.33f * v), at, alpha * .74f, style = Stroke(r * .012f))
        drawCircle(white, r * (.24f + 1.30f * v), at, alpha * .81f, style = Stroke(r * .002f))
    }
    if (heat > .001f) {
        halo(at, r * 2f, iridescent, heat * .53f)
        halo(at, r * 1.21f, white, heat * .77f)
        for (i in 0..25) {
            val t = i * 2.39996f + .18f * a
            val k = Offset(cos(t), sin(t))
            drawLine(
                frost,
                at,
                at + k * r * (.5f + .12f * (i % 8)),
                r * (if (i % 3 == 0) .029f else .006f),
                alpha = .32f * heat,
            )
        }
        rotate(f.roll * .4f, at) { flare(at, r * .71f, white, heat) }
    }
}
