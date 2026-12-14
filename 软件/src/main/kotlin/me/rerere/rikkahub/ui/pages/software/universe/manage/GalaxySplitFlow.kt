package me.rerere.rikkahub.ui.pages.software.universe.manage

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.data.memory.universe.GalaxySplitGroup
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseGalaxy
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseSnapshot
import me.rerere.rikkahub.ui.pages.software.universe.FolioAction
import me.rerere.rikkahub.ui.pages.software.universe.FolioDialog
import me.rerere.rikkahub.ui.pages.software.universe.FolioField
import me.rerere.rikkahub.ui.pages.software.visual.FadingColumn
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.Mono

@Composable
internal fun GalaxySplitFlow(
    source: UniverseGalaxy,
    snapshot: UniverseSnapshot,
    onConfirm: (groups: List<GalaxySplitGroup>, retireSource: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = Infoset.palette
    val t = Infoset.type
    val memberIds = remember(snapshot.version, source.id) { snapshot.membersByGalaxy[source.id].orEmpty() }
    val atomById = remember(snapshot.atoms) { snapshot.atoms.associateBy { it.id } }
    var retireSource by remember(source.id) { mutableStateOf(false) }
    var selected by remember(source.id) { mutableStateOf<Set<String>>(emptySet()) }
    var firstName by remember(source.id) { mutableStateOf("") }
    var firstDescription by remember(source.id) { mutableStateOf("") }
    var secondName by remember(source.id) { mutableStateOf("") }
    val canConfirm =
        if (retireSource) {
            memberIds.size >= 2 && selected.isNotEmpty() && selected.size < memberIds.size && firstName.isNotBlank() &&
                secondName.isNotBlank()
        } else {
            selected.isNotEmpty() && selected.size < memberIds.size && firstName.isNotBlank()
        }
    FolioDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("memory.galaxy.split-flow"),
        title = { IText("拆分 Galaxy", t.title, color = p.ink) },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FolioAction(
                        (if (!retireSource) "● " else "○ ") + "分出",
                        { retireSource = false },
                        modifier = Modifier.testTag("memory.galaxy.split.spin-off"),
                    )
                    FolioAction(
                        (if (retireSource) "● " else "○ ") + "完整拆分",
                        { retireSource = true },
                        modifier = Modifier.testTag("memory.galaxy.split.full"),
                    )
                }
                IText(
                    if (retireSource) "全部成员会分到两个新 Galaxy，原 Galaxy 进入已拆分状态。" else "只把选中的成员分出，原 Galaxy 继续使用。",
                    t.bodySmall,
                    color = p.ink2,
                )
                FolioField(
                    value = firstName,
                    onValueChange = { firstName = it },
                    label = "新 Galaxy 名称",
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("memory.galaxy.split.name1"),
                )
                FolioField(
                    value = firstDescription,
                    onValueChange = { firstDescription = it },
                    label = "说明（可选）",
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                    maxLines = 3,
                )
                if (retireSource) {
                    FolioField(
                        value = secondName,
                        onValueChange = { secondName = it },
                        label = "另一新 Galaxy 名称",
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("memory.galaxy.split.name2"),
                    )
                }
                Mono("已选 ${selected.size} / ${memberIds.size} 颗", color = p.ink2, micro = true)
                FadingColumn(
                    Modifier.fillMaxWidth().heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(memberIds, key = { it }) { atomId ->
                        val atom = atomById[atomId]
                        val title =
                            atom?.topic?.takeIf(String::isNotBlank)
                                ?: atom?.statement?.lineSequence()?.firstOrNull().orEmpty().ifBlank { "记忆" }
                        FolioAction(
                            (if (atomId in selected) "✓ " else "○ ") + title,
                            { selected = if (atomId in selected) selected - atomId else selected + atomId },
                            modifier = Modifier.testTag("memory.galaxy.split.atom/$atomId"),
                        )
                    }
                }
                IText(
                    if (retireSource) "执行前：影响 ${memberIds.size} 颗，原 Galaxy 会退休，新建 2 个 Galaxy。" else "执行前：影响 ${selected.size} 颗，原 Galaxy 保持使用中，新建 1 个 Galaxy。",
                    t.bodySmall,
                    color = p.ink2,
                )
            }
        },
        confirmButton = {
            FolioAction(
                if (retireSource) "确认拆分" else "确认分出",
                {
                    val first = GalaxySplitGroup(
                        name = firstName.trim(),
                        description = firstDescription.trim().takeIf(String::isNotEmpty),
                        atomIds = selected,
                    )
                    val groups =
                        if (retireSource) {
                            listOf(
                                first,
                                GalaxySplitGroup(
                                    name = secondName.trim(),
                                    atomIds = (memberIds.toSet() - selected),
                                ),
                            )
                        } else {
                            listOf(first)
                        }
                    onConfirm(groups, retireSource)
                },
                enabled = canConfirm,
                modifier = Modifier.testTag("memory.galaxy.split.confirm"),
            )
        },
        dismissButton = { FolioAction("取消", onDismiss) },
    )
}
