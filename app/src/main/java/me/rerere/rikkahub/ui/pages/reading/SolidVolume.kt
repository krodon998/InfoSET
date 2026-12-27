package me.rerere.rikkahub.ui.pages.reading

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.*
import me.rerere.rikkahub.data.db.entity.ReadingItemEntity

// One rigid hardback in local bindery units. The page block is inset inside two 10-unit boards.
// Y points down and +Z faces the observer. No face changes its dimensions during the transition.
private const val W = 608f
private const val H = 800f
private const val HALF = 62f
private const val PAPER = HALF - 10f
private const val CAMERA = 3420f

internal data class BindPoint(val x: Float, val y: Float, val z: Float) {
    operator fun plus(v: BindPoint) = BindPoint(x + v.x, y + v.y, z + v.z)

    operator fun times(k: Float) = BindPoint(x * k, y * k, z * k)

    infix fun dot(v: BindPoint) = x * v.x + y * v.y + z * v.z
}

/** Orbit the same closed book. Project the title through exactly the same lens as the case. */
internal class VolumeCamera(
    amount: Float,
    val centre: Offset,
    val side: Float,
    spine: Boolean = false,
    yaw: Float? = null,
    pitch: Float = 0f,
    roll: Float = 0f,
) {
    private val t = amount.coerceIn(0f, 1f)
    val raised = if (yaw != null) 0f else sin(t * PI.toFloat()).coerceAtLeast(0f)
    // The fore edge lifts first, the spine rolls into view and settles facing the reader.
    private val angleY =
        yaw
            ?: if (spine) PI.toFloat() * .5f * (1f - t) + .119f * t
            else (-.022f + .141f * t) - .931f * sin(2f * PI.toFloat() * t) * raised
    private val angleX = if (yaw != null) pitch else .015f - .056f * t + .32f * raised
    private val angleZ = if (yaw != null) roll else -.086f * raised
    private val ca = cos(angleY)
    private val sa = sin(angleY)
    private val cb = cos(angleX)
    private val sb = sin(angleX)
    private val cc = cos(angleZ)
    private val sc = sin(angleZ)

    // Rotate about Y, then X, then Z. Columns are the world-space unit axes of the book.
    val right = BindPoint(cc * ca - sc * sb * sa, sc * ca + cc * sb * sa, -cb * sa)
    val down = BindPoint(-sc * cb, cc * cb, sb)
    val front = BindPoint(cc * sa + sc * sb * ca, sc * sa - cc * sb * ca, cb * ca)
    private val scale = side * (.924f - .084f * sa * sa) / H
    private val origin = right * (-W / 2) + down * (-H / 2)

    fun project(u: Float, v: Float, z: Float): Offset {
        val p = origin + right * u + down * v + front * z
        val k = scale * CAMERA / (CAMERA - p.z)
        return centre + Offset(p.x * k, p.y * k)
    }

    // Restriction of the 3D perspective projection to a single plane at constant z.
    // Skia and Android Canvas receive a 3x3 homography, including perspective division.
    fun face(z: Float): Matrix = plane(origin + front * z, right)

    fun backFace(): Matrix = plane(origin + right * W + front * (-HALF), right * (-1f))

    fun spineFace(): Matrix = plane(origin + right * -22f, front)

    private fun plane(q: BindPoint, lateral: BindPoint): Matrix {
        return Matrix().apply {
            this[0, 0] = scale * lateral.x - centre.x * lateral.z / CAMERA
            this[0, 1] = scale * lateral.y - centre.y * lateral.z / CAMERA
            this[0, 3] = -lateral.z / CAMERA
            this[1, 0] = scale * down.x - centre.x * down.z / CAMERA
            this[1, 1] = scale * down.y - centre.y * down.z / CAMERA
            this[1, 3] = -down.z / CAMERA
            this[3, 0] = scale * q.x + centre.x * (1f - q.z / CAMERA)
            this[3, 1] = scale * q.y + centre.y * (1f - q.z / CAMERA)
            this[3, 3] = 1f - q.z / CAMERA
        }
    }

    fun sees(normal: BindPoint, planeDistance: Float) = normal.z * CAMERA > planeDistance
}

private val keyLight = BindPoint(-.48f, -.67f, .565f)
private val halfVector = BindPoint(-.27f, -.38f, .885f)
private val silver = Color(0xffefF8FF)
private val ink = Color(0xff162C47)

