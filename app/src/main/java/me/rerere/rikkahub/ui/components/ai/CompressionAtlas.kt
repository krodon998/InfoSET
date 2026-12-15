package me.rerere.rikkahub.ui.components.ai

import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.unit.*
import kotlin.math.*
import me.rerere.rikkahub.ui.pages.software.visual.*

internal const val PEARL_PERIOD = 6f
private val haze = Color(0xFFC7CBDB)
private val moon = Color(0xFFF8F4EE)
private val slate = Color(0xFF55566D)
private val nacre = Color(0xFF848398)

internal data class PearlPhase(
    val angle: Float,
    val bind: Float,
    val light: Float,
    val wave: Float,
    val radius: Float,
    val roll: Float,
    val view: Float,
    val ringTilt: Float,
)

/**
 * Accelerate the bands through conjunction, then let the afterglow dissipate. The phase only
 * describes an orbit. It never stands in for progress.
 */
internal fun pearlPhase(
    seconds: Float,
    longitude: Float,
    pitch: Float,
    held: Float,
    quiet: Boolean,
): PearlPhase {
    val cycles = if (quiet) 0f else seconds / PEARL_PERIOD
    val t = cycles - floor(cycles)
    val drift =
        .28f * t +
            .13f * window(t, .035f, .354f) +
            .42f * window(t, .29f, .56f) +
            .17f * window(t, .53f, .892f)
    val a = drift * TAU
    val bind = window(t, .228f, .485f) - window(t, .516f, .721f)
    val flash = window(t, .407f, .503f) - window(t, .511f, .638f)
    val view = drift - longitude / TAU
    val swell = window(t, .52f, .695f) - window(t, .70f, .96f)
    return PearlPhase(
        a,
        bind,
        flash,
        window(t, .478f, .816f),
        1f + .021f * sin(a) - .398f * bind + .106f * swell + .037f * held,
        -18f + 6.2f * sin(a) + pitch * 16f - 13f * bind + sin(longitude) * 6f,
        view - floor(view),
        .238f + .063f * sin(a) + pitch * .079f + .31f * bind,
    )
}

private fun DrawScope.glint(at: Offset, r: Float, strength: Float) {
    if (strength <= .01f) return
    halo(at, r * 1.53f, moon, strength * .9f)
    rotate(-14f, at) {
        fourStar(at, r, Color.White, strength)
        drawLine(
            moon,
            at - Offset(r * 1.83f, 0f),
            at + Offset(r * 1.83f, 0f),
            r * .023f,
            alpha = strength * .86f,
        )
    }
}

private fun DrawScope.cloudBands(
    sheets: List<ImageBitmap>,
    phase: PearlPhase,
    at: Offset,
    r: Float,
) {
    val count = if (sheets.size <= 1) 1 else sheets.size * 12
    val x = count * phase.view
    val i = x.toInt()
    if (sheets.isEmpty()) {
        drawCircle(
            Brush.radialGradient(
                listOf(moon, haze, nacre, slate),
                at - Offset(.52f, .58f) * r,
                1.5f * r,
            ),
            r,
            at,
        )
        return
    }
    val origin = IntOffset((at.x - r).roundToInt(), (at.y - r).roundToInt())
    val d = (r * 2).roundToInt().coerceAtLeast(1)
    fun view(index: Int, alpha: Float) {
        val sheet = sheets[index / 12]
        val s = sheet.width / 4
        drawImage(
            sheet,
            IntOffset((index % 4) * s, (index % 12 / 4) * s),
            IntSize(s, s),
            origin,
            IntSize(d, d),
            alpha = alpha,
            filterQuality = FilterQuality.Low,
        )
    }
    view(i % count, 1f)
    if (count > 1) view((i + 1) % count, x - i)
}

/**
 * Split the equatorial disk at the horizon. Its front half bends a narrow strip of the atmosphere
 * behind it. The brightest edge and its shadow follow the changing inclination.
 */
