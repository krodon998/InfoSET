package me.rerere.rikkahub.ui.pages.software.visual

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.random.Random

/*
 * Materials. Glass marks a tool you can see through; it never holds content (Atlas §10.2).
 * Paper carries what you read. Halftone marks archives and data points. Metal only frames
 * instruments. One primary material per page; a second one stays under 1/5 of its area.
 */

private var grainCache: ImageBitmap? = null

/** 192 px tile of film grain, built once from deterministic points (no shader, no asset). */
fun grainTile(): ImageBitmap {
    grainCache?.let { return it }
    val size = 192
    val bitmap = ImageBitmap(size, size)
    val canvas = Canvas(bitmap)
    val rnd = Random(0x1F5E7)
    val paint = Paint().apply {
        strokeCap = StrokeCap.Square
        strokeWidth = 1f
    }
    for (pass in 0 until 3) {
        val points = List(2600) { Offset(rnd.nextInt(size) + .5f, rnd.nextInt(size) + .5f) }
        paint.color = if (pass == 2) Color.White.copy(alpha = .55f) else Color.Black.copy(alpha = .38f + pass * .2f)
        canvas.drawPoints(PointMode.Points, points, paint)
    }
    grainCache = bitmap
    return bitmap
}

fun grainBrush(): Brush = ShaderBrush(ImageShader(grainTile(), TileMode.Repeated, TileMode.Repeated))

/** Paper tooth that only becomes visible up close. Day multiplies, night screens. */
fun Modifier.paperGrain(alpha: Float = .05f, night: Boolean = false): Modifier = drawWithContent {
    drawContent()
    drawRect(grainBrush(), alpha = alpha, blendMode = if (night) BlendMode.Screen else BlendMode.Multiply)
}

/**
 * Light glass: high transparency, made by its edges. Top 1px highlight, bottom dark edge and a 1px
 * chromatic rim (warm top-left, cool bottom-right). Values are R1 `.glass` (§16.4), not blurred.
 */
fun Modifier.hairlineGlass(
    shape: Shape = RoundedCornerShape(28.dp),
    palette: InfosetPalette,
    tint: Float = if (palette.night) .10f else .55f,
    elevation: Dp = 10.dp,
): Modifier = this
    .shadow(
        elevation,
        shape,
        ambientColor = Color(0xFF12225A).copy(alpha = .22f),
        spotColor = Color(0xFF12225A).copy(alpha = .30f)
    )
    .background(
        Brush.verticalGradient(
            listOf(
                (if (palette.night) Color(0xFF16203A) else Color.White).copy(alpha = tint + .08f),
                (if (palette.night) Color(0xFF0B1124) else Color(0xFFF2F5FC)).copy(alpha = tint),
            )
        ),
        shape,
    )
    .border(
        .75.dp,
        Brush.linearGradient(
            0f to Color(0xFFFF9C7A).copy(alpha = .45f),
            .14f to Color.White.copy(alpha = if (palette.night) .30f else .9f),
            .55f to palette.line,
            .86f to palette.line2.copy(alpha = .35f),
            1f to Color(0xFF6F8BFF).copy(alpha = .55f),
        ),
        shape,
    )
    .drawWithCache {
        val silhouette = shape.createOutline(size, layoutDirection, this)
        val reflection = Brush.linearGradient(
            0f to Color(0xFFFFB98F),
            .11f to Color.White,
            .26f to Color(0xFF83DEFF),
            .39f to Color.Transparent,
            .64f to Color.Transparent,
            .76f to Color(0xFF9C9AFF),
            .90f to Color.White,
            1f to Color(0xFF80ADFF),
        )
        val glint = Stroke(2.3.dp.toPx())
        val hair = Stroke(.64.dp.toPx())
        onDrawWithContent {
            drawContent()
            // Clip to the real outline, including elliptical and non-circular surfaces.
            drawOutline(silhouette, reflection, alpha = if (palette.night) .38f else .46f, style = glint)
            drawOutline(silhouette, reflection, alpha = .81f, style = hair)
        }
    }

