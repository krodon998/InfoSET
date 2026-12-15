package me.rerere.rikkahub.ui.pages.software

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.*
import me.rerere.rikkahub.ui.pages.software.visual.*

/**
 * Original textures made from fractal density fields, a hemispherical lunar height map, a folded
 * emission curtain, a corona and a dispersive glass environment. No movie frames.
 */
@Immutable
internal data class ObservatoryAtlas(
    val dust: ImageBitmap,
    val lens: ImageBitmap,
    val aurora: ImageBitmap,
    val horizon: ImageBitmap,
    val moon: ImageBitmap,
    val corona: ImageBitmap,
)

internal fun DrawScope.skyMap(
    image: ImageBitmap?,
    c: Offset,
    width: Float,
    height: Float = width,
    alpha: Float = 1f,
    screen: Boolean = false,
    tint: Color? = null,
) {
    if (image == null || width < 1f || height < 1f || alpha <= .001f) return
    drawImage(
        image,
        dstOffset = IntOffset((c.x - width * .5f).roundToInt(), (c.y - height * .5f).roundToInt()),
        dstSize = IntSize(width.roundToInt(), height.roundToInt()),
        alpha = alpha.coerceIn(0f, 1f),
        blendMode = if (screen) BlendMode.Screen else BlendMode.SrcOver,
        colorFilter = tint?.let { ColorFilter.tint(it, BlendMode.Modulate) },
    )
}

private val blue = Color(0xff5dbbff)
private val frost = Color(0xffd8f3ff)
private val amber = Color(0xffffcf8c)
private val indigo = Color(0xff122060)
private val violet = Color(0xffcbafff)

/** Interleaved diffraction spikes, warm ghost images and thin horizontal anamorphic bloom. */
internal fun DrawScope.diffraction(
    at: Offset,
    r: Float,
    light: Float,
    ink: Color = blue,
    roll: Float = 0f,
) {
    if (r < 1f || light <= .002f) return
    val a = light.coerceIn(0f, 1f)
    halo(at, r, ink, .23f * a)
    halo(at, r * .33f, ink, .59f * a)
    halo(at, r * .135f, Color.White, a)
    val ray = Path()
    rotate(roll, at) {
        repeat(8) { i ->
            val d = i * TAU / 8f
            val v = Offset(cos(d), sin(d))
            val n = Offset(-v.y, v.x)
            val length =
                when (i % 4) {
                    0 -> r * 1.23f
                    2 -> r * .42f
                    else -> r * .19f
                }
            val p = at + n * r * .015f
            val q = at - n * r * .015f
            val e = at + v * length
            ray.reset()
            ray.moveTo(p.x, p.y)
            ray.lineTo(q.x, q.y)
            ray.lineTo(e.x, e.y)
            ray.close()
            drawPath(
                ray,
                Brush.linearGradient(listOf(Color.White, ink.copy(.43f), Color.Transparent), at, e),
                a,
            )
        }
    }
    drawCircle(Color.White, r * .029f, at, a)
}

/** World coordinates in units of the dial radius. Positive Z is toward the eye. */
internal data class OrreryPoint(val x: Float, val y: Float, val z: Float) {
    fun pitch(a: Float) = OrreryPoint(x, y * cos(a) - z * sin(a), y * sin(a) + z * cos(a))

    fun yaw(a: Float) = OrreryPoint(x * cos(a) + z * sin(a), y, z * cos(a) - x * sin(a))

    fun roll(a: Float) = OrreryPoint(x * cos(a) - y * sin(a), x * sin(a) + y * cos(a), z)

    operator fun plus(b: OrreryPoint) = OrreryPoint(x + b.x, y + b.y, z + b.z)

    operator fun minus(b: OrreryPoint) = OrreryPoint(x - b.x, y - b.y, z - b.z)

    fun cross(b: OrreryPoint) = OrreryPoint(y * b.z - z * b.y, z * b.x - x * b.z, x * b.y - y * b.x)

    fun dot(b: OrreryPoint) = x * b.x + y * b.y + z * b.z

