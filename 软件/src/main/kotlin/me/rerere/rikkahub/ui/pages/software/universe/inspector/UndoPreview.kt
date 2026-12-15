package me.rerere.rikkahub.ui.pages.software.universe.inspector

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.data.memory.universe.UndoPreviewUiModel
import me.rerere.rikkahub.ui.pages.software.universe.FolioAction
import me.rerere.rikkahub.ui.pages.software.universe.FolioDialog
import me.rerere.rikkahub.ui.pages.software.universe.FolioRule
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.Mono

@Composable
internal fun UndoPreview(
    preview: UndoPreviewUiModel,
    onDismiss: () -> Unit,
    onUndoDirect: (String) -> Unit,
    onUndoCascade: (String) -> Unit,
    onManualRestore: (String) -> Unit,
    actionError: String? = null,
) {
    val p = Infoset.palette
    val t = Infoset.type
    FolioDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("memory.inspector.undo-preview"),
        title = {
            IText(
                when (preview) {
                    is UndoPreviewUiModel.Direct -> "撤销这次变化"
                    is UndoPreviewUiModel.CascadeRequired -> "需要连锁撤销"
                    is UndoPreviewUiModel.Unavailable -> "当前不能直接撤销"
                },
                t.title,
                color = p.ink,
            )
        },
        text = {
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (preview.galaxyNames.isNotEmpty()) {
                    IText("涉及 " + preview.galaxyNames.joinToString("、"), t.bodySmall, color = p.ink2)
                }
                if (preview.affectedAtomCount > 0) {
                    Mono("影响 ${preview.affectedAtomCount} 颗记忆星", color = p.ink2, micro = true)
                }
                when (preview) {
                    is UndoPreviewUiModel.Direct ->
                        IText("撤销后会恢复到这次变化之前的 Galaxy 与归属状态。", t.body, color = p.ink)

                    is UndoPreviewUiModel.CascadeRequired -> {
                        FolioRule()
                        IText("之后还有 ${preview.laterChanges.size} 次改动依赖这次变化。", t.body, color = p.ink)
                        preview.laterChanges.forEach { change ->
                            IText("· ${change.headline}", t.bodySmall, color = p.ink2)
                        }
                    }

                    is UndoPreviewUiModel.Unavailable ->
                        IText(preview.reason, t.body, color = p.ink)
                }
                actionError?.takeIf(String::isNotBlank)?.let {
                    IText(it, t.bodySmall, color = p.ink2)
                }
            }
        },
        confirmButton = {
            when (preview) {
                is UndoPreviewUiModel.Direct ->
                    FolioAction(
                        "撤销",
                        { onUndoDirect(preview.changeId) },
                        modifier = Modifier.testTag("memory.inspector.undo.direct"),
                    )

                is UndoPreviewUiModel.CascadeRequired ->
                    FolioAction(
                        "一起撤销 ${preview.laterChanges.size + 1} 条",
                        { onUndoCascade(preview.changeId) },
                        modifier = Modifier.testTag("memory.inspector.undo.cascade"),
                    )

                is UndoPreviewUiModel.Unavailable ->
                    FolioAction(
                        "手动恢复",
                        { onManualRestore(preview.changeId) },
                        modifier = Modifier.testTag("memory.inspector.undo.manual"),
                    )
            }
        },
        dismissButton = { FolioAction("取消", onDismiss) },
    )
}
