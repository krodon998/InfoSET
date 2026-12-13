package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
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
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Pin
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.ConversationContextMode
import me.rerere.rikkahub.ui.components.ui.setPressFeedback
import kotlin.math.abs
import androidx.compose.ui.semantics.onLongClick as semanticsLongClick

@Composable
fun ChatWindowPickerPage(
    assistantId: String,
    currentConversationId: String,
    onBack: () -> Unit,
    onSelect: (String) -> Unit,
) {
    WindowBrowser(assistantId, currentConversationId, onBack, onSelect)
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun WindowChoiceRow(
    title: String,
    subtitle: String,
    selected: Boolean,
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
        if (selected) colors.primaryContainer else colors.surfaceContainerLow,
        label = "Selected window",
    )
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).setPressFeedback(press),
        border = if (selected) BorderStroke(1.dp, colors.primary.copy(alpha = .34f)) else null,
        shape = RoundedCornerShape(14.dp),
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
    val height: Int,
    startY: Float,
) {
    val id = row.id.toString()
    var fingerY by mutableFloatStateOf(startY)
    var target by mutableStateOf(id)
    var moving by mutableStateOf(false)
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
    val gapPx = with(density) { gap.toPx() }
    val edgePx = with(density) { 52.dp.toPx() }
    val bottomPx = with(density) { bottomSpace.toPx() }
    val select by rememberUpdatedState(onSelect)
    val commit by rememberUpdatedState(onDrop)
    val visible = remember(windows) { windows.associateBy { it.id.toString() } }
    val ranks = remember(folder) { folder.mapIndexed { i, window -> window.id.toString() to i }.toMap() }
    var lift by remember { mutableStateOf<WindowLift?>(null) }

    // Keep the measured order unchanged until release. Only the visual slot moves.
    fun retarget(active: WindowLift) {
        val nearest = list.layoutInfo.visibleItemsInfo.minByOrNull {
            abs(it.offset + it.size / 2f - active.fingerY)
        }
        val key = nearest?.key as? String
        active.target = if (key != null && visible[key]?.isPinned == active.row.isPinned) key else active.id
    }

    LaunchedEffect(lift?.moving, bottomPx) {
        val active = lift?.takeIf { it.moving } ?: return@LaunchedEffect
        var last = withFrameNanos { it }
        while (lift === active) {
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
                val item = list.layoutInfo.visibleItemsInfo.firstOrNull {
                    down.position.y >= it.offset && down.position.y < it.offset + it.size
                } ?: return@awaitEachGesture
                val id = item.key as? String ?: return@awaitEachGesture
                val window = visible[id] ?: return@awaitEachGesture
                if (down.position.x !in 16.dp.toPx()..(size.width - 16.dp.toPx())) return@awaitEachGesture
                val hold = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                if (list.isScrollInProgress) return@awaitEachGesture
                val band = folder.filter { it.isPinned == window.isPinned }.map { it.id.toString() }
                val active = WindowLift(window, band, hold.position.y - item.offset, item.size, hold.position.y)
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
                    lift = null
                }
            }
        }
    ) {
        LazyColumn(
            Modifier.fillMaxSize(),
            state = list,
            contentPadding = PaddingValues(bottom = bottomSpace + 12.dp),
            verticalArrangement = Arrangement.spacedBy(gap)
        ) {
            header()
            items(windows, key = { it.id.toString() }) { window ->
                val id = window.id.toString()
                Box(Modifier.graphicsLayer {
                    val active = lift
                    alpha = if (id == active?.id) 0f else 1f
                    translationY = 0f
                    if (active != null && active.moving) {
                        val from = ranks[active.id] ?: return@graphicsLayer
                        val to = ranks[active.target] ?: return@graphicsLayer
                        val index = ranks[id] ?: return@graphicsLayer
                        val space = active.height + gapPx
                        if (index > from && index <= to) translationY = -space
                        if (index < from && index >= to) translationY = space
                    }
                }) {
                    row(window, false)
                }
            }
        }
        lift?.let { active ->
            Box(
                Modifier.clearAndSetSemantics { }.graphicsLayer {
                    translationY = active.fingerY - active.grabOffset
                    alpha = .96f
                }
            ) { row(active.row, true) }
        }
    }
}