    fun unit(): OrreryPoint {
        val l = sqrt(dot(this)).coerceAtLeast(.0001f)
        return OrreryPoint(x / l, y / l, z / l)
    }

    fun scale() = 4.6f / (4.6f - z).coerceAtLeast(.7f)

    fun project(c: Offset, r: Float) = c + Offset(x, y) * (r * scale())
}

private val keyLight = OrreryPoint(-.51f, -.68f, .54f).unit()
private val halfLight = (keyLight + OrreryPoint(0f, 0f, 1f)).unit()

private data class PrismFacet(val a: Int, val b: Int, val c: Int)

private val silkCuts = buildList {
    repeat(8) { i ->
        val j = (i + 1) % 8
        add(PrismFacet(16, i, j))
        add(PrismFacet(i, j, i + 8))
        add(PrismFacet(j, j + 8, i + 8))
        add(PrismFacet(i + 8, j + 8, 17))
    }
}

/**
 * Cut bicone with two offset octagonal belts. The back faces transmit through the front faces. The
 * edges acquire a Fresnel rim and each facet has a view-dependent half-vector highlight.
 */
internal fun DrawScope.sapphire(
    c: Offset,
    rad: Float,
    angle: Float,
    tilt: Float,
    alpha: Float,
    open: Float,
) {
    if (alpha < .002f || rad < 1f) return
    val points =
        Array(18) { i ->
            val a = TAU * (i % 8) / 8f + if (i >= 8) TAU / 16f else 0f
            val q =
                when (i) {
                    16 -> OrreryPoint(0f, -1.23f, 0f)
                    17 -> OrreryPoint(0f, 1.23f, 0f)
                    else -> OrreryPoint(.74f * cos(a), if (i < 8) -.28f else .28f, .74f * sin(a))
                }
            q.yaw(angle).pitch(tilt).roll(-.17f + .33f * sin(tilt))
        }
    val projected = Array(18) { points[it].project(c, rad) }
    val cut = Path()
    halo(c, rad * 1.91f, blue, .89f * alpha)
    for (f in silkCuts.sortedBy { points[it.a].z + points[it.b].z + points[it.c].z }) {
        val va = points[f.a]
        val vb = points[f.b]
        val vc = points[f.c]
        val normal = (vb - va).cross(vc - va).unit()
        val facing =
            if (normal.dot(va) < 0f) OrreryPoint(-normal.x, -normal.y, -normal.z) else normal
        val fresnel = (1f - abs(facing.z)).pow(3)
        val spec = facing.dot(halfLight).coerceAtLeast(0f).pow(9)
        val key = (.5f + .5f * facing.dot(keyLight)).coerceIn(0f, 1f)
        val shift = Offset(facing.x, facing.y) * (rad * open * 1.7f)
        val a = projected[f.a] + shift
        val b = projected[f.b] + shift
        val d = projected[f.c] + shift
        cut.reset()
        cut.moveTo(a.x, a.y)
        cut.lineTo(b.x, b.y)
        cut.lineTo(d.x, d.y)
        cut.close()
        val reflection = if (facing.y < -.6f) amber else if (facing.x > 0f) violet else frost
        val color = androidx.compose.ui.graphics.lerp(indigo, blue, key)
        val near = if (facing.z >= 0) .86f else .44f
        drawPath(
            cut,
            Brush.linearGradient(
                listOf(
                    reflection.copy(.87f),
                    color.copy(.59f),
                    indigo.copy(.67f),
                    reflection.copy(.65f),
                ),
                a,
                (b + d) * .5f + Offset(.05f, 0f),
            ),
            alpha * near,
        )
        drawPath(cut, Color.White, alpha * near * (.37f * fresnel + .63f * spec))
        drawPath(cut, reflection, alpha * (.27f + .65f * key), style = Stroke(.67.dp.toPx()))
        if (spec > .4f) halo((a + b + d) / 3f, rad * .81f, reflection, alpha * .68f * spec)
    }
    diffraction(c, rad * 1.06f, alpha * (.61f + .33f * sin(angle * 2)), frost, -4f)
}

