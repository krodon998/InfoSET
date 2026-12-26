package me.rerere.rikkahub.ui.components.ai

import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.unit.dp
import kotlin.math.*
import me.rerere.rikkahub.ui.pages.software.visual.*

internal const val RELEASE_SECONDS = 2.16f
internal const val RELAX_SECONDS = .39f

internal data class GravityBeat(
    val mass: Float,
    val flow: Float,
    val weight: Float,
    val core: Float,
    val flash: Float,
    val emerge: Float,
    val lift: Float,
    val wave: Float,
    val opacity: Float,
    val intake: Float,
)

/**
 * Use measured context whenever available. The fallback only drives the drawing; it is never shown
 * as a token count or billed usage. A checkpoint starts a fresh window.
 */
internal fun contextMass(usage: Float?, count: Int): Float =
    usage?.takeIf { it.isFinite() && it >= 0f }?.coerceAtMost(1f)
        ?: (1f - exp(-count.coerceAtLeast(0) / 42f))

/**
 * The same well is on screen before and during the request. A long wait saturates, never advancing
 * the release. Failure and cancellation can only relax the surface.
 */
internal fun gravityBeat(
    elapsed: Float,
    outcome: Boolean?,
    since: Float,
    initial: Float = 0f,
): GravityBeat {
    val t = if (outcome == true) since else 0f
    val relaxation = if (outcome == false) window(since, 0f, RELAX_SECONDS) else 0f
    val grow = 1f - exp(-.82f * elapsed.coerceAtLeast(0f))
    val seed = initial.coerceIn(0f, 1f) * .83f
    val fill = seed + (.948f - seed) * grow
    val grip = window(t, .015f, .36f)
    val mass = fill + (1f - fill) * grip
    val weight =
        (.88f * mass * mass + .12f * grip) * (1f - window(t, .39f, .855f)) * (1f - relaxation)
    val flow = .69f * elapsed + .61f * (elapsed - grow / .82f) + .57f * grip
    return GravityBeat(
        mass,
        flow,
        weight,
        (1f + .085f * window(t, 0f, .16f)) * (1f - window(t, .18f, .454f)),
        window(t, .315f, .443f) - window(t, .475f, .89f),
        window(t, .43f, .92f) + .15f * (window(t, .52f, .81f) - window(t, .81f, 1.18f)),
        window(t, .43f, 1.46f),
        1f - (1f - ((t - .39f) / 1.17f).coerceIn(0f, 1f)).pow(2.35f),
        (1f - relaxation) * (1f - window(t, 1.65f, RELEASE_SECONDS)),
        (1f - relaxation) * (1f - window(t, .08f, .36f)),
    )
}

internal fun GravityBeat.diameterScale() = (.325f + .66f * mass) * core

internal fun GravityBeat.altitude(seconds: Float) =
    (.37f - .74f * mass) * (1f - lift) +
        .52f * lift +
        (.067f * (1f - mass) + .06f * lift) * sin(seconds * 2.49f)

private val silver = Color(0xffeff5ff)
private val iris = Color(0xffa4b1d1)
private val midnight = Color(0xff131629)
private val porcelain = Color(0xfffdf6e9)

/** Draw the same ellipse on either side of the opaque horizon, including the lights on it. */
private fun DrawScope.compactOrbits(
    at: Offset,
    r: Float,
    view: DiskProjection,
    brush: Brush,
    opacity: Float,
    rear: Boolean,
    detailed: Boolean,
) {
    val start = if (rear) 180f else 0f
    val lanes = if (detailed) 4 else 2
    for (lane in 0 until lanes) {
        val w = view.span * (.70f + lane * .10f)
        val h = max(r * (.36f + .17f * lane), view.bend * (1.4f + .3f * lane))
        val corner = at - Offset(w, h)
        val bounds = Size(2f * w, 2f * h)
        val alpha = if (detailed) .84f - .13f * lane else .48f - .11f * lane
        val stroke = if (detailed) (.45f - .046f * lane).dp else .31.dp
        drawArc(brush, start, 180f, false, corner, bounds,
            alpha = alpha * opacity, style = Stroke(stroke.toPx()))
        if (detailed && lane == 0) {
            // A resolved gas band rather than a hairline; the horizon still occludes the rear half.
            drawArc(brush, start, 180f, false, corner, bounds,
                alpha = .19f * opacity, style = Stroke(r * .13f, cap = StrokeCap.Round))
        }
        if (!detailed) continue

        // Keep a few resolved points and short trails even when the timeline is still.
        val angle = start + when (lane) {
            0 -> 32f
            1 -> 152f
            else -> 43f
        }
        val theta = angle * TAU / 360f
        val tip = at + Offset(w * cos(theta), h * sin(theta))
        drawArc(brush, angle - 21f, 21f, false, corner, bounds,
            alpha = opacity * .72f, style = Stroke(.58.dp.toPx(), cap = StrokeCap.Round))
        drawCircle(brush, r * .069f, tip, opacity)
        drawCircle(silver, r * .044f, tip, opacity)
        if (lane == 2 && rear) fourStar(tip, r * .19f, Color.White, opacity, iris)
    }
}

