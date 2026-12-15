package me.rerere.rikkahub.ui.components.ai

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.rerere.ai.ui.UIMessagePart
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowUp02
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.Clock01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.Edit01
import me.rerere.hugeicons.stroke.Notification01
import me.rerere.hugeicons.stroke.Tick01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.service.InboxState
import me.rerere.rikkahub.service.QueuedMessage
import me.rerere.rikkahub.service.QueuedNotice
import me.rerere.rikkahub.ui.hooks.ChatInputState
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

/** Keep the edit lease until a single save or cancellation. A second disposal callback
 * could release the original parts before the asynchronous journal update finishes. */
internal class QueueEdit(
    val message: QueuedMessage,
    private val onFinish: (Uuid, List<UIMessagePart>?) -> Unit,
) {
    private var settled = false

    fun finish(parts: List<UIMessagePart>?) {
        if (settled) return
        settled = true
        onFinish(message.id, parts)
    }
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
    var editing by remember { mutableStateOf<QueueEdit?>(null) }
    val edit = editing
    if (edit != null) {
        BackHandler { editing = null }
        DisposableEffect(edit) {
            onDispose { edit.finish(null) }
        }
        LaunchedEffect(edit, state.items) {
            if (state.messages.none { it.id == edit.message.id }) editing = null
        }
    }
    val paper = me.rerere.rikkahub.ui.pages.software.LocalSoftwareSurface.current
    val pending = state.items.isNotEmpty()
    var showQueue by remember { mutableStateOf(false) }
    LaunchedEffect(pending, state.paused, paper) {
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
                    val pausedLabel = stringResource(R.string.chat_page_queue_paused_count, state.items.size)
                    Text(
                        text = stringResource(R.string.chat_page_queue_pending_count, state.items.size),
                        style = MaterialTheme.typography.labelMedium,
                        color = label,
                        modifier = Modifier
                            .weight(1f)
                            .padding(vertical = 8.dp)
                            .semantics { if (state.paused) stateDescription = pausedLabel },
                    )
                    // Notices have no per-message send command. Only resume them if no user
                    // messages remain, so this button cannot accidentally send other drafts.
                    if (state.paused && state.messages.isEmpty()) {
                        IconButton(onClick = onResume, colors = send) {
                            Icon(HugeIcons.ArrowUp02, stringResource(R.string.chat_page_queue_resume))
                        }
                    }
                }
                if (edit != null) {
                    val input = remember(edit) {
                        ChatInputState().apply {
                            editingMessage = edit.message.id
                            setContents(edit.message.parts)
                        }
                    }
                    val focus = remember(edit) { FocusRequester() }
                    LaunchedEffect(focus) { focus.requestFocus() }
                    if (input.messageContent.isNotEmpty()) MediaFileInputRow(input)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        BasicTextField(
                            state = input.textContent,
                            modifier = Modifier
                                .weight(1f)
                                .padding(vertical = 8.dp)
                                .focusRequester(focus)
                                .testTag("chat_queue_edit_text"),
                            textStyle = MaterialTheme.typography.bodySmall.copy(color = body),
                            cursorBrush = SolidColor(action),
                            lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 3),
                        )
                        IconButton(onClick = { editing = null }, colors = icons) {
                            Icon(HugeIcons.Cancel01, stringResource(R.string.cancel))
                        }
                        IconButton(
                            enabled = !input.isEmpty(),
                            onClick = {
                                edit.finish(input.getContents())
                                editing = null
                            },
                            colors = send,
                        ) {
                            Icon(HugeIcons.Tick01, stringResource(R.string.chat_page_save))
                        }
                    }
                } else LazyColumn(modifier = Modifier.heightIn(max = 180.dp)) {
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
                                IconButton(onClick = { onRemove(item.id) }, colors = icons) {
                                    Icon(HugeIcons.Delete01, stringResource(R.string.chat_page_queue_remove))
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
                                text = "${index + 1}. " + message.parts.joinToString(" ") {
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
                            IconButton(
                                onClick = {
                                    if (editing == null) {
                                        onBeginEdit(message.id)?.let { editing = QueueEdit(it, onFinishEdit) }
                                    }
                                },
                                enabled = !message.isEditing,
                                colors = icons,
                            ) {
                                Icon(HugeIcons.Edit01, "编辑待发送消息")
                            }
                            IconButton(onClick = { onRemove(message.id) }, enabled = !message.isEditing, colors = icons) {
                                Icon(HugeIcons.Delete01, "撤销待发送消息")
                            }
                            if (onDispatch != null) {
                                IconButton(
                                    onClick = { onDispatch(message.id) },
                                    enabled = !message.isEditing && (!message.immediate || state.paused),
                                    colors = send,
                                ) {
                                    Icon(HugeIcons.ArrowUp02, if (state.paused) "发送这条消息" else "立即插话发送")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
