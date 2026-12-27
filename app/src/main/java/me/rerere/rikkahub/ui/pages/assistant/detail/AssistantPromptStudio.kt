package me.rerere.rikkahub.ui.pages.assistant.detail

import kotlinx.coroutines.launch
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import me.rerere.rikkahub.ui.components.ui.InkTab
import me.rerere.rikkahub.ui.components.ui.CardGroup
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.util.Locale
import me.rerere.rikkahub.data.ai.ContextComposer
import me.rerere.rikkahub.data.ai.NARRATION_PERSPECTIVE
import me.rerere.rikkahub.data.ai.prompts.*
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.TaskModelKey
import me.rerere.rikkahub.ui.pages.setting.TaskProfileContextEditor
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.PromptBook
import me.rerere.rikkahub.ui.pages.setting.ContextWorkbenchPage
import me.rerere.rikkahub.ui.pages.software.SoftwareVisualHost
import me.rerere.rikkahub.ui.pages.software.visual.RoundSearch
import me.rerere.rikkahub.ui.pages.software.visual.SearchCapsule
import me.rerere.rikkahub.ui.pages.software.visual.SearchHeader

@Composable
internal fun AssistantPromptStudio(
    actor: Assistant, settings: Settings, vm: AssistantDetailVM,
    active: Boolean = true, onContextVisible: (Boolean) -> Unit = {}, narration: @Composable () -> Unit,
) {
    val tabs = if (actor.isSecretary) listOf("工作指令", "上下文编排") else listOf("叙说与模板", "上下文编排", "任务提示词")
    val pager = rememberPagerState { tabs.size }
    var secretaryContext by remember(actor.id) { mutableStateOf(false) }
    LaunchedEffect(active, pager.currentPage, actor.isSecretary) {
        onContextVisible(active && pager.currentPage == 1 && !actor.isSecretary)
    }
    DisposableEffect(Unit) { onDispose { onContextVisible(false) } }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            val scope = rememberCoroutineScope()
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp)
                .background(MaterialTheme.colorScheme.surfaceContainer, androidx.compose.foundation.shape.RoundedCornerShape(17.dp))
                .padding(3.dp).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                tabs.forEachIndexed { index, label ->
                    val activeTab = pager.currentPage == index
                    Surface(onClick = { scope.launch { pager.animateScrollToPage(index) } },
                        modifier = Modifier.weight(1f).semantics { selected = activeTab },
                        color = if (activeTab) MaterialTheme.colorScheme.surface else androidx.compose.ui.graphics.Color.Transparent,
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                        shadowElevation = if (activeTab) 1.dp else 0.dp) {
                        Box(Modifier.heightIn(min = 44.dp), contentAlignment = Alignment.Center) {
                            Text(label, style = MaterialTheme.typography.labelLarge,
                                color = if (activeTab) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.Top, beyondViewportPageCount = (tabs.size - 1).coerceAtLeast(0),
            userScrollEnabled = false) { tab ->
            when (tab) {
                0 -> narration()
                1 -> if (actor.isSecretary) {
                    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("只给秘书的受托工作配置说明，不读取叙说或私人记忆。")
                        Button({ secretaryContext = true }) { Text("编辑秘书上下文编排") }
                    }
                    if (secretaryContext) TaskProfileContextEditor(settings, actor.id, TaskModelKey.SECRETARY,
                        update = { edit -> vm.updateSettings(edit) }, close = { secretaryContext = false })
                } else ContextWorkbenchPage(forAssistant = actor.id)
                else -> TaskPrompts(actor, settings, vm, TaskPrompt.entries.filterNot { it.group == "记忆" || it == TaskPrompt.COMPRESSION }.toSet(), active = active && pager.currentPage == 2)
            }
        }
    }
}

@Composable
internal fun MemoryTaskPromptEditor(actor: Assistant, settings: Settings, vm: AssistantDetailVM) =
    TaskPrompts(actor, settings, vm, TaskPrompt.entries.filter { it.group == "记忆" }.toSet(), standalone = false)

