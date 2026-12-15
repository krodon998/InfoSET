package me.rerere.rikkahub.ui.components.message

import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.layer.*
import androidx.compose.ui.graphics.vector.*
import androidx.compose.ui.unit.*
import kotlin.math.*
import me.rerere.rikkahub.ui.pages.software.visual.fourStar

internal fun DrawScope.orbitFinish(
    kind: OrbitEffect,
    at: Offset,
    pole: Offset,
    ink: Color,
    progress: Float,
) {
    val t = progress.coerceIn(0f, 1f)
    val fade = 1f - t
    val r = 31.dp.toPx()
    val line = 1.6.dp.toPx()
    val gold = Color(0xffae9878)
    fun wave(center: Offset, size: Float, color: Color = ink) {
        drawCircle(color, r * size, center, alpha = fade, style = Stroke(line))
    }
    fun comet(from: Offset, to: Offset, color: Color) {
        val tip = from + (to - from) * t
        drawLine(color, tip, from + (to - from) * (t - .38f).coerceAtLeast(0f), line, alpha = fade)
        fourStar(tip, r * .25f, color, fade)
    }
    when (kind) {
        OrbitEffect.Copy ->
            for (sign in listOf(-1, 1)) {
                wave(at + Offset(1f, -.45f) * (sign * r * t), .52f, if (sign == 1) ink else gold)
            }
        OrbitEffect.Quote -> comet(at, pole, ink)
        OrbitEffect.React ->
            for (i in 0..7) {
                comet(at, at + Offset(cos(i * .7854f), sin(i * .7854f)) * r, gold)
            }
        OrbitEffect.Save -> {
            fourStar(at, r * (.22f + .85f * sin(3.14159f * t)), gold, fade)
            wave(at, .9f * fade, gold)
        }
        OrbitEffect.Translate ->
            for (i in 0..2) {
                val c = listOf(Color(0xff869fae), gold, Color(0xff968ea4))[i]
                comet(at - Offset(r * .65f, 0f), at + Offset(r, (i - 1) * r * .66f), c)
            }
        OrbitEffect.Renew ->
            for (i in 0..1) {
                drawArc(
                    ink,
                    i * 180f + t * 320f,
                    145f,
                    false,
                    at - Offset(r, r) * .68f,
                    Size(r * 1.36f, r * 1.36f),
                    alpha = fade,
                    style = Stroke(line, cap = StrokeCap.Round),
                )
            }
        OrbitEffect.Fork ->
            for (sign in listOf(-1, 1)) {
                comet(at + Offset(0f, r * .4f), at + Offset(sign * r, -r), ink)
            }
        OrbitEffect.Edit -> comet(at + Offset(-r, r * .65f), at + Offset(r, -r * .65f), gold)
        OrbitEffect.Select ->
            for (i in 0..3) {
                wave(at + Offset(cos(i * 1.57f), sin(i * 1.57f)) * (r * t), .22f)
            }
        OrbitEffect.Remove -> {
            drawCircle(ink, r * .5f * fade, at, alpha = fade)
            wave(at, fade)
        }
    }
}

