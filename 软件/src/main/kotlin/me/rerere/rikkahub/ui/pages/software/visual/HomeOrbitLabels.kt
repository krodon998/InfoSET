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

/** Stable slots around the chart. Only the leader and planet hit target follow the orbit. */
internal fun orbitLabelBounds(orbit: HomeOrbit, width: Int, height: Int, field: Rect): Rect {
    val slot = when (orbit) {
        HomeOrbit.Mail -> Offset(.10f, .30f)
        HomeOrbit.Memory -> Offset(.57f, .08f)
        HomeOrbit.Habitat -> Offset(.97f, .52f)
        HomeOrbit.Chat -> Offset(.80f, .79f)
        HomeOrbit.Moment -> Offset(.16f, .86f)
    }
    val x = HomeHeroSpec.nodeChipLeft((field.right - width) * slot.x, field.right.roundToInt(), width, field.left)
    val y = field.top + (field.height - height).coerceAtLeast(0f) * slot.y
    return Rect(x.toFloat(), y, x + width.toFloat(), y + height)
}

@Composable
internal fun HomeOrbitLabels(
    nodes: List<HomeNode>, planets: List<HomePlanet>, core: Offset, coreRadius: Float, top: Dp, reveal: Float,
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
        val bounds = labels.mapIndexed { i, label ->
            orbitLabelBounds(nodes[i].orbit, label.width, label.height, field)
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
                    labels[i].placeWithLayer(bounds[i].left.roundToInt(), bounds[i].top.roundToInt(), zIndex = 4f) {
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
