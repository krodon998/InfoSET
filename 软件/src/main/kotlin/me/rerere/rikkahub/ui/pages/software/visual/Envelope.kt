package me.rerere.rikkahub.ui.pages.software.visual

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/*
 * The envelope and the wax seal: the mailbox's only physical objects. One light direction
 * (upper left) for paper fold shading, seal highlight and shard tumbling.
 */

enum class SealTone { Sealed, Ready, Broken }

data class EnvelopeLook(
    /** 0 closed (flap down) … 1 fully open (flap up, behind). */
    val flap: Float = 0f,
    /** 0 paper inside … 1 paper fully drawn out above the pocket. */
    val paperOut: Float = 0f,
    /** 0 seal whole … 1 shards gone. */
    val crack: Float = 0f,
    /** long-press charge 0..1 (scales and jitters the seal). */
    val charge: Float = 0f,
    val tone: SealTone = SealTone.Ready,
    /** halftone over the paper: sealed letters are printed "archive" objects. */
    val printed: Boolean = false,
)

fun DrawScope.envelope(area: Rect, look: EnvelopeLook, palette: InfosetPalette, paper: ArchivePaper, sealGlyph: Boolean = true, openFlapDepth: Float = .5f) {
    val w = area.width
    val h = area.height
    val l = area.left
    val t = area.top
    val r = area.right
    val b = area.bottom
    val radius = minOf(4.dp.toPx(), h*.045f)
    val night = palette.night
    val body = if (night) Color(0xFF30333B) else Color(0xFFF6F2E7)
    val pocketShade = if (night) Color(0xFF181C24) else Color(0xFFDAD4C8)
    val edge = palette.line2.copy(alpha = .45f)
    // flap geometry: apex travels from inside (closed) to above (open)
    val apexClosed = t + h * .56f
    val apexOpen = t - h * openFlapDepth
    val f = smooth(look.flap)
    // Project the flap at its hinge. Its edge changes sides exactly when
    // it is edge-on, even for an envelope with a shallow open angle.
    val incline = cos(PI.toFloat() * f)
    val flapBack = incline < 0f
    val apexY = t + (if (flapBack) t - apexOpen else apexClosed - t) * incline
    // shadow
    val shadowAt = Offset(area.center.x, b + 2.dp.toPx())
    withTransform({ scale(1f, .18f, shadowAt) }) {
        drawCircle(
            Brush.radialGradient(listOf(Color(0xFF0A1440).copy(alpha = if (night) .55f else .22f), Color.Transparent), shadowAt, w * .56f),
            w * .56f,
            shadowAt,
        )
    }
    // flap behind (open)
    if (flapBack) {
        val p = Path().apply {
            moveTo(l, t)
            lineTo(area.center.x, apexY)
            lineTo(r, t)
            close()
        }
        drawPath(p, Brush.verticalGradient(listOf(pocketShade, body), apexY, t))
        drawPath(p, edge, style = Stroke(.75.dp.toPx()))
    }
    // back panel (inside of the envelope)
    drawRoundRect(Brush.verticalGradient(listOf(pocketShade, body), t, b),
        Offset(l, t), Size(w, h), androidx.compose.ui.geometry.CornerRadius(radius))
    if (flapBack) drawRect(Brush.verticalGradient(listOf(Color.Black.copy(.30f), Color.Transparent), t, t+h*.27f),
        Offset(l+radius,t), Size(w-2*radius,h*.27f))
    // paper inside, drawn out upward
    if (look.paperOut > 0f) {
        val out = smooth(look.paperOut)
        val pw = w * .9f
        val ph = h * 1.05f
        val py = mix(t + h * .08f, t - ph * .72f, out)
        val pr = Rect(area.center.x - pw / 2, py, area.center.x + pw / 2, py + ph)
        clipPath(Path().apply { addRect(Rect(l - w, t - h * 3, r + w, b - 2f)) }) {
            drawRoundRect(Color.Black.copy(if (night) .45f else .18f),
                pr.topLeft+Offset(w*.018f,h*.018f), pr.size, androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
            drawRoundRect(Brush.verticalGradient(listOf(paper.sheet, body, paper.sheet), pr.top, pr.bottom),
                pr.topLeft, pr.size, androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
            for (i in 0 until 7) {
                val y = pr.top + 16.dp.toPx() + i * 11.dp.toPx()
                drawLine(paper.ink.copy(alpha = .14f), Offset(pr.left + 14.dp.toPx(), y), Offset(pr.right - (if (i == 6) pw * .4f else 14.dp.toPx()), y), 1.4.dp.toPx())
            }
            drawRoundRect(palette.line.copy(alpha = .5f), pr.topLeft, pr.size, androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()), style = Stroke(.75.dp.toPx()))
        }
    }
    // front pocket: two side folds and the bottom fold
    val pocket = Path().apply {
        moveTo(l, t + radius)
        lineTo(area.center.x, t + h * .58f)
        lineTo(r, t + radius)
        lineTo(r, b - radius)
        quadraticTo(r, b, r - radius, b)
        lineTo(l + radius, b)
        quadraticTo(l, b, l, b - radius)
        close()
    }
    drawPath(pocket, Brush.linearGradient(listOf(body, pocketShade, body), area.topLeft, area.bottomRight))
    // fold shading: light from upper left
    drawPath(
        Path().apply {
            moveTo(l, b)
            lineTo(area.center.x, t + h * .58f)
            lineTo(r, b)
            close()
        },
        Brush.verticalGradient(listOf(Color.White.copy(alpha = if (night) .03f else .55f), Color.Transparent), t + h * .5f, b)
    )
    drawPath(
        Path().apply {
            moveTo(r, t + radius)
            lineTo(area.center.x, t + h * .58f)
            lineTo(r, b)
            close()
        },
        Color(0xFF0A1440).copy(alpha = if (night) .18f else .045f)
    )
    drawLine(edge, Offset(l + 2f, b - 2f), Offset(area.center.x, t + h * .58f), .75.dp.toPx())
    drawLine(edge, Offset(r - 2f, b - 2f), Offset(area.center.x, t + h * .58f), .75.dp.toPx())
    if (look.printed) {
        clipPath(pocket) {
            halftone(area, palette.accent.copy(alpha = .16f), step = 5.dp.toPx(), maxRadius = .8.dp.toPx()) { u, v -> .25f + .75f * v * (1f - u * .4f) }
        }
    }
    clipPath(pocket) {
        drawRect(grainBrush(), area.topLeft, area.size, alpha = .085f)
        drawLine(Color.White.copy(if (night) .15f else .57f), Offset(l+radius, t+radius+1.dp.toPx()),
            Offset(area.center.x, t+h*.58f+1.dp.toPx()), .6.dp.toPx())
        drawLine(Color.White.copy(if (night) .13f else .50f), Offset(l+radius,b-1.dp.toPx()),
            Offset(r-radius,b-1.dp.toPx()), .55.dp.toPx())
    }
    drawRoundRect(edge, Offset(l, t), Size(w, h), androidx.compose.ui.geometry.CornerRadius(radius), style = Stroke(.75.dp.toPx()))
    // flap in front (closed or opening)
    if (!flapBack) {
        val p = Path().apply {
            moveTo(l, t)
            lineTo(area.center.x, apexY)
            lineTo(r, t)
            close()
        }
        val lit = incline
        if (f > 0f) clipPath(pocket) {
            withTransform({ translate(0f, h * .08f * (1f - incline)) }) {
                drawPath(p, Color(0xFF08172B).copy(alpha = .23f * incline))
            }
        }
        drawPath(p, Brush.verticalGradient(listOf(body, if (night) Color(0xFF383C46) else Color(0xFFE3DBCB)), t, apexY))
        drawPath(p, Color(0xFF0A1440).copy(alpha = (1f - lit).coerceIn(0f, 1f) * .12f))
        drawPath(p, edge, style = Stroke(.75.dp.toPx()))
    }
    // seal sits on the flap tip while closed
    val sealCenter = Offset(area.center.x, apexY - 2.dp.toPx())
    if (look.crack < 1f && f < .35f) waxSeal(sealCenter, minOf(w, h) * .13f, look, palette, sealGlyph)
}

/** A wax seal with an irregular rim, embossed ◈ and a highlight. Breaks into four tumbling shards. */
fun DrawScope.waxSeal(c: Offset, r: Float, look: EnvelopeLook, palette: InfosetPalette, glyph: Boolean = true) {
    val (deep, mid, high) = when (look.tone) {
        SealTone.Sealed -> Triple(Color(0xFF0A1A44), Color(0xFF223A86), Color(0xFF6F8BD8))
        SealTone.Ready, SealTone.Broken -> Triple(Color(0xFF6B5222), palette.gold, Color(0xFFF1DDA9))
    }
    val charge = look.charge
    val scale = 1f + .08f * charge
    val jitter = if (charge > 0f) sin(charge * 47f) * 4f * charge else 0f
    val crack = look.crack
    if (look.tone == SealTone.Ready) sealCorona(c, r, charge, crack)
    val shards = if (crack <= 0f) 1 else 4
    for (k in 0 until shards) {
        val a0 = if (shards == 1) 0f else k * PI.toFloat() / 2f + .4f
        val fall = smooth(crack)
        val dir = Offset(cos(a0 + PI.toFloat() / 4), sin(a0 + PI.toFloat() / 4))
        val drift = if (shards == 1) Offset.Zero else Offset(dir.x * r * 1.4f * fall, dir.y * r * .6f * fall + r * 5.5f * fall * fall)
        val spin = if (shards == 1) jitter else (k - 1.5f) * 70f * fall
        val alpha = 1f - smooth((crack - .55f) / .45f)
        withTransform({
            translate(drift.x, drift.y)
            rotate(spin, c)
            scale(scale, scale, c)
        }) {
            val rim = Path()
            for (i in 0..48) {
                val a = i / 48f * TAU
                val rr = r * (1f + .07f * sin(a * 7f + 1.3f) + .04f * sin(a * 13f))
                val x = c.x + cos(a) * rr
                val y = c.y + sin(a) * rr
                if (i == 0) rim.moveTo(x, y) else rim.lineTo(x, y)
            }
            rim.close()
            val wedge = if (shards == 1) {
                null
            } else {
                Path().apply {
                    moveTo(c.x, c.y)
                    val s = a0 - .02f
                    for (i in 0..12) {
                        val a = s + i / 12f * (PI.toFloat() / 2f + .04f)
                        lineTo(c.x + cos(a) * r * 1.3f, c.y + sin(a) * r * 1.3f)
                    }
                    close()
                }
            }
            val draw: DrawScope.() -> Unit = {
                drawPath(rim, Brush.radialGradient(listOf(high, mid, deep), c - Offset(r * .35f, r * .4f), r * 1.6f), alpha = alpha)
                drawCircle(deep.copy(alpha = .55f * alpha), r * .68f, c, style = Stroke(1.1.dp.toPx()))
                drawCircle(high.copy(alpha = .45f * alpha), r * .68f, c + Offset(-.6f, -.6f), style = Stroke(.6.dp.toPx()))
                if (glyph) {
                    val g = r * .32f
                    val diamond = Path().apply {
                        moveTo(c.x, c.y - g)
                        lineTo(c.x + g, c.y)
                        lineTo(c.x, c.y + g)
                        lineTo(c.x - g, c.y)
                        close()
                    }
                    drawPath(diamond, deep.copy(alpha = .7f * alpha), style = Stroke(1.2.dp.toPx()))
                    drawCircle(deep.copy(alpha = .7f * alpha), g * .28f, c)
                }
                drawOval(Color.White.copy(alpha = .35f * alpha), c - Offset(r * .62f, r * .66f), Size(r * .62f, r * .34f))
            }
            if (wedge != null) clipPath(wedge) { draw() } else draw()
        }
    }
    if (charge > 0f && crack <= 0f) {
        // long-press charge ring
        drawArc(palette.gold.copy(alpha = .9f), -90f, 360f * charge, false, c - Offset(r * 1.45f, r * 1.45f), Size(r * 2.9f, r * 2.9f), style = Stroke(1.5.dp.toPx()))
        halo(c, r * 2.2f, palette.gold.copy(alpha = .3f), charge)
    }
}

@Suppress("unused")
private fun keep(x: Float) = max(0f, x)