@Composable
internal fun CompressionTaskPromptEditor(actor: Assistant, settings: Settings, vm: AssistantDetailVM) =
    TaskPrompts(actor, settings, vm, setOf(TaskPrompt.COMPRESSION))

@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun TaskPrompts(actor: Assistant, settings: Settings, vm: AssistantDetailVM, tasks: Set<TaskPrompt>, standalone: Boolean = true, active: Boolean = true) {
    var editing by remember { mutableStateOf<TaskPrompt?>(null) }
    var contextTask by remember { mutableStateOf<TaskModelKey?>(null) }
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    val canSearch = tasks.size > 1
    BackHandler(enabled = searching && active) { searching = false; query = "" }
    LaunchedEffect(active) { if (!active) { searching = false; query = "" } }
    val book = actor.promptBook
    val taskKeys = tasks.mapTo(hashSetOf()) { it.name }
    fun write(revision: Long, change: (PromptBook) -> PromptBook) {
        vm.updateSettings { current ->
            val target = current.assistants.single { it.id == actor.id }
            check(target.promptBook.revision == revision) { "提示词已更新，请重新打开这项任务" }
            val before = target.promptBook
            val changed = change(before)
            check(changed.values.filterKeys { it !in taskKeys } == before.values.filterKeys { it !in taskKeys }) {
                "不可修改此页面之外的任务提示词"
            }
            val next = target.copy(promptBook = changed)
            current.copy(assistants = current.assistants.map { if (it.id == target.id) next else it })
        }
    }
    Column((if (standalone) Modifier.fillMaxSize().verticalScroll(rememberScrollState()) else Modifier.fillMaxWidth()).padding(16.dp).testTag("agent.task-prompts"),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SearchHeader(active = searching && canSearch) { open ->
            SoftwareVisualHost {
                if (open) {
                    SearchCapsule(query, { query = it }, "查找任务",
                        { searching = false; query = "" }, active = searching,
                        clearLabel = "清除搜索", showClose = false, collapseOnEmpty = true)
                } else {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("任务提示词", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        if (canSearch) RoundSearch("查找任务") { searching = true }
                    }
                }
            }
        }
        val matches = TaskPrompt.entries.filter { it in tasks && (it.group + it.title).contains(query.trim(), true) }
        if (matches.isEmpty()) Text("没有匹配的任务", style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        matches.groupBy { it.group }.forEach { (group, rows) ->
            CardGroup(title = { Text(group) }) {
                rows.forEach { task ->
                    val custom = task.name in book.values
                    item(
                        modifier = Modifier.testTag("agent.task-prompt." + task.name),
                        headlineContent = { Text(task.title) },
                        trailingContent = {
                            Text(if (custom) "已自定义" else "沿用默认", style = MaterialTheme.typography.labelMedium,
                                color = if (custom) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        },
                        onClick = { editing = task },
                    )
                }
            }
        }
        Spacer(Modifier.height(32.dp))
    }
    editing?.let { task -> key(task) {
        val initial = remember { book.revision }
        val original = remember { task.original(settings) }
        var draft by remember { mutableStateOf(task.text(actor, settings)) }
        var preview by remember { mutableStateOf(false) }
        var midTurn by remember { mutableStateOf(false) }
        Dialog(onDismissRequest = { editing = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(task.title, style = MaterialTheme.typography.titleLarge)
                    Text(task.help(), style = MaterialTheme.typography.bodySmall)
                    task.profileKey()?.let { taskKey ->
                        TextButton({ contextTask = taskKey }) { Text("本任务上下文编排") }
                    }
                    if (task == TaskPrompt.COMPRESSION) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(preview, { preview = !preview }, label = { Text("系统指令预览") })
                            if (preview) FilterChip(midTurn, { midTurn = !midTurn }, label = { Text("轮中压缩") })
                        }
                    }
                    val shown = remember(preview, draft, midTurn) {
                        if (preview) buildCompressPrompt("", Locale.getDefault().displayName, midTurn, draft) +
                            "\n" + NARRATION_PERSPECTIVE else draft
                    }
                    OutlinedTextField(shown, { if (!preview) draft = it }, Modifier.fillMaxWidth().weight(1f),
                        readOnly = preview, label = { Text(if (preview) "不含原话和本次附言" else "任务正文") })
                    Text("约 ${ContextComposer.estimateTextTokens(shown)} tokens", style = MaterialTheme.typography.labelSmall)
                    if (book.revision != initial) Text("提示词已变更，请重新打开。", color = MaterialTheme.colorScheme.error)
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                        TextButton({ editing = null }) { Text("取消") }
                        TextButton({ draft = original; preview = false }) { Text("恢复默认") }
                        Button({
                            val value = draft.takeUnless { it == original }
                            write(initial) { it.editStandalone(task.name, value) }
                            editing = null
                        }, enabled = draft.isNotBlank() && draft.length <= 64000 && initial == book.revision) {
                            Text("保存")
                        }
                    }
                }
            }
        }
    } }
    contextTask?.let { task -> TaskProfileContextEditor(settings, actor.id, task,
        update = { edit -> vm.updateSettings(edit) }, close = { contextTask = null }) }
}

