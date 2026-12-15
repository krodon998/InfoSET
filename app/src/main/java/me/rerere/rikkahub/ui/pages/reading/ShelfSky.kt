package me.rerere.rikkahub.ui.pages.reading

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.*
import me.rerere.rikkahub.ui.pages.software.visual.Infoset

private val indigo = Color(0xff243b80)
private val abyss = Color(0xff07132d)
private val mercury = Color(0xffdbf3ff)
private val ice = Color(0xff88caff)
private val auric = Color(0xffffe3b4)
private const val circle = 6.2831855f

private fun Float.opening(a: Float, b: Float): Float {
    val x = ((this - a) / (b - a)).coerceIn(0f, 1f)
    return x * x * (3f - 2f * x)
}

/**
 * Every depth plane follows the lift gesture. At rest the day shelf is paper with pale blue
 * letterpress. A lifted volume uncovers the same sky behind the paper as the camera tracks in.
 */
@Composable
internal fun ShelfSky(progress: Float, spine: Boolean, modifier: Modifier = Modifier) {
    val palette = Infoset.palette
    val env = Infoset.env
    val still = env.reducedMotion || env.lowGpu || env.thermalSevere
    val art = if (still) null else rememberShelfArt()
    Canvas(modifier) {
        drawRect(palette.base)
        if (size.minDimension > .5f)
            clipRect {
                shelfFirmament(
                    if (still) 0f else progress.coerceIn(0f, 1f),
                    spine,
                    palette.night,
                    still,
                    art?.first,
                    art?.second,
                )
            }
    }
}

private fun DrawScope.nimbus(at: Offset, r: Float, ink: Color, power: Float) {
    if (power < .001f || r < .1f) return
    drawCircle(
        Brush.radialGradient(
            listOf(ink.copy(alpha = power.coerceAtMost(1f)), Color.Transparent),
            at,
            r,
        ),
        r,
        at,
    )
}

private fun DrawScope.exposure(at: Offset, r: Float, color: Color, opacity: Float) {
    if (opacity <= .001f || r < .4f) return
    nimbus(at, r * .92f, color, opacity * .39f)
    val rays = Path()
    for (j in 0..7) {
        val theta = circle * j / 8
        val length =
            when (j % 4) {
                0 -> 1.36f
                2 -> .78f
                else -> .088f
            }
        val x = at.x + cos(theta) * length * r
        val y = at.y + sin(theta) * length * r
        if (j == 0) rays.moveTo(x, y) else rays.lineTo(x, y)
    }
    rays.close()
    drawPath(rays, color, opacity)
}

private fun DrawScope.plate(bitmap: ImageBitmap?, at: Offset, w: Float, h: Float, opacity: Float) {
    if (bitmap == null || opacity < .001f || min(w, h) < 1f) return
    drawImage(
        bitmap,
        dstOffset = IntOffset((at.x - w * .5f).roundToInt(), (at.y - h * .5f).roundToInt()),
        dstSize = IntSize(w.roundToInt(), h.roundToInt()),
        alpha = opacity.coerceIn(0f, 1f),
        filterQuality = FilterQuality.Low,
    )
}

// Tilted instrument rail with a real perspective divide. Z changes the projected size of
// cutouts, tick marks, the brass edge and the revolving mirrors together.
private class Orrery(
    private val origin: Offset,
    val radius: Float,
    angle: Float,
    pitch: Float,
    val turn: Float,
) {
    private val ca = cos(angle)
    private val sa = sin(angle)
    private val cb = cos(pitch)
    private val sb = sin(pitch)

    fun point(theta: Float, factor: Float = 1f, elevation: Float = 0f): Offset {
        val u = cos(theta) * factor
        val v = sin(theta) * factor
        val y = v * sb - elevation * cb
        val z = v * cb + elevation * sb
        return origin + Offset(ca * u - sa * y, sa * u + ca * y) * (radius / (1f - z * .205f))
    }
}

