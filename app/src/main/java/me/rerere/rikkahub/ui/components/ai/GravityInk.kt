package me.rerere.rikkahub.ui.components.ai

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.layout.*
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import kotlin.math.*
import me.rerere.rikkahub.ui.pages.software.visual.*

internal class InkSource(val seed: Int) {
    var layout: TextLayoutResult? = null
    var coordinates: LayoutCoordinates? = null
}

internal class InkRegistry(val ids: Set<String>) {
    val visible = mutableSetOf<InkSource>()
}

internal val LocalInkRegistry = compositionLocalOf<InkRegistry?> { null }

@Composable
internal fun rememberInkSource(id: String?, native: Boolean = true): InkSource? {
    if (id == null) return null
    val source = remember(id, native) { InkSource(id.hashCode() and 0xffff) }
    val registry = LocalInkRegistry.current
    val active = registry != null && id in registry.ids
    if (active) {
        DisposableEffect(registry, source) {
            registry.visible.add(source)
            onDispose {
                registry.visible.remove(source)
                source.coordinates = null
            }
        }
    }
    return source
}

@Composable
internal fun Modifier.inkBounds(source: InkSource?): Modifier =
    if (source != null && LocalInkRegistry.current != null)
        onGloballyPositioned { source.coordinates = it }
    else this

private fun InkSource.glyph(seed: Int, top: Offset, visible: Rect): Rect? {
    val text = layout ?: return null
    val value = text.layoutInput.text
    if (value.isEmpty() || text.lineCount == 0) return null
    // Picking from the whole message misses almost every glyph when only the tail is on screen.
    val first = text.getLineForVerticalPosition(visible.top - top.y)
    val last = text.getLineForVerticalPosition(visible.bottom - top.y)
    val begin = text.getLineStart(first)
    val count = text.getLineEnd(last, visibleEnd = true) - begin
    if (count <= 0) return null
    repeat(min(12, count)) {
        val i = begin + (seed + it) % count
        val c = value[i]
        if (!c.isWhitespace() && !c.isSurrogate()) {
            val box = text.getBoundingBox(i).translate(top)
            if (!box.isEmpty && box.left >= visible.left && box.right <= visible.right &&
                box.top >= visible.top && box.bottom <= visible.bottom) return box
        }
    }
    return null
}

/** Neutral ink strokes for Markdown, media and frames without a visible source.
 * Never borrow text from an unselected bubble or an off-screen message. */
private fun DrawScope.inkMark(point: Offset, scale: Float, roll: Int, opacity: Float, ink: Color) {
    val r = density * 5.2f * scale
    if (r < .5f || opacity <= 0f) return
    val width = max(.8f, r * .18f)
    fun stroke(x: Float, y: Float, endX: Float, endY: Float) =
        drawLine(ink, point + Offset(x, y) * r, point + Offset(endX, endY) * r,
            strokeWidth = width, cap = StrokeCap.Round, alpha = opacity)
    stroke(-.83f, -.44f, .83f, -.5f)
    stroke(-.12f, -.94f, .09f, -.67f)
    if (roll % 2 == 0) {
        stroke(-.46f, -.23f, .72f, .86f)
        stroke(.48f, -.27f, -.75f, .85f)
    } else {
        stroke(-.57f, .06f, .54f, .01f)
        stroke(-.68f, .73f, .68f, .68f)
    }
}

/**
 * Reuse the actual layout and clip one visible glyph. No offscreen text is drawn. Rich text emits
 * ink, never a copy of the underlying Markdown or hidden tool arguments.
 */