internal fun DrawScope.accretion(
    at: Offset,
    r: Float,
    a: Float,
    mass: Float,
    opacity: Float,
    tint: Color,
    longitude: Float = 0f,
    pitch: Float = 0f,
    reserve: Float = 0f,
    newborn: Float = 0f,
    small: Boolean = false,
) {
    if (r < 1f || opacity <= .01f) return
    val view = diskProjection(r, mass, a, longitude, pitch, reserve, newborn)
    val span = view.span
    val blue = Color(0xff9dc5ff)
    val violet = Color(0xff8e93ca)
    val ice = Color(0xffe4edff)
    val disk = Brush.horizontalGradient(
        0f to blue.copy(alpha = 0f), .13f to violet.copy(alpha = .42f),
        .32f to blue, .43f to Color.White, .58f to silver,
        .77f to porcelain, .92f to blue.copy(alpha = .36f), 1f to blue.copy(alpha = 0f),
        startX = at.x - span, endX = at.x + span,
    )
    val fine = !small && r >= 11.dp.toPx()
    val traveller = if (fine) at + view.traveller(a * .83f + longitude) else at
    // The parked checkpoint and toolbar regularly have a 5–10dp radius.
    // Keep their identity as a luminous disk, not a sphere pierced by a single line.
    val compact = !fine && r >= 3.dp.toPx()
    val detailed = compact && r >= 8.dp.toPx()
    val corona = Brush.sweepGradient(listOf(ice, iris, porcelain, blue, iris, ice), at)
    // A pale ring disappears against light chat surfaces. Shade only its wings,
    // keeping the part crossing the dark centre icy white.
    val orbit = if (tint.luminance() < .35f) {
        val steel = Color(0xff3d6099)
        Brush.horizontalGradient(
            0f to steel, .22f to steel, .32f to ice, .68f to ice, .78f to steel, 1f to steel,
            startX = at.x - span, endX = at.x + span,
        )
    } else corona
    val hair = max(.31.dp.toPx(), .0055f * r)
    // Feather the dark exterior all the way to transparent, rather than allowing
    // a plain dark disk edge to stand out on light backgrounds.
    val shadowReach = r * 2.18f
    drawCircle(Brush.radialGradient(
        0f to midnight.copy(alpha = .70f), .42f to midnight.copy(alpha = .31f),
        .55f to midnight.copy(alpha = .15f), .76f to midnight.copy(alpha = .04f),
        1f to midnight.copy(alpha = 0f), center = at, radius = shadowReach,
    ), shadowReach, at, opacity)
    rotate(view.heading, at) {
        if (compact) {
            val haze = r * 1.48f
            drawCircle(
                Brush.radialGradient(
                    0f to blue.copy(alpha = 0f), .60f to blue.copy(alpha = .10f),
                    .69f to blue.copy(alpha = .55f), .80f to violet.copy(alpha = .18f),
                    1f to violet.copy(alpha = 0f), center = at, radius = haze,
                ), haze, at, opacity,
            )
            compactOrbits(at, r, view, orbit, opacity, rear = true, detailed = detailed)
        }
        if (fine) {
            // Taper the glow continuously beyond the limb. Everything behind the horizon
            // is drawn before the opaque centre, even at the maximum drag angle.
            val haze = 1.44f * r
            drawCircle(
                Brush.radialGradient(
                    0f to blue.copy(alpha = 0f), .65f to ice.copy(alpha = .72f),
                    .70f to blue.copy(alpha = .49f), .764f to violet.copy(alpha = .19f),
                    1f to violet.copy(alpha = 0f), center = at, radius = haze,
                ), haze, at, opacity,
            )
            for (lane in 0..5) {
                val w = span * (.72f + .052f * lane)
                val h = view.bend * (1.25f + .18f * lane)
                val bounds = Size(w * 2f, h * 2f)
                drawArc(orbit, 180f, 180f, false, at - Offset(w, h), bounds,
                    alpha = (.30f - .023f * lane) * opacity, style = Stroke(hair, cap = StrokeCap.Round))
            }
            val far = diskStrand(at, span, view.bend * FAR_BEND)
            drawPath(far, disk, .10f * opacity, style = Stroke(r * .32f))
            drawPath(far, disk, .39f * opacity, style = Stroke(r * .035f))

            // Keplerian trails share the plane of the new open ribbon. Each head
            // stays on its own projected ellipse; the dark core masks the inner arcs.
            for (i in 0..10) {
                val lane = i / 10f
                val w = span * (.58f + .407f * lane)
                val h = view.bend * (1.19f + .85f * lane) + .023f * r * sin(i * 2.1f)
                val theta = i * 2.39996f + longitude + a * (.86f - .43f * lane)
                val corner = at - Offset(w, h)
                val bounds = Size(w * 2f, h * 2f)
                val sweep = 42f + i * 6f
                // Every illuminated lane is a continuous, faint ellipse. Bright moving
                // trails blend out into that ellipse instead of ending as a clipped line.
                drawArc(orbit, 180f, 180f, false, corner, bounds,
                    alpha = (.18f - .07f * lane) * opacity, style = Stroke(hair * .72f))
                for (segment in 0..7) {
                    val start = theta * 57.29578f - sweep + sweep * segment / 8f
                    val strength = (segment + 1f) / 8f
                    drawArc(orbit, start, sweep / 8f + .25f, false, corner, bounds,
                        alpha = (.84f - .24f * lane) * strength * strength * opacity,
                        style = Stroke((if (i == 4) r * .021f else hair) * (.42f + .58f * strength), cap = StrokeCap.Round))
                }
                val pos = at + Offset(w * cos(theta), h * sin(theta))
                drawCircle(ice, r * (.011f + .007f * lane), pos, .97f * opacity)
                if (i == 4 || i == 8) {
                    fourStar(pos, r * (.073f + .019f * cos(theta)), Color.White, opacity, blue)
                }
            }
            for (i in 0 until 72) {
                val lane = ((i * 47) % 79) / 79f
                val phi = 2.39996f * i + longitude + a * (.39f + .61f * (1f - lane))
                val point = at + Offset(span * (.55f + .44f * lane) * cos(phi),
                    (view.bend * (1f + lane) + .09f * r) * sin(phi))
                drawCircle(if (i % 5 == 0) tint else ice, (.004f + .007f * lane) * r,
                    point, opacity * (.39f + .30f * cos(3f * phi)))
            }
        }

        if (fine && traveller.y < at.y) {
            halo(traveller, r * .21f, blue, .82f * opacity)
        }
        // Restore the old deep-blue atmospheric rim without bending the disk over the pole.
        val shadow = Brush.radialGradient(
            0f to Color(0xff030510), .61f to Color(0xff060917), .76f to Color(0xff0a1126),
            .86f to Color(0xff152649), .94f to Color(0xff475e8a),
            .985f to Color(0xff99add6), 1f to ice, center = at, radius = r,
        )
        drawCircle(shadow, r, at, opacity)
        drawCircle(corona, r, at, opacity * .95f, style = Stroke(max(.64.dp.toPx(), r * .015f)))
        if (fine) {
            for (i in 0..4) {
                val d = r * (1.021f + .031f * i)
                val start = i * 137.5f + a * (31f - 3.1f * i) + longitude * 57.29578f
                drawArc(corona, start, 85f + 8f * i, false, at - Offset(d, d), Size(2f * d, 2f * d),
                    alpha = opacity * (.83f - .136f * i),
                    style = Stroke(if (i == 0) hair * 2.2f else hair, cap = StrokeCap.Round))
            }
            for (i in 0..32) {
                val lane = ((i * 39) % 61) / 61f
                val theta = i * 2.39996f + a * (.28f + lane * .47f)
                val pos = at + Offset(cos(theta), sin(theta)) * r * (.34f + .57f * lane)
                drawCircle(iris, r * (.0019f + .0038f * lane), pos, opacity * (.32f + .20f * cos(3f * theta)))
            }
        }
        val front = diskStrand(at, span, view.bend)
        if (compact) {
            if (detailed) {
                for (i in 0..2) {
                    val d = r * (1.12f + .078f * i)
                    drawArc(corona, 48f + 137.5f * i + 16f * a, 82f - 14f * i, false,
                        at - Offset(d, d), Size(2f * d, 2f * d), alpha = (.8f - .16f * i) * opacity,
                        style = Stroke(.38.dp.toPx(), cap = StrokeCap.Round))
                }
            }
            compactOrbits(at, r, view, orbit, opacity, rear = false, detailed = detailed)
            drawPath(front, disk, .15f * opacity, style = Stroke(.29f * r))
            drawPath(front, disk, .35f * opacity, style = Stroke(.13f * r))
        }
        if (fine) {
            // The near halves join their matching far tracks at exactly the
            // same projected endpoints, and remain in front of the sphere.
            for (lane in 0..5) {
                val w = span * (.72f + .052f * lane)
                val h = view.bend * (1.25f + .18f * lane)
                drawArc(orbit, 0f, 180f, false, at - Offset(w, h), Size(w * 2f, h * 2f),
                    alpha = (.30f - .023f * lane) * opacity, style = Stroke(hair, cap = StrokeCap.Round))
            }
            // Complete the foreground halves of the fine outer lanes at the same
            // endpoints as the rear halves, with the sphere occluding only the back.
            for (i in 0..10) {
                val lane = i / 10f
                val w = span * (.58f + .407f * lane)
                val h = view.bend * (1.19f + .85f * lane) + .023f * r * sin(i * 2.1f)
                drawArc(orbit, 0f, 180f, false, at - Offset(w, h), Size(w * 2f, h * 2f),
                    alpha = (.18f - .07f * lane) * opacity, style = Stroke(hair * .72f))
            }
            drawPath(front, disk, .08f * opacity, style = Stroke(.37f * r))
            drawPath(front, disk, .15f * opacity, style = Stroke(.21f * r))
            drawPath(front, disk, .32f * opacity, style = Stroke(.094f * r))
            for (j in -3..3) {
                if (j == 0) continue
                val delta = .024f * j + .006f * sin(a * 1.4f + j)
                val path = diskStrand(at + Offset(0f, r * delta * .36f), span, view.bend + r * delta)
                drawPath(path, disk, (.42f - abs(j) * .067f) * opacity, style = Stroke(.012f * r))
            }
            if (traveller.y >= at.y) halo(traveller, r * .21f, blue, .82f * opacity)
        }
        if (detailed) {
            // A soft, offset lens-light band at the visible limb, not a needle through a flat circle.
            val d = r * 1.045f
            drawArc(corona, 196f, 134f, false, at - Offset(d, d), Size(d * 2f, d * 2f),
                alpha = .24f * opacity, style = Stroke(r * .15f, cap = StrokeCap.Round))
            drawArc(corona, 207f, 112f, false, at - Offset(d, d), Size(d * 2f, d * 2f),
                alpha = .83f * opacity, style = Stroke(.56.dp.toPx(), cap = StrokeCap.Round))
        }
        drawPath(front, disk, opacity, style = Stroke(max(r * .033f, .78.dp.toPx())))
        if (compact) {
            val point = at + view.limbCrossing(r)
            halo(point, r * .31f, if (detailed) porcelain else blue, .86f * opacity)
            rotate(-view.heading, point) {
                fourStar(point, r * (if (detailed) .34f else .17f), Color.White, .95f * opacity, blue)
            }
        }
        if (fine) {
            val point = at + view.limbCrossing(r)
            val pulse = .82f + .15f * cos(1.75f * a + longitude)
            halo(point, r * .33f, porcelain, pulse * opacity)
            halo(point, r * .115f, Color.White, .96f * opacity)
            rotate(-view.heading, point) {
                fourStar(point, r * .186f * pulse, Color.White, opacity)
            }
            val left = at + Offset(-span * .785f, view.bend * (1f - .785f * .785f))
            fourStar(left, r * .076f, ice, .96f * opacity, blue)
        }
    }
}

