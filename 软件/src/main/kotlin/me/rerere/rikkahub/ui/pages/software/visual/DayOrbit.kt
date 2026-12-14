package me.rerere.rikkahub.ui.pages.software.visual

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/** Project nearly simultaneous posts into a small fan while keeping a leader to the true time. */
internal fun spreadInstants(sorted: List<Float>): List<Float> {
    val gap = minOf(.042f, .92f / sorted.size.coerceAtLeast(1))
    var last = -gap
    return sorted.mapIndexed { i, time ->
        time.coerceAtLeast(last + gap).coerceAtMost(1f - gap * (sorted.lastIndex - i)).also { last = it }
    }
}

@Composable
internal fun DayOrbit(rows: List<MomentUi>, jump: (MomentUi) -> Unit) {
    val entries = remember(rows) { rows.filter { it.publishedAt != null }.sortedBy { it.publishedAt } }
    if (entries.size < 2) return
    val times = remember(entries) { entries.map { civilDay(checkNotNull(it.publishedAt)) } }
    val stops = remember(times) { spreadInstants(times) }
    val p = Infoset.palette
    val still = Infoset.env.reducedMotion || Infoset.env.lowGpu
    val notify = LocalHapticFeedback.current
    val latest by rememberUpdatedState(jump)
    var index by remember(entries) { mutableIntStateOf(-1) }
    var finger by remember(entries) { mutableFloatStateOf(.5f) }
    val lens = animateFloatAsState(finger, if (still) snap() else spring(.88f, 1450f), label = "Moment time")
    val current = entries.getOrNull(index)
    var width by remember { mutableIntStateOf(0) }
    Box(
        Modifier.fillMaxWidth().height(48.dp).onSizeChanged { width = it.width }
            .semantics {
                contentDescription = "按发布时间定位动态"
                customActions = entries.map { m ->
                    CustomAccessibilityAction(timeLabel(m.publishedAt) + " " + m.author) {
                        latest(m)
                        true
                    }
                }
            }
            .pointerInput(entries) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val inset = 12.dp.toPx()
                    val span = (size.width - 2f * inset).coerceAtLeast(1f)
                    fun preview(pos: Offset) {
                        finger = ((pos.x - inset) / span).coerceIn(0f, 1f)
                        val nearest = stops.indices.minBy { abs(stops[it] - finger) }
                        if (index >= 0 && index != nearest) notify.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        index = nearest
                    }
                    try {
                        preview(down.position)
                        var dragging = false
                        while (true) {
                            val next = awaitPointerEvent().changes.singleOrNull() ?: break
                            val pos = next.position
                            if (next.id != down.id || next.isConsumed || pos.x !in 0f..size.width.toFloat() ||
                                pos.y !in 0f..size.height.toFloat()) {
                                break
                            }
                            val delta = pos - down.position
                            if (!dragging && delta.getDistance() >= viewConfiguration.touchSlop) {
                                if (abs(delta.y) > abs(delta.x)) break
                                dragging = true
                            }
                            preview(pos)
                            if (dragging || !next.pressed) next.consume()
                            if (!next.pressed) {
                                latest(entries[index])
                                break
                            }
                        }
                    } finally {
                        index = -1
                    }
                }
            }
    ) {
        Canvas(Modifier.matchParentSize()) {
            val inset = 12.dp.toPx()
            val w = (size.width - 2f * inset).coerceAtLeast(1f)
            fun at(t: Float) = Offset(inset + w * t, size.height * (.24f + skyTrack(t) * .60f))
            val path = Path()
            for (k in 0..96) {
                val spot = at(k / 96f)
                if (k == 0) path.moveTo(spot.x, spot.y) else path.lineTo(spot.x, spot.y)
                if (k % 4 == 0) {
                    val dy = Offset(0f, if (k % 24 == 0) 4.dp.toPx() else 1.6.dp.toPx())
                    drawLine(p.line2, spot - dy, spot + dy, .65.dp.toPx())
                }
            }
            drawPath(path, Brush.horizontalGradient(listOf(p.steel, p.accent, p.steel)), alpha = .58f, style = Stroke(.92.dp.toPx()))
            transitDisc(at(0f), 4.1.dp.toPx(), .27f, p.ink2)
            transitDisc(at(1f), 4.1.dp.toPx(), .27f, p.ink2, direction = -1f)
            fourStar(at(.5f), 4.8.dp.toPx(), p.accent, glow = p.glow)
            stops.forEachIndexed { k, t ->
                val point = at(t)
                val color = if (entries[k].aire) p.gold else p.accent
                val active = k == index
                if (t != times[k]) drawLine(color, at(times[k]), point, .7.dp.toPx(), alpha = .6f)
                if (active) {
                    drawLine(color, point, Offset(inset + w * lens.value, center.y), 1.dp.toPx())
                    drawCircle(color, 8.dp.toPx(), point, style = Stroke(.8.dp.toPx()))
                }
                if (active || stops.size < 25) halo(point, (if (active) 22 else 10).dp.toPx(), color, .35f)
                drawCircle(p.sheet, 4.3.dp.toPx(), point)
                drawCircle(color, 3.3.dp.toPx(), point)
                drawCircle(Color.White, 1.25.dp.toPx(), point)
            }
        }
        if (current != null) {
            Box(
                Modifier.align(Alignment.TopStart).fillMaxWidth().padding(horizontal = 6.dp),
                contentAlignment = Alignment.TopCenter
            ) {
                Box(
                    Modifier.widthIn(max = 172.dp).graphicsLayer {
                        val room = ((width - size.width) * .5f - 6.dp.toPx()).coerceAtLeast(0f)
                        translationX = ((lens.value - .5f) * width).coerceIn(-room, room)
                        translationY = -10.dp.toPx()
                    }.hairlineGlass(CircleShape, p, tint = .91f, elevation = 3.dp)
                        .drawWithContent {
                            drawContent()
                            lensHighlights(size.width * (.5f + (finger - lens.value) * 2f), 1f)
                        }
                        .padding(horizontal = 11.dp, vertical = 4.dp),
                ) {
                    IText(timeLabel(current.publishedAt) + " · " + current.author, Infoset.type.action, color = p.ink, maxLines = 1)
                }
            }
        }
    }
}