private fun skyBracePoint(angle: Float, radius: Float, tilt: Float, roll: Float) =
    OrreryPoint(cos(angle) * radius, sin(angle) * radius, 0f).pitch(tilt).roll(roll)

/** Two physical planes with edge thickness. The central sphere separates the two depth passes. */
internal fun DrawScope.celestialBrace(
    r: Float,
    turn: Float,
    t: Float,
    open: Float,
    opacity: Float,
    near: Boolean,
    quiet: Boolean,
) {
    if (opacity <= .002f) return
    val roll = -.39f + .115f * sin(t * .21f + turn * .52f) - open * .71f
    val pitch = 1.23f + .15f * cos(t * .19f + turn * .37f) - open * .25f
    val radius = r * (1f + .73f * open)
    val count = if (quiet) 44 else 92
    val path = Path()
    val after = if (near) 0f else TAU * .5f
    val eye = center
    val base = if (near) .92f else .65f
    for (j in 0..3) {
        val rad =
            when (j) {
                0 -> 1.152f
                1 -> 1.105f
                2 -> 1.04f
                else -> .919f
            }
        path.reset()
        for (i in 0..count) {
            val a = after + TAU * .5f * i / count
            val k = skyBracePoint(a, rad, pitch, roll).project(eye, radius)
            if (i == 0) path.moveTo(k.x, k.y) else path.lineTo(k.x, k.y)
        }
        val metal =
            Brush.linearGradient(
                listOf(amber, blue, midnight, Color.White, blue, violet, midnight, frost, amber),
                eye - Offset(radius, .4f * radius),
                eye + Offset(radius, .42f * radius),
            )
        if (j == 1) {
            drawPath(path, midnight, opacity * .76f, style = Stroke(radius * .056f))
            drawPath(path, metal, opacity * base, style = Stroke(radius * .045f))
        }
        drawPath(
            path,
            if (j % 2 == 0) frost else amber,
            opacity * base * .72f,
            style = Stroke((if (j == 1) 1.3f else .62f).dp.toPx()),
        )
    }
    for (i in 0 until count) {
        val a = turn * 1.29f + t * .078f + TAU * i / count
        val pivot = skyBracePoint(a, 1.105f, pitch, roll)
        if ((pivot.z > 0f) != near) continue
        val at = pivot.project(eye, radius)
        val next =
            skyBracePoint(a, if (i % 4 == 0) 1.042f else 1.087f, pitch, roll).project(eye, radius)
        val glow = sin(3 * a + roll + .8f) * .48f + .51f
        val strength = base * opacity
        drawLine(
            if (i % 4 == 0) amber else frost,
            at,
            next,
            1.04.dp.toPx() * pivot.scale(),
            alpha = strength * (.4f + glow * .55f),
        )
        if (i % (count / 4) == 0) {
            val gem = radius * .049f * pivot.scale()
            halo(at, gem * 4, blue, .7f * strength)
            drawCircle(
                Brush.radialGradient(
                    listOf(Color.White, blue, indigo, amber),
                    at - Offset(.24f, .26f) * gem,
                    gem * 1.29f,
                ),
                gem,
                at,
                strength,
            )
            drawCircle(frost, gem, at, strength, style = Stroke(.65.dp.toPx()))
            diffraction(at - Offset(.45f, .58f) * gem, gem * 3.3f, strength, amber)
        }
    }
}