private fun DrawScope.eject(at: Offset, r: Float, p: GravityBeat, tint: Color) {
    if (p.wave <= 0f || p.wave >= 1f) return
    val a = (1f - p.wave).pow(.83f)
    val reach = (p.wave * 3.50f + .12f) * r
    drawCircle(tint, reach, at, .48f * a, style = Stroke(r * .045f))
    drawCircle(Color.White, reach * 1.015f, at, a, style = Stroke(r * .015f))
    drawCircle(tint, reach * .86f, at, .46f * a, style = Stroke(r * .005f))
    for (i in 0 until 90) {
        val z = ((i * 61) % 97) / 97f
        val phi = 2.39996f * i + p.wave * (.56f - z)
        val unit = Offset(cos(phi), sin(phi))
        val tip = at + unit * reach * (.37f + .83f * z)
        val c = if (i % 3 == 0) silver else if (i % 2 == 0) iris else tint
        drawLine(c, tip - unit * r * (.046f + .52f * z) * a, tip, .004f * r, alpha = a)
        if (i % 7 == 0) fourStar(tip, r * .094f, porcelain, .95f * a)
        else drawCircle(c, r * (.007f + .023f * z), tip, a)
    }
}

/**
 * The cast shadow stays on the writing plane as the object rises. Its footprint shrinks and
 * sharpens on contact. No scene-sized bitmap, backdrop or dialog.
 */
