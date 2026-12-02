package me.rerere.rikkahub.ui.pages.software.visual

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.atan2
import kotlin.math.roundToInt

private val labelOffsets = buildList {
    for (ring in 1..12) {
        for (x in -ring..ring) {
            val y = (ring - kotlin.math.abs(x)).toFloat()
            add(Offset(x.toFloat(), y))
            if (y > 0f) add(Offset(x.toFloat(), -y))
        }
    }
}

/** Fit the nearest label beside its planet, reserving the core, other labels and other planets. */
internal fun orbitLabelBounds(
    anchor: Offset, width: Int, height: Int, field: Rect, occupied: List<Rect>, step: Float,
): Rect {
    fun candidate(dx: Float, dy: Float): Rect {
        val x = HomeHeroSpec.nodeChipLeft(anchor.x + dx - width / 2, field.right.roundToInt(), width, field.left)
        val y = (anchor.y + dy - height / 2).coerceIn(field.top, maxOf(field.top, field.bottom - height))
        return Rect(x.toFloat(), y, x + width.toFloat(), y + height)
    }
    fun overlap(box: Rect): Float = occupied.sumOf {
        val r = box.intersect(it)
        (r.width.coerceAtLeast(0f) * r.height.coerceAtLeast(0f)).toDouble()
    }.toFloat()
    var best = candidate(0f, height * .38f)
    var least = overlap(best)
    if (least == 0f) return best
    // Search outwards only at conjunctions. Every candidate stays inside the visible chart.
    for (offset in labelOffsets) {
        val box = candidate(offset.x * step, height * .38f + offset.y * step)
        val area = overlap(box)
        if (area == 0f) return box
        if (area < least) { best = box; least = area }
    }
    return best
}

@Composable
internal fun HomeOrbitLabels(
    nodes: List<HomeNode>, planets: List<HomePlanet>, core: Offset, coreRadius: Float, coreDiameter: Dp, top: Dp, reveal: Float,
) {
    val centers = planets.map { it.position }
    val ink = Infoset.palette.line2
    Layout(content = {
        nodes.forEachIndexed { i, node ->
            Canvas(Modifier) {
                // The leader stops at the silhouette, including the ring around Memory and Habitat.
                val start = (node.orbit.silhouetteRadiusDp * planets[i].scale + 1f).dp.toPx()
                if (size.width > start) drawLine(ink, Offset(start, 0f), Offset(size.width, 0f), .7.dp.toPx())
            }
        }
        nodes.forEach { NodeLabel(it) }
        // The moving disc and its displaced caption open the same destination. Only the caption
        // is a keyboard / accessibility stop.
        nodes.forEachIndexed { i, node ->
            val diameter = (2f * node.orbit.silhouetteRadiusDp * planets[i].scale).dp.coerceAtLeast(16.dp)
            Box(Modifier.size(diameter).clearAndSetSemantics {}.focusProperties { canFocus = false }
                .clickable(remember { MutableInteractionSource() }, indication = null, onClick = node.onClick))
        }
    }) { children, constraints ->
        val count = nodes.size
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val labels = children.subList(count, 2 * count).map { it.measure(loose) }
        val dots = children.drop(2 * count).map { it.measure(loose) }
        val field = Rect(5.dp.toPx(), top.toPx(), constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        val reserved = mutableListOf(Rect(core, coreDiameter.toPx() / 2))
        val bounds = labels.mapIndexed { i, label ->
            val obstacles = reserved + centers.mapIndexedNotNull { j, p -> if (i != j) Rect(p, 6.dp.toPx()) else null }
            orbitLabelBounds(centers[i], label.width, label.height, field, obstacles, 8.dp.toPx())
                .also { reserved.add(it) }
        }
        val ends = bounds.mapIndexed { i, box ->
            val dot = centers[i]
            val insetX = minOf(3.dp.toPx(), box.width / 2f)
            val insetY = minOf(14.dp.toPx(), box.height / 2f)
            Offset(dot.x.coerceIn(box.left + insetX, box.right - insetX),
                dot.y.coerceIn(box.top + insetY, box.bottom - insetY))
        }
        val lines = children.take(count).mapIndexed { i, line ->
            line.measure(Constraints.fixed((ends[i] - centers[i]).getDistance().roundToInt(), 1.dp.roundToPx()))
        }
        layout(constraints.maxWidth, constraints.maxHeight) {
            nodes.indices.forEach { i ->
                val visibility = window(reveal, i * .065f, i * .065f + .64f)
                if (visibility > 0f) {
                    val dot = centers[i]
                    val vector = ends[i] - dot
                    lines[i].placeWithLayer(dot.x.roundToInt(), dot.y.roundToInt()) {
                        transformOrigin = TransformOrigin(0f, 0f)
                        rotationZ = Math.toDegrees(atan2(vector.y, vector.x).toDouble()).toFloat()
                        alpha = visibility
                    }
                    labels[i].placeWithLayer(bounds[i].left.roundToInt(), bounds[i].top.roundToInt()) {
                        alpha = visibility
                        translationY = (1f - visibility) * 7.dp.toPx()
                    }
                    if (planets[i].depth >= 0f || (dot - core).getDistance() > coreRadius) {
                        dots[i].place((dot.x - dots[i].width / 2).roundToInt(),
                            (dot.y - dots[i].height / 2).roundToInt(), zIndex = 2f + planets[i].depth)
                    }
                }
            }
        }
    }
}
