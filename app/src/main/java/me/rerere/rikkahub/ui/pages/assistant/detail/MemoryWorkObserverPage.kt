package me.rerere.rikkahub.ui.pages.assistant.detail

import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.runtime.MemoryWorkObserver
import me.rerere.rikkahub.data.runtime.MemoryWorkKey
import me.rerere.rikkahub.data.runtime.MemoryWorkPhase
import me.rerere.rikkahub.data.runtime.MemoryWorkText
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.View
import me.rerere.hugeicons.stroke.ArrowLeft01
import me.rerere.hugeicons.stroke.ArrowDown01
import org.koin.compose.koinInject

/** A clickable label within its real object stage, not a general task hub.
 * Route remains attached to the object and never grants a conversational input. */
@Composable
internal fun MemoryWorkStatusLabel(
    text: String, owner: String, library: String, taskKeys: Set<String>,
    active: Boolean, modifier: Modifier = Modifier,
    color: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color.Unspecified,
    style: TextStyle = MaterialTheme.typography.bodySmall,
) {
    var open by rememberSaveable(owner, library, taskKeys.sorted().joinToString("|")) { mutableStateOf(false) }
    if (taskKeys.isEmpty()) {
        Text(text, modifier = modifier, color = color, style = style, maxLines = 2, overflow = TextOverflow.Ellipsis)
        return
    }
    Row(modifier = modifier.testTag("memory.workObserver.entry")
        .combinedClickable(onClickLabel = "旁观本项工作", onClick = { open = true }),
        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(HugeIcons.View, contentDescription = "旁观本项工作", modifier = Modifier.size(16.dp),
            tint = if (color == androidx.compose.ui.graphics.Color.Unspecified) MaterialTheme.colorScheme.primary else color)
        Text(text, color = color, style = style, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    if (open) MemoryWorkObserverPage(owner, library, taskKeys, text, active) { open = false }
}

@Composable
private fun MemoryWorkObserverPage(
    owner: String, library: String, taskKeys: Set<String>, workflowState: String,
    workflowActive: Boolean, dismiss: () -> Unit,
) {
    val settingsStore = koinInject<SettingsStore>()
    val settings by settingsStore.settingsFlow.collectAsStateWithLifecycle()
    val rows by MemoryWorkObserver.snapshots.collectAsStateWithLifecycle()
    val authorised = taskKeys.any { MemoryWorkObserver.authorised(settings, MemoryWorkKey(owner, library, it)) }
    val active = if (authorised) MemoryWorkObserver.current(rows, settings, owner, library, taskKeys) else null
    val atomWindow = if (authorised) taskKeys.singleOrNull()?.takeIf { it.startsWith("atomize/") }
        ?.substringAfter("atomize/")?.takeIf { runCatching { kotlin.uuid.Uuid.parse(it) }.isSuccess } else null
    var showInput by rememberSaveable { mutableStateOf(false) }
    var detail by remember(active?.attempt) { mutableStateOf<MemoryWorkText?>(null) }
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().testTag("memory.workObserver.page"), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = dismiss) { Icon(HugeIcons.ArrowLeft01, "返回") }
                    Text("工作机旁观", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    if (atomWindow != null) key(owner, library, atomWindow) {
                        AtomWorkHandoffControl(owner, library, atomWindow, workflowActive)
                    }
                }
                Text(workflowState, style = MaterialTheme.typography.bodySmall)
                Text(if (atomWindow != null) "压缩只改变下一批的交接内容，不打断当前请求。"
                    else "此步骤独立请求，没有跨批交接可压缩。", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                when {
                    !authorised -> Text("当前记忆范围已关闭或切换，不能查看工作内容。")
                    active == null -> Text(if (workflowActive)
                        "这项工作尚无可显示的真实请求，或当前存在多个不能混合的请求。等待实际工作机返回。"
                        else "当前没有正在运行的请求。这里不保存历史工作对话。")
                    else -> {
                        Text(active.stage + " · " + active.model,
                            style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val phase = when (active.phase) {
                            MemoryWorkPhase.REQUEST -> if (active.streaming) "等待模型流式回复" else "等待模型完整返回（本任务非流式）"
                            MemoryWorkPhase.STREAMING -> "正在接收实际回复"
                            MemoryWorkPhase.RESPONSE -> "模型已返回；业务校验和提交由原工作机负责"
                            MemoryWorkPhase.FAILED -> "本次模型请求失败或取消；原工作机保留真实进度"
                        }
                        Text(phase, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (active.phase in setOf(MemoryWorkPhase.REQUEST, MemoryWorkPhase.STREAMING))
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        TextButton(onClick = { showInput = !showInput }) {
                            Icon(HugeIcons.ArrowDown01, null)
                            Text(if (showInput) "收起实际请求上下文" else "查看实际请求上下文")
                        }
                        LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (showInput) items(active.request) { row ->
                                MemoryWorkBubble(row) { detail = row }
                            }
                            if (active.response.isNotBlank()) item {
                                val reply = MemoryWorkText("ASSISTANT", active.response, active.responseClipped)
                                MemoryWorkBubble(reply) { detail = reply }
                            }
                            item {
                                // No synthetic analysis or history is ever inserted here.
                                Text("仅本机当前请求的有限预览 · 不参与叙说记忆",
                                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
    // Permission loss immediately hides even a detail that was already open.
    if (authorised && active != null) detail?.let { row ->
        SoftwareAlertDialog(onDismissRequest = { detail = null }, title = { Text("实际消息详情") },
            text = {
                Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                    Text(row.role, style = MaterialTheme.typography.labelSmall)
                    SelectionContainer { Text(row.body + if (row.clipped) "\n…（预览受限）" else "") }
                }
            },
            confirmButton = { TextButton({ detail = null }) { Text("关闭") } })
    }
}

@Composable
private fun MemoryWorkBubble(row: MemoryWorkText, open: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().combinedClickable(onClick = {}, onDoubleClick = open)
            .testTag("memory.workObserver.message"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(when (row.role) {
                "ASSISTANT" -> "模型回复"
                "SYSTEM" -> "任务指令"
                "USER" -> "实际工作输入"
                else -> row.role
            }, style = MaterialTheme.typography.labelSmall)
            Text(row.body, style = MaterialTheme.typography.bodyMedium)
            if (row.clipped) Text("预览受限，未改变实际发送内容", style = MaterialTheme.typography.labelSmall)
        }
    }
}
