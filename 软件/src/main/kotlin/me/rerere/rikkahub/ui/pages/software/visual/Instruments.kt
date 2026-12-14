package me.rerere.rikkahub.ui.pages.software.visual

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * The instrument vocabulary of 此间: one core, Titius–Bode orbits, a tick ring, the vertical abyss
 * column and the horizon. These painters are pure functions of geometry + time so the converter
 * WebView can reproduce the same final frame (see opening.js `homeFrame()`).
 */

const val TAU = (PI * 2).toFloat()

/** r(n) = R · (0.4 + 0.3 · 2ⁿ) / 10 for n = −1 … 4, expressed as a fraction of the far orbit. */
val OrbitFractions: List<Float> = (-1..4).map { n -> ((.4 + .3 * 2.0.pow(n)) / 5.2).toFloat() }

/** Geometry of the home hero; [farR] is the outermost orbit. */
data class HeroGeometry(val center: Offset, val farR: Float, val top: Float, val bottom: Float) {
    val radii: List<Float> get() = OrbitFractions.map { it * farR }

    /** Core globe radius: a touch over the innermost orbit so the globe owns it. */
    val core: Float get() = farR * .118f
    val columnWidth: Float get() = core * 2.7f
}

fun Offset.polar(r: Float, a: Float) = Offset(x + cos(a) * r, y + sin(a) * r)

// ---------------------------------------------------------------------------------------------
// Stars, glints and the core

fun DrawScope.halo(center: Offset, radius: Float, color: Color, alpha: Float = 1f) {
    if (radius <= 0f || alpha <= 0f) return
    drawCircle(
        Brush.radialGradient(listOf(color.copy(alpha = color.alpha * alpha), Color.Transparent), center, radius),
        radius,
        center,
    )
}

/** Four-point star. Vertical rays are longer: it is also the vertical axis touching the core. */
fun DrawScope.fourStar(center: Offset, r: Float, color: Color = Color.White, alpha: Float = 1f, glow: Color? = null) {
    if (r <= 0f || alpha <= 0f) return
    glow?.let { halo(center, r * 1.15f, it, alpha * .8f) }
    val p = Path()
    for (j in 0 until 8) {
        val a = j * PI.toFloat() / 4 - PI.toFloat() / 2
        val k = when {
            j % 2 == 1 -> r * .075f
            j % 4 == 0 -> r * 1.22f
            else -> r * .78f
        }
        val x = center.x + cos(a) * k
        val y = center.y + sin(a) * k
        if (j == 0) p.moveTo(x, y) else p.lineTo(x, y)
    }
    p.close()
    drawPath(p, color.copy(alpha = color.alpha * alpha))
}

/**
 * Aire's core. A small planet of cold light: graded body, rotating meridians, latitude belts,
 * fresnel rim, terminator, a precession ring passing behind and in front, and the breathing star.
 * [spin] is radians of meridian rotation; [breath] in −1..1.
 */
