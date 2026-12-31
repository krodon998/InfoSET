package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.key
import me.rerere.rikkahub.data.ai.ContextConfiguration
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.data.ai.ContextPreset
import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun ContextPresetChip(
    preset: ContextPreset,
    active: Boolean,
    enabled: Boolean,
    version: Int,
    onSelect: () -> Unit,
    onRename: (String) -> Unit,
    onExport: (() -> Unit)?,
    onDelete: () -> Unit,
    deleteNote: String = "基础插槽和其他预设都会保留，可通过「恢复上一版」撤销。",
    baseLabel: String = "当前配置",
) {
    var popup by rememberSaveable(preset.id, version) { mutableStateOf("") }
    var name by rememberSaveable(preset.id, version) { mutableStateOf(preset.name) }
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    val id = "context.preset.${preset.id}"
    Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
        Surface(
            shape = shape,
            color = if (active) colors.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent,
            contentColor = if (active) colors.onSecondaryContainer else colors.onSurfaceVariant,
            border = if (active) null else BorderStroke(1.dp, colors.outlineVariant),
            modifier = Modifier.clip(shape).testTag(id).semantics { selected = active }
                .combinedClickable(
                    enabled = enabled, role = Role.Button, onClick = onSelect,
                    onLongClickLabel = "管理预设", onLongClick = { popup = "menu" },
                ),
        ) {
            Text(
                preset.name, style = MaterialTheme.typography.labelLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 240.dp).padding(horizontal = 16.dp, vertical = 7.dp),
            )
        }
        DropdownMenu(expanded = popup == "menu", onDismissRequest = { popup = "" }) {
            DropdownMenuItem(
                text = { Text("重命名") }, modifier = Modifier.testTag("$id.rename"),
                onClick = { name = preset.name; popup = "rename" },
            )
            if (onExport != null) DropdownMenuItem(
                text = { Text("导出 Markdown（.md）") }, modifier = Modifier.testTag("$id.export"),
                onClick = { popup = ""; onExport() },
            )
            DropdownMenuItem(
                text = { Text("删除预设", color = colors.error) }, modifier = Modifier.testTag("$id.delete"),
                onClick = { popup = "delete" },
            )
        }
    }
    if (popup == "rename") {
        val trimmed = name.trim()
        val valid = trimmed.isNotEmpty() && trimmed != preset.name && trimmed.none(Char::isISOControl)
        SoftwareAlertDialog(
            onDismissRequest = { popup = "" },
            title = { Text("重命名预设") },
            text = {
                OutlinedTextField(
                    value = name, onValueChange = { if (it.length <= 80) name = it },
                    singleLine = true, label = { Text("预设名称") },
                    supportingText = { Text("${name.length}/80") },
                    modifier = Modifier.fillMaxWidth().testTag("$id.name"),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = enabled && valid, modifier = Modifier.testTag("$id.confirmRename"),
                    onClick = { popup = ""; onRename(trimmed) },
                ) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { popup = "" }) { Text("取消") } },
        )
    }
    if (popup == "delete") {
        SoftwareAlertDialog(
            onDismissRequest = { popup = "" },
            title = { Text("删除预设「${preset.name}」？") },
            text = {
                Column {
                    if (active) Text("删除后将回到「$baseLabel」。")
                    Text(deleteNote)
                }
            },
            confirmButton = {
                TextButton(
                    enabled = enabled, modifier = Modifier.testTag("$id.confirmDelete"),
                    onClick = { popup = ""; onDelete() },
                ) { Text("删除", color = colors.error) }
            },
            dismissButton = { TextButton(onClick = { popup = "" }) { Text("取消") } },
        )
    }
}

/** Shared selector for the full narration workbench and the capability-limited secretary projection. */
@Composable
internal fun ContextPresetPicker(
    configuration: ContextConfiguration, enabled: Boolean, baseLabel: String = "当前配置",
    onSelect: (String?) -> Unit, onRename: (String, String) -> Unit,
    onDelete: (String) -> Unit, onExport: ((String) -> Unit)? = null,
    deleteNote: String = "基础插槽和其他预设都会保留，可通过「恢复上一版」撤销。",
) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = configuration.activePresetId == null, enabled = enabled,
            onClick = { onSelect(null) }, label = { Text(baseLabel) },
            modifier = Modifier.testTag("context.preset.default"))
        configuration.presets.forEach { preset -> key(preset.id) {
            ContextPresetChip(preset, configuration.activePresetId == preset.id, enabled, configuration.version,
                onSelect = { onSelect(preset.id) }, onRename = { onRename(preset.id, it) },
                onExport = onExport?.let { action -> { action(preset.id) } },
                onDelete = { onDelete(preset.id) }, deleteNote = deleteNote, baseLabel = baseLabel)
        } }
    }
}