private fun DrawScope.depression(
    at: Offset,
    r: Float,
    beat: GravityBeat,
    obscurity: Float,
    tint: Color,
) {
    if (r < 1f) return
    val contact = beat.weight
    val ground = at + Offset(.035f * r, r * (.95f + .19f * contact))
    val width = r * (1.02f + .42f * contact)
    scale(1.23f, .145f + .21f * contact, ground) {
        halo(ground, width * 1.36f, midnight, obscurity * (.29f + .43f * contact))
        halo(ground + Offset(0f, width * .54f), width * .75f, iris, obscurity * .36f * contact)
    }
    if (contact < .01f) return
    for (i in 0..4) {
        val x = r * (1.18f + i * .22f)
        val y = x * (.41f + contact * .16f)
        val pos = ground - Offset(0f, .42f * r)
        val rect = Rect(pos - Offset(x, y), Size(2 * x, 2 * y))
        val alpha = (.39f - i * .067f) * contact * obscurity
        drawArc(
            tint,
            20f,
            144f,
            false,
            rect.topLeft,
            rect.size,
            alpha,
            style = Stroke(.56.dp.toPx()),
        )
        drawArc(
            silver,
            35f,
            126f,
            false,
            rect.topLeft + Offset(0f, .98.dp.toPx()),
            rect.size,
            alpha,
            style = Stroke(.86.dp.toPx()),
        )
    }
}

