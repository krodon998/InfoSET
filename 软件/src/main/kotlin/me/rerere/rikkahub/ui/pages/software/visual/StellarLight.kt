package me.rerere.rikkahub.ui.pages.software.visual

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** A projected terminator. Its width follows the value, including during a reversed drag. */
internal fun DrawScope.transitDisc(
    at: Offset,
    radius: Float,
    value: Float,
    color: Color,
    opacity: Float = 1f,
    direction: Float = 1f,
) {
    if (radius <= .1f) return
    val light = value.coerceIn(0f, 1f)
    drawCircle(color, radius, at, alpha = .12f * opacity)
    if (light >= .999f) {
        drawCircle(color, radius, at, alpha = opacity)
    } else if (light > .001f) {
        val limb = Path()
        for (k in 0..40) {
            val y = if (k <= 20) k * .1f - 1f else 3f - k * .1f
            val x = sqrt((1f - y * y).coerceAtLeast(0f)) * direction * (if (k <= 20) 1f else 1f - 2f * light)
            val pt = at + Offset(x, y) * radius
            if (k == 0) limb.moveTo(pt.x, pt.y) else limb.lineTo(pt.x, pt.y)
        }
        limb.close()
        drawPath(limb, color, alpha = opacity)
    }
    drawCircle(color, radius, at, alpha = .62f * opacity, style = Stroke(.69.dp.toPx()))
    if (light > .16f) {
        fourStar(at + Offset(.31f * direction, -.32f) * radius, radius * .38f, Color.White, opacity * light)
    }
}

/** An illustrated window. Light, the reflection on the desk and the home meridian share a clock. */
internal fun DrawScope.observatoryWindow(win: Rect, floor: Float, time: Float, seconds: Float, rich: Boolean) {
    if (win.width <= 0f || win.height <= 0f) return
    val day = dayLight(time)
    val dawn = twilight(time)
    val top = lerp(Color(0xFF091337), Color(0xFF79A8E7), day)
    val rim = lerp(lerp(Color(0xFF4C5F9E), Color(0xFFE1F4FF), day), Color(0xFFFFC18A), dawn)
    val source = lerp(Color(0xFF9DBFFF), Color(0xFFFFE2AA), day)
    val arc = ((time + .25f) % .5f) * 2f
    val disc = Offset(
        win.left + win.width * (.13f + .74f * arc),
        win.bottom - win.height * (.28f + .48f * sin(arc * TAU * .5f))
    )
    clipRect(win.left, win.top, win.right, win.bottom) {
        drawRect(Brush.verticalGradient(listOf(top, rim), win.top, win.bottom), win.topLeft, win.size)
        if (rich) {
            for (k in 0..43) {
                val at =
                    win.topLeft +
                        Offset(win.width * ((k * 73 + 3) % 107) / 107f, win.height * ((k * 19 + 7) % 71) / 71f)
                val alpha = (.51f + .39f * sin(seconds * 1.12f + k)) * (1f - day)
                if (k % 11 == 0) {
                    fourStar(at, 2.5.dp.toPx(), Color.White, alpha)
                } else {
                    drawCircle(Color.White, (.37f + .13f * (k % 3)).dp.toPx(), at, alpha = alpha)
                }
            }
            for (j in 0..2) {
                val horizon = Path()
                for (i in 0..36) {
                    val u = i / 36f
                    val h = .18f - .044f * j + .048f * sin(i * .38f + j * 2f) + .016f * sin(i * 1.5f + j)
                    val x = win.left + win.width * u
                    if (i == 0) {
                        horizon.moveTo(x, win.bottom - h * win.height)
                    } else {
                        horizon.lineTo(x, win.bottom - h * win.height)
                    }
                }
                horizon.lineTo(win.right, win.bottom)
                horizon.lineTo(win.left, win.bottom)
                horizon.close()
                drawPath(horizon, Color(0xFF142859), alpha = .21f + .12f * j)
            }
        }
        halo(disc, win.width * .38f, source, .66f)
        val r = win.width * .081f
        if (day < .4f) transitDisc(disc, r, .65f, Color.White) else drawCircle(Color.White, r, disc)
    }
    val landing = win.center.x - win.width * (.34f + .96f * arc)
    for (pane in 0..1) {
        val dx = pane * win.width * .51f
        val beam = Path().apply {
            moveTo(win.left + dx, win.bottom)
            lineTo(win.left + dx + win.width * .48f, win.bottom)
            lineTo(landing + dx * 1.26f + win.width * .61f, floor)
            lineTo(landing + dx * 1.26f, floor)
            close()
        }
        drawPath(beam, Brush.verticalGradient(
            listOf(source.copy(alpha = .36f), source.copy(alpha = .07f), source.copy(alpha = .23f)),
            win.bottom,
            floor,
        ))
    }
    if (rich) {
        for (k in 1..16) {
            val y = .52f + .37f * sin(.22f * seconds + k * 1.89f)
            val x = mix(win.left, landing, y) + win.width * (((k * 37) % 71) / 71f)
            drawCircle(source, .75.dp.toPx(), Offset(x, mix(win.bottom, floor, y)), alpha = .76f)
        }
    }
}

