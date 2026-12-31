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
import me.rerere.rikkahub.ui.pages.software.visual.window

private val opal = Color(0xffdaf2fb)
private val lunar = Color(0xffffe3ba)
private val ash = Color(0xff475878)
private val violet = Color(0xffafaac6)
private val dusk = Color(0xff141c32)
private val rose = Color(0xffd49382)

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
    at: Offset,
    r: Float,
    time: Float,
    spin: Float,
    mix: Float,
    tint: Color,
) {
    if (r < 1 || mix < .001f) return
    val shape = Path().apply { addOval(Rect(at, r)) }
    halo(at, r * 1.6f, tint, .46f * mix)
    clipPath(shape) {
        val light = at + Offset(-.41f + .18f * sin(time), -.62f) * r
        drawCircle(
            Brush.radialGradient(
                0f to Color.White,
                .22f to tint,
                .54f to Color(0xff80a4be),
                .78f to Color(0xff435778),
                1f to dusk,
                center = light,
                radius = r * 1.62f,
            ),
            r,
            at,
            mix,
        )
        // Project each cloud belt on a sphere, fading into the limb at either end.
        // Small moons only need the normal shading, not thirty strokes.
        if (r > 15.dp.toPx()) {
            val belt = Path()
            val a = spin * .037f
            rotate(-26f + sin(time) * 5f, at) {
                for (k in -15..15) {
                    val y = k * .061f
                    val reach = sqrt(1f - y * y)
                    belt.reset()
                    for (j in 0..32) {
                        val longitude = (j - 16) * .09817f
                        val z = cos(longitude) * reach
                        val wind = longitude + a * (1f - .23f * y)
                        val ripple =
                            .041f * sin(wind * 4f + 3f * y) + .014f * cos(wind * 9f + 7f * y)
                        val v = at + Offset(sin(longitude) * reach, y + z * (.18f + ripple)) * r
                        if (j == 0) belt.moveTo(v.x, v.y) else belt.lineTo(v.x, v.y)
                    }
                    drawPath(
                        belt,
                        when (k % 4) {
                            0 -> opal
                            1 -> lunar
                            else -> dusk
                        },
                        (.16f + .10f * sin(k * 13.2f)) * mix,
                        style = Stroke(r * (.031f + .023f * cos(k * 2.7f))),
                    )
                }
            }
        }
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
        val flare = at + Offset(-.37f + .16f * cos(time), -.57f) * r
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
    night: Boolean,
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
    arc(.98f, .095f, .13f, ink)
    arc(1.033f, .006f, .76f, if (night) opal else ash)
    arc(.968f, .012f, .96f, ink)
    arc(.897f, .016f, .38f, ink)
    arc(.842f, .008f, .80f, if (night) lunar else Color(0xffa99075))
    arc(1.147f, .005f, .48f, ink)
    val count = 54
    for (i in 0 until count) {
        val a = start + ((i * 1f / count + t * .055f) % 1f) * TAU * .5f
        val k = if (i % 6 == 0) .084f else .029f
        drawLine(
            if (i % 6 == 0) ink else if (night) opal else ash,
            plane.at(a, .967f),
            plane.at(a, .967f - k),
            r * .009f,
            alpha = .81f * edge * light,
        )
    }
    for (j in 0..4) {
        val a = (t * .63f + TAU * j / 5f) % TAU
        if ((sin(a) >= 0f) != front) continue
        val v = plane.at(a, if (j % 2 == 0) 1.147f else .842f)
        val scale = 1f + sin(a) * .28f
        val shade = if (j % 2 == 0) lunar else opal
        halo(v, .16f * r * scale, if (night) shade else ash, .85f * light)
        drawCircle(shade, .032f * r * scale, v, light)
        fourStar(v, .10f * r * scale, Color.White, light)
    }
}

/** Bent photon paths behind the horizon and the hot narrow side of the near disc. */
private fun DrawScope.eclipse(at: Offset, r: Float, t: Float, mix: Float) {
    if (mix < .001f) return
    rotate(-19f, at) {
        halo(at, 1.75f * r, rose, mix * .69f)
        halo(at, .95f * r, lunar, mix)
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
                if (i < 4) Color.White else Color(0xffb68675),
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
        for (i in 0..63) {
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

/** Preview and release share the same globe. The field stays on the live page throughout. */
internal fun DrawScope.drawCelestial(
    stage: OrbitStage,
    strengths: List<Pair<OrbitEffect, State<Float>>>,
    chosen: OrbitEffect?,
    slot: Offset?,
    finger: Offset,
    time: Float,
    enter: Float,
    exit: Float,
    still: Boolean,
    night: Boolean,
) {
    val t = if (still) 1.75f else time + .22f * sin(time * 1.74f) + exit * exit * .52f
    val parallax =
        if (still) Offset.Zero
        else
            Offset(
                (finger.x / size.width - .5f).coerceIn(-.5f, .5f),
                (finger.y / size.height - .5f).coerceIn(-.5f, .5f),
            )
    val u = window(enter, .08f, 1f)
    val pulse = sin(window(exit, 0f, .58f) * PI.toFloat()).coerceAtLeast(0f)
    val fall = window(exit, .32f, .90f)
    // Touch changes the plane and the reflected highlight, never the pivot.
    val center = stage.center
    val focus = strengths.maxOfOrNull { it.second.value.coerceIn(0f, 1f) } ?: 0f
    val held = stage.radius * (.72f + .28f * focus)
    val available = slot?.let { (it - center).getDistance() - 27.dp.toPx() } ?: held
    val released = minOf(stage.rim, 83.dp.toPx(), available * .86f).coerceAtLeast(held)
    val r = (held + (released - held) * pulse) * (.30f + .70f * u) * (1f - .88f * fall)
    if (slot != null && chosen != null && !still) {
        trajectory(
            center,
            slot,
            chosen,
            stage.radius,
            t,
            exit,
            night,
            strengths.first { it.first == chosen }.second.value.coerceIn(0f, 1f) * u,
        )
    }
    if (r < 1f || fall >= 1f) return
    val lum = u * (1f - fall)
    // A local milk-glass reflection displaces the type under the globe without
    // replacing or moving the actual message.
    halo(center, r * 1.48f, if (night) dusk else Color(0xfff7fafd), lum * .91f)
    fun pull(e: OrbitEffect) =
        strengths.firstOrNull { it.first == e }?.second?.value?.coerceIn(0f, 1f) ?: 0f
    val copy = pull(OrbitEffect.Copy)
    val fork = pull(OrbitEffect.Fork) * lum
    val remove = pull(OrbitEffect.Remove)
    val reaction = pull(OrbitEffect.React) * lum
    val translate = pull(OrbitEffect.Translate) * lum
    val quote = pull(OrbitEffect.Quote) * lum
    val save = pull(OrbitEffect.Save) * lum
    val select = pull(OrbitEffect.Select) * lum
    val edit = pull(OrbitEffect.Edit) * lum
    val renew = pull(OrbitEffect.Renew) * lum
    val splits = (copy + fork).coerceAtMost(1f)
    val spectrum = lerp(lerp(opal, lunar, save), rose, remove)
    val drift = .48f + .18f * sin(t * .77f)
    val tilt = drift + parallax.y * .34f + quote * .38f
    val driftAngle = -.36f + .21f * cos(t * .44f) + parallax.x * .43f + fork * .76f
    val plane = Plane(center, r, tilt, driftAngle)
    val velocity = t + renew * (2.2f + exit * 5f)
    val balpha = lum * (1f - remove)
    val ring = if (night) spectrum else lerp(ash, Color(0xffa37f52), save)
    halo(center, r * 1.56f, if (night) ash else Color(0xff8ea1b7), .64f * lum)
    val back = if (still) 0 else 44
    repeat(back) { i ->
        val angle = i * 2.39996f + t * (.082f + i % 4 * .04f)
        val f = i.toFloat() / back
        val distance = (.86f + .48f * f + .53f * exit) * r
        val at = center + Offset(cos(angle), sin(angle)) * distance
        val pulse = .63f + .36f * sin(3f * t + 31f * i)
        val tone = if (i % 5 == 0) lunar else ring
        drawCircle(tone, r * (.005f + .009f * pulse), at, lum * pulse)
        if (i % 9 == 0) fourStar(at, r * (.013f + .032f * pulse), Color.White, lum * pulse, tone)
    }
    rings(plane, velocity, false, ring, balpha, night)
    val planet = r * (.645f - .125f * splits)
    // A second world buds off the fixed primary. The split is strongest after release.
    if (splits > 0f) {
        val side = if (center.x > size.width * .5f) -1f else 1f
        val shift = Offset(side * (.72f + .21f * pulse), -.30f + .73f * fork) * r * splits
        lensBall(
            center + shift,
            planet * (.69f + .21f * pulse),
            t,
            -t * 12f,
            balpha * splits,
            violet,
        )
    }
    lensBall(center, planet, t, t * 8f + parallax.x * 27f, balpha, spectrum)
    if (fork > .005f) {
        rotate(18f, center) {
            val height = r * 1.14f
            for (i in -1..1 step 2) {
                val side = if (i < 0) ring else lunar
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
                lensBall(center, planet, t, -t * 34f, translate, rose)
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
        val a = t * 1.7f + exit * 3f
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
            lensBall(satellite, r * (.175f + .065f * sin(a)), t, -t * 33, reaction, lunar)
        }
    }
    rings(plane, velocity, true, ring, balpha, night)
    if (quote > .005f || renew > .005f) {
        val intensity = max(quote, renew)
        for (i in 0..3) {
            val a = t * (.36f + renew * 2f) + i * TAU * .25f + exit * (1f + renew * 3f)
            val k = .87f * r
            drawArc(
                if (night) lunar else ash,
                a * 57.29578f,
                if (quote > .5f) 21f else 69f,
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
            drawLine(ring, at, sel.at(a + TAU / 5f, .88f), r * .012f, alpha = select)
            lensBall(at, r * .129f, t, 27f * i, select, opal)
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
    eclipse(center, r, t, remove * lum)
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
    if (exit > 0f && chosen != OrbitEffect.Remove) {
        val flash = sin(exit * PI.toFloat()).coerceIn(0f, 1f)
        halo(center, r * (1f + exit), spectrum, flash * lum)
        fourStar(center, r * .92f, Color.White, flash * lum, spectrum)
    }
}

/**
 * The selected lens catches the orbit when the finger lifts. A comet leaves the collapsing planet,
 * except for removal where dust travels into the horizon.
 */
private fun DrawScope.trajectory(
    center: Offset,
    slot: Offset,
    effect: OrbitEffect,
    radius: Float,
    clock: Float,
    exit: Float,
    night: Boolean,
    pressure: Float,
) {
    if (pressure <= 0f) return
    val alpha = pressure * (1f - window(exit, .86f, 1f))
    val diff = slot - center
    val normal = Offset(diff.y, -diff.x) / diff.getDistance().coerceAtLeast(1f)
    val color =
        when (effect) {
            OrbitEffect.Remove -> rose
            OrbitEffect.Save,
            OrbitEffect.Edit -> if (night) lunar else Color(0xffa88159)
            else -> if (night) opal else ash
        }
    // Leave an open orbit while the finger is down. Each path shares the same endpoints.
    val bend = radius * (if (slot.x > center.x) -.46f else .46f)
    val path = Path()
    val control = (center + slot) * .5f + normal * bend
    path.moveTo(center.x, center.y)
    path.quadraticTo(control.x, control.y, slot.x, slot.y)
    drawPath(path, color, .22f * alpha, style = Stroke(.75.dp.toPx()))
    if (exit <= 0f) {
        val p = (clock * .84f) % 1f
        val at = center + diff * p + normal * (2f * bend * p * (1 - p))
        fourStar(at, 4.dp.toPx(), color, alpha)
        return
    }
    val count =
        when (effect) {
            OrbitEffect.Copy,
            OrbitEffect.Quote,
            OrbitEffect.Fork,
            OrbitEffect.Renew -> 2
            OrbitEffect.Translate -> 3
            OrbitEffect.React,
            OrbitEffect.Select -> 5
            OrbitEffect.Remove -> 7
            else -> 1
        }
    val advance = window(exit, .10f, .84f)
    for (i in 0 until count) {
        val side = if (i == 0) -1f else 1f
        val angle = i * TAU / count
        val hue =
            if (i == 0 || effect == OrbitEffect.Remove) color else if (i % 2 == 0) violet else lunar
        fun point(p: Float): Offset {
            val phase = p * TAU
            val arc = sin(.5f * phase)
            val spread =
                when (effect) {
                    OrbitEffect.Copy -> side * .18f
                    OrbitEffect.Quote -> side * .28f * sin(.5f * phase)
                    OrbitEffect.Fork -> side * .82f * p
                    OrbitEffect.Save -> 0f
                    OrbitEffect.Edit -> .21f * sin(phase * 2f)
                    OrbitEffect.React -> .45f * cos(angle + phase) * p
                    OrbitEffect.Select -> .42f * sin(angle) * (1f - p)
                    OrbitEffect.Translate -> (i - 1) * .22f
                    OrbitEffect.Renew -> side * .35f * sin(phase)
                    OrbitEffect.Remove -> .58f * sin(angle + phase * 1.5f)
                }
            val travel = if (effect == OrbitEffect.Remove) 1f - p else p
            return center +
                diff * travel +
                normal * (bend * 2f * p * (1f - p) + radius * arc * spread)
        }
        val progress = (advance * 1.18f - .18f * i / count).coerceIn(0f, 1f)
        val head = point(progress)
        var previous = head
        for (j in 1..16) {
            val a = 1f - j / 17f
            val next = point((progress - j * .018f).coerceAtLeast(0f))
            drawLine(
                hue,
                previous,
                next,
                (2.1f * a).dp.toPx(),
                alpha = alpha * a * .88f,
                cap = StrokeCap.Round,
            )
            previous = next
        }
        val gleam = if (count > 2) radius * .07f else radius * .16f
        halo(head, gleam * 1.7f, hue, .92f * alpha)
        if (count <= 2) {
            lensBall(head, gleam * .79f, clock, 0f, alpha, if (i == 0) opal else lunar)
        } else {
            drawCircle(hue, gleam * .47f, head, alpha)
        }
        fourStar(head, gleam, Color.White, alpha)
    }
}

/** The last intact rim separates into two diminishing caustics and small beads of glass. */
internal fun DrawScope.shatterLens(at: Offset, r: Float, age: Float, index: Int, night: Boolean) {
    if (age <= .06f || age >= 1f || r < 1f) return
    val life = ((age - .06f) / .94f).coerceIn(0f, 1f)
    val radius = r * (1f + .61f * (1f - (1f - life).pow(3)))
    val shine = window(life, 0f, .17f) * (1f - window(life, .17f, .88f))
    val tone = if (night) opal else ash
    val seed = index * 2.39996f
    val start = seed * 57.29578f
    val sweep = 168f * (1f - window(life, .12f, .92f))
    for (side in 0..1) {
        val angle = start + side * 180f + life * 58f
        val p = at - Offset(radius, radius)
        drawArc(
            tone,
            angle,
            sweep,
            false,
            p,
            Size(radius * 2, radius * 2),
            .48f * shine,
            style = Stroke(.79.dp.toPx(), cap = StrokeCap.Round),
        )
        val rim = radius * .954f
        drawArc(
            Color.White,
            angle + 2f,
            sweep,
            false,
            at - Offset(rim, rim),
            Size(rim * 2, rim * 2),
            .96f * shine,
            style = Stroke(1.17.dp.toPx(), cap = StrokeCap.Round),
        )
    }
    val beadAlpha = window(life, .05f, .23f) * (1f - window(life, .44f, 1f))
    if (beadAlpha <= .002f) return
    for (i in 0..6) {
        val a = seed + i * TAU / 7f + .27f * cos(i * 13.7f)
        val reach = .51f + .44f * sin(seed + 12.9f * i)
        val travel = 1f - (1f - life).pow(2)
        val bead =
            at +
                Offset(cos(a), sin(a)) * r * (1f + (.65f + reach) * travel) +
                Offset(-sin(a) * .31f, cos(a) * .31f + .51f * life) * r * life
        val hue = if (i == 0) lunar else tone
        val size = (.03f + .053f * reach) * r * (1f - life * .54f)
        drawCircle(hue, size, bead, .84f * beadAlpha)
        drawCircle(Color.White, size * .59f, bead - Offset(.19f, .22f) * size, beadAlpha)
        if (i == 0 || i == 3) fourStar(bead, r * .175f, Color.White, shine, hue)
    }
}
