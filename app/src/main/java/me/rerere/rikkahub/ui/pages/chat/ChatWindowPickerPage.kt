package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Pin
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.ConversationContextMode
import me.rerere.rikkahub.ui.components.ui.LiftReorderList
import me.rerere.rikkahub.ui.components.ui.liftedCardBorder
import me.rerere.rikkahub.ui.components.ui.setPressFeedback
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
            lifted -> liftedCardBorder()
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
    LiftReorderList(
        modifier = modifier,
        bottomSpace = bottomSpace,
        rows = windows,
        rowKey = { it.id.toString() },
        gestureKey = folder,
        canSort = canSort,
        sameGroup = { a, b -> a.isPinned == b.isPinned },
        onHold = onSelect,
        onDrop = { window, target ->
            val band = folder.filter { it.isPinned == window.isPinned }.map { it.id.toString() }
            windowDropPosition(band, window.id.toString(), target)?.let { onDrop(window, it, band) }
        },
        row = row,
        header = header,
    )
}