/** Opposed reflections sit just inside the rim, never over the caret or type. */
internal fun DrawScope.lensHighlights(at: Float, intensity: Float) {
    val width = minOf(58.dp.toPx(), size.width * .48f)
    val height = minOf(2.6.dp.toPx(), size.height * .06f)
    if (width <= 0f || height <= 0f) return
    val x = at.coerceIn(size.width * .28f, size.width * .72f)
    val inset = 1.35.dp.toPx()
    val alpha = intensity.coerceIn(0f, 1f)
    drawOval(Color.White, Offset(x - width * .5f, inset), Size(width, height), alpha)
    drawOval(
        Color.White,
        Offset(size.width - x - width * .39f, size.height - height - inset),
        Size(width * .78f, height),
        alpha * .82f,
    )
}

/** Thick sheet: must hide the text behind it. Opaque, with a hairline rim and a long soft shadow. */
fun Modifier.thickSheet(shape: Shape, palette: InfosetPalette, elevation: Dp = 18.dp): Modifier = this
    .shadow(
        elevation,
        shape,
        ambientColor = Color(0xFF12225A).copy(alpha = .18f),
        spotColor = Color(0xFF12225A).copy(alpha = .26f)
    )
    .background(palette.sheet, shape)
    .border(.75.dp, palette.line, shape)

/** Surveying corner marks: "this is an observation window". */
fun DrawScope.surveyCorners(rect: Rect, color: Color, arm: Float = 9.dp.toPx(), stroke: Float = .75.dp.toPx()) {
    val l = rect.left
    val t = rect.top
    val r = rect.right
    val b = rect.bottom
    for ((x, y, sx, sy) in listOf(
        Quad(l, t, 1f, 1f),
        Quad(r, t, -1f, 1f),
        Quad(l, b, 1f, -1f),
        Quad(r, b, -1f, -1f),
    )) {
        drawLine(color, Offset(x, y), Offset(x + sx * arm, y), stroke)
        drawLine(color, Offset(x, y), Offset(x, y + sy * arm), stroke)
    }
}

private data class Quad(val a: Float, val b: Float, val c: Float, val d: Float)

/** Halftone field: 7 dp grid, dot radius scaled by [density] (0..1) evaluated per cell. */
inline fun DrawScope.halftone(
    area: Rect,
    color: Color,
    step: Float = 7.dp.toPx(),
    maxRadius: Float = 1.05.dp.toPx(),
    density: (u: Float, v: Float) -> Float,
) {
    var y = area.top + step / 2
    var row = 0
    while (y < area.bottom) {
        var x = area.left + step / 2 + if (row % 2 == 1) step / 2 else 0f
        while (x < area.right) {
            val d = density((x - area.left) / area.width, (y - area.top) / area.height)
            if (d > .04f) drawCircle(color, maxRadius * d, Offset(x, y))
            x += step
        }
        y += step
        row++
    }
}

/** Metal rule: a brushed hairline, bright in the middle. Section number of a page. */
fun DrawScope.metalRule(from: Offset, to: Offset, palette: InfosetPalette, stroke: Float = 1.dp.toPx()) {
    drawLine(
        Brush.linearGradient(
            0f to palette.steel.copy(alpha = 0f),
            .3f to palette.silver,
            .5f to Color.White.copy(alpha = if (palette.night) .6f else .95f),
            .7f to palette.steel,
            1f to palette.steel.copy(alpha = 0f),
            start = from,
            end = to,
        ),
        from,
        to,
        stroke,
    )
}

/** A 2 dp cobalt focus ring with 2 dp offset (R2 a11y check). */
@Composable
fun Modifier.focusRing(focused: Boolean, shape: Shape = RoundedCornerShape(12.dp)): Modifier {
    val palette = Infoset.palette
    return if (!focused) {
        this
    } else {
        this.drawWithContent {
            drawContent()
            val o = 2.dp.toPx()
            val outline = shape.createOutline(Size(size.width + o * 2, size.height + o * 2), layoutDirection, this)
            drawContext.transform.translate(-o, -o)
            drawOutline(outline, palette.accent, style = Stroke(2.dp.toPx()))
            drawContext.transform.translate(o, o)
        }
    }
}

/** Gentle printed vignette at the page edges; archive surfaces only. */
fun Modifier.printVignette(color: Color): Modifier = composed {
    drawBehind {
        drawRect(
            Brush.radialGradient(
                listOf(Color.Transparent, color),
                center = Offset(size.width / 2, size.height * .42f),
                radius = size.maxDimension * .78f,
            )
        )
    }
}
