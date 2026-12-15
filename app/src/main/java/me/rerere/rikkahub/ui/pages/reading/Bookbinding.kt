package me.rerere.rikkahub.ui.pages.reading

import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.unit.dp
import kotlin.math.*
import me.rerere.rikkahub.ui.pages.software.visual.*

internal data class Binding(val seed: Int, val cloth: Color, val crest: Int, val ivory: Boolean)

private val clothTones =
    listOf(
        Color(0xff1d4072),
        Color(0xff643b64),
        Color(0xff245962),
        Color(0xff724236),
        Color(0xffc3ab83),
        Color(0xff4f4980),
        Color(0xff873b50),
        Color(0xff236685),
    )

internal fun binding(id: String, series: String?): Binding {
    fun key(value: String): Int {
        var h = value.hashCode()
        h = (h xor (h ushr 16)) * 0x45d9f3b
        return (h xor (h ushr 16)) ushr 1
    }
    val seed = key(id)
    val tone = key(series ?: id) % clothTones.size
    return Binding(seed, clothTones[tone], (seed / 13) % 6, tone == 4)
}

private val foil = Color(0xFFFFDA91)
private val frost = Color(0xFF94D4FF)
private val vellum = Color(0xFFFFE9B8)

private fun DrawScope.disk(at: Offset, r: Float, color: Color) {
    drawCircle(
        Brush.radialGradient(
            listOf(Color.White, color, Color(0xff131e3a)),
            at - Offset(.32f, .4f) * r,
            r * 1.4f,
        ),
        r,
        at,
    )
}

internal fun DrawScope.imprint(binding: Binding, at: Offset, r: Float, phase: Float) {
    if (r <= 0f) return
    val ink = if (binding.ivory) Color(0xff452c20) else foil
    val line = max(.45.dp.toPx(), r * .012f)
    val a = phase + binding.seed % 93 * .07f
    halo(at, r * 1.42f, if (binding.ivory) Color.White else frost, .27f)
    for (i in 0..2) drawCircle(
        ink,
        r * (1f - i * .075f),
        at,
        alpha = if (i == 1) .32f else .72f,
        style = Stroke(line),
    )
    val n = if (r < 21.dp.toPx()) 16 else 64
    repeat(n) { i ->
        val t = i * TAU / n + a * .1f
        val d = Offset(cos(t), sin(t))
        drawLine(
            ink,
            at + d * (r * .91f),
            at + d * (r * if (i % 4 == 0) 1.046f else .96f),
            line,
            alpha = .8f,
        )
    }
    rotate(-18f + 11f * sin(a), at) {
        when (binding.crest) {
            0 -> ringedWorld(at, r * .5f, a, frost, foil, 1f)
            1 -> {
                halo(at, r * .8f, foil, .95f)
                drawCircle(foil, r * .61f, at)
                drawCircle(Color(0xff111a37), r * .562f, at + Offset(.089f, -.072f) * r)
                fourStar(at - Offset(.49f, -.29f) * r, r * .37f, Color.White, glow = foil)
            }
            2 -> {
                stellarLens(at, r * .62f, a, .47f, frost, foil)
                repeat(4) { i ->
                    val t = i * TAU / 4 + a
                    fourStar(at + Offset(cos(t), sin(t)) * .71f * r, r * .13f, ink)
                }
            }
            3 -> {
                repeat(3) { i ->
                    rotate(60f * i + a * 11f, at) {
                        val d = Offset(.83f, .33f) * r
                        drawOval(ink, at - d, Size(d.x * 2, d.y * 2), style = Stroke(line))
                        disk(at + Offset(d.x * cos(a + i), d.y * sin(a + i)), r * .109f, frost)
                    }
                }
                fourStar(at, r * .46f, Color.White, glow = foil)
            }
            4 -> {
                for (i in 0..5) {
                    val t = (i + .5f) / 6f
                    val end = at + Offset(-.73f + t, .49f - t * t) * r
                    val start = end + Offset(.62f, -.38f) * r
                    drawLine(
                        Brush.linearGradient(listOf(Color.Transparent, ink), start, end),
                        start,
                        end,
                        line * 2,
                    )
                    fourStar(
                        end,
                        r * (.08f + .1f * cos(i + a).absoluteValue),
                        Color.White,
                        glow = foil,
                    )
                }
            }
            else -> {
                val orbit = Offset(.82f, .45f) * r
                drawOval(ink, at - orbit, Size(orbit.x * 2, orbit.y * 2), style = Stroke(line))
                val d = Offset(.46f * cos(a), .35f * sin(a)) * r
                disk(at + d, r * .28f, frost)
                disk(at - d, r * .33f, foil)
                fourStar(at - d - Offset(.18f, .16f) * r, r * .21f, Color.White)
            }
        }
    }
}

