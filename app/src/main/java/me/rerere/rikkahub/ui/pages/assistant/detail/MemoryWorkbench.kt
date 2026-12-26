package me.rerere.rikkahub.ui.pages.assistant.detail

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowDown01
import me.rerere.hugeicons.stroke.ArrowUp01
import me.rerere.hugeicons.stroke.ScanText
import me.rerere.hugeicons.stroke.Brain02
import me.rerere.hugeicons.stroke.Search01
import me.rerere.rikkahub.ui.components.ui.SetGlassAction
import me.rerere.rikkahub.ui.components.ui.SetGlassSwitch
import me.rerere.rikkahub.data.ai.tools.memoryStages
import me.rerere.rikkahub.data.datastore.*
import me.rerere.rikkahub.ui.pages.setting.ModelPoolSheet
import me.rerere.rikkahub.data.datastore.routingForMemoryStage
import me.rerere.rikkahub.data.datastore.withDecisionPool
import me.rerere.rikkahub.data.datastore.withDecisionEffort
import me.rerere.rikkahub.ui.pages.setting.label
import me.rerere.rikkahub.ui.pages.setting.EffortDialog
import me.rerere.rikkahub.ui.pages.setting.labelText
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import me.rerere.rikkahub.ui.components.ai.ReasoningButton
import me.rerere.ai.provider.supportedReasoningLevels
import androidx.compose.ui.text.style.TextOverflow
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset

@Composable
internal fun MemoryWorkbench(library: String, settings: Settings, owner: String, update: ((Settings) -> Settings) -> Unit) {
    val p = Infoset.palette
    val t = Infoset.type
    var editStage by remember { mutableStateOf<ModelOperation?>(null) }
    var effortStage by remember { mutableStateOf<ModelOperation?>(null) }
    var editDecision by remember { mutableStateOf(false) }
    var effortDecision by remember { mutableStateOf(false) }
    val decisionSettings = settings.routingForMemoryStage(ModelOperation.MEMORY_ORGANIZE, "总决策")
    val decisionModel = decisionSettings.resolveModelCandidates(ModelOperation.MEMORY_ORGANIZE).firstOrNull()?.model
    val sync = settings.memorySync[library] ?: MemorySyncPolicy()
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("github_memory_sync_checkpoints", Context.MODE_PRIVATE) }
    val key = "status/$library"
    var status by remember(key) { mutableStateOf(prefs.getString(key, null)) }
    DisposableEffect(key, prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { sp, changed ->
            if (changed == key) status = sp.getString(key, null)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    fun change(block: (MemorySyncPolicy) -> MemorySyncPolicy) = update { it.updateMemorySync(library, block) }
    Column(Modifier.fillMaxWidth().background(p.paper, RoundedCornerShape(18.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        IText("忆脉处理", t.section)
        (listOf(ModelOperation.MEMORY) + memoryStages).forEach { stage ->
            val pool = settings.effectiveModelPool(stage)
            val available = settings.resolveModelCandidates(stage)
            val ordered = available.sortedBy { c ->
                pool?.priority?.indexOf(c.ref)?.takeIf { it >= 0 } ?: Int.MAX_VALUE
            }
            val first = ordered.firstOrNull()
            val name = first?.model?.let { it.displayName.ifBlank { it.modelId } } ?: "未选择"
            val range = settings.modelRoutingPolicy.effort[stage]
            val inherited = if (stage in listOf(ModelOperation.MEMORY_EXTRACT, ModelOperation.MEMORY_ORGANIZE))
                settings.modelRoutingPolicy.effort[ModelOperation.MEMORY] else null
            val glyph = when (stage) {
                ModelOperation.MEMORY_EXTRACT -> HugeIcons.ScanText
                ModelOperation.MEMORY_EMBED -> HugeIcons.Search01
                else -> HugeIcons.Brain02
            }
            CardGroup {
                item(
                    onClick = { editStage = stage },
                    leadingContent = { CardGroupIcon(glyph,
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer) },
                    headlineContent = { Text(stage.label()) },
                    supportingContent = { Text(
                        name + if (ordered.size > 1) " · 备用 ${ordered.size - 1}" else "",
                        style = MaterialTheme.typography.bodySmall,
                        autoSize = TextAutoSize.StepBased(minFontSize = 11.sp, maxFontSize = 14.sp),
                        maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                    trailingContent = {
                        if (stage == ModelOperation.MEMORY_EMBED) Icon(HugeIcons.ArrowRight01, null)
                        else TextButton({ effortStage = stage }) {
                            Text(range?.labelText() ?: inherited?.let { "继承 " + it.labelText() } ?: "思考 · 跟随",
                                style = MaterialTheme.typography.labelMedium, maxLines = 1)
                        }
                    },
                )
                if (stage == ModelOperation.MEMORY && first != null && range == null) item(
                    headlineContent = { Text("默认思考程度") },
                    trailingContent = {
                        ReasoningButton(
                            reasoningLevel = settings.memoryModelReasoningLevel,
                            levels = first.model.supportedReasoningLevels(),
                            onUpdateReasoningLevel = { level -> update { it.copy(memoryModelReasoningLevel = level) } },
                        )
                    },
                )
                if (stage == ModelOperation.MEMORY && settings.memoryModelId != null) item(
                    onClick = { update { it.withoutOperationModelPool(stage).copy(memoryModelId = null) } },
                    headlineContent = { Text("清除记忆默认值并跟随快速模型") },
                )
            }
        }
        CardGroup {
            item(onClick = { editDecision = true }, headlineContent = { Text("总决策") },
                supportingContent = { Text(decisionModel?.let { it.displayName.ifBlank { it.modelId } } ?: "无可用候选",
                    maxLines = 1, overflow = TextOverflow.Ellipsis) },
                trailingContent = { TextButton({ effortDecision = true }) {
                    Text(settings.modelRoutingPolicy.decisionEffort?.labelText() ?: "跟随整理")
                } })
        }
        HorizontalDivider(color = p.lineFaint)
        WakeNotePanel(owner)
        HorizontalDivider(color = p.lineFaint)
        MemoryCostPanel(settings)
        HorizontalDivider(color = p.lineFaint)
        LedgerControl(library)
        HorizontalDivider(color = p.lineFaint)
        var syncExpanded by androidx.compose.runtime.saveable.rememberSaveable(library) { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { syncExpanded = !syncExpanded }.heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically) {
            IText("GitHub 多端同步", t.title, Modifier.weight(1f))
            IText(if (sync.enabled) "已开启" else "未开启", t.label)
            Spacer(Modifier.width(4.dp))
            Icon(
                imageVector = if (syncExpanded) HugeIcons.ArrowUp01 else HugeIcons.ArrowDown01,
                contentDescription = if (syncExpanded) "收起同步设置" else "展开同步设置",
                modifier = Modifier.size(16.dp),
                tint = p.ink2,
            )
        }
        if (syncExpanded) {
            val home = org.koin.compose.koinInject<me.rerere.rikkahub.data.repository.DaddyHomeRepository>()
            val bindings by remember(home) { home.observeRepositoryBindings() }.collectAsState(initial = emptyList())
            var pickRepository by remember { mutableStateOf(false) }
            val chosen = bindings.find { it.id == sync.bindingId }
            Box {
                TextButton(onClick = { pickRepository = true }) {
                    Text(chosen?.let { "${it.owner}/${it.repository}" } ?: if (sync.bindingId == null) "默认仓库 · Aire-memory" else "重新选择仓库")
                }
                DropdownMenu(expanded = pickRepository, onDismissRequest = { pickRepository = false }) {
                    DropdownMenuItem(text = { Text("默认仓库 · Aire-memory") }, onClick = {
                        change { it.copy(bindingId = null) }; pickRepository = false
                    })
                    bindings.forEach { binding ->
                        DropdownMenuItem(text = { Text("${binding.owner}/${binding.repository}") }, onClick = {
                            change { it.copy(bindingId = binding.id) }; pickRepository = false
                        })
                    }
                }
            }
            var directory by remember(library, sync.directory) { mutableStateOf(sync.directory.orEmpty()) }
            val validDirectory = runCatching { syncDirectory(directory) }
            OutlinedTextField(value = directory, onValueChange = { directory = it }, singleLine = true,
                label = { Text("同步目录") }, placeholder = { Text(sync.copy(directory = null).root(library)) },
                isError = validDirectory.isFailure, modifier = Modifier.fillMaxWidth())
            if (directory != sync.directory.orEmpty()) TextButton(enabled = validDirectory.isSuccess,
                onClick = { change { it.copy(directory = validDirectory.getOrThrow()) }; directory = validDirectory.getOrNull().orEmpty() }) { Text("保存目录") }
            IText("空闲时上传和下载所选类别。两端同时修改的文件会保留，供核对。", t.bodySmall)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IText("空闲同步", t.title, Modifier.weight(1f))
                SetGlassSwitch(checked = sync.enabled, enabled = sync.categories.isNotEmpty() || sync.enabled,
                    onCheckedChange = { enabled -> change { it.copy(enabled = enabled) } })
            }
            (sync.categories + MemorySyncCategory.entries).distinct().forEach { category ->
                val selected = category in sync.categories
                Row(Modifier.fillMaxWidth().toggleable(value = selected, role = Role.Checkbox) { checked ->
                    change { current ->
                        val next = if (checked) (current.categories + category).distinct() else current.categories - category
                        current.copy(categories = next, enabled = current.enabled && next.isNotEmpty())
                    }
                }.heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = selected, onCheckedChange = null)
                    IText(category.label, t.body, Modifier.weight(1f).padding(start = 10.dp))
                    if (selected) IText("优先级 ${sync.categories.indexOf(category) + 1}", t.label)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally)) {
                HourChoice("开始", sync.startHour) { hour -> change { it.copy(startHour = hour) } }
                HourChoice("结束", sync.endHour) { hour -> change { it.copy(endHour = hour) } }
            }
        }
        status?.let { IText(it, t.bodySmall) }
    }
    if (effortDecision) {
        EffortDialog(ModelOperation.MEMORY_ORGANIZE, settings.modelRoutingPolicy.decisionEffort, { effortDecision = false }) { range ->
            update { it.withDecisionEffort(range) }
            effortDecision = false
        }
    }
    if (editDecision) {
        ModelPoolSheet(operation = ModelOperation.MEMORY_ORGANIZE, settings = decisionSettings, onDismiss = { editDecision = false },
            onReset = { update { it.withDecisionPool(null) }; editDecision = false },
            onSave = { refs -> update { it.withDecisionPool(refs) }; editDecision = false })
    }
    effortStage?.let { stage ->
        EffortDialog(stage, settings.modelRoutingPolicy.effort[stage], { effortStage = null }) { range ->
            update { it.withTaskEffort(stage, range) }
            effortStage = null
        }
    }
    editStage?.let { stage ->
        ModelPoolSheet(operation = stage, settings = settings, onDismiss = { editStage = null },
            onReset = { update { it.withoutOperationModelPool(stage) }; editStage = null },
            onSave = { refs -> update { it.saveTaskOrder(stage, refs) }; editStage = null })
    }
}

@Composable
private fun HourChoice(title: String, hour: Int, select: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) { Text("$title %02d:00".format(hour)) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (i in 0..23) DropdownMenuItem(text = { Text("%02d:00".format(i)) },
                onClick = { select(i); open = false })
        }
    }
}