@Composable
internal fun SolidVolume(
    book: ReadingItemEntity,
    travel: Float,
    modifier: Modifier = Modifier,
    spine: Boolean = false,
    yaw: Float? = null,
    pitch: Float = 0f,
    roll: Float = 0f,
) {
    val image = rememberBookCover(book)
    val measure = rememberTextMeasurer()
    val density = LocalDensity.current
    val stock =
        remember(book.readingItemId, book.seriesId) {
            VolumeStock(book.readingItemId, book.seriesId)
        }
    val title =
        remember(book.title, measure, density) {
            val name = book.title.trim().replace('\n', ' ')
            val font =
                when {
                    name.length <= 5 -> 82f
                    name.length <= 7 -> 66f
                    name.length <= 10 -> 74f
                    name.length <= 12 -> 70f
                    else -> 54f
                }
            measure.measure(
                name,
                style =
                    TextStyle(
                        fontSize = with(density) { font.toSp() },
                        lineHeight = with(density) { (font * 1.3f).toSp() },
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                    ),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                constraints = Constraints(minWidth = 478, maxWidth = 478),
            )
        }
    val spineTitle =
        remember(book.title, measure, density) {
            val name = book.title.trim().filterNot { it.isWhitespace() }
            val font =
                when {
                    name.length <= 8 -> 62f
                    name.length <= 12 -> 48f
                    else -> 40f
                }
            measure.measure(
                name,
                style =
                    TextStyle(
                        fontSize = with(density) { font.toSp() },
                        lineHeight = with(density) { (font * 1.14f).toSp() },
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                    ),
                maxLines = floor(590 / (font * 1.14f)).toInt(),
                overflow = TextOverflow.Ellipsis,
                constraints = Constraints(minWidth = font.toInt() + 3, maxWidth = font.toInt() + 3),
            )
        }
    val imprint =
        remember(book.author, book.title, book.seriesOrder, density, measure) {
            fun imprintText(value: String, size: Float, width: Int, mono: Boolean = false) =
                measure.measure(
                    value,
                    style =
                        TextStyle(
                            fontFamily = if (mono) FontFamily.Monospace else FontFamily.Serif,
                            fontSize = with(density) { size.toSp() },
                            textAlign = TextAlign.Center,
                        ),
                    constraints = Constraints(minWidth = width, maxWidth = width),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            Imprint(
                book.author?.trim()?.takeIf { it.isNotEmpty() }?.let { imprintText(it, 26f, 386) },
                book.author?.trim()?.takeIf { it.isNotEmpty() }?.let { imprintText(it, 20f, 112) },
                book.author
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?.let {
                        measure.measure(
                            it.filterNot { c -> c.isWhitespace() },
                            style =
                                TextStyle(
                                    fontFamily = FontFamily.Serif,
                                    fontSize = with(density) { 25f.toSp() },
                                    lineHeight = with(density) { 33f.toSp() },
                                    textAlign = TextAlign.Center,
                                ),
                            constraints = Constraints(minWidth = 28, maxWidth = 28),
                            maxLines = 10,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                book.seriesOrder
                    ?.takeIf { it > 0 }
                    ?.let { imprintText(it.toString(), 23f, 86, true) },
                imprintText(book.title.trim(), 29f, 448),
            )
        }
    Canvas(modifier) {
        val side = size.minDimension
        if (side > 0f) {
            val camera = VolumeCamera(travel, center, side, spine, yaw, pitch, roll)
            hardback(camera, stock, title, spineTitle, book.favorite, imprint, image)
        }
    }
}

private data class Imprint(
    val author: TextLayoutResult?,
    val small: TextLayoutResult?,
    val side: TextLayoutResult?,
    val number: TextLayoutResult?,
    val shortTitle: TextLayoutResult,
)

/** A small stamped binding ornament when there is no series number. */
private fun DrawScope.pressMark(scene: Int, at: Offset, tint: Color, opacity: Float) {
    val stamp = Path()
    when (scene % 4) {
        0 -> {
            for (i in -1..1) drawCircle(
                tint,
                if (i == 0) 6f else 2.5f,
                at + Offset(15f * i, 0f),
                alpha = opacity,
            )
        }
        1 -> {
            for (i in -1..1) {
                val top = at + Offset(i * 14f, -7f)
                stamp.moveTo(top.x, top.y)
                stamp.lineTo(top.x + 6f, top.y + 7f)
                stamp.lineTo(top.x, top.y + 14f)
                stamp.lineTo(top.x - 6f, top.y + 7f)
                stamp.close()
            }
            drawPath(stamp, tint, alpha = opacity)
        }
        2 -> {
            for (i in -1..1) {
                val a = i * .88f
                val centre = at + Offset(sin(a), -cos(a)) * 11f + Offset(0f, 6f)
                rotate(i * 51f, centre) {
                    drawOval(tint, centre - Offset(4f, 9f), Size(8f, 18f), alpha = opacity)
                }
            }
        }
        else -> {
            for (i in 0..1) drawCircle(
                tint,
                11f,
                at + Offset(i * 12f - 6f, 0f),
                alpha = opacity,
                style = Stroke(2f),
            )
        }
    }
}

private fun DrawScope.hardback(
    c: VolumeCamera,
    stock: VolumeStock,
    title: TextLayoutResult,
    spineTitle: TextLayoutResult,
    favorite: Boolean,
    imprint: Imprint,
    image: ImageBitmap?,
) {
    val p = stock.binding
    val dye = stock.dye
    val shade = lerp(p, Color.Black, .54f)
    val edge = lerp(p, dye, .12f)
    val u = c.side / H
    val shape = Path()
    fun quad(a: Offset, b: Offset, d: Offset, e: Offset, color: Color) {
        shape.reset()
        shape.moveTo(a.x, a.y)
        shape.lineTo(b.x, b.y)
        shape.lineTo(d.x, d.y)
        shape.lineTo(e.x, e.y)
        shape.close()
        drawPath(shape, color)
    }
    // A contact shadow under the case, fading as the volume lifts away from the shelf.
    val anchor = c.centre
    val shadowAlpha = (1f - c.raised * .6f) * .034f
    val shadowTint = Color(0xFF10294E)
    for (i in 8 downTo 1) {
        val penumbra = i / 8f
        val dist = (3.8f + 24f * penumbra * penumbra + c.raised * 42f * penumbra) * u
        fun drop(x: Float, y: Float, z: Float): Offset {
            val q = c.project(x, y, z)
            return q +
                (q - anchor) * (dist / (c.side * .46f)) +
                Offset(-keyLight.x, -keyLight.y) * ((7f + 30f * c.raised) * u + dist * .28f)
        }
        val color = shadowTint.copy(alpha = shadowAlpha * (1f - penumbra * .78f))
        if (abs(c.front.z) > .09f) {
            val far = if (c.front.z > 0f) -HALF else HALF
            quad(drop(0f, 0f, far), drop(W, 0f, far), drop(W, H, far), drop(0f, H, far), color)
        }
        val x = if (c.right.z > 0f) W else 0f
        quad(drop(x, 0f, -HALF), drop(x, 0f, HALF), drop(x, H, HALF), drop(x, H, -HALF), color)
    }

    // Back board, paper block and front board are drawn in depth order. For a convex layer
    // only its eye-facing end and side may be visible. A raised hinge has its own facets.
    fun block(x: Float, y: Float, z0: Float, z1: Float, cover: Boolean) {
        val xEnd = W - x
        val yEnd = H - y
        fun cut(back: Float, front: Float, tint: Color) {
            fun layer(
                normal: BindPoint,
                fromX: Float,
                fromY: Float,
                toX: Float,
                toY: Float,
                extent: Float,
            ) {
                if (!c.sees(normal, extent)) return
                val ndl = (normal dot keyLight).coerceIn(0f, 1f)
                val low = lerp(tint, shade, if (cover) .22f else .15f)
                val light = lerp(low, Color.White, .08f + ndl * .63f)
                quad(
                    c.project(fromX, fromY, back),
                    c.project(toX, toY, back),
                    c.project(toX, toY, front),
                    c.project(fromX, fromY, front),
                    light,
                )
            }
            layer(c.right, xEnd, y, xEnd, yEnd, xEnd - W / 2)
            layer(c.right * -1f, x, y, x, yEnd, W / 2 - x)
            layer(c.down, x, yEnd, xEnd, yEnd, yEnd - H / 2)
            layer(c.down * -1f, x, y, xEnd, y, H / 2 - y)
        }
        if (cover) cut(z0, z1, edge)
        else {
            val ivory = Color(0xffFFFAEC)
            cut(z0, z1, ivory)
            val n = (c.side / 11).toInt().coerceIn(12, 42)
            for (j in 1 until n) {
                val z = z0 + (z1 - z0) * j / n
                val depth = if (j % 4 == 0) .47f else .28f + .14f * sin(j * 9f)
                cut(
                    z,
                    z + (z1 - z0) / n * depth,
                    lerp(Color(0xff544433), ivory, .37f + abs(sin(j * 6.7f)) * .39f),
                )
            }
            // Occlusion from both boards darkens the first and last gatherings.
            for (i in 0..4) {
                val under = lerp(shade, ivory, .12f + .157f * i)
                cut(z0 + i * 2, z0 + i * 2 + 2, under)
                cut(z1 - i * 2 - 2, z1 - i * 2, under)
            }
        }
    }
    val seeingFront = c.front.z >= 0f
    val inset = if (seeingFront) -PAPER else PAPER
    if (seeingFront) block(0f, 0f, -HALF, -PAPER, true) else block(0f, 0f, PAPER, HALF, true)
    // Visible inside margin of the back board surrounding the inset page block.
    quad(
        c.project(0f, 0f, inset),
        c.project(W, 0f, inset),
        c.project(W, H, inset),
        c.project(0f, H, inset),
        shade,
    )
    // The rounded binding wraps around a cloth headband at both ends.
    if (abs(c.down.z) * CAMERA > H * .5f) {
        val end = if (c.down.z > 0f) H else 0f
        quad(
            c.project(0f, end, -HALF),
            c.project(11f, end, -HALF),
            c.project(11f, end, HALF),
            c.project(0f, end, HALF),
            edge,
        )
    }
    block(11f, 11f, -PAPER, PAPER, false)
    if (seeingFront) block(0f, 0f, PAPER, HALF, true) else block(0f, 0f, -HALF, -PAPER, true)

    // Half-cylinder at the bound edge. Use per-facet diffuse and specular lighting.
    val segments = 18
    fun rim(a: Float, y: Float) = c.project(-sin(a) * 22f, y, HALF * cos(a))
    for (i in segments - 1 downTo 0) {
        val a = i * PI.toFloat() / segments
        val b = (i + 1) * PI.toFloat() / segments
        val m = (a + b) * .5f
        val normal = c.right * (-sin(m) / 22f) + c.front * (cos(m) / HALF)
        val n = normal * (1f / sqrt(normal dot normal))
        val at = (W / 2 + 22f * sin(m)) * -(n dot c.right) + HALF * cos(m) * (n dot c.front)
        if (c.sees(n, at)) {
            val ndl = (n dot keyLight).coerceIn(0f, 1f)
            val gloss = (n dot halfVector).coerceIn(0f, 1f).pow(26)
            val light = lerp(lerp(shade, p, .37f + ndl * .81f), silver, gloss * .16f)
            quad(rim(a, 0f), rim(b, 0f), rim(b, H), rim(a, H), light)
        }
        // Close the top and bottom of the spine. No gaps at steep viewing angles.
        val end = if (c.down.z > 0f) H else 0f
        if (abs(c.down.z) * CAMERA > H * .5f)
            quad(
                rim(a, end),
                rim(b, end),
                c.project(0f, end, HALF * cos(b)),
                c.project(0f, end, HALF * cos(a)),
                edge,
            )
    }
    if (-c.right.z > .16f) {
        val alpha = ((-c.right.z - .16f) * 2f).coerceIn(0f, 1f)
        withTransform({ transform(c.spineFace()) }) {
            val foil = stock.foil
            val textTop = (H - spineTitle.size.height) * .5f - 20f
            clipRect(-46f, 0f, 46f, H) { drawImage(linen, Offset(-64f, 0f), alpha = alpha * .099f) }
            drawText(
                spineTitle,
                foil.copy(alpha = alpha),
                Offset(-spineTitle.size.width * .5f, textTop),
            )
            for (i in 0..1) {
                val y = if (i == 0) 41f else H - 91f
                for (d in 0..stock.scene % 3) {
                    drawLine(
                        foil,
                        Offset(-41f, y + d * 6f),
                        Offset(41f, y + d * 6f),
                        if (d == 0) 3f else 1.3f,
                        alpha = alpha * .73f,
                    )
                }
            }
            if (imprint.number != null) {
                drawText(imprint.number, foil.copy(alpha = alpha), Offset(-43f, H - 58f))
            } else {
                pressMark(stock.scene, Offset(0f, H - 46f), foil, alpha)
            }
            if (textTop > 175f) {
                imprint.small?.let {
                    withTransform({
                        translate(0f, H - 162f)
                        rotate(-90f, Offset.Zero)
                        scale(.72f, .72f, Offset.Zero)
                    }) {
                        drawText(it, foil.copy(alpha = alpha), Offset(-56f, -13f))
                    }
                }
            }
        }
    }
    if (c.sees(c.front * -1f, HALF)) {
        withTransform({ transform(c.backFace()) }) {
            drawRect(p, size = Size(W, H))
            drawImage(linen, alpha = .175f)
            drawRect(
                stock.foil,
                Offset(47f, 47f),
                Size(W - 108f, H - 94f),
                alpha = .42f,
                style = Stroke(1.7f),
            )
            drawText(imprint.shortTitle, stock.foil, Offset(80f, 281f))
            imprint.author?.let { drawText(it, stock.foil, Offset(111f, 352f)) }
            imprint.number?.let { drawText(it, stock.foil, Offset(W / 2f - 43f, 653f)) }
                ?: pressMark(stock.scene, Offset(W / 2f, 668f), stock.foil, 1f)
            drawLine(stock.foil, Offset(276f, 623f), Offset(332f, 623f), 1.8f)
            drawLine(shade, Offset(W - 28, 0f), Offset(W - 28, H), 3f)
        }
    }
    if (c.sees(c.front, HALF))
        withTransform({ transform(c.face(HALF)) }) {
            volumeFace(c, stock, title, spineTitle, favorite, imprint, image)
        }
}

private fun DrawScope.volumeFace(
    c: VolumeCamera,
    stock: VolumeStock,
    title: TextLayoutResult,
    vertical: TextLayoutResult,
    favorite: Boolean,
    imprint: Imprint,
    image: ImageBitmap?,
) {
    val stockColor = stock.paper
    val dye = stock.dye
    val shade = lerp(ink, dye, .53f)
    val shine = (c.front dot halfVector).coerceIn(0f, 1f).pow(27)
    val diffuse = (c.front dot keyLight).coerceIn(0f, 1f)
    val cloth = lerp(stockColor, Color.White, .29f * diffuse)
    val chroma = stock.phase
    val board = Size(W, H)
    val faceMask =
        Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, 0f, W, H, 8f, 8f)) }
    val night = stock.night
    val sideTitle =
        (stock.scene == 2 || stock.scene == 4 || stock.scene == 6) &&
            title.lineCount <= 2 &&
            !vertical.hasVisualOverflow
    // Draw all cover elements in the same local plane. Moving the book cannot slip its type.
    clipPath(faceMask) {
        if (image != null) {
            // Preserve the whole imported jacket, even for very narrow paperback editions.
            // The uncovered margins reveal the buckram boards under the print.
            drawRect(stock.binding, size = board)
            val scale = min(W / image.width, H / image.height)
            val width = (image.width * scale).roundToInt().coerceAtLeast(1)
            val height = (image.height * scale).roundToInt().coerceAtLeast(1)
            drawImage(
                image,
                dstOffset = IntOffset((W.toInt() - width) / 2, (H.toInt() - height) / 2),
                dstSize = IntSize(width, height),
                filterQuality = FilterQuality.Medium,
            )
            drawImage(linen, alpha = .046f)
        } else {
            drawRect(
                Brush.linearGradient(
                    listOf(lerp(cloth, silver, .7f), cloth, lerp(cloth, dye, .31f)),
                    Offset(0f, 0f),
                    Offset(.34f * W, H),
                ),
                size = board,
            )
            val centre = Offset((.53f + .102f * sin(chroma)) * W, H * (.67f + .019f * cos(chroma)))
            val radius =
                when (stock.scene) {
                    1,
                    3 -> 105f
                    2 -> 161f
                    4 -> 94f
                    else -> 127f
                }
            val offset = Offset(.31f + .15f * sin(chroma), .38f) * radius
            fun world(at: Offset, r: Float, shadow: Color) {
                drawCircle(
                    Brush.radialGradient(listOf(Color.White, Color.Transparent), at, r * 2.18f),
                    r * 2.18f,
                    at,
                    alpha = .79f,
                )
                drawCircle(
                    Brush.radialGradient(
                        listOf(Color.White, lerp(Color.White, cloth, .64f), shadow),
                        at - offset * (r / radius),
                        1.74f * r,
                    ),
                    r,
                    at,
                )
                drawCircle(silver, r, at, style = Stroke(3f))
            }
            fun glint(at: Offset, r: Float) {
                val star = Path()
                for (i in 0..7) {
                    val a = i * .7853982f
                    val v = Offset(cos(a) * .74f, sin(a)) * (if (i % 2 == 0) r else r * .17f)
                    if (i == 0) star.moveTo(at.x + v.x, at.y + v.y)
                    else star.lineTo(at.x + v.x, at.y + v.y)
                }
                star.close()
                drawPath(star, Color.White)
            }
            if (night) {
                drawRect(
                    Brush.linearGradient(
                        listOf(Color(0xff0C1B34), lerp(ink, dye, .6f), Color(0xff172136)),
                        Offset(31f, 0f),
                        Offset(W, H),
                    ),
                    size = board,
                )
                for (i in 0 until 80) {
                    val at = Offset(51f + (i * 71) % 564, (i * i * 57f + i * 13f) % H)
                    if (i % 13 == 0) glint(at, 10f)
                    else drawCircle(silver, .9f + (i % 3), at, alpha = .25f + (i % 7) * .091f)
                }
            }
            if (stock.scene == 0 || stock.scene == 1) world(centre, radius, lerp(dye, cloth, .29f))
            val moondust =
                Path().apply { addOval(androidx.compose.ui.geometry.Rect(centre, radius)) }
            when (stock.scene) {
                0 -> {
                    clipPath(moondust) {
                        for (j in 0..19) {
                            val y = centre.y - radius + j * 15f
                            drawLine(
                                dye,
                                Offset(centre.x - radius, y),
                                Offset(centre.x + radius, y - 55f),
                                if (j % 4 == 1) 9f else 3f,
                                alpha = .15f,
                            )
                        }
                    }
                    val rotation = -21f
                    rotate(rotation, centre) {
                        for (j in 0..2) {
                            val rx = 184f + 15f * j
                            val ry = 42f + j * 9f
                            // Far arc disappears behind the illustrated world.
                            val base = centre - Offset(rx, ry)
                            val dims = Size(2 * rx, 2 * ry)
                            drawArc(
                                if (j == 1) silver else dye,
                                -46f,
                                272f,
                                false,
                                base,
                                dims,
                                if (j == 1) .96f else .54f,
                                style = Stroke(if (j == 1) 5f else 2f),
                            )
                        }
                        val body = centre + Offset(159f, -29f)
                        world(body, 17f, dye)
                    }
                }
                1 -> {
                    // Crescent and a meteor stream reflected in the water.
                    drawCircle(
                        Brush.radialGradient(
                            listOf(lerp(cloth, dye, .24f), cloth),
                            centre,
                            radius * 1.75f,
                        ),
                        radius * .96f,
                        centre + Offset(27f, -34f),
                    )
                    for (i in 0..4) {
                        val a = Offset(82f + i * 89f, 465f + 61f * sin(chroma + i * 1.61f))
                        val z = a + Offset(220f, -125f)
                        drawLine(
                            Brush.linearGradient(listOf(silver, Color.Transparent), a, z),
                            a,
                            z,
                            3.5f,
                        )
                        glint(a, if (i == 3) 24f else 13f)
                    }
                }
                2 -> {
                    // Eclipse. A grazing light just breaks through to the side of the title.
                    val pole = Offset(55f, 531f)
                    val r = 343f
                    val sunrise = Color(0xffFFB567)
                    drawCircle(
                        Brush.radialGradient(
                            listOf(Color.White, sunrise, Color.Transparent),
                            pole,
                            r * 1.51f,
                        ),
                        r * 1.51f,
                        pole,
                    )
                    drawCircle(
                        Brush.radialGradient(
                            listOf(Color(0xff091026), Color(0xff182135), Color(0xff452d45)),
                            pole,
                            r * 1.04f,
                        ),
                        r,
                        pole,
                    )
                    drawCircle(Color(0xffFFEBC8), r, pole, style = Stroke(6f))
                    drawCircle(sunrise, r * 1.13f, pole, alpha = .66f, style = Stroke(1.5f))
                    glint(pole + Offset(243f, -243f), 81f)
                }
                3 -> {
                    // An engraving of twin suns above the sail of a small crossing boat.
                    withTransform({ translate(0f, 38f) }) {
                        val horizon = Offset(315f, 595f)
                        drawCircle(Color(0xffb95430), 103f, Offset(210f, 470f), alpha = .74f)
                        drawCircle(Color(0xffefc790), 43f, Offset(322f, 392f))
                        for (i in 0..36) {
                            val y = 507f + i * 3.2f
                            drawLine(cloth, Offset(70f, y), Offset(343f, y), .7f + i * .052f)
                        }
                        drawLine(shade, horizon, horizon - Offset(0f, 169f), 3.4f)
                        drawPath(
                            Path().apply {
                                moveTo(311f, 445f)
                                quadraticTo(289f, 522f, 197f, 563f)
                                quadraticTo(252f, 571f, 311f, 559f)
                                close()
                            },
                            Color(0xfff6f2d5),
                        )
                        drawPath(
                            Path().apply {
                                moveTo(320f, 466f)
                                quadraticTo(388f, 511f, 403f, 554f)
                                lineTo(320f, 566f)
                                close()
                            },
                            shade,
                        )
                        drawPath(
                            Path().apply {
                                moveTo(169f, 571f)
                                quadraticTo(275f, 603f, 443f, 569f)
                                lineTo(404f, 602f)
                                lineTo(223f, 608f)
                                close()
                            },
                            shade,
                        )
                    }
                }
                4 -> {
                    // Pale paper, distant mountains and an ink wash in the lower margin.
                    drawRect(
                        Brush.verticalGradient(listOf(Color(0xfff8f4eb), Color(0xffe0e9e5)), 0f, H),
                        size = board,
                    )
                    drawCircle(Color(0xffbd5346), 52f, Offset(203f, 344f))
                    for (k in 0..4) {
                        val ridge =
                            Path().apply {
                                moveTo(0f, H)
                                for (i in 0..120) {
                                    val a = i * .041f + k * 3f + chroma
                                    val y =
                                        451f +
                                            k * 76f +
                                            86f * cos(a) +
                                            29f * cos(a * 2.7f) +
                                            11f * sin(a * 5.11f) +
                                            5f * sin(i * 28f)
                                    lineTo(i * W / 120f, y)
                                }
                                lineTo(W, H)
                                close()
                            }
                        drawPath(
                            ridge,
                            Brush.verticalGradient(
                                listOf(
                                    lerp(ink, Color(0xffabc8c0), .58f - .12f * k),
                                    Color(0xffedf4f0),
                                ),
                                390f + k * 71f,
                                567f + k * 72f,
                            ),
                            alpha = .54f + k * .108f,
                        )
                    }
                    for (i in 0..5) {
                        val p = Offset(83f + i * 34f, 260f - 37f * sin(i * 1.1f))
                        val len = 14f + 7f * cos(i.toFloat())
                        drawLine(ink, p - Offset(len, len * .7f), p, 3f)
                        drawLine(ink, p, p + Offset(len, -len * .44f), 2.4f)
                    }
                }
                5 -> {
                    val planet = Offset(510f, 861f)
                    val radius = 423f
                    drawCircle(
                        Brush.radialGradient(
                            listOf(Color(0xff9fe4ff), dye, ink),
                            planet - Offset(203f, 274f),
                            587f,
                        ),
                        radius,
                        planet,
                    )
                    // Copperplate meridians on the limb of the blue atlas.
                    clipPath(
                        Path().apply { addOval(androidx.compose.ui.geometry.Rect(planet, radius)) }
                    ) {
                        rotate(27f, planet) {
                            for (i in 1..8) {
                                val r = radius * sin(i * .185f)
                                drawOval(
                                    silver,
                                    planet - Offset(r, radius),
                                    Size(r * 2f, radius * 2f),
                                    alpha = .25f,
                                    style = Stroke(1.6f),
                                )
                                drawOval(
                                    silver,
                                    planet - Offset(radius, r),
                                    Size(radius * 2f, r * 2f),
                                    alpha = .27f,
                                    style = Stroke(1.4f),
                                )
                            }
                        }
                    }
                    drawCircle(Color.White, radius, planet, style = Stroke(4f))
                    for (i in 0..3) drawCircle(
                        silver,
                        radius + 25f + i * 14f,
                        planet,
                        alpha = .51f,
                        style = Stroke(1.5f),
                    )
                    for (i in 1..23) {
                        val a = PI.toFloat() + i * .063f
                        val q = planet + Offset(cos(a), sin(a)) * (489f + 19f * sin(i * 9f))
                        drawCircle(silver, 4f + 3f * sin(i * 1.31f), q)
                    }
                    world(Offset(156f, 391f), 45f, shade)
                    glint(Offset(357f, 468f), 36f)
                }
                6 -> {
                    // A folded fan of ginkgo leaves pressed into cream cloth.
                    drawRect(
                        Brush.linearGradient(
                            listOf(Color(0xfff6e8cd), Color(0xfff9f4e7), stockColor),
                            Offset(0f, 0f),
                            Offset(W, H),
                        ),
                        size = board,
                    )
                    for (i in 0..6) {
                        val t = i * 1.84f
                        val branch = Offset(158f + sin(t) * 101f, 157f + i * 105f)
                        drawLine(dye, Offset(20f, 850f), branch, 3.1f, alpha = .55f)
                        rotate(sin(t) * 76f, branch) {
                            val r = 124f + sin(t * 3f) * 66f
                            val leaf = Path()
                            leaf.moveTo(branch.x, branch.y)
                            for (j in -36..36) {
                                val a = j * .035f
                                val k = r * (1f - .04f * abs(sin(a * 17f)) - .11f * cos(a * 3f))
                                leaf.lineTo(branch.x + k * sin(a), branch.y - k * cos(a))
                            }
                            leaf.close()
                            drawPath(
                                leaf,
                                lerp(dye, Color(0xffdda135), .38f + .35f * sin(t)),
                                alpha = .62f,
                            )
                            for (j in -14..14) {
                                val a = j * .082f
                                drawLine(
                                    silver,
                                    branch,
                                    branch + Offset(sin(a), -cos(a)) * (.84f * r),
                                    1.4f,
                                    alpha = .47f,
                                )
                            }
                        }
                    }
                }
                7 -> {
                    val pole = Offset(322f, 265f)
                    for (i in 1..7) {
                        drawCircle(
                            if (i == 4) Color(0xffebd2af) else silver,
                            i * 39f,
                            pole,
                            alpha = .55f,
                            style = Stroke(if (i == 4) 3f else 1.2f),
                        )
                        val a = chroma + i * 2.1f
                        val v = Offset(cos(a), sin(a))
                        if (i <= 5) world(pole + v * (i * 39f), 6f + 3f * i, dye)
                    }
                    drawCircle(Color(0xffF9C680), 31f, pole)
                    glint(pole, 65f)
                    for (i in 0 until 60) {
                        val a = i * PI.toFloat() / 30
                        val d = Offset(sin(a), cos(a))
                        drawLine(
                            silver,
                            pole + d * 217f,
                            pole + d * (if (i % 5 == 0) 234f else 225f),
                            1.7f,
                            alpha = .78f,
                        )
                    }
                }
            }
            if (stock.scene == 0 || stock.scene == 1 || stock.scene == 3) {
                // Build a complete, deterministic illustration from the work identity.
                val sea = stock.scene == 1 || stock.scene == 3
                for (i in 0..4) {
                    val horizon = Path()
                    horizon.moveTo(0f, H)
                    for (x in 0..64) {
                        val t = x / 64f
                        val a = chroma + i * 1.8f + t * 7.7f
                        val elevation =
                            if (sea) .021f * sin(a * .88f) + .004f * cos(a * 3f)
                            else
                                cos(a) * .036f +
                                    sin(1.65f * a) * .03f +
                                    sin(4f * a) * .008f +
                                    cos(9.21f * a) * .006f
                        horizon.lineTo(t * W, H * (.774f + i * .046f + elevation))
                    }
                    horizon.lineTo(W, H)
                    horizon.close()
                    drawPath(horizon, lerp(cloth, dye, .23f + i * .14f))
                    drawPath(horizon, silver, alpha = .62f, style = Stroke(1.45f))
                }
                if (sea)
                    for (i in 0..24) {
                        val x = centre.x + 33f * sin(chroma + i * 2.25f)
                        val y = H * (.798f + .0076f * i)
                        drawLine(
                            silver,
                            Offset(x - 17f, y),
                            Offset(x + 12f + 24f * sin(i * .24f), y),
                            3f,
                            alpha = .66f,
                        )
                    }
                for (i in 0..27) {
                    val p = Offset(58f + (i * 101 % 520), H * (.46f + .28f * ((i * 17) % 29) / 29f))
                    drawCircle(if (i % 3 == 0) dye else silver, 1.9f + i % 3, p, alpha = .8f)
                }
                if (stock.scene == 0) {
                    val apex = Offset(.53f * W, 69f)
                    drawLine(
                        dye,
                        apex - Offset(46f, 0f),
                        apex + Offset(46f, 0f),
                        2f,
                        StrokeCap.Round,
                        alpha = .4f,
                    )
                    drawCircle(dye, 11f, apex)
                    drawCircle(silver, 5f, apex)
                }
            }
            val letters = if (night) silver else shade
            val text = if (sideTitle) vertical else title
            val textOrigin =
                when {
                    sideTitle -> Offset(456f - text.size.width * .5f, 98f)
                    stock.scene == 5 ->
                        Offset(322f - title.size.width * .5f, 171f - title.size.height * .5f)
                    stock.scene == 7 ->
                        Offset(
                            .53f * W - title.size.width * .5f,
                            min(654f - title.size.height * .5f, 719f - title.size.height),
                        )
                    else ->
                        Offset(
                            .53f * W - title.size.width * .5f,
                            H * .266f - title.size.height * .5f,
                        )
                }
            if (sideTitle) {
                val p = Offset(textOrigin.x + text.size.width + 21f, textOrigin.y + 7f)
                drawLine(letters, p, p + Offset(0f, 68f), 2.5f, alpha = .66f)
                drawCircle(letters, 5f, p + Offset(0f, 86f))
            }
            drawText(
                text,
                if (night) ink else Color.White.copy(.91f),
                textOrigin + Offset(1.5f, 2.5f),
            )
            drawText(text, letters, textOrigin)

            imprint.author?.let {
                if (sideTitle) {
                    imprint.side?.let { author -> drawText(author, letters, Offset(371f, 124f)) }
                } else {
                    drawText(it, letters, Offset(129f, textOrigin.y + text.size.height + 19f))
                }
            }
            drawImage(
                linen,
                alpha =
                    when (stock.scene) {
                        2,
                        7 -> .124f
                        3,
                        4 -> .23f
                        6 -> .19f
                        else -> .16f
                    },
            )
        }

        // A broad reflection grazes the fore edge as a volume leaves the centre.
        // Shade inside the jacket's projected plane so it never slides onto the title.
        val incidence = abs(c.right.z).coerceAtMost(1f)
        val left = c.right.z > 0f
        val reach = W * (.09f + .22f * incidence)
        val rim = if (left) W else 0f
        val inner = if (left) W - reach else reach
        drawRect(
            Brush.linearGradient(
                0f to Color.Transparent, .77f to shade.copy(.76f), .94f to shade, 1f to silver,
                start = Offset(inner, 0f), end = Offset(rim, 0f),
            ),
            size = board, alpha = incidence * incidence * .26f,
        )
        // Fold, groove and shallow shoulders in the case. Grazing light travels across the foil.
        drawRect(
            Brush.horizontalGradient(
                0f to shade.copy(.50f),
                .18f to silver.copy(.26f),
                .41f to dye.copy(.04f),
                .59f to shade.copy(.38f),
                .69f to Color.White.copy(.41f),
                1f to Color.Transparent,
                startX = 0f,
                endX = 61f,
            ),
            size = Size(61f, H),
        )
        if (favorite) {
            val left = if (sideTitle) 92f else W - 82f
            val tab =
                Path().apply {
                    moveTo(left, 0f)
                    lineTo(left + 42f, 0f)
                    lineTo(left + 42f, 116f)
                    lineTo(left + 21f, 99f)
                    lineTo(left, 116f)
                    close()
                }
            drawPath(tab, if (night) Color(0xffC78654) else shade)
            drawLine(silver, Offset(left + 6f, 0f), Offset(left + 6f, 99f), 2f)
        }
        drawRect(ink, size = board, alpha = (1f - diffuse) * .105f)
        val line = W * (.4f + 1.3f * c.front.x)
        drawRect(
            Brush.linearGradient(
                listOf(
                    Color.Transparent,
                    Color.White.copy(.32f),
                    silver.copy(.81f),
                    Color.Transparent,
                ),
                Offset(line - 132f, 123f),
                Offset(line + 81f, 193f),
            ),
            size = board,
            alpha = shine * .28f + c.raised * .055f,
        )
        drawRoundRect(
            silver,
            Offset(3f, 3f),
            Size(W - 6f, H - 6f),
            CornerRadius(6f),
            alpha = .33f,
            style = Stroke(2.2f),
        )
    }
}
