package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.Alignment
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Pin
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.ConversationContextMode
import me.rerere.rikkahub.ui.components.ui.setPressFeedback
import me.rerere.rikkahub.ui.pages.software.dockPowerLimited
import me.rerere.rikkahub.ui.pages.software.systemReducedMotion
import me.rerere.rikkahub.ui.pages.software.visual.FadingColumn
import kotlin.math.abs
import androidx.compose.ui.semantics.onLongClick as semanticsLongClick

@Composable
fun ChatWindowPickerPage(
    assistantId: String,
    currentConversationId: String,
    onBack: () -> Unit,
    onSelect: (String, Boolean) -> Unit,
) {
    WindowBrowser(assistantId, currentConversationId, onBack, onSelect)
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun WindowChoiceRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    lifted: Boolean = false,
    selecting: Boolean = false,
    pinned: Boolean = false,
    timelineHidden: Boolean? = null,
    mode: ConversationContextMode? = null,
    onMode: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val press = remember { MutableInteractionSource() }
    val tone by animateColorAsState(
        when {
            lifted -> colors.surfaceContainerHighest
            selected -> colors.primaryContainer
            else -> colors.surfaceContainerLow
        },
        label = "Selected window",
    )
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).setPressFeedback(press),
        border = when {
            lifted -> BorderStroke(1.25.dp, Brush.linearGradient(listOf(
                Color.White.copy(alpha = .94f),
                colors.primary.copy(alpha = .55f),
                colors.tertiary.copy(alpha = .44f)
            )))
            selected -> BorderStroke(1.dp, colors.primary.copy(alpha = .34f))
            else -> null
        },
        shadowElevation = if (lifted) 13.dp else 0.dp,
        shape = RoundedCornerShape(if (lifted) 21.dp else 14.dp),
        color = tone,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable(
                interactionSource = press,
                indication = null,
                onClick = onClick,
            )
                .semantics {
                    if (timelineHidden == false) stateDescription = "时间线可见"
                    if (onLongClick != null) {
                        semanticsLongClick("选择窗口") {
                            onLongClick()
                            true
                        }
                    }
                }
                .heightIn(min = 68.dp).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (pinned) {
                        Icon(
                            HugeIcons.Pin,
                            "已置顶",
                            modifier = Modifier.padding(end = 4.dp).size(16.dp),
                            tint = colors.primary
                        )
                    }
                    Text(
                        title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleMedium
                    )
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        subtitle,
                        maxLines = if (timelineHidden == null) 3 else 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                    if (timelineHidden == true) {
                        Text("已从时间线隐藏", style = MaterialTheme.typography.bodySmall, color = colors.primary)
                    }
                }
            }
            if (selecting) Checkbox(checked = selected, onCheckedChange = null)
            if (onMode != null) {
                TextButton(onClick = onMode) {
                    val label = if (mode == ConversationContextMode.FLOWING) "忆脉流动" else "无限制"
                    Text(label, maxLines = 1)
                }
            }
        }
    }
}

/** The source may scroll out of composition. Keep the gesture and its preview on the list. */
private class WindowLift(
    val row: Conversation,
    val band: List<String>,
    val grabOffset: Float,
    val original: List<Conversation>,
    startY: Float,
) {
    val id = row.id.toString()
    var fingerY by mutableFloatStateOf(startY)
    var target by mutableStateOf(id)
    var moving by mutableStateOf(false)
    var released by mutableStateOf(false)
    val rise = Animatable(0f)
    val landing = Animatable(0f)
}

