package me.rerere.rikkahub.ui.components.message

import androidx.compose.runtime.State
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.unit.*
import kotlin.math.*
import me.rerere.rikkahub.ui.pages.software.visual.TAU
import me.rerere.rikkahub.ui.pages.software.visual.fourStar
import me.rerere.rikkahub.ui.pages.software.visual.halo

internal val opal = Color(0xffcbf6ff)
internal val lunar = Color(0xffffdfb2)
private val azurite = Color(0xff538cff)
private val violet = Color(0xffb793ff)
private val dusk = Color(0xff040719)
private val rose = Color(0xffff886c)

/**
 * A dedicated projection hemisphere stays clear of the hand. Hit anchors never follow the picture.
 */
internal data class OrbitField(
    val centre: Offset,
    val radius: Float,
    val slots: List<Offset>,
    val message: Float,
    val label: Float,
    val controlsBelow: Boolean,
)

internal fun orbitFieldGeometry(
    pole: Offset,
    w: Float,
    h: Float,
    d: Float,
    count: Int,
): OrbitField {
    val below = pole.y >= h * .435f
    val rows = if (count > 5) 2 else 1
    val spacing = min(79f * d, h * .143f)
    val margin = min(69f * d, h * .133f)
    val width = min(w - 8 * d, 480 * d)
    if (h < 345f * d || w < 332f * d)
        return OrbitField(
            Offset(w / 2f, h / 2f),
            min(min(w, h) * .18f, d * 47f),
            shortOrbitSlots(pole, w, h, d, count),
            0f,
            0f,
            below,
        )
    val first = (count + 1) / 2
    val slots =
        List(count) { i ->
            val row = if (i >= first && rows == 2) 1 else 0
            val n = if (rows == 1) count else if (row == 1) count - first else first
            val x = (i - row * first + .5f) / n - .5f
            val fromEdge = margin + (rows - 1 - row) * spacing + (1 - 4 * x * x) * 13f * d
            Offset(w * .5f + x * width, if (below) h - fromEdge else fromEdge)
        }
    val band = margin + spacing * (rows - 1) + 54 * d
    val above = if (below) 0f else band
    val extent = (h - band).coerceAtLeast(1f)
    val label = above + extent - min(46 * d, .14f * extent)
    val message = above + min(65 * d, .18f * extent)
    val r = min((label - message) * .385f, width * .35f)
    return OrbitField(
        Offset(w * .5f, (label + message) * .5f),
        r.coerceAtLeast(1f),
        slots,
        message,
        label,
        below,
    )
}

internal fun DrawScope.skyPlate(field: ImageBitmap, at: Offset, r: Float, alpha: Float) {
    if (alpha <= .001f || r <= 0f) return
    val ratio = field.width.toFloat() / field.height
    val w = max(size.width * 1.21f, size.height * ratio * 1.21f)
    val h = w / ratio
    val x = (at.x - w * .5f).coerceIn(size.width - w, 0f)
    val y =
        ((size.height - h) * .5f + (at.y - size.height * .5f) * .45f).coerceIn(size.height - h, 0f)
    drawRect(dusk, alpha = alpha * .97f)
    drawImage(
        field,
        dstOffset = IntOffset(x.roundToInt(), y.roundToInt()),
        dstSize = IntSize(w.roundToInt(), h.roundToInt()),
        alpha = alpha * .89f,
    )
    drawRect(
        Brush.radialGradient(listOf(Color.Transparent, dusk.copy(alpha = .72f)), at, r * 2.75f),
        alpha = alpha,
    )
}

/**
 * Rectilinear perspective, observer at +5.6. Each ribbon is split on z=0 so the glass sphere
 * occludes its far half. In the near half both the stones and their spacing magnify.
 */
private class Plane(val centre: Offset, val radius: Float, tilt: Float, roll: Float) {
    val st = sin(tilt)
    val ct = cos(tilt)
    val axis = Offset(cos(roll), sin(roll))
    val normal = Offset(-axis.y, axis.x)

    fun project(x: Float, y: Float, z: Float): Offset {
        val scale = radius * 5.6f / (5.6f - z)
        return centre + (axis * x + normal * y) * scale
    }

    fun at(a: Float, r: Float = 1f, dy: Float = 0f): Offset {
        val y = sin(a) * r
        return project(cos(a) * r, y * st + dy * ct, y * ct - dy * st)
    }
}

