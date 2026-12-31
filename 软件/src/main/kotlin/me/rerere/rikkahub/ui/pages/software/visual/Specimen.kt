package me.rerere.rikkahub.ui.pages.software.visual

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/*
 * DEMO VISUAL SOURCE — not business data.
 *
 * Procedural "photographs" used only by the clearly-labelled 视觉样片 block when the real 此刻
 * timeline has no photo attachments yet. They let the photo shared-object expand / return be
 * seen on a fresh install. They are drawn in normalised scene space and cover-cropped into any
 * frame, so the thumbnail, the flying object and the detail photo show the same pixels.
 */

enum class SpecimenKind { LowCloudCity, DuskSea, RainWindow }

/** Paints [kind] cover-cropped into the current draw size; the scene is authored at 16:10. */
fun DrawScope.specimen(kind: SpecimenKind, seed: Int) {
    val w = size.width
    val h = size.height
    // cover crop of a 1.6:1 scene
    val sceneW = maxOf(w, h * 1.6f)
    val sceneH = sceneW / 1.6f
    val ox = (w - sceneW) / 2
    val oy = (h - sceneH) / 2
    clipRect {
        drawContext.transform.translate(ox, oy)
        when (kind) {
            SpecimenKind.LowCloudCity -> lowCloudCity(sceneW, sceneH, seed)
            SpecimenKind.DuskSea -> duskSea(sceneW, sceneH, seed)
            SpecimenKind.RainWindow -> rainWindow(sceneW, sceneH, seed)
        }
        drawContext.transform.translate(-ox, -oy)
        // film grain + slight vignette, identical at every size
        drawRect(grainBrush(), alpha = .10f, blendMode = BlendMode.Overlay)
        drawRect(Brush.radialGradient(listOf(Color.Transparent, Color(0xFF060A18).copy(alpha = .28f)), Offset(w / 2, h / 2), maxOf(w, h) * .75f))
    }
}

private fun DrawScope.lowCloudCity(w: Float, h: Float, seed: Int) {
    drawRect(Brush.verticalGradient(listOf(Color(0xFF8E9AB4), Color(0xFFB9C3D6), Color(0xFFD3D9E4)), 0f, h * .7f), size = Size(w, h))
    val rnd = Random(seed)
    // low cloud bands
    for (i in 0 until 9) {
        val y = h * (.05f + i * .065f)
        val path = Path().apply {
            moveTo(-20f, y)
            var x = -20f
            while (x < w + 40) {
                val dy = sin((x / w * 6f + i * 1.7f).toDouble()).toFloat() * h * .035f
                quadraticTo(x + w * .06f, y + dy - h * .05f, x + w * .12f, y + dy)
                x += w * .12f
            }
            lineTo(w + 40, y + h * .16f)
            lineTo(-20f, y + h * .16f)
            close()
        }
        drawPath(path, Color(0xFF5E6B88).copy(alpha = .10f + rnd.nextFloat() * .10f))
    }
    // skyline
    var x = 0f
    val base = h
    while (x < w) {
        val bw = w * (.05f + rnd.nextFloat() * .07f)
        val bh = h * (.22f + rnd.nextFloat() * .36f)
        val top = base - bh
        drawRect(Color(0xFF1E2640), Offset(x, top), Size(bw - w * .006f, bh))
        drawRect(Brush.verticalGradient(listOf(Color(0xFF8C98B8).copy(alpha = .55f), Color.Transparent), top, top + bh * .5f), Offset(x, top), Size(bw - w * .006f, bh))
        // lit windows
        var wy = top + h * .03f
        while (wy < base - h * .02f) {
            var wx = x + bw * .15f
            while (wx < x + bw * .8f) {
                if (rnd.nextFloat() < .16f) drawRect(Color(0xFFFFE6B8).copy(alpha = .75f), Offset(wx, wy), Size(w * .006f, h * .012f))
                wx += bw * .2f
            }
            wy += h * .035f
        }
        // antenna
        if (rnd.nextFloat() < .2f) drawLine(Color(0xFF1E2640), Offset(x + bw * .4f, top), Offset(x + bw * .4f, top - h * .06f), w * .003f)
        x += bw
    }
    // cloud overlapping the roofs: the caption of the moment
    drawRect(Brush.verticalGradient(listOf(Color(0xFFC9D0DE).copy(alpha = 0f), Color(0xFFC9D0DE).copy(alpha = .55f), Color(0xFFC9D0DE).copy(alpha = 0f)), h * .33f, h * .62f), Offset(0f, h * .33f), Size(w, h * .29f))
}

