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

/** A dwell can last indefinitely. Only a committed checkpoint opens the second orbit. */
internal fun gravityBeat(elapsed: Float, outcome: Boolean?, since: Float): GravityBeat {
    val t = if (outcome == true) since else 0f
    val relaxation = if (outcome == false) window(since, 0f, RELAX_SECONDS) else 0f
    val grow = 1f - exp(-.74f * elapsed)
    val mass = grow + (1f - grow) * window(t, 0f, .32f)
    val grip = window(t, .02f, .39f)
    val burst = window(t, .34f, .55f)
    val weight = (mass * .84f + .16f * grip) * (1f - window(t, .35f, .88f)) * (1f - relaxation)
    val flow = .69f * elapsed + .61f * (elapsed - grow / .74f) + .50f * grip
    return GravityBeat(
        mass,
        flow,
        weight,
        (1f - window(t, .21f, .45f) * .90f) * (1f - burst),
        window(t, .30f, .445f) - window(t, .46f, .82f),
        window(t, .43f, .92f) + .125f * (window(t, .52f, .81f) - window(t, .81f, 1.18f)),
        window(t, .43f, 1.46f),
        1f - (1f - ((t - .39f) / 1.17f).coerceIn(0f, 1f)).pow(2.35f),
        (1f - relaxation) * (1f - window(t, 1.65f, RELEASE_SECONDS)),
        (1f - relaxation) * (1f - window(t, .08f, .36f)),
    )
}

private val silver = Color(0xffeff5ff)
private val iris = Color(0xffa4b1d1)
private val midnight = Color(0xff131629)
private val porcelain = Color(0xfffdf6e9)

private fun DrawScope.accretion(
    at: Offset,
    r: Float,
    a: Float,
    mass: Float,
    opacity: Float,
    tint: Color,
) {
    if (r < 1f || opacity <= .01f) return
    halo(at, r * 2.08f, midnight, .44f * opacity)
    val radiator =
        Brush.sweepGradient(listOf(iris, porcelain, iris, Color.White, iris, porcelain, iris), at)
    rotate(-16f + sin(a * .39f) * 6f, at) {
        val tilt = .212f + mass * .063f + .028f * sin(a * .56f)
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
        for (i in 0..14) {
            val f = 1.17f + i * .076f
            val start = (i * 127 + a * (42f - i * 1.38f)) % 360f
            val w = if (i == 5) .045f else .006f
            ring(f, start, 86f + i * 7, w, .76f)
            if (i % 3 == 0) ring(f, 0f, 360f, .004f, .55f)
            val theta = start * TAU / 360f
            val pos = at + Offset(cos(theta), sin(theta) * tilt) * (r * f)
            drawCircle(tint, r * .021f, pos, .59f * opacity)
            drawCircle(silver, r * .016f, pos, .94f * opacity)
            if (i == 7 || i == 13) fourStar(pos, r * .094f, Color.White, opacity)
        }
        drawCircle(
            Brush.radialGradient(
                0f to midnight,
                .56f to Color(0xff0d1020),
                .78f to Color(0xff252d4b),
                .94f to iris,
                1f to silver,
                center = at,
                radius = 1.022f * r,
            ),
            r,
            at,
            opacity,
        )
        drawCircle(silver, r, at, .80f * opacity, style = Stroke(.014f * r))
        rotate(a * 48f, at) {
            repeat(5) { i ->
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
        val pp =
            Path().apply {
                moveTo(at.x - 1.62f * r, at.y + .18f * r)
                cubicTo(
                    at.x - .75f * r,
                    at.y - .08f * r,
                    at.x + .72f * r,
                    at.y - .08f * r,
                    at.x + 1.62f * r,
                    at.y + .18f * r,
                )
            }
        drawPath(pp, porcelain, .32f * opacity, style = Stroke(.073f * r))
        drawPath(pp, silver, .97f * opacity, style = Stroke(.018f * r))
        ring(1.50f, 0f, 180f, .085f, .47f)
        ring(1.55f, 0f, 180f, .022f, .91f)
        ring(1.83f, 0f, 180f, .01f, .90f)
    }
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

internal fun DrawScope.planetAt(
    at: Offset,
    r: Float,
    phase: PearlPhase,
    keep: Float,
    sheets: List<ImageBitmap>,
    tint: Color,
) {
    if (r <= 1f) return
    val w = r / .496f
    val h = r / .674f
    inset(at.x - w, at.y - h, size.width - at.x - w, size.height - at.y - h) {
        pearl(phase, keep, sheets, tint)
    }
}

internal fun DrawScope.formStar(
    at: Offset,
    r: Float,
    p: GravityBeat,
    seconds: Float,
    sheets: List<ImageBitmap>,
    tint: Color,
    still: Boolean,
) {
    val radius = (.57f + .50f * p.mass + .02f * sin(p.flow * TAU)) * r * p.core
    accretion(at, radius, p.flow * 3.8f, p.mass, p.opacity, tint)
    eject(at, r, p, tint)
    if (p.emerge > .01f) {
        val phase = pearlPhase(seconds * .53f, 1.86f - .76f * p.lift, -.25f, 0f, still)
        planetAt(
            at,
            r * p.emerge * (.95f - .12f * p.lift),
            phase.copy(
                bind = 0f,
                light = 0f,
                wave = 0f,
                radius = 1f,
                ringTilt = .32f - .12f * p.lift,
                roll = 24f - 41f * p.lift,
            ),
            0f,
            sheets,
            tint,
        )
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
