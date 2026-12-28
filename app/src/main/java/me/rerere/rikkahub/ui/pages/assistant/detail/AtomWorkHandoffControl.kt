package me.rerere.rikkahub.ui.pages.assistant.detail

import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.getAssistantById
import me.rerere.rikkahub.data.repository.*
import org.koin.compose.koinInject
import kotlin.uuid.Uuid

@Composable
internal fun AtomWorkHandoffControl(owner: String, library: String, window: String, running: Boolean) {
    val context = LocalContext.current.applicationContext
    val store = koinInject<SettingsStore>()
    val archive = koinInject<ConversationRepository>()
    val settings by store.settingsFlow.collectAsStateWithLifecycle()
    val actor = settings.getAssistantById(Uuid.parse(owner)) ?: return
    if (settings.assistantId != actor.id || actor.memoryId != library || !actor.enableMemory ||
        !actor.atomizationEnabled || !actor.atomizationModelEnabled || actor.isSecretary) return
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }, modifier = Modifier.testTag("memory.workObserver.compact")) { Text("压缩") }
    if (!open) return
    val revision by AtomQueue.revision.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    val state by produceState<AtomCursor?>(null, revision, actor.id, library, window) {
        value = withContext(Dispatchers.IO) {
            try { AtomQueue.read(context, actor, window) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { null }
        }
    }
    val c = state
    val short = c?.workHandoff
    fun change(action: AtomHandoffAction) {
        if (busy || c == null) return
        busy = true
        scope.launch {
            try {
                changeAtomHandoff(context, { store.settingsFlow.value }, archive, owner, library, window, c, action)
                note = when (action) {
                    AtomHandoffAction.APPLY -> "已选短交接。继续整理时生效。"
                    AtomHandoffAction.UNDO -> "已撤回短交接；失效的原摘要不会重新发送。"
                    AtomHandoffAction.CONTINUE -> "已排入原工作队列。"
                    AtomHandoffAction.PAUSE_AFTER -> "本批完成后暂停。"
                    AtomHandoffAction.CANCEL_PAUSE -> "已取消待暂停。"
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { note = "断点或可用来源已变动，或已经读完；未发送新请求。" }
            finally { busy = false }
        }
    }
    val stable = c != null && c.paused && !c.pauseRequested && c.batchKey == null &&
        c.extractionDispatch == null && c.writing.isEmpty() && c.idleBatch == null && !running
    SoftwareAlertDialog(onDismissRequest = { open = false }, title = { Text("压缩工作交接") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("只带上批模型选出的几句完整原话，不再整段带上前情摘要。原消息、原摘要和记忆都保留。本机整理不另发模型请求。")
            Text(when {
                c == null -> "还没有可读的工作断点。"
                c.pauseRequested -> "等当前批次完成再压缩。"
                !stable -> "请先暂停提取，已发出的请求不会改变。"
                short == null -> "这批没有既能核验又比原摘要短的重点，保留原样。"
                short.selected -> "已选短交接：${short.chars} 字（原 ${c.digest.length} 字）。"
                else -> "原交接 ${c.digest.length} 字 → 短交接 ${short.chars} 字。"
            })
            if (c != null && !c.paused && c.idleBatch == null) TextButton(
                onClick = { change(if (c.pauseRequested) AtomHandoffAction.CANCEL_PAUSE else AtomHandoffAction.PAUSE_AFTER) },
                enabled = !busy && (running || c.pauseRequested),
            ) { Text(if (c.pauseRequested) "取消待暂停" else "本批完成后暂停") }
            if (stable && short != null) TextButton(
                onClick = { change(if (short.selected) AtomHandoffAction.UNDO else AtomHandoffAction.APPLY) },
                enabled = !busy, modifier = Modifier.testTag("memory.workObserver.applyHandoff"),
            ) { Text(if (short.selected) "撤回短交接" else "下一批使用短交接") }
            if (stable && short?.selected == true) TextButton(
                onClick = { change(AtomHandoffAction.CONTINUE) }, enabled = !busy,
            ) { Text("继续整理（按原记忆模型计费）") }
            if (note.isNotBlank()) Text(note, style = MaterialTheme.typography.bodySmall)
        }
    }, confirmButton = { TextButton(onClick = { open = false }) { Text("关闭") } })
}
