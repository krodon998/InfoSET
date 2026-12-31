package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.uuid.Uuid
import me.rerere.rikkahub.data.datastore.*
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
import org.koin.androidx.compose.koinViewModel

/** Same preset controls, not the narration preview: this screen cannot look up a conversation. */
@Composable
internal fun SecretaryContextWorkbench(owner: Uuid, editWorkInstruction: () -> Unit, vm: SettingVM = koinViewModel()) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    if (settings.init) return
    val actor = settings.assistants.singleOrNull { it.id == owner && it.isSecretary } ?: return
    val task = TaskModelKey.SECRETARY
    val saved = settings.localTaskModelProfile(owner, task)
    var base by remember(owner) { mutableStateOf(saved) }
    var draft by remember(owner) { mutableStateOf(saved) }
    var busy by remember(owner) { mutableStateOf(false) }
    var naming by remember(owner) { mutableStateOf(false) }
    val toaster = LocalToaster.current
    val stale = base.revision != saved.revision
    LaunchedEffect(owner, saved.revision, busy) {
        if (!busy && draft == base) { draft = saved; base = saved }
    }
    val rows = remember(draft) { draft.secretaryRows() }
    val roles = task.allowedInstructionRoles()
    val valid = rows.all { it.text.isNotBlank() && it.text.length <= 64000 && it.role in roles &&
        (it.tokenBudget == null || it.tokenBudget > 0) }
    fun persist(candidate: TaskModelProfile) {
        if (stale || busy || !valid) return
        val expected = base.revision
        busy = true
        vm.updateConfirmed({ live ->
            val current = live.localTaskModelProfile(owner, task)
            check(current.revision == expected) { "秘书配置已变动" }
            live.withTaskModelProfile(owner, task, current.copy(instructions = candidate.instructions,
                secretaryPresets = candidate.secretaryPresets, activeSecretaryPresetId = candidate.activeSecretaryPresetId))
        }) { ok ->
            busy = false
            if (ok) {
                // Leave the draft clean so the next confirmed store emission can replace it.
                base = candidate
                draft = candidate
            }
            toaster.show(if (ok) "已保存，下次委托生效" else "未保存，请核对秘书配置")
        }
    }
    Column(Modifier.fillMaxSize().testTag("secretary.context.workbench")) {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("上下文预设", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                TextButton({ naming = true }, enabled = !busy && !stale && valid && draft.secretaryPresets.size < 100) {
                    Text("另存为")
                }
            }
            ContextPresetPicker(draft.secretaryWorkbench(), !busy, baseLabel = "默认预设",
                onSelect = { draft = draft.copy(activeSecretaryPresetId = it) },
                onRename = { id, name -> draft = draft.manageSecretaryPreset(id, name) },
                onDelete = { draft = draft.manageSecretaryPreset(it, null) },
                deleteNote = "工作说明和其他预设保留。点保存后生效。")
            me.rerere.rikkahub.ui.components.ui.CardGroup {
                item(headlineContent = { Text("工作指令") },
                    supportingContent = { Text(actor.systemPrompt.lineSequence().firstOrNull { it.isNotBlank() }?.take(80)
                        ?: "沿用秘书工作职责", maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
                    onClick = editWorkInstruction)
                item(headlineContent = { Text("本次委托") },
                    supportingContent = { Text("仅使用获准的任务和收据") })
            }
            key(owner, draft.activeSecretaryPresetId) {
                TaskInstructionFields(rows, roles) { draft = draft.withSecretaryRows(it) }
            }
            if (stale) TextButton({ base = saved; draft = saved }) { Text("配置有更新，载入最新") }
        }
        Button({ persist(draft) }, enabled = valid && !busy && !stale,
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(8.dp).testTag("secretary.context.save")) {
            Text(if (busy) "保存中…" else "保存并用于下次委托")
        }
    }
    if (naming) {
        var name by remember { mutableStateOf("") }
        SoftwareAlertDialog(onDismissRequest = { naming = false }, title = { Text("另存上下文预设") },
            text = { OutlinedTextField(name, { name = it.take(80) }, singleLine = true,
                label = { Text("预设名称") }, modifier = Modifier.testTag("secretary.preset.name")) },
            confirmButton = { TextButton({
                naming = false
                persist(draft.saveSecretaryPreset(name))
            }, enabled = !busy && !stale && name.isNotBlank() && name.none(Char::isISOControl)) { Text("保存并启用") } },
            dismissButton = { TextButton({ naming = false }) { Text("取消") } })
    }
}