internal fun DrawScope.inkStreams(
    registry: InkRegistry,
    origin: Offset,
    bounds: Rect,
    at: Offset,
    radius: Float,
    flow: Float,
    mass: Float,
    strength: Float,
    ink: Color,
) {
    if (strength < .01f) return
    var emitted = 0
    for (source in registry.visible) {
        val coords = source.coordinates?.takeIf { it.isAttached } ?: continue
        val top = coords.positionInRoot() - origin
        val visible =
            Rect(top, Size(coords.size.width.toFloat(), coords.size.height.toFloat()))
                .intersect(bounds)
        if (
            visible.isEmpty ||
                (visible.center - at).getDistance() < radius * .55f && visible.height < radius
        )
            continue
        if (++emitted > 16) break
        val seed = source.seed + emitted * 137
        val left = visible.center.x < at.x
        val direction = if (left) -1f else 1f
        val startX = visible.left + visible.width * (if (left) .76f else .24f)
        val from = Offset(startX, visible.center.y)
        val delta = from - at
        val tangent = Offset(-delta.y, delta.x) * .48f
        fun position(p: Float, start: Offset): Offset {
            val t = p * (.26f + .74f * p)
            return at +
                (start - at) * (1f - t) +
                tangent * (sin(t * PI.toFloat()) * (.65f + .35f * t)) +
                Offset(direction, -.21f * direction) * radius * .48f * sin(t * TAU)
        }
        for (j in 0..3) {
            val beat = flow * (.68f + (seed % 7) * .02f) + (seed % 71) * .014f + j * .25f
            val p = beat - floor(beat)
            val roll = seed + floor(beat).toInt() * 29 + j * 11
            val box = source.glyph(roll, top, visible)
            val start =
                box?.center
                    ?: Offset(
                        visible.left + visible.width * ((roll % 19) + 1) / 20f,
                        visible.center.y,
                    )
            val pos = position(p, start)
            val fade = strength * window(p, .015f, .21f) * (1f - window(p, .82f, 1f))
            val s = (1f - window(p, .27f, .78f)) * (.97f - .28f * p)
            if (box != null && s > .045f && p > .02f) {

                withTransform({
                    translate(pos.x - box.center.x, pos.y - box.center.y)
                    rotate(p * p * direction * 210f, box.center)
                    scale(s, s, box.center)
                }) {
                    clipRect(box.left, box.top, box.right, box.bottom) {
                        source.layout?.let {
                            drawText(it, color = ink, topLeft = top, alpha = fade)
                        }
                    }
                }
            }
            if (box == null && s > .045f) {
                rotate(p * p * direction * 210f, pos) { inkMark(pos, s, roll, fade, ink) }
            }
            if (fade < .005f || box != null && s > .85f) continue
            val color = if (j % 2 == 0) Color(0xffb0bcdc) else ink
            val tail = position((p - .09f - .052f * mass).coerceAtLeast(0f), start)
            val w = max(.58f, radius * (.0045f + j * .0011f))
            val ribbon =
                Path().apply {
                    moveTo(tail.x, tail.y)
                    val middle = position((p - .054f).coerceAtLeast(0f), start)
                    quadraticTo(middle.x, middle.y, pos.x, pos.y)
                }
            drawPath(
                ribbon,
                Brush.linearGradient(listOf(Color.Transparent, color), tail, pos),
                alpha = fade * .82f,
                style = Stroke(w, cap = StrokeCap.Round),
            )
            if (j == 2) {
                rotate(150 * p + seed % 123f, pos) {
                    val d = w * 4f
                    drawPath(
                        Path().apply {
                            moveTo(pos.x - d, pos.y)
                            lineTo(pos.x + d, pos.y - .52f * d)
                            lineTo(pos.x + .31f * d, pos.y + .57f * d)
                            close()
                        },
                        color,
                        alpha = fade,
                    )
                }
            } else {
                drawCircle(color, w * 1.84f, pos, fade)
                drawCircle(Color.White, w * .92f, pos, fade)
            }
        }
    }
    if (emitted == 0) {
        // Compressed records can all lie above the viewport when a recent tail is kept.
        for (i in 0 until 12) {
            val cycle = flow * .71f + i / 12f
            val p = cycle - floor(cycle)
            val angle = i * 2.39996f + p * p * 1.58f
            val radial = radius * .58f + (1f - p * p) * min(bounds.width, bounds.height) * .39f
            val pos = at + Offset(cos(angle), sin(angle)) * radial
            val fade = strength * window(p, .01f, .16f) * (1f - window(p, .69f, .98f))
            rotate(160f * p * p, pos) { inkMark(pos, 1f - p * p, i, fade, ink) }
        }
    }
}
