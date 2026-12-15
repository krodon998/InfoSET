package me.rerere.rikkahub.ui.components.ai

import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.TAU
import me.rerere.rikkahub.ui.pages.software.visual.fourStar
import me.rerere.rikkahub.ui.pages.software.visual.halo
import me.rerere.rikkahub.ui.pages.software.visual.rememberAmbientSeconds
import kotlin.math.cos
import kotlin.math.sin

/** Outer sweep is measured usage. The inward spiral only indicates activity, never percent complete. */
@Composable
internal fun ContextOrbit(fraction: Float?, compressing: Boolean, modifier: Modifier) {
    val p = Infoset.palette
    val quiet = Infoset.env.lowGpu || Infoset.env.thermalSevere || Infoset.env.reducedMotion
    val clock = if (!quiet) rememberAmbientSeconds() else null
    Canvas(modifier) {
        val r = size.minDimension * .46f
        val used = fraction?.coerceIn(0f, 1f)
        val elapsed = clock?.value ?: 0f
        if (used != null) {
            repeat(60) { index ->
                val a = TAU * index / 60f
                val dir = Offset(sin(a),-cos(a))
                drawLine(if (index / 60f < used) p.gold else p.line2,
                    center + dir * r * (if (index % 5 == 0) .87f else .93f),
                    center + dir * r * .98f, .65.dp.toPx())
            }
            drawCircle(p.line, r, style = Stroke(1.55.dp.toPx()))
            drawArc(p.accent, -90f, used * 360f, false, center - Offset(r, r), Size(2 * r, 2 * r), style = Stroke(1.8.dp.toPx()))
            if (used > 0f) {
                val tip = center + Offset(sin(used * TAU), -cos(used * TAU)) * r
                fourStar(tip, 2.7.dp.toPx(), p.accent, glow = p.glow)
            }
        }
        halo(center, r, p.accent, .29f)
        rotate(-24f) {
            val radius = r * if (used == null) 1.04f else .83f
            val h = radius * .46f
            drawOval(p.line2, center - Offset(radius, h), Size(2 * radius, 2 * h), style = Stroke(.8.dp.toPx()))
            for (i in 0 until 38) {
                val distance = 1f - ((elapsed * .56f + i / 38f) % 1f)
                val angle = distance * TAU * 1.7f + (i % 2) * TAU * .5f
                val at = center + Offset(cos(angle), sin(angle) * .46f) * (radius * (.19f + .82f * distance))
                drawCircle(p.accent, (.42f + .64f * (1f - distance)).dp.toPx(), at, alpha = sin(distance * TAU * .5f).coerceIn(0f, 1f))
            }
        }
        if (compressing) {
            val phase = if (quiet) .34f else (elapsed * .21f) % 1f
            val fall = (phase / .76f).coerceIn(0f, 1f)
            val flare = ((phase - .76f) / .24f).coerceIn(0f, 1f)
            val light = (phase / .16f).coerceIn(0f, 1f) * (1f - flare)
            for (side in listOf(-1f,1f)) {
                val color = if (side < 0f) p.gold else p.accent
                for (i in 0..(if (quiet) 10 else 46)) {
                    val t = (fall - i * .008f).coerceAtLeast(0f)
                    val a = TAU * (t + 1.25f*t*t)
                    val point = center + Offset(cos(a), .62f*sin(a)) * (side*r*.82f*(1f-t*t))
                    if (i == 0) {
                        halo(point,r*.37f,color,.82f * light)
                        drawCircle(color,r*.105f,point,alpha=light)
                        fourStar(point,r*.14f,Color.White,light)
                    } else drawCircle(color,r*.035f,point,alpha=(1f-i/47f)*light)
                }
            }
            if (flare > 0f) {
                drawCircle(p.gold, r*flare, alpha=1f-flare, style=Stroke(1.5.dp.toPx()))
                fourStar(center,r*(1f-flare)*.78f,p.gold,1f-flare)
            }
        }
        if (!compressing && used != null) {
            val tilt = sin(elapsed * .8f)
            val source = center + Offset(.22f * tilt, -.18f) * r
            val shadow = center + Offset(-.21f * tilt, .66f) * r
            drawOval(Brush.radialGradient(listOf(p.accent.copy(.48f),Color.Transparent), shadow, r*.48f),
                shadow - Offset(.48f, .07f)*r, Size(r*.96f,r*.14f))
            drawCircle(Brush.radialGradient(listOf(Color.White, p.glow, p.accent, p.abyss),source,r*.68f),r*.53f)
            drawCircle(p.abyss,r*.53f,alpha=used*.84f)
            rotate(tilt*21f) {
                repeat(8) { i ->
                    val ratio = cos(elapsed * .64f + i * TAU/16f)
                    val w = r*.51f*kotlin.math.abs(ratio)
                    drawOval(p.glow, center-Offset(w,r*.52f),Size(2*w,r*1.04f),alpha=.25f,style=Stroke(.64.dp.toPx()))
                }
                val ring = Offset(.79f,.28f)*r
                drawArc(p.gold, 0f,180f,false,center-ring,Size(ring.x*2,ring.y*2),style=Stroke(1.3.dp.toPx()))
            }
            fourStar(source, r*.11f, Color.White)
            return@Canvas
        }
        drawCircle(p.abyss, r * .235f)
        fourStar(center, r * (.19f + .042f * sin(elapsed * 6f)), Color.White)
    }
}
