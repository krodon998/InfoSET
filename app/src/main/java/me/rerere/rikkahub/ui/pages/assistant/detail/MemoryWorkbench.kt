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
        IText("GitHub 同步仅接入长期记忆总账本。旧分项镜像已停止，历史远端文件保留；总账本目前支持读取与刷新，不自动写回。", t.bodySmall)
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