private fun TaskPrompt.profileKey(): TaskModelKey? = when (this) {
    TaskPrompt.COMPRESSION -> TaskModelKey.COMPRESSION
    TaskPrompt.TITLE -> TaskModelKey.TITLE
    TaskPrompt.SUGGEST -> TaskModelKey.SUGGESTION
    TaskPrompt.TRANSLATE -> TaskModelKey.TRANSLATION
    TaskPrompt.OCR -> TaskModelKey.OCR
    TaskPrompt.NUDGE -> TaskModelKey.BACKGROUND
    TaskPrompt.WINDOW -> TaskModelKey.ATOM_EXTRACT
    TaskPrompt.EXTRACT -> TaskModelKey.MEMORY_BATCH_EXTRACT
    TaskPrompt.ORGANIZE, TaskPrompt.FULL -> TaskModelKey.MEMORY_ORGANIZE
    TaskPrompt.DREAM -> TaskModelKey.DREAM
    TaskPrompt.ASSIGN -> TaskModelKey.GALAXY_ASSIGN
    TaskPrompt.NAMING -> TaskModelKey.GALAXY_NAME
    TaskPrompt.AUDIT, TaskPrompt.REVIEW -> TaskModelKey.GALAXY_REVIEW
    TaskPrompt.LEDGER -> TaskModelKey.GALAXY_LEDGER
    TaskPrompt.DECISION -> TaskModelKey.MEMORY_DECISION
    TaskPrompt.SEGMENT -> TaskModelKey.SEGMENT_REWRITE
    else -> null // private tasks retain their isolated pinned route and prompt text.
}

private fun TaskPrompt.help() = when (this) {
    TaskPrompt.COMPRESSION -> "保留七个英文标题。{{locale}} 取设备语言。预览包含固定叙说规范，原话单独发送。"
    TaskPrompt.TITLE, TaskPrompt.SUGGEST -> "{content} 为最近消息，{locale} 为设备语言。"
    TaskPrompt.TRANSLATE -> "{source_text} 为原文，{target_lang} 为目标语言。专用翻译接口沿用自身协议。"
    TaskPrompt.OCR -> "不支持直接读图时，图片随识别指令发送。"
    TaskPrompt.NUDGE -> "只返回 REST、LOOK_ROOM 或 CHECK_TASKS。"
    TaskPrompt.LEDGER, TaskPrompt.DECISION -> "编辑筛选目标。系统附加可见资料、字数限制和返回格式。"
    TaskPrompt.PRIVATE_ORGANIZE -> "{{fields}} 为获准整理的字段。保留 JSON 返回格式。"
    else -> if (group == "私库") "只使用获准的私库模型和资料。请保留原输出格式。"
        else "仅编辑此项任务指令。背景、证据和工具由任务按权限装配，请保留输出格式。"
}