private fun DrawScope.filaments(
    at: Offset,
    r: Float,
    p: PearlPhase,
    front: Boolean,
    tint: Color,
    kept: Float,
    tiny: Boolean,
) {
    val start = if (front) 0f else 180f
    val a = p.angle
    val open = 1f - p.bind
    val orbit = 1.105f + open * (.625f - .146f * kept)
    val b = r * p.ringTilt
    val w = r * orbit
    val h = b * orbit
    val o = at - Offset(w, h)
    val box = Size(w * 2, h * 2)
    val silver =
        Brush.horizontalGradient(
            0f to tint.copy(.61f),
            .23f to moon,
            .47f to haze,
            .72f to Color.White,
            1f to tint.copy(.56f),
            startX = o.x,
            endX = o.x + w * 2,
        )
    if (front) {
        drawArc(
            slate,
            start,
            180f,
            false,
            o + Offset(0f, r * .036f),
            box,
            alpha = .21f,
            style = Stroke(r * .071f),
        )
        drawArc(silver, start, 180f, false, o, box, alpha = .55f, style = Stroke(r * .06f))
    }
    val thickness = max(.48.dp.toPx(), r * .007f)
    if (!tiny) {
        for (j in -5..4) {
            val k = orbit + (j * .043f + .018f * cos(j * 3.41f)) * (.44f + .56f * open)
            val size = Size(r * k * 2, b * k * 2)
            val offset = at - Offset(r * k, b * k)
            val ink = if (j == -4 || j == 3) tint.copy(.54f) else if (j % 2 == 0) haze else moon
            drawArc(
                ink,
                start,
                180f,
                false,
                offset,
                size,
                alpha = if (j == 0) .95f else .62f,
                style = Stroke(if (j == -2 || j == 1) r * .014f else thickness * .63f),
            )
        }
    }
    drawArc(silver, start, 180f, false, o, box, style = Stroke(max(thickness, r * .013f)))
    if (tiny) return
    // A bright moon and two strands of dust follow the material plane, including occlusion.
    for (i in 0..63) {
        val theta = i * 2.3999632f + a * (if (i % 2 == 0) 1f else 2f)
        val depth = sin(theta)
        if ((depth >= 0f) != front) continue
        val k = orbit + (.045f + .229f * open) * cos(i * 3.645f)
        val xy = at + Offset(r * k * cos(theta), b * k * depth)
        val dot = if (i == 9) r * .045f else r * (.005f + .009f * (.5f + .5f * sin(i * 2f + a)))
        drawCircle(tint, dot, xy, .7f)
        drawCircle(moon, dot * .82f, xy - Offset(.18f, .26f) * dot, .94f)
        if (i == 9) glint(xy, r * .147f, .69f)
    }
}

internal fun DrawScope.pearl(
    phase: PearlPhase,
    kept: Float,
    sheets: List<ImageBitmap>,
    tint: Color,
    tiny: Boolean = false,
) {
    if (size.minDimension < 2f) return
    val p = phase
    val full = min(size.width * .248f, size.height * .337f) * (if (tiny) 1.04f else 1f)
    val r = full * p.radius
    val at =
        center +
            Offset(0f, full * (if (tiny) 0f else -.04f + sin(p.angle) * .036f - .119f * p.bind))
    if (!tiny) {
        // The only background is light reflected on the current chat wallpaper.
        val shadow = at + Offset(.38f, .96f) * full
        scale(1.12f, .245f, shadow) {
            drawCircle(
                Brush.radialGradient(
                    listOf(
                        slate.copy(.35f * (1f - p.bind)),
                        nacre.copy(.14f * (1f - p.bind)),
                        Color.Transparent,
                    ),
                    shadow,
                    1.17f * r,
                ),
                r * 1.17f,
                shadow,
            )
        }
        halo(at, r * 1.77f, haze, .49f)
        val light = sin(p.wave * PI.toFloat()).coerceAtLeast(0f)
        if (light > .001f) {
            val rad = full * (.64f + p.wave * 1.47f)
            drawCircle(tint, rad, at, alpha = .22f * light, style = Stroke(.6.dp.toPx()))
            drawCircle(moon, rad * .96f, at, alpha = .72f * light, style = Stroke(1.1.dp.toPx()))
        }
    }
    rotate(p.roll, at) {
        filaments(at, r, p, false, tint, kept, tiny)
        cloudBands(sheets, p, at, r)
        drawCircle(moon, r * .99f, at, .64f, style = Stroke(max(.6.dp.toPx(), r * .009f)))
        if (!tiny) {
            // The foreground belt acts as a cylindrical lens. Clip the shifted second
            // projection to the belt rather than laying a glass treatment on the controls.
            val w = r * (1.105f + (1 - p.bind) * (.625f - .146f * kept))
            val h = w * p.ringTilt
            val band =
                Path().apply {
                    arcTo(Rect(at - Offset(w, h), Size(w * 2, h * 2)), 0f, 180f, true)
                    arcTo(
                        Rect(at - Offset(w, h - r * .062f), Size(w * 2, 2 * (h - r * .062f))),
                        180f,
                        -180f,
                        false,
                    )
                    close()
                }
            clipPath(band) { cloudBands(sheets, p, at + Offset(0f, .082f * r), r * .947f) }
            halo(at + Offset(.02f, .16f) * r, r * 1.19f, moon, p.light * .87f)
            glint(at + Offset(-.31f, -.814f) * r, r * (.137f + .126f * cos(p.angle * 2)), .91f)
        }
        filaments(at, r, p, true, tint, kept, tiny)
        if (!tiny) {
            glint(at + Offset(.66f, .53f) * r, r * .135f, .81f - .41f * cos(p.angle * 3))
            glint(at, r * 1.41f, p.light)
        }
    }
}
