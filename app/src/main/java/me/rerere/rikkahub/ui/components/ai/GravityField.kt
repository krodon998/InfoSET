package me.rerere.rikkahub.ui.components.ai

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import kotlin.math.*

internal const val GRAVITY_SHADER =
    """
    uniform shader source;
    uniform float2 pole;
    uniform float radius;
    uniform float weight;
    uniform float2 viewport;
    half4 main(float2 p) {
        float2 d = (p - pole) / radius;
        float q = dot(d, d);
        float bend = weight * exp(-0.35 * q) * (1.0 - smoothstep(6.0, 12.0, q));
        float2 shift = float2(0.68 * d.x - 0.10 * d.y, 0.50 * d.y + 0.10 * d.x - 0.33);
        float2 margin = min(p, viewport - p);
        float edge = smoothstep(0.0, radius * 0.85, min(margin.x, margin.y));
        return source.eval(p + radius * bend * shift * edge);
    }
"""

internal data class GravityWell(
    val at: Offset,
    val radius: Float,
    val weight: Float,
    val viewport: Size,
)

/** The wallpaper and the list use the same field. Neither the title nor editor is inside it. */
internal class GravityField {
    var well by mutableStateOf<GravityWell?>(null)
}

@Composable
internal fun Modifier.gravity(field: GravityField): Modifier {
    val enabled by remember(field) { derivedStateOf { field.well != null } }
    if (!enabled) return this
    val filter = remember { gravityFilter() } ?: return this
    return graphicsLayer { renderEffect = field.well?.let(filter) }
}

/** Before API 33 replay a single recording through disjoint bands, never remeasure the list. */
internal fun DrawScope.refract(layer: GraphicsLayer, well: GravityWell) {
    val (at, r, weight) = well
    val outer = 3.48f * r
    val mask = Path().apply { addOval(Rect(at, outer)) }
    clipPath(mask, ClipOp.Difference) { drawLayer(layer) }
    for (i in 0 until 28) {
        val start = i / 28f
        val q = (i + .5f) / 28f * 3.48f
        val f = weight * exp(-.35f * q * q)
        mask.reset()
        mask.fillType = PathFillType.EvenOdd
        mask.addOval(Rect(at, outer * (i + 1) / 28f))
        if (i > 0) mask.addOval(Rect(at, outer * start))
        clipPath(mask) {
            withTransform({
                translate(0f, .33f * r * f)
                scale(1f / (1f + .68f * f), 1f / (1f + .5f * f), at)
                rotate(-5.72f * f, at)
            }) {
                drawLayer(layer)
            }
        }
    }
}

@Composable
internal fun Modifier.gravityPage(field: GravityField, page: GraphicsLayer?): Modifier {
    if (page == null) return this
    val filter = remember { gravityFilter() }
    val coated =
        if (filter == null) this else graphicsLayer { renderEffect = field.well?.let(filter) }
    return coated.drawWithContent {
        if (size.minDimension <= 0f) return@drawWithContent
        page.record { this@drawWithContent.drawContent() }
        val well = field.well
        if (filter == null && well != null) refract(page, well) else drawLayer(page)
    }
}