private fun DrawScope.lensBall(
    bitmap: ImageBitmap,
    at: Offset,
    r: Float,
    time: Float,
    spin: Float,
    mix: Float,
    tint: Color,
) {
    if (r < 1 || mix < .001f) return
    val shape = Path().apply { addOval(Rect(at, r)) }
    val d = IntSize((2 * r + 2).roundToInt(), (2 * r + 2).roundToInt())
    val offset = IntOffset((at.x - r - 1).roundToInt(), (at.y - r - 1).roundToInt())
    halo(at, r * 1.7f, tint, .44f * mix)
    clipPath(shape) {
        rotate(spin, at) { drawImage(bitmap, dstOffset = offset, dstSize = d, alpha = mix) }
        val light = at + Offset(-.32f + .28f * sin(time), -.56f) * r
        drawCircle(
            Brush.radialGradient(
                0f to Color.White.copy(.16f),
                .55f to Color.Transparent,
                .81f to dusk.copy(.45f),
                1f to tint.copy(.78f),
                center = light,
                radius = 1.66f * r,
            ),
            r,
            at,
            mix,
        )
        drawCircle(
            Brush.radialGradient(
                .54f to Color.Transparent,
                .88f to Color(0x77020a3e),
                .962f to tint.copy(.33f),
                1f to Color.White,
                center = at,
                radius = r,
            ),
            r,
            at,
            mix,
        )
        val meridian = Plane(at, r, .23f + .15f * cos(time), -.51f)
        val rim = Path()
        for (j in -3..3) {
            val height = j * .24f
            val radius = sqrt(1f - height * height)
            rim.reset()
            for (i in 0..40) {
                val v = meridian.at(i * TAU / 80f, radius, height)
                if (i == 0) rim.moveTo(v.x, v.y) else rim.lineTo(v.x, v.y)
            }
            drawPath(rim, opal, .36f * mix, style = Stroke(r * .0045f))
        }
        val flare = at + Offset(.24f * cos(time), -.23f) * r
        halo(flare, .56f * r, Color.White, .85f * mix)
        fourStar(flare, r * .37f, Color.White, mix)
    }
    drawCircle(opal, r, at, mix * .91f, style = Stroke(r * .012f))
    drawArc(
        Color.White,
        202f + 12f * sin(time),
        52f,
        false,
        at - Offset(r, r) * .944f,
        Size(1.888f * r, 1.888f * r),
        .94f * mix,
        style = Stroke(r * .036f, cap = StrokeCap.Round),
    )
}

private fun DrawScope.rings(
    plane: Plane,
    t: Float,
    front: Boolean,
    ink: Color,
    light: Float,
    still: Boolean,
) {
    val start = if (front) 0f else TAU * .5f
    val r = plane.radius
    val path = Path()
    val edge = if (front) 1f else .64f
    fun arc(track: Float, width: Float, alpha: Float, tint: Color) {
        path.reset()
        for (k in 0..64) {
            val q = plane.at(start + k * (TAU / 128f), track)
            if (k == 0) path.moveTo(q.x, q.y) else path.lineTo(q.x, q.y)
        }
        drawPath(path, tint, alpha * light * edge, style = Stroke((width * r).coerceAtLeast(.62f)))
    }
    arc(.98f, .095f, .11f, ink)
    arc(1.033f, .005f, .91f, opal)
    arc(.968f, .007f, .96f, ink)
    arc(.897f, .016f, .38f, ink)
    arc(.842f, .004f, .92f, lunar)
    arc(1.197f, .0038f, .48f, opal)
    val count = if (still) 36 else 84
    for (i in 0 until count) {
        val a = start + ((i * 1f / count + t * .055f) % 1f) * TAU * .5f
        val k = if (i % 6 == 0) .084f else .029f
        drawLine(
            if (i % 6 == 0) lunar else opal,
            plane.at(a, .967f),
            plane.at(a, .967f - k),
            r * .006f,
            alpha = .81f * edge * light,
        )
    }
    for (j in 0..4) {
        val a = (t * .63f + TAU * j / 5f) % TAU
        if ((sin(a) >= 0f) != front) continue
        val v = plane.at(a, if (j % 2 == 0) 1.197f else .842f)
        val scale = 1f + sin(a) * .28f
        val shade = if (j % 2 == 0) lunar else opal
        halo(v, .158f * r * scale, shade, .53f * light)
        drawCircle(shade, .032f * r * scale, v, light)
        fourStar(v, .10f * r * scale, Color.White, light)
    }
}