internal fun DrawScope.formStar(
    pole: Offset,
    at: Offset,
    r: Float,
    p: GravityBeat,
    angle: Float,
    tint: Color,
    longitude: Float,
    pitch: Float,
    reserve: Float,
    touch: Float,
    landing: Offset? = null,
    docking: Float = 0f,
) {
    val pulse = 1f + .011f * sin(angle * 1.6f) + .04f * touch
    val radius = p.diameterScale() * r * pulse
    depression(pole, r, p, p.core.coerceAtMost(1f), tint)
    accretion(at, radius, angle, p.mass, 1f, tint, longitude, pitch, reserve)
    eject(at, r, p, tint)
    if (p.emerge > .01f) {
        val travel = if (landing == null) 0f else docking
        val seed = mix(r * p.emerge * (.49f - .14f * p.lift), CheckpointRadius.toPx(), travel)
        val birth = orbitPoint(at, landing ?: at, travel)
        val remnant = 1f - p.lift
        halo(birth, r * (.70f + .54f * remnant), silver, .58f * remnant)
        accretion(
            birth,
            seed,
            angle * .55f * (1f - travel),
            .04f * (1f - travel),
            1f,
            tint,
            longitude * (1f - travel),
            pitch * .25f * (1f - travel),
            0f,
            remnant,
            small = travel > .93f,
        )
        // The white flare belongs to the ring. It clears to reveal a small dark centre.
        if (seed > 1f) {
            val rad = seed * (1.18f + .11f * remnant)
            drawCircle(porcelain, rad, birth, .84f * remnant, style = Stroke(.051f * rad))
            val point = birth + Offset(-.75f, -.75f) * seed
            halo(point, seed * .53f, porcelain, .79f * (1f - travel))
            fourStar(point, seed * (.17f + .35f * remnant), Color.White, .98f)
        }
    }
    if (p.flash > .001f) {
        halo(at, 2.69f * r, iris, .87f * p.flash)
        halo(at, 1.65f * r, porcelain, p.flash)
        rotate(-12f, at) {
            fourStar(at, r * 1.46f, Color.White, p.flash)
            scale(1.8f, .18f, at) { halo(at, 1.23f * r, Color.White, p.flash) }
        }
    }
}