internal fun DrawScope.boundVolume(
    b: Binding,
    front: Float,
    mine: Float,
    theirs: Float,
    starred: Boolean,
    phase: Float,
) {
    val w = size.width
    val h = size.height
    val face = w * (.89f - .1f * front)
    val top = 4.dp.toPx() + front * 3.dp.toPx()
    val edge = if (b.ivory) Color(0xff51331b) else foil
    val light = lerp(b.cloth, Color.White, .21f)
    val shade = lerp(b.cloth, Color.Black, .62f)
    val rise = top * .86f
    // Perspective over the cut pages, with a raised board and stitched headband.
    fun bevel(x: Float, y: Float) = Offset(x + (w - face) * .84f, y - rise)
    fun quad(p: Offset, q: Offset, s: Offset, t: Offset, c: Color) {
        val path =
            Path().apply {
                moveTo(p.x, p.y)
                lineTo(q.x, q.y)
                lineTo(s.x, s.y)
                lineTo(t.x, t.y)
                close()
            }
        drawPath(path, c)
    }
    val a = Offset(2f, top)
    val d = Offset(face, top)
    val foot = Offset(face, h)
    quad(a, d, bevel(face, top), bevel(a.x, top), vellum)
    quad(d, foot, bevel(face, h), bevel(face, top), shade)
    repeat(4) { j ->
        val n = j * .22f
        drawLine(
            if (j == 0) shade else Color(0xffa17b52),
            a + (bevel(a.x, top) - a) * n,
            d + (bevel(face, top) - d) * n,
            .52.dp.toPx(),
            alpha = .8f,
        )
    }
    repeat(7) { j ->
        val x = (w - face) * (.1f + .1f * j)
        val y = top * (1f - x / (w - face))
        drawLine(
            if (j % 2 == 0) light else b.cloth,
            Offset(face + x, y),
            Offset(face + x, h - top + y),
            (w - face) * .1f,
            alpha = .68f,
        )
    }
    val radius = CornerRadius(w * .088f)
    drawRoundRect(
        Brush.horizontalGradient(
            0f to shade,
            .11f to b.cloth,
            .27f to light,
            .71f to b.cloth,
            1f to shade,
            startX = 0f,
            endX = face,
        ),
        Offset(0f, top),
        Size(face, h - top),
        radius,
    )
    val x = face * .5f
    val u = .65.dp.toPx()
    for (i in 1..84) {
        val y = top + (h - top) * i / 85
        val alpha = .023f + .02f * abs(sin(i * 26f + b.crest))
        drawLine(Color.White, Offset(0f, y), Offset(face, y), u, alpha = alpha)
    }
    for (i in 1..16) drawLine(
        Color.Black,
        Offset(i * face / 17, top),
        Offset(i * face / 17, h),
        u,
        alpha = .052f,
    )
    for (k in listOf(.1f, .9f)) {
        val y = h * k
        drawLine(shade, Offset(0f, y + u * 3f), Offset(face, y + u * 3f), u * 6f)
        drawLine(light, Offset(0f, y - u * 2f), Offset(face, y - u * 2f), u * 5f)
        drawLine(edge, Offset(0f, y), Offset(face, y), u * 2f)
        for (sign in listOf(-1, 1)) drawLine(
            edge,
            Offset(0f, y + sign * u * 7),
            Offset(face, y + sign * u * 7),
            u,
            alpha = .8f,
        )
    }
    val titleGround = b.seed % 3
    if (titleGround != 0) {
        val off = Offset(face * .163f, h * .307f)
        val area = Size(face * .674f, h * .47f)
        drawRoundRect(
            if (titleGround == 1) shade else Color.White,
            off,
            area,
            CornerRadius(u * 3f),
            alpha = if (titleGround == 1) .55f else .11f,
        )
        drawRoundRect(edge, off, area, CornerRadius(u * 3f), alpha = .72f, style = Stroke(u))
    }
    imprint(b, Offset(x, h * .208f), min(face * .293f, h * .078f), phase)
    for (i in 0..b.crest) {
        val dx = (i - b.crest * .5f) * face * .098f
        fourStar(Offset(x + dx, h * .837f), u * 3.65f, edge)
    }
    if (starred) fourStar(Offset(x, h * .057f), w * .11f, Color.White, glow = foil)
    for (k in 0..1) {
        val xMark = if (k == 0) face * .09f else face * .91f
        val y = h * (.797f - .505f * (if (k == 0) mine else theirs).coerceIn(0f, 1f))
        val ink = if (k == 0) frost else foil
        drawLine(shade, Offset(xMark, h * .797f), Offset(xMark, h * .292f), u * 2f)
        drawLine(ink, Offset(xMark, h * .797f), Offset(xMark, y), u * 1.8f)
        fourStar(Offset(xMark, y), u * 3.9f, ink)
    }
    val sheen = Offset(face * (.28f + .19f * sin(phase)), h * .32f)
    drawRoundRect(
        Brush.radialGradient(listOf(Color.White.copy(.16f), Color.Transparent), sheen, h * .36f),
        Offset(0f, top),
        Size(face, h - top),
        radius,
        alpha = front,
    )
    drawRoundRect(
        edge,
        Offset(0f, top),
        Size(face, h - top),
        radius,
        style = Stroke(u),
        alpha = front * .9f,
    )
}