/** Twenty-four notches, a local-time bearing, and an illuminated rim at first contact. */
internal fun DrawScope.meridian(
    at: Offset,
    r: Float,
    time: Float,
    p: InfosetPalette,
    power: Float,
    lift: Float,
) {
    if (r <= 1f || power <= 0f) return
    val tint = lerp(p.accent, p.gold, twilight(time))
    val angle = (time + .25f) * TAU
    val spot = at.polar(r, angle)
    val leading = angle * 360f / TAU
    val top = at - Offset(r, r)
    val box = Size(r * 2, r * 2)
    drawCircle(p.line, r, at, alpha = .52f * power, style = Stroke(.63.dp.toPx()))
    for (i in 0..23) {
        val a = i / 24f * TAU
        val tick = if (i % 6 == 0) 5.dp.toPx() else 1.85.dp.toPx()
        drawLine(tint, at.polar(r - tick, a), at.polar(r, a), .64.dp.toPx(), alpha = power * .48f)
    }
    for (i in 0 until 16) {
        drawArc(
            tint,
            leading - (i + 1) * 3.8f,
            3.86f,
            false,
            top,
            box,
            alpha = power * (1f - i / 16f) * .74f,
            style = Stroke((1.2f + lift * 1.8f).dp.toPx())
        )
    }
    halo(spot, (10f + lift * 10f).dp.toPx(), tint, .32f * power)
    fourStar(spot, (4f + lift * 2f).dp.toPx(), if (p.night) Color.White else tint, power)
}

/** Golden contact line and expanding corona. Disappears completely when the letter opens. */
internal fun DrawScope.sealCorona(c: Offset, r: Float, charge: Float, crack: Float) {
    if (r < 1f) return
    val strength = (charge + crack * 5f).coerceIn(0f, 1f) * (1f - crack)
    if (strength < .001f) return
    val gold = Color(0xFFFFD992)
    val radius = r * (1.12f + .38f * charge + crack * 2.8f)
    val head = TAU * (charge + crack * .25f - .25f)
    halo(c, radius * 1.78f, gold, strength * .36f)
    for (i in 0..95) {
        val a = TAU * i / 96 + crack * .27f
        val peak = .5f + .5f * cos(a * 13f - charge * 3f)
        val tail = r * (.08f + .36f * peak * peak) * strength
        drawLine(
            if (i % 4 == 0) Color.White else gold,
            c.polar(radius, a),
            c.polar(radius + tail, a),
            .74.dp.toPx(),
            alpha = (.35f + .59f * peak) * strength
        )
    }
    val contact = c.polar(radius, head)
    fourStar(contact, r * .56f, Color.White, strength, gold)
    drawCircle(gold, radius * .94f, c, alpha = .92f * strength, style = Stroke(.8.dp.toPx()))
}

internal fun DrawScope.replyWake(distance: Float, threshold: Float, p: InfosetPalette, still: Boolean) {
    if (distance < 1f || threshold <= 0f) return
    val u = (distance / threshold).coerceIn(0f, 1f)
    val anchor = Offset(size.width - distance * .50f, center.y)
    if (!still) {
        halo(anchor, 24.dp.toPx() * u, p.accent, .26f)
        for (i in 0..1) {
            val sign = if (i == 0) -1f else 1f
            for (j in 0..20) {
                val a = (1f - j / 20f) * u
                val pos = anchor + Offset(cos(a * TAU) - 1f, sign * sin(a * TAU)) * (distance * .28f * a)
                drawCircle(p.accent, (.3f + j * .04f).dp.toPx(), pos, alpha = u * (.13f + .032f * j))
            }
        }
    }
    val r = minOf(distance * .26f, 12.dp.toPx())
    drawArc(p.accent, -90f, u * 360f, false, anchor - Offset(r, r), Size(r * 2, r * 2), style = Stroke(1.3.dp.toPx()))
    if (u >= 1f) fourStar(anchor, 8.dp.toPx(), p.accent, glow = p.glow)
}

/** A curved advancing limb, visible only between the two settled surfaces. */
internal fun DrawScope.eclipseRim(progress: Float, p: InfosetPalette) {
    if (progress <= 0f || progress >= 1f || size.minDimension <= 0f) return
    val strength = 4f * progress * (1f - progress)
    val bow = size.height * .24f
    val x = (size.width + bow) * eclipseFront(progress)
    clipRect {
        val front = Path().apply {
            moveTo(x, 0f)
            quadraticTo(x - bow * 2f, center.y, x, size.height)
        }
        drawPath(front, p.accent, alpha = .085f * strength, style = Stroke(8.dp.toPx()))
        drawPath(front, Color.White, alpha = .86f * strength, style = Stroke(1.4.dp.toPx()))
        val at = Offset(x - bow * .75f, size.height * .25f)
        halo(at, 19.dp.toPx(), p.glow, .8f * strength)
        fourStar(at, 6.dp.toPx(), Color.White, strength)
    }
}
