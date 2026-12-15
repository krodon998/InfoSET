package me.rerere.rikkahub.ui.components.ai

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import kotlin.math.*
import me.rerere.rikkahub.ui.pages.software.visual.*

private val cobalt = Color(0xFF639EFF)
private val porcelain = Color(0xFFDEEEFF)
private val brass = Color(0xFFFFCF86)
private val space = Color(0xFF091528)

/**
 * The usage dial reads the model's last known load. Only the cut between the two streams is
 * editable.
 */
internal fun DrawScope.archiveLens(
    time: Float,
    longitude: Float,
    tilt: Float,
    kept: Float,
    usage: Float?,
    strength: Float,
    quiet: Boolean,
) {
    val r = min(size.height * .427f, size.width * .299f)
    if (r <= .01f) return
    val focus = center + Offset(0f, .02f * r)
    val unit = r / 100f
    val angle = longitude + time * .17f
    drawRect(Brush.verticalGradient(listOf(space, Color(0xff102d58), Color(0xff071326))))
    halo(focus + Offset(-r * .81f, .15f * r), 1.7f * r, Color(0xff2544a3), .55f)
    halo(focus + Offset(1.34f * r, -.25f * r), 1.26f * r, Color(0xff23739a), .26f)
    // Deterministic sky in three planes. Dragging the instrument never reseeds it.
    val parallax = sin(longitude)
    for (i in 1..if (quiet) 55 else 154) {
        val x = ((i * 137) % 307) / 307f
        val y = ((i * i * 23 + i * 17) % 223) / 223f
        val depth = (i % 11) * .1f
        val at =
            Offset(x * size.width, y * size.height) +
                Offset(parallax * depth, tilt * depth) * (.092f * r)
        val brightness = .45f + .24f * sin(time * (.3f + depth) + i * 2f)
        drawCircle(
            if (i % 5 == 0) brass else porcelain,
            unit * (.35f + .69f * depth),
            at,
            brightness,
        )
        if (i % 23 == 0) fourStar(at, unit * 4, porcelain, brightness)
    }
    fun track(ratio: Float, ink: Color, width: Float, alpha: Float) {
        drawCircle(ink, r * ratio, focus, alpha, style = Stroke(unit * width))
    }
    track(1.06f, porcelain, .45f, .45f)
    track(1.018f, cobalt, .8f, .58f)
    track(.892f, porcelain, .6f, .32f)
    val used = usage?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
    val tip = if (used != null) (used * 120).roundToInt() else 0
    for (i in 0 until 120) {
        val v = Offset(sin(i * TAU / 120), -cos(i * TAU / 120))
        val major = i % 10 == 0
        val ratio = if (major) .903f else if (i % 2 == 0) .932f else .955f
        drawLine(
            if (i < tip) brass else porcelain,
            focus + v * r * ratio,
            focus + v * r * .985f,
            unit * if (major) 1.6f else .8f,
            alpha = if (i < tip) .96f else .32f,
        )
    }
    if (used != null) {
        val v = Offset(sin(used * TAU), -cos(used * TAU))
        drawArc(
            brass,
            -90f,
            used * 360f,
            false,
            focus - Offset(r, r),
            Size(2 * r, 2 * r),
            style = Stroke(unit * 1.4f),
        )
        if (used > 0f) fourStar(focus + v * r, unit * 7, Color.White, .98f, brass)
    }
    for (i in -1..1 step 2) {
        val pivot = focus + Offset(i * r * 1.06f, 0f)
        drawLine(
            porcelain,
            pivot,
            Offset(center.x + i * size.width * .46f, pivot.y),
            unit * .56f,
            alpha = .42f,
        )
        drawCircle(space, unit * 4, pivot)
        drawCircle(brass, unit * 3, pivot, style = Stroke(unit * .8f))
    }
    val pitch = .33f + tilt * .22f
    fun band(front: Boolean) {
        val start = if (front) 0f else 180f
        for (i in 0..5) {
            val x = r * (.72f + i * .114f)
            val y = x * pitch
            drawArc(
                if (i == 4) brass else cobalt,
                start,
                180f,
                false,
                focus - Offset(x, y),
                Size(2 * x, 2 * y),
                alpha = if (i == 4) .66f else .39f,
                style = Stroke(unit * (if (i == 4) 1.28f else .72f)),
            )
        }
        // A paper-thin page turns edge-on in perspective before falling into the core.
        val n = if (quiet) 12 else 26
        for (i in 0 until n) {
            val keep = i < (kept * n).roundToInt()
            val age = if (keep) 0f else (time * .18f + i * .61803f) % 1f
            val a = i * 2.39996f + angle + age * age * 4f
            val z = sin(a)
            if ((z >= 0f) != front) continue
            val distance = if (keep) 1.21f else 1.21f - age * age * .99f
            val pos = focus + Offset(cos(a), pitch * z) * (distance * r)
            val light = if (keep) brass else porcelain
            val opacity =
                if (keep) .94f
                else (.22f + .63f * sin(age * PI.toFloat())) * (1f - window(age, .8f, 1f))
            val width = unit * (if (keep) 5f else 8f) * (1f + z * .32f)
            val height = width * (1.1f + cos(a * 2f) * .45f)
            rotate(a * 57.29578f + 28f, pos) {
                val top = pos - Offset(width, height) * .5f
                drawRect(if (keep) brass else cobalt, top, Size(width, height), opacity * .64f)
                drawRect(light, top, Size(width, height), opacity, style = Stroke(unit * .68f))
                drawLine(
                    light,
                    top + Offset(.2f * width, .28f * height),
                    top + Offset(.79f * width, .28f * height),
                    unit * .65f,
                    alpha = opacity,
                )
            }
        }
    }
    val rotation = -23f + tilt * 18f
    rotate(rotation, focus) { band(false) }
    val power = strength.coerceIn(0f, 1f)
    val glassRadius = r * (.49f - .18f * power)
    halo(focus, glassRadius * 1.67f, cobalt, .65f)
    val highlight = focus + Offset(-.38f + sin(angle) * .16f, -.48f) * glassRadius
    drawCircle(
        Brush.radialGradient(
            listOf(Color(0xffc2ebff), Color(0xff4486d9), Color(0xff10325d), space),
            highlight,
            glassRadius * 1.47f,
        ),
        glassRadius,
        focus,
    )
    // Project meridians on the visible hemisphere, using their depth for brightness.
    for (i in 0 until 18) {
        val a = i * TAU / 18 + angle
        val z = cos(a)
        if (z < 0) continue
        val pts = Path()
        for (j in 0..26) {
            val lat = (j / 26f - .5f) * TAU * .5f
            val p = focus + Offset(sin(a) * cos(lat), sin(lat)) * glassRadius
            if (j == 0) pts.moveTo(p.x, p.y) else pts.lineTo(p.x, p.y)
        }
        drawPath(pts, porcelain, .17f + .37f * z, style = Stroke(.65f * unit))
    }
    for (i in -4..4) {
        val y = i * .2f
        val half = sqrt(1 - y * y) * glassRadius
        drawLine(
            porcelain,
            focus + Offset(-half, glassRadius * y),
            focus + Offset(half, glassRadius * y),
            unit * .58f,
            alpha = .35f,
        )
    }
    drawCircle(porcelain, glassRadius, focus, style = Stroke(unit * .95f))
    stellarLens(
        focus,
        glassRadius * .73f,
        angle * 1.6f + power * 1.4f,
        pitch,
        porcelain,
        brass,
        .94f,
    )
    rotate(rotation, focus) { band(true) }
    fourStar(highlight, r * (.099f + .043f * sin(time * 1.15f)), Color.White, .97f, cobalt)
    if (power > 0f) {
        val wave = sin(power * PI.toFloat()).coerceIn(0f, 1f)
        halo(focus, r * (.7f + power), cobalt, wave * .9f)
        drawCircle(brass, r * (.27f + power), focus, wave, style = Stroke(unit * 1.5f))
        fourStar(focus, r * .55f, Color.White, power, brass)
    }
}