internal fun DrawScope.libraryVault(pager: Float, clock: Float) {
    val w = size.width
    val h = size.height
    val depth = 34.dp.toPx()
    val desk = h - depth
    val star = Offset(center.x, h * .34f)
    val rad = size.minDimension * .455f
    drawRect(
        Brush.radialGradient(
            listOf(Color(0xff477397), Color(0xff192f51), Color(0xff091427)),
            star,
            w * .84f,
        )
    )
    repeat(132) { i ->
        val x = ((i * .6180339f + pager * .012f) % 1f) * w
        val y = ((i * 37) % 131) / 131f * desk
        val point = Offset(x, y)
        if (i % 9 == 0) fourStar(point, 2.4.dp.toPx(), vellum, .82f)
        else
            drawCircle(
                frost,
                (.42f + (i % 3) * .22f).dp.toPx(),
                point,
                alpha = .44f + .24f * sin(clock * 1.6f + i),
            )
    }
    for (n in 0..3) {
        val r = rad * (.74f + .12f * n)
        drawCircle(
            if (n == 1) foil else frost,
            r,
            Offset(center.x, h * .51f),
            alpha = .38f,
            style = Stroke(.65.dp.toPx()),
        )
    }
    repeat(120) { i ->
        val t = i * TAU / 120 + pager * .13f
        val v = Offset(cos(t), sin(t))
        val origin = Offset(center.x, h * .51f)
        drawLine(
            foil,
            origin + v * rad * .856f,
            origin + v * rad * (if (i % 5 == 0) .912f else .88f),
            .63.dp.toPx(),
            alpha = .7f,
        )
    }
    val rim = Offset(w * .5f, h * .93f)
    drawRect(
        Brush.verticalGradient(
            listOf(Color(0xff11213b), Color(0xff516480), Color(0xff25314c), Color(0xff091525)),
            desk - 14.dp.toPx(),
            h,
        ),
        Offset(0f, desk - 14.dp.toPx()),
        Size(w, depth + 14.dp.toPx()),
    )
    for (i in -8..8) {
        val d = Offset(i * w * .09f, 0f)
        drawLine(
            frost,
            rim + d * .82f - Offset(0f, depth * .9f),
            rim + d,
            .5.dp.toPx(),
            alpha = .2f,
        )
    }
    val edge = h - 11.dp.toPx()
    drawLine(
        Brush.horizontalGradient(listOf(foil.copy(.36f), vellum, foil.copy(.36f))),
        Offset(0f, edge),
        Offset(w, edge),
        1.1.dp.toPx(),
    )
    for (i in -3..3) {
        val at = Offset(center.x + i * 72.dp.toPx(), desk)
        val shadow = Offset(52.dp.toPx(), 8.dp.toPx())
        drawOval(
            Brush.radialGradient(listOf(Color.Black.copy(.62f), Color.Transparent), at, shadow.x),
            at - shadow,
            Size(2 * shadow.x, 2 * shadow.y),
        )
    }
}