private fun DrawScope.drawTrain(ring: Orrery, light: Float, front: Boolean, fine: Boolean = false) {
    if (light < .005f) return
    val u = max(.25f, ring.radius * .0025f)
    val samples = 66
    val begin = if (front) 0f else circle * .5f
    val path = Path()
    fun arc(rad: Float, h: Float, ink: Color, opacity: Float, weight: Float) {
        path.reset()
        for (j in 0..samples) {
            val p = ring.point(begin + circle * .5f * j / samples, rad, h)
            if (j == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
        }
        drawPath(path, ink, light * opacity, style = Stroke(u * weight))
    }
    val level = if (fine) .012f else .032f
    val inner = if (fine) .961f else .864f
    fun flange(outer: Float, height: Float, other: Float, back: Float, ink: Color, alpha: Float) {
        path.reset()
        for (j in 0..samples) {
            val p = ring.point(begin + circle * .5f * j / samples, outer, height)
            if (j == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
        }
        for (j in samples downTo 0) {
            val p = ring.point(begin + circle * .5f * j / samples, other, back)
            path.lineTo(p.x, p.y)
        }
        path.close()
        drawPath(path, ink, light * alpha)
    }
    val lip = if (front) 1f else inner
    flange(lip, level, lip, -level, abyss, .82f)
    arc(lip, -level, ice, .75f, 1.8f)
    arc(lip, -level * .5f, mercury, .51f, .84f)
    flange(1f, level, inner, level, indigo, .71f)
    arc(1f, level, mercury, .94f, 2.2f)
    arc(inner, level, ice, .92f, 1.91f)
    arc(1.05f, level, mercury, .6f, .87f)
    arc(.98f, level, auric, .69f, .91f)
    if (fine) return
    arc(.913f, level, mercury, .49f, .85f)
    arc(.81f, 0f, ice, .42f, 1.25f)
    val count = 144
    for (i in 0 until count) {
        val a = i * circle / count + ring.turn
        if ((sin(a) > 0f) != front) continue
        val gloss = (.5f + .5f * cos(a * 4f - ring.turn)).pow(5)
        val notch = i % 6 == 0
        val outer = ring.point(a, .972f, level)
        val end = ring.point(a, if (notch) .88f else if (i % 3 == 0) .914f else .941f, level)
        drawLine(
            if (notch) auric else mercury,
            outer,
            end,
            if (notch) u * 2.62f else u * 1.14f,
            alpha = (.48f + .51f * gloss) * light,
        )
        if (notch) {
            val q = ring.point(a, lip, -level * .09f)
            drawLine(
                ice,
                ring.point(a, lip, level),
                ring.point(a, lip, -level),
                u * 1.05f,
                alpha = light * .57f,
            )
            if (i % 18 == 0) {
                val r = u * (6.7f + 2f * sin(a))
                drawCircle(abyss, r * 1.26f, q, alpha = light)
                drawCircle(auric, r, q, alpha = .96f * light, style = Stroke(u * 1.5f))
                drawCircle(mercury, r * .53f, q, alpha = light)
                if (gloss > .35f) exposure(q, r * 3f, mercury, gloss * light)
            }
        }
    }
}

/** Hand-to-screen transition between the pale page and the night sky. */
private fun DrawScope.shelfFirmament(
    t: Float,
    spine: Boolean,
    night: Boolean,
    still: Boolean,
    nebula: ImageBitmap?,
    moon: ImageBitmap?,
) {
    val w = size.width
    val h = size.height
    val unit = size.minDimension
    val u = unit * .001f
    val crest = t.opening(.07f, .41f) * (1f - t.opening(.66f, .968f))
    val life = t.opening(.03f, .22f) * (1f - t.opening(.8f, .99f))
    val dayGround = Color(0xfff7faff)
    val silk = if (night) Color(0xff0a1532) else dayGround
    val ink = if (night) ice else Color(0xff6b8fbc)
    val shelf = if (spine) 1f else 0f
    val moonAt = Offset(w * (.91f - .16f * t) + unit * .072f * sin(3 * t), h * (.092f + .135f * t))
    val moonR = unit * (.235f + .031f * shelf + .069f * crest)
    val rise = if (night) .24f else .102f
    drawRect(
        Brush.linearGradient(
            listOf(
                if (night) Color(0xff112547) else Color(0xffdceaf7),
                silk,
                if (night) Color(0xff071225) else Color(0xffe7eef9),
            ),
            Offset(w, .01f * h),
            Offset(.19f * w, h),
        )
    )
    if (still) return
    // A fixed print under the content keeps the header clear, including on fast reversals.
    val mist = Offset(-.047f * w, h * (.846f - .14f * t))
    nimbus(mist, unit * .75f, if (night) indigo else Color(0xffa2c9ff), .32f)
    nimbus(Offset(w * .52f, -unit * .1f), unit * .71f, Color.White, if (night) .04f else .86f)
    val paperOpacity = 1f - crest
    if (paperOpacity > .005f) {
        plate(moon, moonAt, 2 * moonR, 2 * moonR, rise * paperOpacity)
        for (q in listOf(.88f, 1.04f, 1.22f, 1.49f, 1.55f)) {
            drawCircle(ink, moonR * q, moonAt, .26f * paperOpacity, style = Stroke(.49.dp.toPx()))
        }
        for (i in 0..38) {
            val a = circle * i / 102f + 1.78f
            val d = Offset(cos(a), sin(a)) * moonR
            drawLine(
                ink,
                moonAt + d * 1.49f,
                moonAt + d * if (i % 6 == 0) 1.42f else 1.46f,
                max(u, .67f),
                alpha = .3f * paperOpacity,
            )
        }
        for (j in 0..6) for (i in 0..10) {
            val px = w - .02f * w - i * unit * .02f
            val py = h * (.932f - .08f * t) - j * unit * .02f
            drawCircle(
                ink,
                u * (1.4f + (10 - i) * (7 - j) * .033f),
                Offset(px, py),
                paperOpacity * .31f,
            )
        }
        drawCircle(ink, unit * .42f, mist, .27f * paperOpacity, style = Stroke(.57.dp.toPx()))
        drawCircle(ink, unit * .429f, mist, .21f * paperOpacity, style = Stroke(.53.dp.toPx()))
    }
    if (life <= .001f) return
    val pivot = Offset(w * (.512f - .028f * crest), h * (.5f + .024f * sin(t * circle)))
    val edge = h * (-.24f + 1.048f * crest)
    val tracer = Path()
    fun wave(x: Float): Float {
        val a = x / max(1f, w) * circle
        return edge +
            unit *
                (.087f * sin(a + t * 3f) +
                    .039f * sin(a * 2f + t * 9f) +
                    .018f * cos(a * 4f + t * 2f) +
                    .005f * sin(a * 18f + 3f * t) +
                    .002f * cos(a * 63f))
    }
    val contour = FloatArray(181) { wave(it * w / 180) }
    fun inkEdge(height: Float, weight: Float) {
        tracer.reset()
        tracer.moveTo(0f, -unit * .2f)
        for (i in 0..180) {
            val x = i * w / 180
            val fleck = weight * (.37f * sin(12.34f * i) + .09f * cos(6.3f * i))
            tracer.lineTo(x, contour[i] + height + fleck)
        }
        tracer.lineTo(w, -unit * .2f)
        tracer.close()
    }
    for (i in 3 downTo 1) {
        inkEdge(i * 9f * u, unit * .018f * i)
        drawPath(
            tracer,
            if (i == 2) mercury else indigo,
            alpha = life * (if (i == 1) .64f else .21f),
        )
    }
    inkEdge(0f, unit * .036f)
    clipPath(tracer) {
        val zoom = 1.16f + .15f * t + .06f * crest
        val width = max(w, h * .587f) * zoom
        val at = Offset(w * (.53f - .065f * t), h * (.413f + .074f * t))
        drawRect(abyss, alpha = crest)
        plate(nebula, at, width, width * 1.704f, life)
        nimbus(Offset(w * .15f, h * .21f), unit * .64f, Color(0xff2974c9), .19f * life)
        for (j in 0 until 83) {
            val pos = Offset(((j * 29) % 83 / 83f - .5f) * w, ((j * 37) % 89 / 89f - .46f) * h)
            val at = pivot + pos * (1f + .22f * t * (j % 3))
            if (j % 10 == 0) exposure(at, u * (8f + 4f * sin(11f * t + j)), mercury, .82f * life)
            else
                drawCircle(
                    if (j % 3 == 0) auric else mercury,
                    u * (.8f + j % 3),
                    at,
                    alpha = life * .83f,
                )
        }
        // The satellite and its small travelling gimbal recede behind the larger instrument.
        val lunar = Orrery(moonAt, moonR * 1.37f, -.64f + .36f * t, .41f + .24f * t, t * 1.1f)
        drawTrain(lunar, life * .91f, false, true)
        nimbus(moonAt, moonR * 1.66f, ice, .53f * life)
        plate(moon, moonAt, 2f * moonR, 2f * moonR, life)
        drawTrain(lunar, life * .87f, true, true)
        exposure(moonAt - Offset(.715f, .633f) * moonR, unit * .096f, mercury, .89f * life)
    }
    // Halftone from the edge of the page. Batch by row so the dots share a draw call.
    for (row in 0..5) {
        tracer.reset()
        for (i in 0..59) {
            val x = w * (i + .5f * (row % 2)) / 60f
            val y = contour[i * 3] + unit * (.033f + .012f * row)
            val r = u * (3.4f - .42f * row)
            if (y > 0f && y < h) tracer.addOval(androidx.compose.ui.geometry.Rect(Offset(x, y), r))
        }
        drawPath(tracer, ink, alpha = life * (.52f - .08f * row))
    }
    val deep = t.opening(.14f, .425f) * (1f - t.opening(.676f, .89f))
    if (deep < .001f) return
    // Optical axis and azimuth. The top and bottom assemblies travel at different speeds.
    val main =
        Orrery(pivot, unit * (.507f + .088f * crest), -.87f + t * .61f, .866f + t * .41f, t * 2.8f)
    val secondary =
        Orrery(pivot, unit * (.631f + .071f * crest), -.4f - t * .48f, .24f + .73f * t, -t * 1.27f)
    val lowerCenter = Offset(pivot.x, h * (.795f - .044f * crest))
    val lower =
        Orrery(
            lowerCenter,
            unit * (.386f + .086f * crest),
            .255f - .62f * t,
            .18f + .07f * crest,
            -3.7f * t,
        )
    drawTrain(secondary, deep * .56f, false, true)
    drawTrain(main, deep * .83f, false)
    drawTrain(lower, deep * .94f, false)
    nimbus(pivot, unit * .665f, ice, .61f * deep)
    nimbus(lowerCenter, unit * .421f, Color(0xff438CFF), .87f * deep)
    val burst = t.opening(.22f, .51f)
    // Individually tumbling, two-sided facets emerge from the cut in the paper.
    for (i in 0..86) {
        val a = i * 2.39996f + t * (if (i % 3 == 0) -.33f else .41f)
        val rr = unit * (.18f + .58f * ((i * 73) % 89) / 89f + .16f * burst)
        val z = sin(a * 3f + i)
        val base = pivot + Offset(cos(a), sin(a) * 1.23f) * rr
        val p = base + Offset(.061f * sin(i + t * 8f), .083f * cos(i + t * 4f)) * unit
        val angle = t * 7.8f + i * 3.78f
        val width = unit * (.004f + .015f * ((i * 37) % 41) / 41f) * (1f + .51f * z)
        val x = Offset(cos(angle), sin(angle)) * width
        val y = Offset(-sin(angle), cos(angle)) * width * (.62f + .45f * cos(t * 5f + i))
        val point = p + x * 1.68f
        val tail = p - x * .92f
        fun face(edge: Offset, color: Color) {
            tracer.reset()
            tracer.moveTo(point.x, point.y)
            tracer.lineTo(edge.x, edge.y)
            tracer.lineTo(tail.x, tail.y)
            tracer.close()
            drawPath(tracer, color, alpha = deep * (.68f + .18f * z))
        }
        face(p + y, if (i % 5 == 0) auric else if (p.y > wave(p.x)) indigo else mercury)
        face(p - y, if (i % 4 == 0) ice else indigo)
    }
    drawTrain(secondary, deep * .77f, true, true)
    drawTrain(main, deep * .98f, true)
    drawTrain(lower, deep, true)
    // Defocused flecks cross the near plane faster than the orbiting slivers.
    for (i in 0 until 18) {
        val theta = i * 2.4f - t * .77f
        val ray = Offset(cos(theta), sin(theta) * 1.48f)
        val p = pivot + ray * unit * (.42f + .22f * sin(i * 7f + t * 3.2f))
        val r = unit * (.024f + .016f * sin(i * 11f + t * 7f))
        if (p.x < -r || p.y < -r || p.x > w + r || p.y > h + r) continue
        val hue = if (i % 3 == 0) auric else mercury
        drawCircle(
            Brush.radialGradient(
                0f to hue.copy(alpha = .11f),
                .68f to hue.copy(alpha = .26f),
                .8f to hue.copy(alpha = .36f),
                1f to hue.copy(alpha = 0f),
                center = p,
                radius = r,
            ),
            r,
            p,
            alpha = deep,
        )
    }
    // Thin horizontal anamorphic flare at the disappearing edge of the lower rail.
    val flare = lower.point(.37f + t * .78f, 1f, .02f)
    val hot = deep * (.53f + .43f * cos((t - .53f) * 15f))
    val a = flare - Offset(unit * .51f, 0f)
    val b = flare + Offset(unit * .51f, 0f)
    drawLine(
        Brush.linearGradient(listOf(Color.Transparent, Color.White, Color.Transparent), a, b),
        a,
        b,
        unit * .004f,
        alpha = hot,
    )
    exposure(flare, unit * .143f, Color.White, hot)
}