private fun DrawScope.fragments(
    plane: Plane,
    t: Float,
    front: Boolean,
    ink: Color,
    force: Float,
    opacity: Float,
) {
    val r = plane.radius
    val path = Path()
    for (i in 0 until 29) {
        val a = (t * (.17f + .037f * (i % 4)) + 2.39996f * i) % TAU
        val orbit = 1.15f + .21f * sin(i * 17f) + .42f * force
        val height = (.25f + .42f * force) * sin(i * 12.8f + t * .42f)
        val z = sin(a) * orbit * plane.ct - height * plane.st
        if ((z >= 0f) != front) continue
        val v = plane.at(a, orbit, height)
        val scale = r * (.024f + ((i * 17) % 7) * .009f) * (1f + .23f * z) * (1f + .72f * force)
        val axis = Offset(cos(a + t + i), sin(a + t + i)) * scale
        val across = Offset(axis.y, -axis.x) * (.51f * cos(i + t * 1.3f))
        val color = if (i % 4 == 0) lunar else if (i % 3 == 0) violet else ink
        for (side in -1..1 step 2) {
            path.reset()
            val p = v + axis
            val q = v - axis
            val k = v + across * side.toFloat()
            path.moveTo(p.x, p.y)
            path.lineTo(k.x, k.y)
            path.lineTo(q.x, q.y)
            path.close()
            drawPath(path, if (side > 0) color else opal, opacity * if (side > 0) .57f else .2f)
            drawLine(color, p, k, r * .006f, alpha = opacity * .87f)
        }
    }
}

/** Bent photon paths behind the horizon and the hot narrow side of the near disc. */
private fun DrawScope.eclipse(at: Offset, r: Float, t: Float, mix: Float, field: ImageBitmap) {
    if (mix < .001f) return
    rotate(-19f, at) {
        halo(at, 1.75f * r, rose, mix * .69f)
        halo(at, .95f * r, lunar, mix)
        val mask = Path().apply { addOval(Rect(at, .68f * r)) }
        clipPath(mask) {
            rotate(-t * 51, at) {
                drawImage(
                    field,
                    dstOffset = IntOffset((at.x - r).toInt(), (at.y - r).toInt()),
                    dstSize = IntSize((2 * r).roundToInt(), (2 * r).roundToInt()),
                    alpha = .51f * mix,
                )
            }
        }
        drawCircle(
            Brush.radialGradient(
                .42f to Color.Transparent,
                .68f to rose.copy(.28f),
                .77f to Color.Transparent,
                center = at,
                radius = r,
            ),
            r,
            at,
            mix,
        )
        for (i in 0..13) {
            val radius = r * (.49f + i * .017f)
            drawArc(
                if (i < 4) Color.White else Color(0xffffa85f),
                179f,
                183f,
                false,
                at - Offset(radius, radius),
                Size(2 * radius, 2 * radius),
                mix * (.91f - i * .058f),
                style = Stroke(.019f * r),
            )
        }
        drawCircle(Color(0xff01020b), r * .512f, at, mix)
        val step = TAU / 100f
        val path = Path()
        for (i in 0..14) {
            val q = .76f + i * .048f
            path.reset()
            for (j in 0..50) {
                val a = j * step
                val x = q * cos(a)
                val y = sin(a) * q * .135f + .048f * cos(a * 2 + 4.6f * t + i) + .081f * (1f / q)
                if (j == 0) path.moveTo(at.x + r * x, at.y + r * y)
                else path.lineTo(at.x + r * x, at.y + r * y)
            }
            drawPath(
                path,
                if (i < 3) Color.White else if (i < 7) lunar else rose,
                (1f - i * .056f) * mix,
                style = Stroke(r * (if (i < 3) .018f else .012f)),
            )
        }
        for (i in 0..94) {
            val age = (t * .48f + (i * 43 % 97) / 97f) % 1f
            val a = i * 2.39996f + age * age * 8f
            val rr = r * (1.65f - age * 1.16f)
            val point = at + Offset(cos(a), sin(a) * .21f) * rr
            val opacity = mix * sin(age * PI.toFloat()).coerceIn(0f, 1f)
            drawLine(
                if (i % 4 == 0) lunar else rose,
                point,
                point + Offset(-sin(a), .21f * cos(a)) * rr * .084f,
                r * .007f,
                alpha = opacity,
            )
        }
        halo(at - Offset(.65f, -.08f) * r, .48f * r, lunar, mix)
        fourStar(at - Offset(.65f, -.08f) * r, .27f * r, Color.White, mix)
        drawCircle(lunar, r * .51f, at, mix, style = Stroke(.009f * r))
    }
}