/** Tetrahedra along a helix in camera space. Depth affects focus, brightness and apparent speed. */
internal fun DrawScope.orbitDebris(
    r: Float,
    time: Float,
    turn: Float,
    f: Float,
    flight: Float,
    front: Boolean,
    quiet: Boolean,
) {
    val pop = f.rise(.07f, .69f)
    val strength = 1f - f.rise(.56f, .94f)
    if (quiet || strength <= 0f) return
    val path = Path()
    for (i in 0..39) {
        val beam = i % 3
        val angle =
            TAU * i / 40f +
                time * (.031f + .026f * beam) +
                turn * (.19f + .031f * beam) +
                pop * .64f
        val z = sin(i * 7.91f + time * .31f + turn * .87f)
        val explode = i % 3 == 0
        val depth = if (explode) .41f * z + pop * 2.7f else 1.68f * z
        if ((depth > 0f) != front) continue
        val d =
            if (explode) .23f + pop * (1f + .14f * beam)
            else 1.06f + (.5f + .47f * cos(i * 3.3f)) * .46f
        val origin = OrreryPoint(cos(angle) * d, sin(angle) * d, depth)
        val scale = if (explode) .078f else .035f + .033f * sin(i * 3.79f)
        val p = origin.project(center, r)
        val rot = angle * 3.6f + time * .29f + pop * 2.15f
        val pts =
            Array(4) { j ->
                val corner =
                    when (j) {
                        0 -> OrreryPoint(0f, -1.28f * scale, 0f)
                        1 -> OrreryPoint(.58f * scale, .41f * scale, 0f)
                        2 -> OrreryPoint(-.58f * scale, .61f * scale, 0f)
                        else -> OrreryPoint(0f, .15f * scale, scale)
                    }
                (origin + corner.yaw(rot).pitch(rot * .45f).roll(angle)).project(center, r)
            }
        val alpha = strength * (if (explode) f.rise(.07f, .27f) else .7f) * (.75f + .18f * z)
        if (alpha < .003f) continue
        if (z > .66f) halo(p, r * scale * 2.8f, blue, .46f * alpha)
        for (j in 0..2) {
            val a = pts[j]
            val b = pts[(j + 1) % 3]
            val c = pts[3]
            path.reset()
            path.moveTo(a.x, a.y)
            path.lineTo(b.x, b.y)
            path.lineTo(c.x, c.y)
            path.close()
            val k = if (j == 0) amber else if (j == 1) blue else violet
            drawPath(
                path,
                Brush.linearGradient(listOf(k, indigo, Color.White), a, c + Offset(.03f, 0f)),
                alpha,
            )
            drawPath(path, frost, .79f * alpha, style = Stroke(.58.dp.toPx()))
        }
        if (flight > .01f && i % 4 == 1) diffraction(p, r * .22f, alpha * flight, blue)
    }
}

/** Screen-print dots on a 30° grid. Cache the plates so there is no list of per-frame circles. */
private val halftonePlates =
    List(6) { cell ->
        buildList {
            for (row in -14..14) for (column in -32..32) {
                val x = column + if (row % 2 == 0) 0f else .5f
                val v = 1f - (x / 32f).pow(2f) - (row / 14f).pow(2f)
                if (v > 0f && (v * 5.99f).toInt() == cell) add(Offset(x, row * .866f))
            }
        }
    }

private fun DrawScope.screenPrint(
    c: Offset,
    r: Float,
    angle: Float,
    color: Color,
    strength: Float,
) {
    if (strength <= 0f) return
    translate(c.x, c.y) {
        rotate(angle, Offset.Zero) {
            scale(r / 31f, r / 31f, Offset.Zero) {
                halftonePlates.forEachIndexed { i, dots ->
                    drawPoints(
                        dots,
                        PointMode.Points,
                        color,
                        strokeWidth = .13f + i * .112f,
                        cap = StrokeCap.Round,
                        alpha = strength,
                    )
                }
            }
        }
    }
}

/**
 * Pigments ride the same moving wet edge. Each more dilute wash spreads further into the sky. The
 * print and negative stars are clipped to the paper, even when the playhead is scrubbed.
 */
