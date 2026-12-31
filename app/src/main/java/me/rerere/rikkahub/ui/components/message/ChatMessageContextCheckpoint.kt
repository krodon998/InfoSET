package me.rerere.rikkahub.ui.components.message

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalDensity
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.pages.software.LocalSoftwareSurface
import androidx.compose.ui.unit.dp
import me.rerere.ai.ui.UIMessage
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.Edit01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.ui.components.ai.CheckpointMarker
import me.rerere.rikkahub.ui.components.richtext.MarkdownBlock

@Composable
fun ChatMessageContextCheckpoint(
    message: UIMessage,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onMultiSelect: () -> Unit,
    modifier: Modifier = Modifier,
    readOnly: Boolean = false,
) {
    val ratio = LocalSettings.current.displaySetting.fontSizeRatio
    val line = LocalTextStyle.current.lineHeight
    val vertical = if (LocalSoftwareSurface.current) 12.dp else 20.dp
    val normalRowHeight = with(LocalDensity.current) {
        maxOf(36.dp, (line.takeIf { it.isSp }?.let { (it * ratio).toDp() } ?: 20.dp) + vertical)
    }
    CheckpointMarker(
        id = message.id.toString(),
        label = stringResource(R.string.chat_page_compress_checkpoint_title),
        modifier = modifier,
        onMultiSelect = onMultiSelect,
        normalRowHeight = normalRowHeight,
    ) { close ->
        Column(
            Modifier.fillMaxWidth()
                .combinedClickable(
                    interactionSource = null,
                    indication = null,
                    onClick = {},
                    onLongClick = {
                        close()
                        onMultiSelect()
                    },
                ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MarkdownBlock(content = message.toText())
            if (!readOnly) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    IconButton(
                        onClick = {
                            close()
                            onEdit()
                        }
                    ) {
                        Icon(HugeIcons.Edit01, stringResource(R.string.edit), tint = MaterialTheme.colorScheme.onSurface)
                    }
                    IconButton(
                        onClick = {
                            close()
                            onDelete()
                        }
                    ) {
                        Icon(
                            HugeIcons.Delete01,
                            stringResource(R.string.delete),
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }
}