internal fun DrawScope.projection(
    field: OrbitField,
    sky: ImageBitmap,
    lens: ImageBitmap,
    time: Float,
    touch: Offset?,
    pole: Offset,
    strengths: List<Pair<OrbitEffect, State<Float>>>,
    enter: Float,
    exit: Float,
    still: Boolean,
    drive: Float,
) {
    val t = if (still) 1.75f else time + .28f * sin(time * 1.74f) + drive * .48f
    val u = enter.coerceIn(0f, 1f)
    val energy = 1f - exit
    val parallax =
        if (still || touch == null) Offset.Zero
        else
            Offset(
                (touch.x / size.width - .5f).coerceIn(-.5f, .5f),
                (touch.y / size.height - .5f).coerceIn(-.5f, .5f),
            )
    val center = field.centre + (pole - field.centre) * (1f - u) + parallax * field.radius * .22f
    val r = field.radius * (.23f + .77f * u) * (1f - .59f * exit * exit)
    if (r < 1f) return
    skyPlate(sky, field.centre - parallax * field.radius * .33f, field.radius, u)
    perspective(field, parallax, t, u * energy, still, false)
    fun pull(e: OrbitEffect) =
        strengths.firstOrNull { it.first == e }?.second?.value?.coerceIn(0f, 1f) ?: 0f
    val copy = pull(OrbitEffect.Copy)
    val fork = pull(OrbitEffect.Fork)
    val remove = pull(OrbitEffect.Remove)
    val reaction = pull(OrbitEffect.React)
    val translate = pull(OrbitEffect.Translate)
    val quote = pull(OrbitEffect.Quote)
    val save = pull(OrbitEffect.Save)
    val select = pull(OrbitEffect.Select)
    val edit = pull(OrbitEffect.Edit)
    val renew = pull(OrbitEffect.Renew)
    val splits = (copy + fork).coerceAtMost(1f)
    val spectrum = lerp(lerp(opal, lunar, save), rose, remove)
    val drift = .48f + .18f * sin(t * .77f)
    val tilt = drift + parallax.y * .34f + quote * .38f
    val driftAngle = -.36f + .21f * cos(t * .44f) + parallax.x * .43f + fork * .76f
    val plane = Plane(center, r, tilt, driftAngle)
    val outer = Plane(center, r * .98f, .59f, -1.16f + parallax.x * .51f)
    val velocity = t + renew * 2.2f
    val lum = u * energy
    val balpha = lum * (1f - remove)
    halo(center, r * 1.65f, azurite, .23f * balpha)
    val back = if (still) 39 else 134
    repeat(back) { i ->
        val angle = i * 2.39996f + t * (.082f + i % 4 * .04f)
        val f = i.toFloat() / back
        val distance = (.86f + 1.36f * f + 1.3f * exit) * r
        val at = center + Offset(cos(angle), sin(angle)) * distance
        val pulse = .63f + .36f * sin(3f * t + 31f * i)
        val tone = if (i % 5 == 0) lunar else opal
        drawCircle(tone, r * (.0035f + .0038f * pulse), at, lum * pulse)
        if (i % 9 == 0) fourStar(at, r * (.013f + .032f * pulse), Color.White, lum * pulse, tone)
    }
    if (!still) fragments(outer, t, false, spectrum, fork + exit, lum)
    rings(plane, velocity, false, spectrum, balpha, still)
    val planet = r * (.645f - .233f * splits)
    val shift = Offset(.56f, -.186f + .385f * fork) * r * splits
    val ball = center - shift
    if (splits > 0f) lensBall(lens, center + shift, planet, t, -t * 12f, balpha * splits, violet)
    lensBall(lens, ball, planet, t, t * 8f + parallax.x * 27f, balpha, spectrum)
    if (fork > .005f) {
        rotate(18f, center) {
            val height = r * 1.14f
            for (i in -1..1 step 2) {
                val side = if (i < 0) opal else lunar
                for (j in 0..4) {
                    val offset = r * i * (.10f + j * .077f + .032f * sin(t * 1.32f + j)) * fork
                    val q = center + Offset(offset, 0f)
                    val reach = height * (.90f - j * .082f)
                    val stroke =
                        Path().apply {
                            moveTo(q.x, q.y - reach)
                            lineTo(q.x + offset * .35f, q.y)
                            lineTo(q.x, q.y + reach)
                            lineTo(q.x - offset * .38f, q.y)
                            close()
                        }
                    drawPath(stroke, side, (.25f - j * .027f) * fork)
                    drawPath(stroke, side, .73f * fork, style = Stroke(.006f * r))
                    val f = sin(2 * t + 3f * j) * reach
                    fourStar(q + Offset(0f, f), .074f * r, Color.White, fork, side)
                }
            }
            val half = (.11f + .08f * sin(t * 2.1f)) * r * fork
            val split =
                Path().apply {
                    moveTo(center.x, center.y - height)
                    lineTo(center.x + half, center.y)
                    lineTo(center.x, center.y + height)
                    lineTo(center.x - half, center.y)
                    close()
                }
            drawPath(
                split,
                Brush.horizontalGradient(
                    listOf(opal, violet, lunar, Color.White),
                    center.x - half,
                    center.x + half,
                ),
                alpha = fork * .81f,
            )
            drawLine(
                Color.White,
                center - Offset(0f, height),
                center + Offset(0f, height),
                .012f * r,
                alpha = fork,
            )
            fourStar(center, r * .42f, Color.White, fork, lunar)
        }
    }
    if (translate > .004f) {
        val x = .59f * r * sin(t * 1.9f)
        clipPath(Path().apply { addOval(Rect(center, planet)) }) {
            clipRect(left = center.x + x) {
                lensBall(lens, center, planet, t, -t * 34f, translate, rose)
                drawCircle(rose, planet, center, .41f * translate)
            }
            for (i in -1..1) {
                val a = center + Offset(x + .022f * r * i, 0f)
                drawLine(
                    if (i == 0) Color.White else if (i > 0) lunar else opal,
                    a - Offset(0f, r),
                    a + Offset(0f, r),
                    .014f * r,
                    alpha = translate,
                )
            }
        }
    }
    if (reaction > .003f) {
        val a = t * 1.7f
        val satellite = plane.at(a, 1.03f)
        if (sin(a) >= 0 || (satellite - center).getDistance() > .56f * r) {
            repeat(16) { i ->
                drawCircle(
                    lunar,
                    .03f * r * (1 - i / 16f),
                    plane.at(a - .04f * i, 1.03f),
                    reaction * (1 - i / 16f),
                )
            }
            lensBall(lens, satellite, r * (.175f + .065f * sin(a)), t, -t * 33, reaction, lunar)
        }
    }
    rings(plane, velocity, true, spectrum, balpha, still)
    if (quote > .005f || renew > .005f) {
        val intensity = max(quote, renew)
        for (i in 0..3) {
            val a = t * (.36f + renew * 2f) + i * TAU * .25f
            val k = .87f * r
            drawArc(
                lunar,
                a * 57.29578f,
                if (quote > .5f) 18f else 69f,
                false,
                center - Offset(k, k),
                Size(k * 2, k * 2),
                intensity,
                style = Stroke(r * .022f, cap = StrokeCap.Round),
            )
            fourStar(center + Offset(cos(a), sin(a)) * k, r * .13f, Color.White, intensity, lunar)
        }
    }
    if (save > .005f) {
        halo(center, r, lunar, save * .85f)
        repeat(8) { i ->
            val a = i * TAU / 8f + t * .14f
            val d = Offset(cos(a), sin(a))
            drawLine(lunar, center, center + d * r, .008f * r, alpha = save)
            fourStar(center + d * r, .091f * r, Color.White, save, lunar)
        }
        fourStar(center, r * .67f, Color.White, save, lunar)
    }
    if (select > .005f) {
        val sel = Plane(center, r, .90f, -.45f)
        for (i in 0..4) {
            val a = t * .27f + i * TAU / 5f
            val at = sel.at(a, .88f)
            drawLine(lunar, at, sel.at(a + TAU / 5f, .88f), r * .012f, alpha = select)
            lensBall(lens, at, r * .129f, t, 27f * i, select, opal)
        }
    }
    if (edit > .005f) {
        val phase = (t * .46f) % 1f
        for (j in 0..45) {
            val x = (phase + 1 - j / 45f) % 1f
            val at = plane.at(x * TAU, .87f, .19f * sin(x * 4 * TAU))
            drawCircle(lunar, r * .024f, at, edit * (1f - j / 45f))
            if (j == 0) fourStar(at, r * .23f, Color.White, edit, lunar)
        }
    }
    eclipse(center, r, t, remove, sky)
    if (!still) fragments(outer, t, true, spectrum, fork + exit, lum)
    if (!still) perspective(field, parallax, t, lum, still, true)
    val source = plane.at(2.76f + .28f * sin(t), 1.03f)
    halo(source, r * .41f, spectrum, lum * .75f)
    fourStar(source, r * .245f, Color.White, lum, spectrum)
    val dx = Offset(r * .92f, 0f)
    drawLine(
        Brush.linearGradient(
            listOf(Color.Transparent, Color.White, Color.Transparent),
            source - dx,
            source + dx,
        ),
        source - dx,
        source + dx,
        .009f * r,
        alpha = lum,
    )
    if (exit > 0f) {
        val flash = sin(exit * PI.toFloat()).coerceIn(0f, 1f)
        halo(center, r * (1f + exit), spectrum, flash)
        fourStar(center, r * .92f, Color.White, flash, spectrum)
    }
}