internal fun DrawScope.tidalInk(
    r: Float,
    turn: Float,
    t: Float,
    travel: Float,
    f: Float,
    sky: Color,
    quiet: Boolean,
) {
    val swell = if (quiet) 0f else f.rise(.01f, .37f) * (1f - f.rise(.41f, .83f))
    val passing = if (quiet) 0f else travel
    val inkTime = .43f * t + .51f * turn + f * 4f
    val edge =
        size.height -
            r * (.59f + .38f * passing + .08f * cos(inkTime * .67f)) -
            size.height * .83f * swell
    val h = max(r * .2f, .079f * size.height)
    val brush = Path()
    val strength = (1f - f.rise(.65f, .95f))
    if (strength < .003f) return
    fun boundary(k: Float, n: Float): Float {
        val x = 5.2f * k
        val u = x + .47f * sin(x * 1.7f + inkTime) + .67f * inkTime
        val knots =
            .21f * sin(4.6f * u - .36f * inkTime) +
                .074f * sin(16.3f * u + inkTime) +
                .035f * sin(39f * x - 1.24f * inkTime)
        return edge +
            h *
                (1.19f * (k - .5f) +
                    .58f * sin(.98f * u) +
                    knots +
                    n * (.42f + .17f * sin(x * 2f + inkTime)) +
                    .073f * sin(6.7f * u + n * .89f))
    }
    val gradient =
        Brush.linearGradient(
            0f to Color(0xffe2c5ff),
            .28f to Color(0xffe9fbff),
            .57f to Color(0xff99bcef),
            .81f to Color(0xff537ac3),
            1f to indigo,
            start = Offset(center.x - r * .17f, edge - h),
            end = Offset(center.x + r * .33f, edge + h * 4.6f),
        )
    val strengthPaper = (.64f + .34f * swell) * strength
    for (j in -3..0) {
        brush.reset()
        brush.moveTo(-1f, size.height)
        for (i in 0..144) {
            val x = i / 144f
            brush.lineTo(x * size.width, boundary(x, j.toFloat()))
        }
        brush.lineTo(size.width, size.height)
        brush.close()
        if (j == 0) drawPath(brush, gradient, strengthPaper)
        else {
            val dye =
                when (j) {
                    -3 -> violet
                    -2 -> blue
                    else -> sky
                }
            drawPath(brush, dye, (.51f + j * .129f) * strength)
            drawPath(
                brush,
                frost,
                strength * (.43f + j * .117f),
                style = Stroke((.82f - j * .45f).dp.toPx()),
            )
        }
    }
    clipPath(brush) {
        screenPrint(
            Offset(.11f * size.width, edge + .29f * h),
            r * 1.05f,
            -23f,
            indigo,
            .67f * strength,
        )
        screenPrint(
            Offset(.91f * size.width, edge + h * 1.44f),
            r * 1.24f,
            21f,
            frost,
            .86f * strength,
        )
        repeat(if (quiet) 13 else 67) { i ->
            val x = (i * .618f) % 1f
            val p =
                Offset(size.width * x, edge + h * (.42f + 1.92f * cos(i * 4.71f + inkTime * .37f)))
            val pigment = if (i % 3 == 0) indigo else Color.White
            if (i % 7 == 0) fourStar(p, r * (.017f + .017f * abs(sin(i * 2f))), pigment, strength)
            else drawCircle(pigment, r * .006f, p, strength * .78f)
        }
    }
}