fun DrawScope.aireCore(
    c: Offset,
    r: Float,
    palette: InfosetPalette,
    spin: Float,
    breath: Float = 0f,
    starAlpha: Float = 1f,
    body: Brush? = null,
    ringTilt: Float = -.32f,
    detail: Float = 1f,
    bodyAlpha: Float = 1f,
) {
    if (r < .5f) return
    val night = palette.night
    halo(c, r * 3.1f, palette.glow.copy(alpha = if (night) .30f else .42f))
    // back half of the precession ring
    precessionRing(c, r, palette, ringTilt, front = false, alpha = detail, spin = spin)
    val globe = Path().apply { addOval(Rect(c, r)) }
    drawCircle(
        Brush.radialGradient(
            0f to Color(0xFFF7FAFF),
            .30f to Color(0xFFC2D1FA),
            .62f to Color(0xFF6E89DA),
            .86f to Color(0xFF2E3F86),
            1f to Color(0xFF1E2B63),
            center = c - Offset(r * .34f, r * .40f),
            radius = r * 1.55f,
        ),
        r,
        c,
    )
    if (body != null && bodyAlpha > 0f) drawCircle(body, r, c, alpha = bodyAlpha)
    clipPath(globe) {
        val hair = .7.dp.toPx()
        if (detail > .7f && r >= 11.dp.toPx()) {
            cutCrystal(c, r, spin, ringTilt, detail * bodyAlpha)
        }
        // meridians: rx = r·|cos φ|; the half facing us is brighter
        for (j in 0 until 6) {
            val phase = spin + j * PI.toFloat() / 6
            val rx = r * abs(cos(phase))
            val facing = sin(phase) > 0
            drawOval(
                Color.White.copy(alpha = (if (facing) .52f else .20f) * detail),
                Offset(c.x - rx, c.y - r),
                Size(rx * 2, r * 2),
                style = Stroke(hair),
            )
        }
        for (j in -3..3) {
            val dy = j * r * .27f
            val rx = sqrt(max(0f, r * r - dy * dy))
            drawOval(
                Color.White.copy(alpha = .34f * detail),
                Offset(c.x - rx, c.y + dy - rx * .14f),
                Size(rx * 2, rx * .28f),
                style = Stroke(hair),
            )
        }
        // terminator
        drawCircle(
            Brush.radialGradient(
                0f to Color.Transparent,
                .55f to Color.Transparent,
                1f to Color(0xFF0A1440).copy(alpha = if (night) .62f else .45f),
                center = c - Offset(r * .55f, r * .62f),
                radius = r * 2.05f,
            ),
            r,
            c,
        )
        // specular
        drawOval(
            Brush.radialGradient(
                listOf(Color.White.copy(alpha = .85f), Color.White.copy(alpha = 0f)),
                center = c - Offset(r * .38f, r * .46f),
                radius = r * .42f,
            ),
            topLeft = c - Offset(r * .78f, r * .80f),
            size = Size(r * .8f, r * .62f),
        )
    }
    // fresnel rim and a 1px dispersion fringe
    drawCircle(
        Brush.radialGradient(
            0f to Color.Transparent,
            .80f to Color.Transparent,
            .94f to Color.White.copy(alpha = .55f),
            1f to Color.Transparent,
            center = c,
            radius = r * 1.03f,
        ),
        r * 1.03f,
        c,
    )
    drawArc(
        Color(0xFFFF9F86).copy(alpha = .35f * detail),
        200f,
        80f,
        false,
        c - Offset(r * 1.04f, r * 1.04f),
        Size(r * 2.08f, r * 2.08f),
        style = Stroke(.8.dp.toPx())
    )
    drawArc(
        Color(0xFF7FA0FF).copy(alpha = .55f * detail),
        20f,
        80f,
        false,
        c - Offset(r * 1.04f, r * 1.04f),
        Size(r * 2.08f, r * 2.08f),
        style = Stroke(.8.dp.toPx())
    )
    precessionRing(c, r, palette, ringTilt, front = true, alpha = detail, spin = spin)
    fourStar(c, r * .74f * (1f + .06f * breath), Color.White, starAlpha, glow = Color.White.copy(alpha = .9f))
}

// Staggered latitudes cut a transparent shell into triangles. Rotate face normals
// with the sphere, so a facet flashes only when it crosses a reflected light.
private object Crystal {
    const val columns = 12
    const val rows = 7
    private val count = columns * (rows + 1)
    val x = FloatArray(count)
    val y = FloatArray(count)
    val z = FloatArray(count)

    init {
        for (index in 0 until count) {
            val row = index / columns
            val latitude = (row.toFloat() / rows - .5f) * PI.toFloat()
            val angle = TAU * ((index % columns) + .5f * (row % 2)) / columns
            x[index] = cos(latitude) * sin(angle)
            y[index] = sin(latitude)
            z[index] = cos(latitude) * cos(angle)
        }
    }
}

