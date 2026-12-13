package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Pin
import me.rerere.rikkahub.data.model.ConversationContextMode

@Composable
fun ChatWindowPickerPage(
    assistantId: String,
    currentConversationId: String,
    onBack: () -> Unit,
    onSelect: (String) -> Unit,
) {
    WindowBrowser(assistantId, currentConversationId, onBack, onSelect)
}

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
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        shape = RoundedCornerShape(14.dp),
        color = if (selected) colors.secondaryContainer else colors.surfaceContainerLow,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .heightIn(min = 68.dp).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (pinned) Icon(HugeIcons.Pin, "已置顶", tint = colors.primary)
                    Text(
                        title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleMedium
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        subtitle,
                        Modifier.weight(1f, fill = false),
                        maxLines = if (timelineHidden == null) 3 else 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant
                    )
                    if (timelineHidden != null) {
                        Text(
                            if (timelineHidden) "已从时间线隐藏" else "时间线可见",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (timelineHidden) colors.onSurfaceVariant else colors.primary
                        )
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