@Composable
internal fun WindowDragList(
    modifier: Modifier,
    bottomSpace: Dp,
    windows: List<Conversation>,
    folder: List<Conversation>,
    canSort: Boolean,
    onSelect: (String) -> Unit,
    onDrop: (Conversation, Int, List<String>) -> Unit,
    row: @Composable (Conversation, Boolean) -> Unit,
    header: LazyListScope.() -> Unit,
) {
    val list = rememberLazyListState()
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val gap = 4.dp
    val still = systemReducedMotion() || dockPowerLimited()
    val edgePx = with(density) { 52.dp.toPx() }
    val bottomPx = with(density) { bottomSpace.toPx() }
    val select by rememberUpdatedState(onSelect)
    val commit by rememberUpdatedState(onDrop)
    val visible = remember(windows) { windows.associateBy { it.id.toString() } }
    val ranks = remember(windows) { windows.mapIndexed { i, window -> window.id.toString() to i }.toMap() }
    var lift by remember { mutableStateOf<WindowLift?>(null) }

    val latestWindows by rememberUpdatedState(windows)
    val held = lift
    val order = remember(windows, held, held?.target) {
        if (held == null || held.original != windows) {
            windows
        } else {
            previewWindowOrder(windows, ranks[held.id] ?: -1, ranks[held.target] ?: -1)
        }
    }

    fun retarget(active: WindowLift) {
        val layout = list.layoutInfo
        val nearest = layout.visibleItemsInfo.minByOrNull {
            abs(it.offset + it.size / 2f - active.fingerY)
        } ?: return
        val slot = visibleWindowSlot(nearest.index, layout.totalItemsCount, windows.size)
        val candidate = slot?.let { windows[it] }
        active.target = if (candidate != null && candidate.isPinned == active.row.isPinned) {
            candidate.id.toString()
        } else {
            active.id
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
                    snapshotFlow { latestWindows != active.original }.first { it }
                }
            }
        } finally {
            if (lift === active) lift = null
        }
    }

    LaunchedEffect(held, held?.moving, held?.released, bottomPx) {
        val active = held?.takeIf { it.moving && !it.released } ?: return@LaunchedEffect
        var last = withFrameNanos { it }
        while (lift === active && !active.released) {
            val now = withFrameNanos { it }
            val seconds = ((now - last) / 1_000_000_000f).coerceIn(0f, .04f)
            last = now
            val height = list.layoutInfo.viewportEndOffset - bottomPx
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
        modifier.clipToBounds().pointerInput(folder, visible, canSort, bottomPx) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (lift != null) return@awaitEachGesture
                val item = list.layoutInfo.visibleItemsInfo.firstOrNull {
                    down.position.y >= it.offset && down.position.y < it.offset + it.size
                } ?: return@awaitEachGesture
                val id = item.key as? String ?: return@awaitEachGesture
                val window = visible[id] ?: return@awaitEachGesture
                if (down.position.x !in 16.dp.toPx()..(size.width - 16.dp.toPx())) return@awaitEachGesture
                val hold = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                if (list.isScrollInProgress) return@awaitEachGesture
                val band = folder.filter { it.isPinned == window.isPinned }.map { it.id.toString() }
                val active = WindowLift(window, band, hold.position.y - item.offset, windows, hold.position.y)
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
                            if (!canSort || abs(delta.y) < abs(delta.x) || band.size < 2) break
                            active.moving = true
                        }
                        if (active.moving) {
                            active.fingerY = at.y
                            retarget(active)
                        }
                        if (!change.pressed) {
                            active.released = true
                            if (!active.moving) {
                                select(id)
                            } else {
                                val slot = windowDropPosition(band, id, active.target)
                                if (slot != null) commit(window, slot, band)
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
            contentPadding = PaddingValues(bottom = bottomSpace + 12.dp),
            verticalArrangement = Arrangement.spacedBy(gap)
        ) {
            header()
            items(order, key = { it.id.toString() }) { window ->
                val floating = window.id.toString() == held?.id
                val placement = if (still || floating) {
                    Modifier
                } else {
                    Modifier.animateItem(fadeInSpec = null, placementSpec = spring(.86f, 540f), fadeOutSpec = null)
                }
                Box(placement.graphicsLayer { alpha = if (floating) 0f else 1f }) {
                    row(window, false)
                }
            }
        }
        held?.let { active ->
            Box(
                Modifier.clearAndSetSemantics { }.graphicsLayer {
                    val end = active.landing.value
                    val start = active.fingerY - active.grabOffset
                    val destination = if (active.released) {
                        list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == active.id }?.offset?.toFloat()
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