private fun DrawScope.cutCrystal(center: Offset, radius: Float, spin: Float, tilt: Float, strength: Float) {
    if (strength <= 0f) return
    val shell = Crystal
    val cy = cos(spin)
    val sy = sin(spin)
    val cp = cos(tilt)
    val sp = sin(tilt)
    val path = Path()
    fun point(i: Int): Offset {
        val x = shell.x[i] * cy + shell.z[i] * sy
        val z = shell.z[i] * cy - shell.x[i] * sy
        return center + Offset(x, shell.y[i] * cp - z * sp) * radius
    }
    fun facet(a: Int, b: Int, c: Int) {
        val x = shell.x[a] + shell.x[b] + shell.x[c]
        val y = shell.y[a] + shell.y[b] + shell.y[c]
        val z = shell.z[a] + shell.z[b] + shell.z[c]
        val length = sqrt(x * x + y * y + z * z)
        val nx = (x * cy + z * sy) / length
        val depth = (z * cy - x * sy) / length
        val ny = y * cp / length - depth * sp
        val nz = y * sp / length + depth * cp
        if (nz <= .025f) return
        val u = point(a)
        val v = point(b)
        val w = point(c)
        path.rewind()
        path.moveTo(u.x, u.y)
        path.lineTo(v.x, v.y)
        path.lineTo(w.x, w.y)
        path.close()
        val beam = (-.39f * nx - .48f * ny + .785f * nz).coerceIn(0f, 1f)
        val glint = beam.pow(28)
        val fire = (.78f * nx + .44f * ny + .44f * nz).coerceIn(0f, 1f).pow(16)
        val ink = when {
            fire > .32f -> Color(0xFFFFCAA5)
            glint > .19f -> Color.White
            (a + b + c) % 3 == 0 -> Color(0xFF85EEFF)
            (a + c) % 2 == 0 -> Color(0xFF352887)
            else -> Color(0xFFC8B3FF)
        }
        val intensity = .17f + .09f * (1f - nz) + .57f * glint + .43f * fire
        drawPath(path, ink, alpha = (intensity * strength).coerceIn(0f, 1f))
    }
    for (row in 0 until shell.rows) {
        for (j in 0 until shell.columns) {
            val a = row * shell.columns + j
            val b = row * shell.columns + (j + 1) % shell.columns
            val c = a + shell.columns
            val d = b + shell.columns
            if (row % 2 == 0) {
                if (row != 0) facet(a, b, c)
                if (row != shell.rows - 1) facet(c, b, d)
            } else {
                facet(a, b, d)
                facet(a, d, c)
            }
        }
    }
}

private fun DrawScope.precessionRing(
    c: Offset,
    r: Float,
    palette: InfosetPalette,
    tilt: Float,
    front: Boolean,
    alpha: Float,
    spin: Float,
) {
    if (alpha <= 0f) return
    val rx = r * 1.62f
    val ry = r * .42f
    rotate(tilt * 180f / PI.toFloat(), c) {
        if (alpha > .7f && r >= 11.dp.toPx()) {
            val first = if (front) 0f else 180f
            val light = if (front) .94f else .41f
            val width = r * .115f
            drawArc(
                palette.accent,
                first,
                180f,
                false,
                c - Offset(rx, ry),
                Size(rx * 2, ry * 2),
                alpha = .24f * light,
                style = Stroke(width),
            )
            drawArc(
                Color(0xFF93EAFF),
                first,
                180f,
                false,
                c - Offset(rx, ry) * .93f,
                Size(rx * 1.86f, ry * 1.86f),
                alpha = light,
                style = Stroke(.65.dp.toPx()),
            )
            for (i in 0 until 24) {
                val a = TAU * i / 24f + spin * 1.7f
                if ((sin(a) >= 0f) != front) continue
                val at = c + Offset(rx * cos(a), ry * sin(a))
                if (i % 12 == 0) {
                    fourStar(at, r * .18f, Color.White, light, glow = palette.glow)
                } else {
                    drawCircle(if (i % 7 == 0) palette.gold else Color.White, r * .027f, at, alpha = light)
                }
            }
        }
        drawArc(
            palette.line2.copy(alpha = (if (front) .85f else .35f) * alpha),
            if (front) 0f else 180f,
            180f,
            false,
            Offset(c.x - rx, c.y - ry),
            Size(rx * 2, ry * 2),
            style = Stroke(if (front) 1.1.dp.toPx() else .75.dp.toPx()),
        )
    }
}

/**
 * The binary star of 隐 (cobalt) and Aire (gold) on a 62° inclined orbit around the core.
 * [front] selects which half to draw so the core can occlude the far side.
 */
