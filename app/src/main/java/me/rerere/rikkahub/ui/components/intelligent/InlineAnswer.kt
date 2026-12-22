package me.rerere.rikkahub.ui.components.intelligent

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.partIdAt
import me.rerere.rikkahub.data.ai.intelligent.*
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.hairlineGlass

private typealias DispatchUi = (UiAction, (Boolean) -> Unit) -> Unit
private class UiHost(
    conversation: Conversation, val archive: suspend (Uuid) -> UiPatches, val dispatch: DispatchUi,
) {
    val window = conversation.id
    // Plain chat never needs the amendment index.
    val patches by lazy(LazyThreadSafetyMode.NONE) { conversation.uiPatches() }
}
private val LocalUiHost = compositionLocalOf<UiHost?> { null }

@Composable
internal fun UiMessageHost(
    conversation: Conversation, archive: suspend (Uuid) -> UiPatches, dispatch: DispatchUi,
    content: @Composable () -> Unit,
) {
    val host = remember(conversation.id, conversation.messageNodes, archive, dispatch) {
        UiHost(conversation, archive, dispatch)
    }
    CompositionLocalProvider(LocalUiHost provides host, content = content)
}

@Composable
internal fun InlineAnswer(
    node: MessageNode, message: UIMessage, index: Int, text: String, streaming: Boolean, locked: Boolean,
    prose: @Composable (String, Boolean) -> Unit,
) {
    if (message.role != MessageRole.ASSISTANT || UI_FENCE !in text) {
        prose(text, streaming)
        return
    }
    val host = LocalUiHost.current
    val part = message.partIdAt(index)
    if (host == null || part == null) {
        prose(text, streaming)
        return
    }
    val window = node.sourceConversationId ?: host.window
    var archived by remember(window, message.id) { mutableStateOf<UiPatches?>(null) }
    var failed by remember(window, message.id) { mutableStateOf(false) }
    val current = window == host.window
    if (!current) LaunchedEffect(window, message.id) {
        try { archived = host.archive(window) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
    }
    val patches = if (current) host.patches else archived.orEmpty()
    val compiler = remember(window, message.id, part) { UiStream() }
    val pieces = remember(compiler, text, streaming) { compiler.read(text, streaming) }
    if (pieces.singleOrNull() is UiPiece.Prose) {
        prose(text, streaming)
        return
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (failed) Text("无法核对原会话，暂时只读")
        pieces.forEachIndexed { position, piece ->
            when (piece) {
                is UiPiece.Prose -> prose(piece.text, streaming && position == pieces.lastIndex)
                is UiPiece.Problem -> Text(piece.description, style = MaterialTheme.typography.bodySmall)
                UiPiece.Pending -> LinearProgressIndicator(Modifier.fillMaxWidth())
                is UiPiece.Patch -> {
                    val ref = uiDigest(message.id.toString() + piece.token + piece.set)
                    val matched = patches.values.any { edits -> edits.any { it.id == ref } }
                    Text(if (matched) "原界面更新请求" else "未匹配到原界面的回传记录", style = MaterialTheme.typography.labelMedium)
                }
                is UiSurface -> key(window, message.id, part, piece.id) {
                    val address = UiAddress(window, node.id, message.id, part, piece.id, piece.signature)
                    val revision = remember(address, message.inlineUiState, patches, piece.initial) {
                        piece.resolve(address, message.inlineUiState, patches)
                    }
                    InteractivePanel(address, piece, revision, host.dispatch,
                        !locked && piece.complete && (current || archived != null))
                }
            }
        }
    }
}

/** Keep a drag responsive. Serialize saves and collapse intermediate keystrokes while one is on disk. */
private class UiDraft(
    val address: UiAddress, initial: UiRevision, val dispatch: DispatchUi,
) {
    var confirmed by mutableStateOf(initial)
    var values by mutableStateOf(initial.values)
    var saving by mutableStateOf(false)
    var submitting by mutableStateOf(false)
    var error by mutableStateOf("")
    var preview by mutableStateOf<UiNode?>(null)

    fun flush() {
        if (saving || values == confirmed.values) return
        saving = true
        val action = UiAction(address, confirmed, values)
        dispatch(action) { ok ->
            saving = false
            if (ok) {
                confirmed = confirmed.copy(values = action.values)
                flush()
            } else {
                values = confirmed.values
                error = "保存失败，请重新打开原消息核对"
            }
        }
    }
}

@Composable
private fun InteractivePanel(
    address: UiAddress, ui: UiSurface, revision: UiRevision, dispatch: DispatchUi, enabled: Boolean,
) {
    val draft = remember(address, revision.key) { UiDraft(address, revision, dispatch) }
    LaunchedEffect(revision) {
        if (!draft.saving && draft.confirmed.values == draft.values && revision != draft.confirmed) {
            draft.values = revision.values
            draft.confirmed = revision
        }
    }
    DisposableEffect(draft) { onDispose { draft.flush() } }
    val haptics = LocalHapticFeedback.current
    val accent = uiColor(ui.accent, Infoset.palette.accent)
    val shape = RoundedCornerShape(23.dp)
    val modifier = if (ui.glass) Modifier.hairlineGlass(shape, Infoset.palette, tint = .68f, elevation = 3.dp)
        .padding(14.dp) else Modifier
    val live = enabled && !draft.submitting
    fun change(next: JsonObject, commit: Boolean) {
        if (!live) return
        try {
            draft.values = ui.checked(next)
            draft.error = ""
            if (commit) draft.flush()
        } catch (_: Exception) { draft.error = "当前值超出了界面范围" }
    }
    fun press(node: UiNode) {
        if (!live) return
        try {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            if ("event" in node.fields) {
                ui.outbound(node, draft.values)
                draft.flush()
                draft.preview = node
            } else change(ui.press(node, draft.values), true)
        } catch (_: Exception) { draft.error = "请检查输入内容和计算范围" }
    }
    Column(Modifier.fillMaxWidth().then(modifier), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (ui.title.isNotBlank()) Text(ui.title, style = MaterialTheme.typography.titleMedium)
        val scene = UiScene(ui, UiVars(draft.values), accent, live, ::change, ::press, draft::flush)
        for (node in ui.groups[null].orEmpty()) key(node.id) { UiElement(scene, node) }
        if (!ui.complete) LinearProgressIndicator(Modifier.fillMaxWidth(), color = accent)
        if (draft.error.isNotEmpty()) Text(draft.error, color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall)
    }
    draft.preview?.let { button ->
        val event = remember(ui, button, draft.values) { runCatching { ui.outbound(button, draft.values) }.getOrNull() }
        SoftwareAlertDialog(
            onDismissRequest = { draft.preview = null },
            title = { Text("把这些结果发给 Aire？") },
            text = {
                Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("发送后会在原对话中继续。")
                    Text(event?.toString() ?: "内容已变化，请重新选择。", style = MaterialTheme.typography.bodyMedium)
                }
            },
            confirmButton = {
                TextButton(enabled = live && !draft.saving && event != null && draft.values == draft.confirmed.values,
                    onClick = {
                        draft.preview = null
                        draft.submitting = true
                        dispatch(UiAction(address, draft.confirmed, draft.values, button.id)) { ok ->
                            draft.submitting = false
                            if (!ok) draft.error = "发送未完成，请核对原对话"
                        }
                    }) { Text("发送") }
            },
            dismissButton = { TextButton(onClick = { draft.preview = null }) { Text("取消") } },
        )
    }
}
