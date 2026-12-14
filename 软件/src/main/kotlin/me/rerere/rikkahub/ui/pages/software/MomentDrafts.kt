package me.rerere.rikkahub.ui.pages.software

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.ui.pages.software.visual.FadingColumn
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.Mono
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun MomentDraftBox(
    vm: SoftwareHomeVM,
    authorLabel: String,
    files: FilesManager?,
    hasComposerContent: Boolean,
    onContinue: () -> Unit,
) {
    val drafts by vm.drafts.collectAsStateWithLifecycle(initialValue = emptyList())
    val editingId by vm.editingDraftId.collectAsStateWithLifecycle()
    val editingScheduledAt by vm.editingScheduledAt.collectAsStateWithLifecycle()
    var open by rememberSaveable { mutableStateOf(false) }

    QuietAction(
        if (drafts.isEmpty()) "草稿箱" else "草稿箱 · ${drafts.size}",
        { open = true },
        enabled = !vm.draftBusy && !vm.publishing,
    )

    if (!open) return
    AlertDialog(
        containerColor = Infoset.palette.paper,
        onDismissRequest = { if (!vm.draftBusy) open = false },
        title = { IText("草稿箱", Infoset.type.title) },
        text = {
            Column {
                if (hasComposerContent && editingScheduledAt == null) {
                    QuietAction(
                        if (editingId == null) "保存当前内容" else "保存草稿修改",
                        { vm.saveDraft(authorLabel, files) },
                        enabled = !vm.draftBusy && !vm.publishing && !vm.importingVideo,
                    )
                }
                if (vm.draftFailed) IText("草稿操作失败，请重试。", Infoset.type.bodySmall)
                if (drafts.isEmpty()) {
                    IText("还没有保存的动态草稿。", Infoset.type.body)
                } else {
                    FadingColumn(Modifier.heightIn(max = 420.dp)) {
                        items(drafts, key = { it.id }) { row ->
                            Column {
                                Mono(draftTime.format(Date(row.updatedAt)), micro = true)
                                IText(row.body?.takeIf { it.isNotBlank() } ?: "附件草稿", Infoset.type.body, maxLines = 3)
                                QuietAction("继续编辑", {
                                    vm.loadDraft(row.id)
                                    open = false
                                    onContinue()
                                }, enabled = !vm.draftBusy)
                                QuietAction("直接发布", {
                                    vm.publishDraft(row.id)
                                }, enabled = !vm.draftBusy)
                                QuietAction("删除草稿", {
                                    vm.deleteDraft(row.id)
                                }, enabled = !vm.draftBusy, color = Infoset.palette.ink3)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { QuietAction("关闭", { open = false }, enabled = !vm.draftBusy) },
    )
}

private val draftTime = SimpleDateFormat("MM.dd HH:mm", Locale.getDefault())
