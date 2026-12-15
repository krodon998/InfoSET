package me.rerere.rikkahub.ui.components.ai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.rerere.ai.ui.UIMessagePart
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowUp02
import me.rerere.hugeicons.stroke.Clock01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.Edit01
import me.rerere.hugeicons.stroke.Notification01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.service.InboxState
import me.rerere.rikkahub.service.QueuedMessage
import me.rerere.rikkahub.service.QueuedNotice
import me.rerere.rikkahub.ui.hooks.ChatInputState
import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
import me.rerere.rikkahub.ui.pages.software.visual.DayPalette
import me.rerere.rikkahub.ui.pages.software.visual.InfosetPalette
import me.rerere.rikkahub.ui.pages.software.visual.NightPalette
import me.rerere.rikkahub.ui.pages.software.visual.hairlineGlass
import me.rerere.rikkahub.ui.theme.LocalDarkMode
import kotlin.uuid.Uuid

// The composer may be hosted outside SoftwareVisualHost. Resolve the glass and all
// of its content together, even when the ambient software palette is still day.
internal class QueueGlass(darkMode: Boolean, surface: Color) {
    val palette: InfosetPalette = if (darkMode || surface.luminance() < .4f) NightPalette else DayPalette
    val tint = if (palette.night) .91f else .88f
    val body = palette.ink
    val label = body.copy(alpha = .75f)
    val action = lerp(palette.accent, body, if (palette.night) .32f else .12f)
    val disabled = body.copy(alpha = .52f)
}

@Composable
internal fun MessageQueuePanel(
    state: InboxState,
    onRemove: (Uuid) -> Unit,
    onBeginEdit: (Uuid) -> QueuedMessage?,
    onFinishEdit: (Uuid, List<UIMessagePart>?) -> Unit,
    onResume: () -> Unit,
    onDispatch: ((Uuid) -> Unit)? = null,
) {
    var editing by remember { mutableStateOf<QueuedMessage?>(null) }
    val paper = me.rerere.rikkahub.ui.pages.software.LocalSoftwareSurface.current
    val pending = state.items.isNotEmpty()
    var showQueue by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(pending, state.paused, paper) {
        if (pending && !state.paused && paper && state.messages.none { it.immediate }) kotlinx.coroutines.delay(350)
        showQueue = pending
    }
    if (pending && (!paper || state.paused || showQueue)) {
        val scheme = MaterialTheme.colorScheme
        val glass = if (paper) QueueGlass(LocalDarkMode.current, scheme.surface) else null
        val body = glass?.body ?: scheme.onSurface
        val label = glass?.label ?: scheme.onSurfaceVariant
        val action = glass?.action ?: scheme.primary
        val icons = IconButtonDefaults.iconButtonColors(
            contentColor = body,
            disabledContentColor = glass?.disabled ?: body.copy(alpha = .38f),
        )
        val send = IconButtonDefaults.iconButtonColors(
            contentColor = action,
            disabledContentColor = icons.disabledContentColor,
        )
        val buttons = ButtonDefaults.textButtonColors(contentColor = action)
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = if (glass != null) Color.Transparent else scheme.surfaceContainer,
            contentColor = body,
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (glass != null) {
                        Modifier.hairlineGlass(
                            RoundedCornerShape(26.dp),
                            glass.palette,
                            glass.tint,
                            5.dp
                        )
                    } else {
                        Modifier
                    }
                )
                .testTag("chat_message_queue"),
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (paper) {
                        Icon(
                            HugeIcons.Clock01,
                            null,
                            Modifier.padding(end = 8.dp).size(18.dp),
                            tint = action
                        )
                    }
                    Text(
                        text = stringResource(
                            if (state.paused) {
                                R.string.chat_page_queue_paused_count
                            } else {
                                R.string.chat_page_queue_pending_count
                            },
                            state.items.size,
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = label,
                        modifier = Modifier
                            .weight(1f)
                            .padding(vertical = 8.dp),
                    )
                    if (state.paused) {
                        TextButton(onClick = onResume, colors = buttons) { Text(stringResource(R.string.chat_page_queue_resume)) }
                    }
                }
                LazyColumn(modifier = Modifier.heightIn(max = 180.dp)) {
                    itemsIndexed(
                        state.items,
                        key = { _, item -> item.id }
                    ) { index, item ->
                        // 通知不能编辑，删除就是不再发给模型
                        if (item is QueuedNotice) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = HugeIcons.Notification01,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                    tint = label,
                                )
                                Text(
                                    text = item.notice.title,
                                    modifier = Modifier.weight(1f),
                                    color = body,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                TextButton(onClick = { onRemove(item.id) }, colors = buttons) {
                                    Text(stringResource(R.string.chat_page_queue_remove))
                                }
                            }
                            return@itemsIndexed
                        }
                        val message = item as QueuedMessage
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            val attachmentLabels = listOf(
                                stringResource(R.string.chat_page_queue_image),
                                stringResource(R.string.chat_page_queue_file),
                                stringResource(R.string.chat_page_queue_audio),
                                stringResource(R.string.chat_page_queue_video),
                            )
                            Text(
                                text = (if (message.immediate) "插话中  " else "${index + 1}. ") + message.parts.joinToString(" ") {
                                    when (it) {
                                        is UIMessagePart.Text -> it.text
                                        is UIMessagePart.Image -> attachmentLabels[0]
                                        is UIMessagePart.Document -> attachmentLabels[1]
                                        is UIMessagePart.Audio -> attachmentLabels[2]
                                        is UIMessagePart.Video -> attachmentLabels[3]
                                        else -> ""
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                color = body,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            IconButton(onClick = { editing = onBeginEdit(message.id) }, enabled = !message.isEditing, colors = icons) {
                                Icon(HugeIcons.Edit01, "编辑待发送消息")
                            }
                            IconButton(onClick = { onRemove(message.id) }, enabled = !message.isEditing, colors = icons) {
                                Icon(HugeIcons.Delete01, "移出队列")
                            }
                            if (onDispatch != null && (!message.immediate || state.paused)) {
                                IconButton(onClick = { onDispatch(message.id) }, enabled = !message.isEditing, colors = send) {
                                    Icon(HugeIcons.ArrowUp02, "立即插话发送")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    editing?.let { message ->
        val input = remember(message.id) {
            ChatInputState().apply {
                editingMessage = message.id
                setContents(message.parts)
            }
        }
        val finishEdit by rememberUpdatedState(onFinishEdit)
        // Leaving the page or dismissing the dialog must release the queue item.
        DisposableEffect(message.id) {
            onDispose { finishEdit(message.id, null) }
        }
        SoftwareAlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(stringResource(R.string.chat_page_queue_edit_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (input.messageContent.isNotEmpty()) MediaFileInputRow(input)
                    TextField(
                        state = input.textContent,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("chat_queue_edit_text"),
                        lineLimits = TextFieldLineLimits.MultiLine(
                            minHeightInLines = 3,
                            maxHeightInLines = 8
                        ),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !input.isEmpty(),
                    onClick = {
                        onFinishEdit(message.id, input.getContents())
                        editing = null
                    },
                ) { Text(stringResource(R.string.chat_page_save)) }
            },
            dismissButton = {
                TextButton(onClick = { editing = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}
