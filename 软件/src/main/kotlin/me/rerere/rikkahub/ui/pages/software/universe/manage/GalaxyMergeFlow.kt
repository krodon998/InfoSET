package me.rerere.rikkahub.ui.pages.software.universe.manage

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseGalaxy
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseSnapshot
import me.rerere.rikkahub.ui.pages.software.universe.FolioAction
import me.rerere.rikkahub.ui.pages.software.universe.FolioDialog
import me.rerere.rikkahub.ui.pages.software.visual.FadingColumn
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.Mono

@Composable
internal fun GalaxyMergeFlow(
    source: UniverseGalaxy,
    snapshot: UniverseSnapshot,
    onConfirm: (UniverseGalaxy) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = Infoset.palette
    val t = Infoset.type
    var selected by remember(source.id) { mutableStateOf<UniverseGalaxy?>(null) }
    val targets = remember(snapshot.version, source.id) {
        snapshot.activeGalaxies.filter { it.id != source.id }
    }
    val affected = snapshot.membersByGalaxy[source.id].orEmpty().size
    FolioDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("memory.galaxy.merge-flow"),
        title = { IText("合并 Galaxy", t.title, color = p.ink) },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                IText("来源 · ${source.name}", t.body, color = p.ink)
                Mono("影响 $affected 颗记忆星", color = p.ink2, micro = true)
                IText("选择要并入的使用中 Galaxy。", t.bodySmall, color = p.ink2)
                FadingColumn(
                    Modifier.fillMaxWidth().heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    items(targets, key = { it.id }) { target ->
                        FolioAction(
                            (if (selected?.id == target.id) "● " else "○ ") + target.name,
                            { selected = target },
                            modifier = Modifier.testTag("memory.galaxy.merge.target/${target.id}"),
                        )
                    }
                }
                selected?.let { target ->
                    IText("确认后「${source.name}」会并入「${target.name}」。", t.bodySmall, color = p.ink2)
                    IText("旧名会保留为 alias，并把旧 Galaxy 重定向到目标。", t.bodySmall, color = p.ink2)
                }
            }
        },
        confirmButton = {
            selected?.let { target ->
                FolioAction(
                    "确认合并",
                    { onConfirm(target) },
                    modifier = Modifier.testTag("memory.galaxy.merge.confirm"),
                )
            }
        },
        dismissButton = { FolioAction("取消", onDismiss) },
    )
}
