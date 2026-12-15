package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ArchiveSelectionBar(
    selectedCount: Int,
    canRemoveFromCurrentGalaxy: Boolean,
    containsMarkdown: Boolean,
    onAssign: () -> Unit,
    onUnassign: () -> Unit,
    onSetPrimary: () -> Unit,
    onCreateGalaxy: () -> Unit,
    onPin: () -> Unit,
    onDelete: () -> Unit,
    onSelectAll: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (selectedCount <= 0) return

    val p = Infoset.palette
    val t = Infoset.type
    Column(
        modifier
            .fillMaxWidth()
            .background(p.sheet)
            .testTag("memory.archive.selection.bar")
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        HorizontalDivider(thickness = .75.dp, color = p.line2)
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            IText("已选 $selectedCount", t.mono, Modifier.padding(vertical = 12.dp), color = p.ink)
            QuietAction(
                "全选当前",
                onSelectAll,
                modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).testTag("memory.archive.selection.all"),
            )
            QuietAction(
                "退出",
                onExit,
                modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).testTag("memory.archive.selection.exit"),
            )
        }
        HorizontalDivider(color = p.lineFaint)
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            QuietAction(
                "加入 Galaxy",
                onAssign,
                modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).testTag("memory.archive.selection.assign"),
            )
            if (canRemoveFromCurrentGalaxy) {
                QuietAction(
                    "移出当前 Galaxy",
                    onUnassign,
                    modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).testTag("memory.archive.selection.unassign"),
                )
            } else {
                IText(
                    "移出当前 Galaxy",
                    t.label,
                    color = p.ink2,
                    modifier = Modifier.testTag("memory.archive.selection.unassign.disabled"),
                )
            }
            QuietAction(
                "设为主归属",
                onSetPrimary,
                modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).testTag("memory.archive.selection.primary"),
            )
            QuietAction(
                "用选中的星建立 Galaxy",
                onCreateGalaxy,
                modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).testTag("memory.archive.selection.create"),
            )
            if (containsMarkdown) {
                IText(
                    "置顶",
                    t.label,
                    color = p.ink2,
                    modifier = Modifier.testTag("memory.archive.selection.pin.disabled"),
                )
                IText(
                    "删除",
                    t.label,
                    color = p.ink2,
                    modifier = Modifier.testTag("memory.archive.selection.delete.disabled"),
                )
            } else {
                QuietAction(
                    "置顶",
                    onPin,
                    modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).testTag("memory.archive.selection.pin"),
                )
                QuietAction(
                    "删除",
                    onDelete,
                    color = p.signal,
                    modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).testTag("memory.archive.selection.delete"),
                )
            }
        }
        if (containsMarkdown) {
            IText(
                "所选内容含 Markdown 投影，置顶与删除需在来源文档处理。",
                t.micro,
                color = p.ink2,
                modifier = Modifier.testTag("memory.archive.selection.markdown.notice"),
            )
        }
    }
}