internal val MultiSelectIcon by lazy {
    ImageVector.Builder("Select", 24.dp, 24.dp, 24f, 24f)
        .addPath(
            pathData =
                PathParser()
                    .parsePathString(
                        "M 3 7 L 6 10 L 10 4 M 13 7 H 21 M 3 17 L 6 20 L 10 14 M 13 17 H 21"
                    )
                    .toNodes(),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
        .build()
}

/** Two concentric samples of the live page. The meniscus bends more than the centre. */
internal fun Modifier.lensSurface(
    page: GraphicsLayer,
    at: Offset,
    night: Boolean,
    tint: Color,
    pressure: State<Float>,
    clock: State<Float>,
    still: Boolean,
    index: Int,
): Modifier = drawWithCache {
    val r = size.minDimension * .482f
    val c = size.center
    val base = if (night) Color(0xff202936) else Color(0xfff9fcff)
    val shadow = if (night) Color.Black else Color(0xff465772)
    val gloss =
        Brush.radialGradient(
            0f to Color.White.copy(.84f),
            .67f to Color.White.copy(.12f),
            1f to Color.Transparent,
            center = c - Offset(.49f, .88f) * r,
            radius = 1.17f * r,
        )
    val bevel =
        Brush.radialGradient(
            .0f to base.copy(.988f),
            .50f to base.copy(.97f),
            .64f to base.copy(.89f),
            .75f to base.copy(.29f),
            .81f to tint.copy(.14f),
            .90f to tint.copy(.21f),
            .967f to Color.White.copy(.79f),
            1f to tint.copy(.31f),
            center = c,
            radius = r,
        )
    val iridescence =
        Brush.linearGradient(
            listOf(Color.White, Color.White, tint.copy(.56f), base, Color.White),
            c - Offset(r, r),
            c + Offset(r, r),
        )
    val outer = Path().apply { addOval(Rect(c, r)) }
    val inner = Path().apply { addOval(Rect(c, .81f * r)) }
    val caustic =
        Brush.radialGradient(
            listOf(Color.White, Color.White.copy(.68f), Color.Transparent),
            c + Offset(.33f, .92f) * r,
            r * .56f,
        )
    val cast =
        Brush.radialGradient(
            .43f to shadow.copy(.17f),
            .68f to shadow.copy(.116f),
            1f to Color.Transparent,
            center = c + Offset(.056f, .156f) * r,
            radius = r * 1.57f,
        )
    onDrawBehind {
        val p = pressure.value.coerceIn(0f, 1f)
        val spin = if (still) 0f else sin(clock.value * .98f + index) * .14f
        drawCircle(cast, r * 1.6f, c + Offset(.056f, .156f) * r)
        if (!still) {
            fun sample(mask: Path, zoom: Float, shift: Float) {
                clipPath(mask) {
                    withTransform({
                        translate(c.x - at.x + shift, c.y - at.y + shift * .52f)
                        scale(zoom, zoom, pivot = at)
                    }) {
                        drawLayer(page)
                    }
                }
            }
            sample(outer, 1.59f + .21f * p, r * (.08f + spin))
            sample(inner, 1.16f + .15f * p, -r * spin * .35f)
        }
        drawCircle(base, r, c, if (still) .86f else .73f + .13f * p)
        drawCircle(gloss, r, c, if (night) .4f else .69f)
        drawCircle(bevel, r, c)
        drawCircle(caustic, r, c, if (night) .37f else .87f)
        drawCircle(iridescence, r, c, style = Stroke(1.04.dp.toPx()))
        drawArc(
            Color.White,
            202f + spin * 64f,
            73f,
            false,
            c - Offset(r, r) * .911f,
            Size(1.822f * r, 1.822f * r),
            .94f,
            style = Stroke(1.35.dp.toPx(), cap = StrokeCap.Round),
        )
        drawArc(
            tint,
            41f + spin * 79f,
            72f,
            false,
            c - Offset(r, r) * .94f,
            Size(1.88f * r, 1.88f * r),
            .35f,
            style = Stroke(.8.dp.toPx(), cap = StrokeCap.Round),
        )
        if (p > .01f) {
            val rr = r + 2.4.dp.toPx()
            drawArc(
                tint,
                234f + spin * 86f,
                319f * p,
                false,
                c - Offset(rr, rr),
                Size(2f * rr, 2f * rr),
                .54f * p,
                style = Stroke(1.dp.toPx(), cap = StrokeCap.Round),
            )
        }
    }
}

internal fun DrawScope.markAction(action: OrbitEffect, ink: Color, t: Float, amount: Float) {
    val phase = (t * 1.24f) % 1f
    val r = size.width * .36f
    val pulse = amount.coerceIn(0f, 1f) * sin(phase * 3.14159f)
    val pen = Stroke(.86.dp.toPx(), cap = StrokeCap.Round)
    when (action) {
        OrbitEffect.Copy ->
            drawRoundRect(
                ink,
                center - Offset(r, r) * (.64f + phase * .78f),
                Size(r * 1.42f, r * 1.42f),
                CornerRadius(r * .33f),
                alpha = .54f * pulse,
                style = pen,
            )
        OrbitEffect.Quote ->
            drawLine(
                ink,
                center + Offset(-r, .98f * r),
                center + Offset(-r, .98f * r) - Offset(phase * r * .64f, 0f),
                pen.width,
                alpha = pulse,
            )
        OrbitEffect.Fork ->
            for (side in listOf(-1, 1)) drawCircle(
                ink,
                2.dp.toPx(),
                center + Offset(r * side, -r) * (1f + phase * .61f),
                pulse,
            )
        OrbitEffect.Save,
        OrbitEffect.React -> fourStar(center + Offset(r, -r) * 1.07f, r * .61f, ink, pulse)
        OrbitEffect.Renew ->
            drawArc(
                ink,
                360f * phase,
                72f,
                false,
                center - Offset(r, r) * 1.52f,
                Size(3.04f * r, 3.04f * r),
                pulse,
                style = pen,
            )
        OrbitEffect.Edit ->
            drawLine(
                ink,
                center + Offset(-r, 1.17f * r),
                center + Offset((phase * 2 - 1) * r, 1.17f * r),
                pen.width,
                alpha = pulse,
            )
        OrbitEffect.Select ->
            drawCircle(ink, r * (1f + .66f * phase), center, pulse * .58f, style = pen)
        OrbitEffect.Translate ->
            drawLine(
                ink,
                center + Offset((phase * 2 - 1) * r, -r),
                center + Offset((phase * 2 - 1) * r, r),
                pen.width,
                alpha = pulse,
            )
        OrbitEffect.Remove ->
            drawCircle(ink, r * (1.66f - .73f * phase), center, pulse * .5f, style = pen)
    }
}