/** Three engraved arcs at distinct camera depths. Only the nearest rim catches the key light. */
internal fun DrawScope.transit(r: Float, turn: Float, t: Float, warp: Float, f: Float) {
    val fade = 1f - f.rise(.25f, .79f)
    if (fade <= 0f) return
    val path = Path()
    val lift = sin(t * .18f + turn * .32f)
    val origin = center + Offset(-.04f + .26f * warp, .05f * lift - .19f * warp) * r
    val ease = f.rise(.12f, .8f)
    val width = r * (1f + .43f * warp + ease * 1.64f)
    val ink =
        Brush.linearGradient(
            listOf(blue, violet, frost, amber, frost, indigo, blue),
            origin - Offset(r, r),
            origin + Offset(r, r),
        )
    for (j in 0..2) {
        val a = 1.36f + .19f * j
        val pitch = .37f + lift * .22f + .19f * j + warp * .65f
        val roll = -.55f + j * .34f + .11f * sin(turn * .41f + t * .15f) - .4f * warp
        val position = turn * (.31f + j * .11f) + .04f * t
        fun at(theta: Float, rad: Float) =
            OrreryPoint(rad * cos(theta), rad * sin(theta), 0f).pitch(pitch).roll(roll) +
                OrreryPoint(0f, 0f, -.61f + j * .42f + warp * .59f)
        path.reset()
        for (i in 0..112) {
            val p = at(i * TAU / 112f, a).project(origin, width)
            if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
        }
        path.close()
        drawPath(path, ink, fade * .17f, style = Stroke(r * .035f))
        drawPath(path, ink, fade * .74f, style = Stroke(.65.dp.toPx()))
        for (i in 0 until 48) {
            val theta = position + i * TAU / 48f
            val pt = at(theta, a)
            val off = pt.project(origin, width)
            if (
                off.x !in -r * .1f..size.width + r * .1f ||
                    off.y !in -r * .1f..size.height + r * .1f
            )
                continue
            val b = at(theta, a - (if (i % 6 == 0) .08f else .026f)).project(origin, width)
            val light = (.55f + pt.z * .18f).coerceIn(.17f, 1f) * fade
            drawLine(frost, off, b, .81.dp.toPx(), alpha = light)
            if (i % 12 == 0) {
                val d = width * pt.scale() * .069f
                drawCircle(midnight, d, off, light)
                drawCircle(amber, d, off, light, style = Stroke(.8.dp.toPx()))
                drawCircle(frost, d * .74f, off, light, style = Stroke(.56.dp.toPx()))
                fourStar(off, d * .61f, Color.White, light, amber)
                if (pt.z > .7f) diffraction(off, d * 3f, light, amber)
            }
        }
    }
    screenPrint(
        Offset(size.width + .13f * r, r * .19f + .21f * r * warp),
        .97f * r,
        -36f,
        frost,
        .48f * fade,
    )
}

/** The same observation is pressed into the upper corner as the scan crosses the glass. */
internal fun DrawScope.skySeal(event: SkyEvent?, accent: Color, scan: Float) {
    if (event == null || scan <= 0f) return
    val radius = 17.dp.toPx()
    val c = Offset(size.width - 36.dp.toPx(), 31.dp.toPx())
    val light = scan.rise(.38f, .98f)
    screenPrint(
        c + Offset(radius * 1.61f, -radius * .72f),
        radius * 5.3f,
        -29f,
        accent,
        .32f * scan,
    )
    if (light <= 0f) return
    drawCircle(midnight, radius, c, light * .5f)
    val foil = Brush.sweepGradient(listOf(amber, frost, blue, accent, amber), c)
    drawCircle(foil, radius, c, light, style = Stroke(.78.dp.toPx()))
    rotate((light - 1f) * 67f, c) {
        repeat(12) { i ->
            val a = i * TAU / 12f
            val n = Offset(cos(a), sin(a))
            drawLine(
                accent,
                c + n * radius * .85f,
                c + n * radius * .94f,
                .7.dp.toPx(),
                alpha = .86f * light,
            )
        }
        when (event) {
            SkyEvent.Pair -> {
                val d = Offset(.36f, -.21f) * radius
                drawLine(accent, c - d, c + d, .7.dp.toPx(), alpha = light)
                fourStar(c - d, radius * .36f, amber, light)
                fourStar(c + d, radius * .32f, blue, light)
            }
            SkyEvent.Shower ->
                repeat(3) { i ->
                    val d = Offset(.38f, .18f) * radius * (i - 1).toFloat()
                    val tail = Offset(-.21f, .44f) * radius
                    drawLine(accent, c + d - tail, c + d + tail, .61.dp.toPx(), alpha = light)
                    fourStar(c + d + tail, radius * (if (i == 1) .25f else .14f), frost, light)
                }
            SkyEvent.Eclipse -> {
                drawCircle(accent, radius * .56f, c, light)
                drawCircle(indigo, radius * .52f, c + Offset(.18f, -.13f) * radius, light)
                fourStar(c + Offset(-.46f, .17f) * radius, radius * .27f, frost, light)
            }
            SkyEvent.Aurora ->
                repeat(9) { i ->
                    val d = Offset((i - 4) * .146f, .16f * sin(i * .91f)) * radius
                    val half = Offset(.05f, .36f - .012f * (4 - i) * (4 - i)) * radius
                    drawLine(foil, c + d - half, c + d + half, .98.dp.toPx(), alpha = light)
                }
        }
    }
}