private fun DrawScope.duskSea(w: Float, h: Float, seed: Int) {
    val horizon = h * .58f
    drawRect(
        Brush.verticalGradient(
            0f to Color(0xFF2B3566), .45f to Color(0xFF8E6E9C), .8f to Color(0xFFF2A97E), 1f to Color(0xFFFFD6A1),
            startY = 0f, endY = horizon,
        ),
        size = Size(w, horizon),
    )
    val sun = Offset(w * .62f, horizon - h * .06f)
    halo(sun, h * .5f, Color(0xFFFFE2B0).copy(alpha = .55f))
    drawCircle(Color(0xFFFFF1D6), h * .055f, sun)
    drawRect(Brush.verticalGradient(listOf(Color(0xFF3A4170), Color(0xFF111735)), horizon, h), Offset(0f, horizon), Size(w, h - horizon))
    val rnd = Random(seed)
    for (i in 0 until 46) {
        val y = horizon + (h - horizon) * (i / 46f)
        val spread = w * (.02f + .2f * i / 46f)
        val jitter = (rnd.nextFloat() - .5f) * spread * .5f
        drawLine(Color(0xFFFFD9A8).copy(alpha = .55f * (1f - i / 46f)), Offset(sun.x - spread + jitter, y), Offset(sun.x + spread + jitter, y), h * .004f)
    }
    // thin cirrus
    for (i in 0 until 5) {
        val y = h * (.12f + i * .07f)
        drawLine(Color(0xFFFFE9D2).copy(alpha = .22f), Offset(w * (.1f + i * .08f), y), Offset(w * (.55f + i * .07f), y + h * .012f), h * .008f)
    }
}

private fun DrawScope.rainWindow(w: Float, h: Float, seed: Int) {
    drawRect(Brush.verticalGradient(listOf(Color(0xFF141C33), Color(0xFF26304F), Color(0xFF3B3A55))), size = Size(w, h))
    val rnd = Random(seed)
    // bokeh street lights
    repeat(26) {
        val c = Offset(rnd.nextFloat() * w, h * (.45f + rnd.nextFloat() * .5f))
        val warm = rnd.nextFloat() < .65f
        halo(c, h * (.05f + rnd.nextFloat() * .09f), (if (warm) Color(0xFFFFC98A) else Color(0xFF9DB8FF)).copy(alpha = .45f))
    }
    // window frame shadow
    drawRect(Color(0xFF0B1020).copy(alpha = .55f), Offset(w * .64f, 0f), Size(w * .025f, h))
    // drops and streaks
    repeat(140) {
        val p = Offset(rnd.nextFloat() * w, rnd.nextFloat() * h)
        val r = h * (.003f + rnd.nextFloat() * .009f)
        drawCircle(Color.White.copy(alpha = .22f), r, p)
        drawCircle(Color.White.copy(alpha = .5f), r * .35f, p - Offset(r * .3f, r * .3f))
        if (rnd.nextFloat() < .12f) drawLine(Color.White.copy(alpha = .16f), p, p + Offset(0f, h * (.05f + rnd.nextFloat() * .12f)), r * .7f)
    }
}

@Composable
fun SpecimenPhoto(kind: SpecimenKind, seed: Int, modifier: Modifier = Modifier, description: String = "样片照片") {
    val k = remember(kind) { kind }
    Canvas(modifier.semantics { contentDescription = description }) { specimen(k, seed) }
}

fun specimenFor(ref: String): Pair<SpecimenKind, Int> {
    val h = ref.hashCode()
    val kind = SpecimenKind.entries[(h and 0x7fffffff) % SpecimenKind.entries.size]
    return kind to h
}

@Suppress("unused")
private val Tau = (PI * 2).toFloat()
