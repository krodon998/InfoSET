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
import me.rerere.rikkahub.ui.pages.setting.ModelSelectionPage
import me.rerere.rikkahub.ui.pages.setting.TaskProfileBudgetEditor
import me.rerere.rikkahub.ui.pages.setting.taskLabel
import kotlin.uuid.Uuid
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MemoryWorkbench(library: String, settings: Settings, owner: String, update: ((Settings) -> Settings) -> Unit) {
    val p = Infoset.palette
    val t = Infoset.type
    val actor = runCatching { Uuid.parse(owner) }.getOrNull()?.takeIf { id -> settings.assistants.any { it.id == id } }
        ?: return
    var editStage by remember(owner) { mutableStateOf<TaskModelKey?>(null) }
    var effortStage by remember(owner) { mutableStateOf<TaskModelKey?>(null) }
    var budgetStage by remember(owner) { mutableStateOf<TaskModelKey?>(null) }
    val groups = listOf(
        "原子" to listOf(TaskModelKey.MEMORY_DEFAULT, TaskModelKey.ATOM_EXTRACT, TaskModelKey.MEMORY_BATCH_EXTRACT),
        "星系" to listOf(TaskModelKey.GALAXY_ASSIGN, TaskModelKey.GALAXY_NAME, TaskModelKey.GALAXY_REVIEW,
            TaskModelKey.MEMORY_ORGANIZE, TaskModelKey.GALAXY_LEDGER),
        "决策" to listOf(TaskModelKey.MEMORY_DECISION),
        "做梦" to listOf(TaskModelKey.DREAM),
        "召回" to listOf(TaskModelKey.MEMORY_EMBED, TaskModelKey.SEGMENT_REWRITE),
    )
    Column(Modifier.fillMaxWidth().background(p.paper, RoundedCornerShape(18.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        IText("记忆模型配置", t.section)
        groups.forEach { (label, keys) ->
            Text(label, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall)
            keys.forEach { stage ->
                val route = settings.routingForTaskProfile(actor, stage.operation, stage.name, "")
                val pool = route.effectiveModelPool(stage.operation)
                val ordered = route.resolveModelCandidates(stage.operation).sortedBy { c ->
                    pool?.priority?.indexOf(c.ref)?.takeIf { it >= 0 } ?: Int.MAX_VALUE
                }
                val first = ordered.firstOrNull()
                val name = first?.model?.let { it.displayName.ifBlank { it.modelId } } ?: "未选择"
                val range = route.modelRoutingPolicy.effort[stage.operation]
                val inherited = if (stage.operation in listOf(ModelOperation.MEMORY_EXTRACT, ModelOperation.MEMORY_ORGANIZE))
                    route.modelRoutingPolicy.effort[ModelOperation.MEMORY] else null
                val glyph = when (stage.operation) {
                    ModelOperation.MEMORY_EXTRACT -> HugeIcons.ScanText
                    ModelOperation.MEMORY_EMBED -> HugeIcons.Search01
                    else -> HugeIcons.Brain02
                }
                CardGroup {
                    item(onClick = { editStage = stage },
                        leadingContent = { CardGroupIcon(glyph,
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer) },
                        headlineContent = { Text(stage.taskLabel()) },
                        supportingContent = { Text(name + if (ordered.size > 1) " · 备用 ${ordered.size - 1}" else "",
                            style = MaterialTheme.typography.bodySmall,
                            autoSize = TextAutoSize.StepBased(minFontSize = 11.sp, maxFontSize = 14.sp),
                            maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                        trailingContent = {
                            if (stage == TaskModelKey.MEMORY_EMBED) Icon(HugeIcons.ArrowRight01, null)
                            else TextButton({ effortStage = stage }) {
                                Text(range?.labelText() ?: inherited?.let { "继承 " + it.labelText() } ?: "思考 · 跟随",
                                    style = MaterialTheme.typography.labelMedium, maxLines = 1)
                            }
                        })
                    if (stage == TaskModelKey.MEMORY_DEFAULT && settings.memoryModelId != null) item(
                        onClick = { update { it.withoutOperationModelPool(ModelOperation.MEMORY)
                            .copy(memoryModelId = null).withTaskProfilePool(actor, stage, null) } },
                        headlineContent = { Text("清除记忆默认值并跟随快速模型") })
                }
            }
        }
    }
    effortStage?.let { stage ->
        val local = settings.localTaskModelProfile(actor, stage)
        EffortDialog(stage.operation, local.effort, { effortStage = null }, title = stage.taskLabel()) { range ->
            update { it.withTaskProfileEffort(actor, stage, range) }
            effortStage = null
        }
    }
    editStage?.let { stage ->
        ModalBottomSheet(onDismissRequest = { editStage = null; budgetStage = null }) {
            val route = settings.routingForTaskProfile(actor, stage.operation, stage.name, "")
            ModelSelectionPage(stage.operation, route,
                defaultSelected = settings.localTaskModelProfile(actor, stage).pool == null,
                onDismiss = { editStage = null },
                onReset = { update { it.withTaskProfilePool(actor, stage, null) }; editStage = null },
                onSave = { refs -> update { it.withTaskProfilePool(actor, stage, refs) }; editStage = null },
                onAdvanced = { budgetStage = stage })
        }
    }
    budgetStage?.let { stage ->
        TaskProfileBudgetEditor(settings, actor, stage, update, close = { budgetStage = null })
    }
}
