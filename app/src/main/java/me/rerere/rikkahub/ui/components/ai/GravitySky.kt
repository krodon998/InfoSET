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
    halo(at, r * 2.08f, midnight, .44f * opacity)
    val radiator =
        Brush.sweepGradient(listOf(iris, porcelain, iris, Color.White, iris, porcelain, iris), at)
    val heading = -15f + sin(a * .39f) * 5f + sin(longitude) * 8f + pitch * 13f + 23f * newborn
    rotate(heading, at) {
        val tilt = .199f + mass * .042f + .031f * sin(a * .56f) + pitch * .107f
        fun ring(f: Float, start: Float, sweep: Float, width: Float, alpha: Float) {
            val w = r * f
            drawArc(
                radiator,
                start,
                sweep,
                false,
                at - Offset(w, w * tilt),
                Size(2 * w, 2 * w * tilt),
                alpha = alpha * opacity,
                style = Stroke(max(.36.dp.toPx(), width * r), cap = StrokeCap.Round),
            )
        }
        for (i in 0..14 step (if (small) 5 else 1)) {
            val f = 1.17f + i * .075f - reserve * .15f
            val start = (i * 127 + a * (42f - i * 1.38f) + longitude * 57.29578f) % 360f
            val w = if (i == 5) .045f else .006f
            ring(f, start, 86f + i * 7, w, .76f)
            if (i % 3 == 0) ring(f, 0f, 360f, .004f, .55f)
            val theta = start * TAU / 360f
            val pos = at + Offset(cos(theta), sin(theta) * tilt) * (r * f)
            drawCircle(tint, r * .021f, pos, .59f * opacity)
            drawCircle(silver, r * .016f, pos, .94f * opacity)
            if (i == 7 || i == 13) fourStar(pos, r * .094f, Color.White, opacity)
        }
        if (!small) {
            // Light from the far side bends up around the silhouette.
            for (i in 0..7) {
                val k = i / 7f
                val d = r * (1.02f + .22f * k * k)
                val bow =
                    Path().apply {
                        moveTo(at.x - 1.84f * r, at.y)
                        cubicTo(at.x - 1.02f * r, at.y, at.x - 1.27f * r, at.y - d, at.x, at.y - d)
                        cubicTo(
                            at.x + 1.25f * r,
                            at.y - d,
                            at.x + 1.18f * r,
                            at.y,
                            at.x + 1.87f * r,
                            at.y,
                        )
                    }
                drawPath(
                    bow,
                    radiator,
                    opacity * (.65f - .57f * k),
                    style = Stroke(max(.38.dp.toPx(), r * (.008f + .011f * (1f - k)))),
                )
            }
        }
        drawCircle(
            Brush.radialGradient(
                0f to Color(0xff040715),
                .67f to Color(0xff080b19),
                .86f to Color(0xff172443),
                .965f to Color(0xff8391b3),
                1f to silver,
                center = at,
                radius = 1.022f * r,
            ),
            r,
            at,
            opacity,
        )
        drawCircle(silver, r, at, .80f * opacity, style = Stroke(.014f * r))
        rotate(a * 48f + longitude * 57.29578f, at) {
            repeat(if (small) 1 else 5) { i ->
                val d = r * (1.02f + .037f * i)
                drawArc(
                    radiator,
                    i * 107f,
                    115f + i * 8f,
                    false,
                    at - Offset(d, d),
                    Size(d * 2, d * 2),
                    alpha = opacity * (.86f - i * .127f),
                    style = Stroke(r * if (i == 0) .038f else .012f),
                )
            }
            val tip = at + Offset(1.03f * r, 0f)
            halo(tip, .34f * r, porcelain, opacity)
            fourStar(tip, .153f * r, Color.White, opacity)
        }
        if (!small)
            for (j in 0..47) {
                val z = ((j * 39) % 61) / 61f
                val theta = j * 2.399f + a * (.32f + z * .53f)
                val off = Offset(cos(theta), sin(theta)) * r * (.27f + .70f * z)
                drawCircle(
                    iris,
                    r * (.0018f + .004f * z),
                    at + off,
                    (.55f + .33f * cos(3 * theta)) * opacity,
                )
            }
        // The lens and the bright foreground orbit share a plane, including during a drag.
        val orbit = 1.50f - reserve * .15f
        val bridge = diskProjection(r * orbit, tilt)
        val pp = Path().apply {
            moveTo(at.x - bridge.x, at.y + bridge.y)
            cubicTo(
                at.x - bridge.shoulderX, at.y + bridge.shoulderY,
                at.x - bridge.crestX, at.y + bridge.crestY,
                at.x, at.y + bridge.crestY,
            )
            cubicTo(
                at.x + bridge.crestX, at.y + bridge.crestY,
                at.x + bridge.shoulderX, at.y + bridge.shoulderY,
                at.x + bridge.x, at.y + bridge.y,
            )
        }
        if (!small) {
            drawPath(pp, iris, .14f * opacity, style = Stroke(.17f * r))
            drawPath(pp, porcelain, .38f * opacity, style = Stroke(.061f * r))
        }
        drawPath(pp, silver, .97f * opacity, style = Stroke(.018f * r))
        ring(orbit, 0f, 180f, .085f, .47f)
        ring(orbit + .05f, 0f, 180f, .022f, .91f)
        ring(orbit + .33f, 0f, 180f, .01f, .90f)
    }
    if (!small)
        for (i in 0..56) {
            val d = r * (1.08f + ((i * 79) % 43) * .030f)
            val theta = i * 2.4f + a * (.25f + i * .007f)
            val pos = at + Offset(cos(theta), sin(theta)) * d
            val strength = opacity * (.49f + .38f * sin(theta * 3))
            drawCircle(if (i % 2 == 0) silver else tint, .005f * r * (i % 3 + 1), pos, strength)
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