fun DrawScope.binaryStar(c: Offset, a: Float, b: Float, phase: Float, palette: InfosetPalette, front: Boolean) {
    for (s in listOf(1f, -1f)) {
        val x = cos(phase) * a * s
        val y = sin(phase) * b * s
        if ((y >= 0) != front) continue
        val p = Offset(c.x + x, c.y + y)
        val mine = s > 0
        val color = if (mine) palette.accent else palette.gold
        halo(p, (if (mine) 9f else 7f) * density, color.copy(alpha = .35f))
        drawCircle(color, (if (mine) 3.6f else 2.6f).dp.toPx(), p)
        drawCircle(Color.White.copy(alpha = .8f), .9.dp.toPx(), p - Offset(.8.dp.toPx(), .8.dp.toPx()))
    }
}

// ---------------------------------------------------------------------------------------------
// Orbits, ticks, column, moon

/**
 * Six orbits. [sweep] per ring 0..1 lets the arrival Spectacle lay them out one by one.
 * The "today" ring (index 2) is dashed: its contents change every day.
 */
fun DrawScope.orbits(
    g: HeroGeometry,
    palette: InfosetPalette,
    sweep: (Int) -> Float = { 1f },
    todayRing: Int = 2,
    radii: List<Float> = g.radii,
    ink: Float = 1f
) {
    val hair = .75.dp.toPx()
    radii.forEachIndexed { i, radius ->
        if (i == 0) return@forEachIndexed // the core owns r(−1)
        val s = sweep(i)
        if (s <= 0f) return@forEachIndexed
        val outer = i == radii.lastIndex
        drawArc(
            if (outer) {
                palette.line2.copy(alpha = .62f * ink)
            } else {
                palette.line.copy(alpha =
                    (if (i == todayRing) .9f else .66f) * ink)
            },
            -90f,
            360f * s,
            false,
            Offset(g.center.x - radius, g.center.y - radius),
            Size(radius * 2, radius * 2),
            style = Stroke(
                if (outer) 1.15.dp.toPx() else hair,
                pathEffect = if (i ==
                    todayRing) {
                    PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 5.dp.toPx()))
                } else {
                    null
                },
                cap = StrokeCap.Round,
            ),
        )
    }
}

/** Outer graduated ring: 60 ticks (every fifth long) and, up close, 360 micro ticks. */
fun DrawScope.tickRing(
    c: Offset,
    r: Float,
    palette: InfosetPalette,
    alpha: Float = 1f,
    micro: Boolean = false,
    rotation: Float = 0f
) {
    if (alpha <= 0f) return
    val hair = .7.dp.toPx()
    val count = if (micro) 360 else 60
    for (i in 0 until count) {
        val major = if (micro) i % 30 == 0 else i % 5 == 0
        val mid = micro && i % 6 == 0
        val len = when {
            major -> 5.dp.toPx()
            mid -> 2.6.dp.toPx()
            micro -> 1.2.dp.toPx()
            else -> 1.8.dp.toPx()
        }
        val a = rotation + i * TAU / count
        val v = Offset(cos(a), sin(a))
        drawLine(
            palette.line2.copy(alpha = (if (major) .9f else .55f) * alpha),
            c + v * (r + 2.dp.toPx()),
            c + v * (r + 2.dp.toPx() + len),
            hair,
        )
    }
}

/**
 * The vertical abyss column: deep sea blue at the top fading into the paper, a hairline axis and
 * a field of glints. It is "depth" on the life surface.
 */