// Tilted engraved rings share the same vanishing point as the moving dust.
// The near and far planes move in opposite directions as the eye crosses the axis.
private fun DrawScope.perspective(
    field: OrbitField,
    eye: Offset,
    t: Float,
    alpha: Float,
    still: Boolean,
    front: Boolean,
) {
    val r = field.radius
    if (r < 1f || alpha <= 0f) return
    val origin = field.centre
    fun project(a: Float, z: Float, radial: Float): Offset {
        val x = cos(a)
        val y = sin(a)
        val k = 4.7f / (4.7f + z + x * .63f + y * .32f)
        return origin + (Offset(x, y * .945f) * radial - eye * (z * .29f)) * r * k
    }
    if (front) {
        repeat(72) { i ->
            val f = (t * .213f + i * .618034f) % 1f
            val a = i * 2.399963f + .026f * t
            val z = 2.25f - 4.55f * f
            val rad = .95f + (i % 6) * .24f
            val spot = project(a, z, rad)
            val tail = project(a, z + .18f * f, rad)
            val weight = alpha * sin(f * 3.14159f) * f
            val ink = if (i % 4 == 0) lunar else opal
            drawLine(ink, tail, spot, r * .008f, alpha = weight * .65f)
            drawCircle(ink, r * (.002f + .019f * f * f), spot, alpha = weight)
            if (i % 9 == 0) fourStar(spot, r * .076f, Color.White, weight, ink)
        }
        return
    }
    for (layer in 0..2) {
        val z = 1.97f - layer * 1.16f
        val turn = t * (if (layer % 2 == 0) .044f else -.058f) + layer * .61f
        val tone = if (layer == 1) lunar else opal
        val band = Path()
        repeat(4) { j ->
            val angle = turn + j * TAU * .25f
            for (step in 0..24) {
                val pt = project(angle + step * .059f, z, 1.96f)
                if (step == 0) band.moveTo(pt.x, pt.y) else band.lineTo(pt.x, pt.y)
            }
            for (step in 24 downTo 0) {
                val pt = project(angle + step * .059f, z, 2.03f)
                band.lineTo(pt.x, pt.y)
            }
            band.close()
        }
        drawPath(band, tone, .044f * alpha)
        drawPath(band, tone, .27f * alpha, style = Stroke(r * .003f))
        if (!still)
            repeat(48) { i ->
                val a = turn + i * TAU / 48
                val major = i % 6 == 0
                val point = project(a, z, 1.97f)
                drawLine(
                    tone,
                    point,
                    project(a, z, if (major) 2.15f else 2.01f),
                    r * .005f,
                    alpha = .43f * alpha,
                )
                if (major) drawCircle(tone, .016f * r, point, alpha = .83f * alpha)
            }
    }
}
