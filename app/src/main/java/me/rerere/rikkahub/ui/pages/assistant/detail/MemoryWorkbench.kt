package me.rerere.rikkahub.ui.pages.assistant.detail

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import me.rerere.rikkahub.data.ai.tools.memoryStages
import me.rerere.rikkahub.data.datastore.*
import me.rerere.rikkahub.ui.pages.setting.ModelPoolSheet
import me.rerere.rikkahub.ui.pages.setting.label
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset

@Composable
internal fun MemoryWorkbench(library: String, settings: Settings, update: ((Settings) -> Settings) -> Unit) {
    val p = Infoset.palette
    val t = Infoset.type
    var editStage by remember { mutableStateOf<ModelOperation?>(null) }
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
        for (stage in memoryStages) {
            val pool = settings.effectiveModelPool(stage)
            val available = settings.resolveModelCandidates(stage)
            val ordered = available.sortedBy { c -> pool?.priority?.indexOf(c.ref)?.takeIf { it >= 0 } ?: Int.MAX_VALUE }
            Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { editStage = stage }.padding(vertical = 8.dp)) {
                IText(stage.label(), t.title)
                val detail = when {
                    ordered.isEmpty() -> "选择候选模型"
                    pool?.priority.isNullOrEmpty() -> ordered.joinToString("、") { it.model.displayName } + " · 运行时选择"
                    else -> ordered.mapIndexed { i, c -> (if (i == 0) "首选 " else "备用 ") + c.model.displayName }.joinToString(" · ")
                }
                IText(detail, t.bodySmall, color = p.ink2)
            }
        }
        HorizontalDivider(color = p.lineFaint)
        IText("GitHub 长期账本", t.section)
        IText("空闲时写入 Aire-memory 绑定目录下的 InfoSET/忆脉/$library", t.bodySmall)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IText("空闲同步", t.title, Modifier.weight(1f))
            Switch(checked = sync.enabled, enabled = sync.categories.isNotEmpty() || sync.enabled,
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
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            HourChoice("开始", sync.startHour) { hour -> change { it.copy(startHour = hour) } }
            HourChoice("结束", sync.endHour) { hour -> change { it.copy(endHour = hour) } }
        }
        status?.let { IText(it, t.bodySmall) }
    }
    editStage?.let { stage ->
        ModelPoolSheet(operation = stage, settings = settings, onDismiss = { editStage = null },
            onReset = { update { it.withoutOperationModelPool(stage) }; editStage = null },
            onSave = { refs -> update { it.withOperationModelPool(stage, refs) }; editStage = null })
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