fun DrawScope.abyssColumn(
    cx: Float,
    top: Float,
    bottom: Float,
    width: Float,
    palette: InfosetPalette,
    glints: List<Offset>,
    twinkle: Float = 0f,
    feather: Float = 0f
) {
    if (bottom <= top || width <= 0f) return
    // The converter arrives as a straight ribbon. Dissolve the hard edges into a
    // narrowing wash of starlight, keeping the core and every orbit in registration.
    if (feather > 0f) {
        val center = Offset(cx, (top + bottom) * .5f)
        withTransform({ scale(.48f, 1f, center) }) {
            halo(center, (bottom - top) * .64f, palette.glow.copy(alpha = if (palette.night) .23f else .86f), feather)
        }
        val strand = Brush.verticalGradient(
            listOf(Color.Transparent, palette.accent.copy(alpha = .27f * feather), Color.Transparent),
            top,
            bottom,
        )
        for (side in -1..1) {
            val x = cx + side * width * .46f
            drawLine(strand, Offset(x, top), Offset(cx, bottom), if (side == 0) 1.dp.toPx() else .7.dp.toPx())
        }
    }
    if (feather < 1f) {
        drawRect(
            Brush.verticalGradient(
                0f to palette.abyss.copy(alpha = .96f * (1f - feather)),
                .13f to palette.abyss.copy(alpha = .90f),
                .45f to Color(0xFF2C3F86).copy(alpha = .72f),
                .78f to palette.accent.copy(alpha = .20f),
                1f to Color.Transparent,
                startY = top,
                endY = bottom,
            ),
            Offset(cx - width / 2, top),
            Size(width, bottom - top),
            alpha = 1f - feather,
        )
    }
    glints.forEachIndexed { i, p ->
        val y = top + p.y * (bottom - top)
        val fade = 1f - p.y
        val tw = .7f + .3f * sin(twinkle * 1.7f + i * 2.3f)
        val spread = mix(.92f, (1.13f - .76f * p.y), feather)
        val at = Offset(cx + (p.x - .5f) * width * spread, y)
        val ink = if (palette.night) {
            Color.White
        } else {
            androidx.compose.ui.graphics.lerp(
                Color.White,
                palette.accent,
                feather
            )
        }
        val light = .75f * fade * tw * mix(1f, window(p.y, .02f, .32f), feather)
        if (i % 9 == 0 && feather > 0f) {
            fourStar(at, 2.5.dp.toPx(), ink, light * feather)
        } else {
            drawCircle(ink.copy(alpha = light), (if (i % 7 == 0) .9f else .55f).dp.toPx(), at)
        }
    }
    drawLine(palette.line2.copy(alpha = .5f * (1f - feather)), Offset(cx, top), Offset(cx, bottom), .7.dp.toPx())
}

/** A halftone moon fragment, the far "observation" object in the corner of the life surface. */
fun DrawScope.halftoneMoon(c: Offset, r: Float, palette: InfosetPalette, alpha: Float = 1f) {
    if (alpha <= 0f) return
    halftone(
        Rect(c, r),
        palette.accent.copy(alpha = .42f * alpha),
        step = 4.6.dp.toPx(),
        maxRadius = .95.dp.toPx()
    ) { u, v ->
        val dx = u * 2 - 1
        val dy = v * 2 - 1
        val d = sqrt(dx * dx + dy * dy)
        if (d > 1f) {
            0f
        } else {
            val lit = clamp01(.62f - (dx * .55f + dy * .35f))
            (.25f + .75f * lit) * (1f - smooth((d - .82f) / .18f))
        }
    }
    drawCircle(
        palette.line.copy(alpha = .8f * alpha),
        r,
        c,
        style = Stroke(.7.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(1.dp.toPx(), 3.dp.toPx())))
    )
}

/** A node on an orbit: paper disc, hairline rim, inner dot in identity / accent colour. */
fun DrawScope.orbitNode(
    p: Offset,
    palette: InfosetPalette,
    color: Color = palette.accent,
    lit: Float = 0f,
    size: Float = 4.6f
) {
    val r = size.dp.toPx()
    if (lit > 0f) halo(p, r * 4f, color.copy(alpha = .45f), lit)
    drawCircle(palette.paper, r, p)
    drawCircle(color.copy(alpha = .75f), r, p, style = Stroke(.8.dp.toPx()))
    drawCircle(color, r * .42f, p)
}

/** Leader line with one elbow; never crosses the core. */
fun DrawScope.leader(
    from: Offset,
    to: Offset,
    palette: InfosetPalette,
    progress: Float = 1f,
    color: Color = palette.line2
) {
    if (progress <= 0f) return
    val elbow = Offset(from.x + (to.x - from.x) * .35f, to.y)
    val path = Path().apply {
        moveTo(from.x, from.y)
        lineTo(elbow.x, elbow.y)
        lineTo(to.x, to.y)
    }
    val total = (elbow - from).getDistance() + (to - elbow).getDistance()
    drawPath(
        path,
        color.copy(alpha = .7f),
        style = Stroke(
            .7.dp.toPx(),
            pathEffect = if (progress < 1f) PathEffect.dashPathEffect(floatArrayOf(total * progress, total)) else null,
        ),
    )
    if (progress >= 1f) drawCircle(color, 1.4.dp.toPx(), to)
}

