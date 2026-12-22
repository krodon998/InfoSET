package me.rerere.rikkahub.ui.pages.software

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.rikkahub.ui.pages.software.universe.FolioDialog
import me.rerere.rikkahub.ui.pages.software.visual.FadingColumn
import me.rerere.rikkahub.ui.pages.software.visual.Glyph
import me.rerere.rikkahub.ui.pages.software.visual.GlyphIcon
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction

@Composable
internal fun MomentOwnerActions(
    enabled: Boolean,
    body: String?,
    hasMembers: Boolean,
    saveBody: (String, () -> Unit) -> Unit,
    remove: (Boolean) -> Unit,
) {
    var menu by rememberSaveable { mutableStateOf(false) }
    var confirm by rememberSaveable { mutableStateOf(false) }
    var draft by rememberSaveable { mutableStateOf<String?>(null) }
    QuietAction("管理动态", { menu = true }, enabled = enabled)
    if (menu) {
        FolioDialog(
            onDismissRequest = { menu = false },
            title = { IText("管理动态", Infoset.type.title) },
            modifier = Modifier.testTag("moment.owner.menu"),
            text = {
                Column {
                    QuietAction(
                        "编辑正文",
                        {
                            menu = false
                            draft = body.orEmpty()
                        },
                        Modifier.fillMaxWidth(),
                        enabled = enabled,
                        leading = { GlyphIcon(Glyph.Pen, Infoset.palette.accent) }
                    )
                    QuietAction(
                        "移入归档",
                        {
                            menu = false
                            remove(false)
                        },
                        Modifier.fillMaxWidth(),
                        enabled = enabled,
                        leading = { GlyphIcon(Glyph.Book, Infoset.palette.accent) }
                    )
                    QuietAction(
                        "删除动态…",
                        {
                            menu = false
                            confirm = true
                        },
                        Modifier.fillMaxWidth(),
                        enabled = enabled,
                        color = Infoset.palette.signal,
                        leading = { GlyphIcon(Glyph.Trash, Infoset.palette.signal) }
                    )
                }
            },
            confirmButton = { QuietAction("返回", { menu = false }) },
        )
    }
    draft?.let { value ->
        FolioDialog(
            onDismissRequest = { if (enabled) draft = null },
            title = { IText("编辑正文", Infoset.type.title) },
            text = {
                androidx.compose.material3.OutlinedTextField(
                    value = value,
                    onValueChange = { draft = it },
                    enabled = enabled,
                    label = { IText("正文", Infoset.type.bodySmall) },
                    modifier = Modifier.testTag("moment.edit.body"),
                )
            },
            confirmButton = {
                QuietAction(
                    "保存",
                    { saveBody(value) { draft = null } },
                    enabled = enabled && (value.isNotBlank() || hasMembers)
                )
            },
            dismissButton = { QuietAction("取消", { draft = null }, enabled = enabled) },
        )
    }
    if (confirm) {
        FolioDialog(
            onDismissRequest = { confirm = false },
            title = { IText("删除这条动态？", Infoset.type.title) },
            text = { IText("正文、评论和互动将永久删除。图库中的原图会保留。", Infoset.type.body) },
            confirmButton = {
                QuietAction("确认删除", {
                    confirm = false
                    remove(true)
                }, enabled = enabled, color = Infoset.palette.signal)
            },
            dismissButton = { QuietAction("取消", { confirm = false }) },
        )
    }
}

@Composable
internal fun MomentArchive(vm: SoftwareHomeVM) {
    var open by rememberSaveable { mutableStateOf(false) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    QuietAction("我的归档", { open = true })
    if (!open) return
    val posts by vm.archived.collectAsStateWithLifecycle(initialValue = null)
    posts?.firstOrNull { it.id == selectedId }?.let { selected ->
        ArchivedMomentPreview(selected) { selectedId = null }
        return
    }
    SoftwareAlertDialog(
        containerColor = Infoset.palette.paper,
        onDismissRequest = {
            open = false
            selectedId = null
        },
        title = { IText("我的归档", Infoset.type.title) },
        text = {
            Column {
                if (posts == null) {
                    me.rerere.ui.toast.QuietLoading("读取归档动态")
                } else if (posts.isNullOrEmpty()) {
                    IText("还没有归档的动态。", Infoset.type.body)
                }
                FadingColumn(Modifier.heightIn(max = 380.dp)) {
                    items(posts.orEmpty(), key = { it.id }) { post ->
                        IText(post.body ?: "附件动态", Infoset.type.body, maxLines = 3)
                        QuietAction("查看原帖", { selectedId = post.id })
                        QuietAction("恢复到时间线", { vm.restore(post.id) }, enabled = !vm.restoring)
                    }
                }
                if (vm.restoreFailed) IText("恢复失败，请重试。", Infoset.type.bodySmall)
            }
        },
        confirmButton = {
            QuietAction("关闭", {
                open = false
                selectedId = null
            })
        },
    )
}
