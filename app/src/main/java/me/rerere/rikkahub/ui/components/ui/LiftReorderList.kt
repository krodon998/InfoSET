package me.rerere.rikkahub.ui.components.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import me.rerere.rikkahub.ui.pages.software.dockPowerLimited
import me.rerere.rikkahub.ui.pages.software.systemReducedMotion
import me.rerere.rikkahub.ui.pages.software.visual.FadingColumn
import kotlin.math.abs

/** The source may scroll out of composition. Keep the gesture and its preview on the list. */
private class RowLift<T>(
    val row: T,
    val id: String,
    val height: Int,
    val grabOffset: Float,
    val original: List<T>,
    startY: Float,
) {
    var fingerY by mutableFloatStateOf(startY)
    var target by mutableStateOf(id)
    var moving by mutableStateOf(false)
    var released by mutableStateOf(false)
    val rise = Animatable(0f)
    val landing = Animatable(0f)
}

@Composable
internal fun liftedCardBorder(): BorderStroke {
    val colors = MaterialTheme.colorScheme
    return BorderStroke(1.25.dp, Brush.linearGradient(listOf(
        Color.White.copy(alpha = .94f),
        colors.primary.copy(alpha = .55f),
        colors.tertiary.copy(alpha = .44f),
    )))
}

/** Headers and trailing controls keep their own gestures. Only a completed drop edits the source. */
@Composable
internal fun <T : Any> LiftReorderList(
    modifier: Modifier,
    rows: List<T>,
    rowKey: (T) -> String,
    gestureKey: Any?,
    canSort: Boolean,
    onDrop: (T, String) -> Unit,
    row: @Composable (T, Boolean) -> Unit,
    onHold: ((String) -> Unit)? = null,
    canLift: (T) -> Boolean = { true },
    sameGroup: (T, T) -> Boolean = { _, _ -> true },
    bottomSpace: Dp = 0.dp,
    topSpace: Dp = 0.dp,
    gap: Dp = 4.dp,
    inset: Dp = 16.dp,
    trailingControl: DpSize = DpSize.Zero,
    list: androidx.compose.foundation.lazy.LazyListState = rememberLazyListState(),
    header: LazyListScope.() -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val still = systemReducedMotion() || dockPowerLimited()
    val edgePx = with(density) { 52.dp.toPx() }
    val bottomPx = with(density) { bottomSpace.toPx() }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val select by rememberUpdatedState(onHold)
    val commit by rememberUpdatedState(onDrop)
    val visible = remember(rows) { rows.associateBy(rowKey) }
    val ranks = remember(rows) { rows.mapIndexed { i, item -> rowKey(item) to i }.toMap() }
    var lift by remember { mutableStateOf<RowLift<T>?>(null) }

    val latestRows by rememberUpdatedState(rows)
    val held = lift
    val order = remember(rows, held, held?.target) {
        if (held == null || held.original != rows) {
            rows
        } else {
            previewLiftOrder(rows, ranks[held.id] ?: -1, ranks[held.target] ?: -1)
        }
    }

    fun retarget(active: RowLift<T>) {
        val layout = list.layoutInfo
        val items = layout.visibleItemsInfo
        val source = items.firstOrNull { it.key == active.id }
        val top = active.fingerY - active.grabOffset + layout.viewportStartOffset
        val bottom = top + active.height
        // Crossing the neighbour's midpoint with the leading edge avoids oscillation
        // between rows of different heights. Reversing before relayout can hit the source.
        val first = layout.totalItemsCount - rows.size
        val nearest = when {
            source == null -> items.filter { it.index >= first }.minByOrNull {
                abs(it.offset + it.size / 2f - (top + active.height / 2f))
            }
            top < source.offset -> items.firstOrNull {
                it.index in first until source.index && top < it.offset + it.size / 2f
            }
            else -> items.lastOrNull {
                it.index > source.index && bottom > it.offset + it.size / 2f
            }
        } ?: source ?: return
        val slot = visibleLiftSlot(nearest.index, layout.totalItemsCount, rows.size) ?: return
        val candidate = rows[slot]
        val next = if (sameGroup(active.row, candidate)) rowKey(candidate) else active.id
        if (next != active.target) {
            // Pin the viewport, not the stable key of a first-visible row now moving away.
            if (source?.index == list.firstVisibleItemIndex || nearest.index <= list.firstVisibleItemIndex) {
                list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
            }
            active.target = next
        }
    }

    // The list owns a keyed placeholder. Keep the floating row until the write is
    // reflected by the settings flow, so it never flashes back into the source slot.
    LaunchedEffect(held, held?.released) {
        val active = held ?: return@LaunchedEffect
        if (!active.released) {
            if (still) active.rise.snapTo(1f) else active.rise.animateTo(1f, spring(.68f, 660f))
            return@LaunchedEffect
        }
        try {
            withFrameNanos { }
            if (!still) {
                active.landing.animateTo(1f, tween(155))
            }
            if (active.target != active.id) {
                withTimeoutOrNull(1200L) {
                    snapshotFlow { latestRows != active.original }.first { it }
                }
            }
        } finally {
            if (lift === active) lift = null
        }
    }

    LaunchedEffect(held, held?.moving, held?.released, bottomPx, rows) {
        val active = held?.takeIf { it.moving && !it.released } ?: return@LaunchedEffect
        var last = withFrameNanos { it }
        while (lift === active && !active.released) {
            val now = withFrameNanos { it }
            val seconds = ((now - last) / 1_000_000_000f).coerceIn(0f, .04f)
            last = now
            val height = list.layoutInfo.run { viewportEndOffset - viewportStartOffset } - bottomPx
            val edge = minOf(edgePx, height / 3f)
            if (edge <= 0f) continue
            val y = active.fingerY
            val speed = when {
                y < edge -> (y - edge) / edge
                y > height - edge -> (y - height + edge) / edge
                else -> 0f
            }
            if (speed != 0f && list.scrollBy(speed.coerceIn(-1f, 1f) * edgePx * 12f * seconds) != 0f) {
                retarget(active)
            }
        }
    }

    Box(
        modifier.clipToBounds().pointerInput(gestureKey, rows, canSort, bottomPx, rtl, inset, trailingControl) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (lift != null || (!canSort && select == null)) return@awaitEachGesture
                val layout = list.layoutInfo
                val y = down.position.y + layout.viewportStartOffset
                val item = layout.visibleItemsInfo.firstOrNull {
                    y >= it.offset && y < it.offset + it.size
                } ?: return@awaitEachGesture
                if (item.index < layout.totalItemsCount - rows.size) return@awaitEachGesture
                val id = item.key as? String ?: return@awaitEachGesture
                val value = visible[id]?.takeIf(canLift) ?: return@awaitEachGesture
                val end = if (rtl) down.position.x else size.width - down.position.x
                val margin = inset.toPx()
                if (end !in margin..(size.width - margin)) return@awaitEachGesture
                if (end - margin <= trailingControl.width.toPx() &&
                    abs(y - item.offset - item.size / 2f) <= trailingControl.height.toPx() / 2f
                ) return@awaitEachGesture
                val hold = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                if (hold.id != down.id || list.isScrollInProgress) return@awaitEachGesture
                val active = RowLift(value, id, item.size, y - item.offset, rows, hold.position.y)
                lift = active
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                try {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.singleOrNull() ?: break
                        if (change.id != down.id || change.isConsumed) break
                        change.consume()
                        val at = change.position
                        if (at.x !in 0f..size.width.toFloat() || at.y !in 0f..size.height.toFloat()) break
                        val delta = at - hold.position
                        if (!active.moving && delta.getDistance() > viewConfiguration.touchSlop) {
                            if (!canSort || abs(delta.y) < abs(delta.x) || rows.size < 2) break
                            active.moving = true
                        }
                        if (active.moving) {
                            active.fingerY = at.y
                            retarget(active)
                        }
                        if (!change.pressed) {
                            active.released = true
                            if (!active.moving) {
                                select?.invoke(id)
                            } else if (active.target != active.id && active.original == latestRows) {
                                commit(value, active.target)
                            }
                            break
                        }
                    }
                } finally {
                    if (!active.released) {
                        active.target = active.id
                        active.released = true
                    }
                }
            }
        }
    ) {
        FadingColumn(
            Modifier.fillMaxSize(),
            state = list,
            contentPadding = PaddingValues(top = topSpace, bottom = bottomSpace + 12.dp),
            verticalArrangement = Arrangement.spacedBy(gap)
        ) {
            header()
            items(order, key = rowKey) { value ->
                val floating = rowKey(value) == held?.id
                val placement = if (still || floating) {
                    Modifier
                } else {
                    Modifier.animateItem(fadeInSpec = null, placementSpec = spring(.86f, 540f), fadeOutSpec = null)
                }
                Box(placement.graphicsLayer { alpha = if (floating) 0f else 1f }) {
                    row(value, false)
                }
            }
        }
        held?.let { active ->
            Box(
                Modifier.clearAndSetSemantics { }.graphicsLayer {
                    val end = active.landing.value
                    val start = active.fingerY - active.grabOffset
                    val destination = if (active.released) {
                        val layout = list.layoutInfo
                        layout.visibleItemsInfo.firstOrNull { it.key == active.id }?.let {
                            (it.offset - layout.viewportStartOffset).toFloat()
                        }
                    } else {
                        null
                    }
                    translationY = start + ((destination ?: start) - start) * end
                    val air = if (still) 0f else active.rise.value * (1f - end)
                    scaleX = 1f + .024f * air
                    scaleY = 1f + .035f * air
                    if (destination == null && active.released) alpha = 1f - end else alpha = 1f
                }
            ) { row(active.row, true) }
        }
    }
}