// ---------------------------------------------------------------------------------------------
// Horizon

/** y of the horizon sphere edge at [x]: a circle of radius 1.15·width whose apex sits at [apexY]. */
fun horizonY(x: Float, width: Float, apexY: Float, apexX: Float = width / 2): Float {
    val r = width * 1.15f
    val dx = x - apexX
    return apexY + r - sqrt(max(0f, r * r - dx * dx))
}

/**
 * The ground of 此间: the edge of a great sphere with longitudes converging on the apex and
 * latitudes spaced by the golden ratio, the apex star where the ribbon landed, and a cool glow.
 * [reveal] grows the curve outward from the apex (the ribbon becoming the horizon).
 */
fun DrawScope.horizon(
    area: Rect,
    palette: InfosetPalette,
    reveal: Float = 1f,
    apexGlow: Float = 1f,
    shimmer: Float = 0f,
) {
    if (reveal <= 0f) return
    val w = area.width
    val x0 = area.left + w / 2
    val apex = area.top
    val half = w * .5f * reveal + 1f
    val steps = 80
    val curve = Path()
    for (i in 0..steps) {
        val x = x0 - half + 2 * half * i / steps
        val y = horizonY(x - area.left, w, apex)
        if (i == 0) curve.moveTo(x, y) else curve.lineTo(x, y)
    }
    val ground = Path().apply {
        addPath(curve)
        lineTo(x0 + half, area.bottom)
        lineTo(x0 - half, area.bottom)
        close()
    }
    clipPath(ground) {
        drawRect(palette.base, area.topLeft, area.size)
        drawRect(
            Brush.verticalGradient(
                listOf(palette.accent.copy(alpha = if (palette.night) .30f else .17f), palette.base.copy(alpha = 0f)),
                startY = apex,
                endY = area.bottom,
            ),
            area.topLeft,
            area.size,
        )
        val hair = .65.dp.toPx()
        for (i in -9..9) {
            val bend = i * w * .23f
            drawLine(
                palette.line.copy(alpha = .18f),
                Offset(x0, apex),
                Offset(x0 + bend, area.bottom + area.height * .9f),
                hair,
            )
        }
        var spacing = 4.dp.toPx()
        repeat(7) { k ->
            withTransform({ translate(0f, spacing) }) {
                drawPath(curve, palette.line.copy(alpha = .24f - k * .03f), style = Stroke(hair))
            }
            spacing *= 1.62f
        }
        if (shimmer > 0f) {
            val sx = area.left + w * shimmer
            drawRect(
                Brush.horizontalGradient(
                    listOf(Color.Transparent, Color.White.copy(alpha = .35f), Color.Transparent),
                    startX = sx - w * .18f,
                    endX = sx + w * .18f,
                ),
                area.topLeft,
                area.size,
            )
        }
    }
    drawPath(curve, palette.line2.copy(alpha = .95f), style = Stroke(1.1.dp.toPx()))
    if (apexGlow > 0f) {
        halo(Offset(x0, apex), 30.dp.toPx(), palette.glow, apexGlow)
        fourStar(Offset(x0, apex), 7.dp.toPx(), Color.White, apexGlow, glow = palette.glow)
    }
}

/** Chart marks: quarter fans used in the instrument margins (from the converter landing). */
fun DrawScope.chartFan(c: Offset, radius: Float, turn: Float, palette: InfosetPalette, alpha: Float) {
    if (alpha <= 0f) return
    rotate(turn * 180f / PI.toFloat(), c) {
        for (j in 0 until 18) {
            val th = j / 17f * PI.toFloat() * .5f
            val amp = sin(th)
            val x = radius * cos(th)
            val y = radius * amp
            val p = Path().apply {
                moveTo(c.x + x * .12f, c.y + y * .12f)
                quadraticTo(c.x + x * .92f, c.y - y * .44f, c.x + x, c.y + y)
            }
            drawPath(p, palette.accent.copy(alpha = (.06f + amp * .14f) * alpha), style = Stroke(.7.dp.toPx()))
        }
    }
}

fun lerp(a: Offset, b: Offset, t: Float) = Offset(mix(a.x, b.x, t), mix(a.y, b.y, t))

fun minOf3(a: Float, b: Float, c: Float) = min(a, min(b, c))
