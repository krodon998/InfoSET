package me.rerere.rikkahub.ui.pages.assistant.detail

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowDown01
import me.rerere.hugeicons.stroke.ArrowUp01
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.ui.components.ui.CardGroup

internal enum class OrganizationPanel { TAGS, GALAXIES }

@Composable
internal fun OrganizationSwitches(
    selected: OrganizationPanel?,
    select: (OrganizationPanel?) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)) {
        for (panel in OrganizationPanel.entries) {
            val expanded = panel == selected
            FilterChip(
                selected = expanded,
                onClick = { select(if (expanded) null else panel) },
                modifier = Modifier.testTag("memory.organize.${panel.name.lowercase()}"),
                label = { Text(if (panel == OrganizationPanel.TAGS) "原子标签" else "星系整理") },
                trailingIcon = {
                    Icon(
                        if (expanded) HugeIcons.ArrowUp01 else HugeIcons.ArrowDown01,
                        if (expanded) "收起" else "展开",
                        Modifier.size(16.dp),
                    )
                },
            )
        }
    }
}

internal fun normalizedAtomTags(text: String) = text.split(',', '，')
    .map { it.trim().removePrefix("#").trim() }.filter { it.isNotEmpty() }.distinct()

@Composable
internal fun InlineAtomTags(tags: List<String>, cancel: () -> Unit, save: (List<String>) -> Unit) {
    var value by remember(tags) { mutableStateOf(tags.joinToString("，")) }
    BackHandler(onBack = cancel)
    Column(Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = value,
            onValueChange = { value = it },
            label = { Text("用逗号分隔标签") },
            modifier = Modifier.fillMaxWidth().testTag("memory.tags.input"),
            maxLines = 3,
        )
        Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = cancel) { Text("取消") }
            TextButton(
                onClick = { save(normalizedAtomTags(value)) },
                modifier = Modifier.testTag("memory.tags.save"),
            ) { Text("保存") }
        }
    }
}

internal fun editableAtoms(atoms: List<MemoryAtom>, query: String, sourceWindow: String?, includeLedger: Boolean = false,
    explicitTagSearchOnly: Boolean = false): List<MemoryAtom> {
    val term = query.trim().removePrefix("#").trim()
    val matches = atoms.filter { atom ->
        atom.state != MemoryAtomState.TOMBSTONED &&
            (includeLedger || atom.sourceKind != AtomicMemoryRepository.MARKDOWN_SOURCE) &&
            (if (explicitTagSearchOnly && query.trim().startsWith("#"))
                atom.tags.any { tag -> tag.contains(term, true) }
            else atom.statement.contains(term, true) || (!explicitTagSearchOnly && atom.tags.any { tag -> tag.contains(term, true) }))
    }
    if (sourceWindow.isNullOrBlank()) return matches
    // A merged atom may have other sources. Keep the entire library searchable.
    val (local, rest) = matches.partition {
        it.sourceKind == AtomicMemoryRepository.CHAT_SOURCE &&
            it.sourceRef?.substringBefore('#') == sourceWindow
    }
    return local + rest
}

@Composable
internal fun AtomTagEditor(atoms: List<MemoryAtom>, sourceWindow: String?, save: (MemoryAtom) -> Unit) {
    var query by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<String?>(null) }
    var limit by remember(query) { mutableIntStateOf(6) }
    val matches = remember(query, atoms, sourceWindow) { editableAtoms(atoms, query, sourceWindow) }
    OutlinedTextField(
        query, { query = it; editing = null },
        label = { Text(if (sourceWindow == null) "按原话或标签找原子" else "搜索全部原子 · 此窗口优先") },
        singleLine = true, modifier = Modifier.fillMaxWidth().testTag("memory.tags.search"),
    )
    if (matches.isEmpty()) {
        Text(if (query.isBlank()) "还没有可打标的原子记忆" else "找不到符合条件的原子记忆",
            style = MaterialTheme.typography.bodySmall)
    } else CardGroup {
        matches.take(limit).forEach { atom ->
            if (editing == atom.id) {
                formItem(headlineContent = { Text(atom.statement, maxLines = 4, overflow = TextOverflow.Ellipsis) }) {
                    key(atom.id, atom.updatedAt) {
                        InlineAtomTags(atom.tags, cancel = { editing = null }) { tags ->
                            save(atom.copy(tags = tags))
                            editing = null
                        }
                    }
                }
            } else item(
                onClick = { editing = atom.id },
                headlineContent = { Text(atom.statement, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                supportingContent = {
                    Text(atom.tags.joinToString("  ") { "#$it" }.ifEmpty { "添加标签" },
                        maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.primary)
                },
                trailingContent = { Text("›") },
            )
        }
    }
    if (limit < matches.size) TextButton(onClick = { limit += 12 }) { Text("更多原子") }
}
