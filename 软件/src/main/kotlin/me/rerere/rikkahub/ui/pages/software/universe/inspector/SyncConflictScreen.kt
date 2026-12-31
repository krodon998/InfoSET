package me.rerere.rikkahub.ui.pages.software.universe.inspector

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.data.memory.universe.SyncConflictItem
import me.rerere.rikkahub.data.memory.universe.sync.GalaxySyncConflictChoice
import me.rerere.rikkahub.ui.pages.software.universe.FolioAction
import me.rerere.rikkahub.ui.pages.software.universe.FolioDatum
import me.rerere.rikkahub.ui.pages.software.universe.FolioDisclosure
import me.rerere.rikkahub.ui.pages.software.universe.FolioNote
import me.rerere.rikkahub.ui.pages.software.universe.FolioRule
import me.rerere.rikkahub.ui.pages.software.universe.PlatePair
import me.rerere.rikkahub.ui.pages.software.universe.cataloguePaper
import me.rerere.rikkahub.ui.pages.software.universe.ledgerEntry
import me.rerere.rikkahub.ui.pages.software.visual.FadingColumn
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.Mono
import me.rerere.rikkahub.ui.pages.software.visual.RoundBack

@Composable
internal fun SyncConflictScreen(
    conflicts: List<SyncConflictItem>,
    onBack: () -> Unit,
    onResolve: (SyncConflictItem, GalaxySyncConflictChoice) -> Unit,
    actionError: String? = null,
    modifier: Modifier = Modifier,
) {
    val p = Infoset.palette
    val t = Infoset.type
    Box(modifier.fillMaxSize().cataloguePaper(p).testTag("memory.sync-conflicts")) {
        FadingColumn(Modifier.fillMaxSize().padding(top = 58.dp, bottom = 12.dp)) {
            item {
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    IText("同步待核对", t.section, color = p.ink)
                    IText("选择本机、远端，或只合并双方的记忆归属。", t.bodySmall, color = p.ink2)
                    actionError?.takeIf(String::isNotBlank)?.let { IText(it, t.bodySmall, color = p.signal) }
                    FolioRule()
                }
            }
            if (conflicts.isEmpty()) {
                item { IText("现在没有同步冲突。", t.body, Modifier.padding(18.dp), color = p.ink2) }
            } else {
                items(conflicts, key = { it.proposalId }) { conflict -> SyncConflictCard(conflict, onResolve) }
            }
        }
        RoundBack(onBack, "返回变化记录", Modifier.align(Alignment.TopStart).padding(start = 10.dp, top = 8.dp))
    }
}

@Composable
private fun SyncConflictCard(
    conflict: SyncConflictItem,
    onResolve: (SyncConflictItem, GalaxySyncConflictChoice) -> Unit
) {
    val p = Infoset.palette
    val t = Infoset.type
    var technicalOpen by remember(conflict.proposalId) { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp)
            .testTag("memory.sync-conflicts.card").ledgerEntry(p, filled = false),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        IText(conflict.galaxyName, t.title, color = p.ink)
        conflict.diffLines.forEach { FolioNote(it) }
        PlatePair(
            first = {
                Mono("本机", color = p.accent)
                IText(conflict.localName, t.bodySmall, color = p.ink)
                conflict.localDescription?.takeIf(String::isNotBlank)?.let { IText(it, t.bodySmall, color = p.ink2) }
                FolioDatum(
                    "${statusLabel(
                        conflict.localStatus
                    )} · ${lockLabel(conflict.localLock)} · ${conflict.localMembershipCount} 颗"
                )
            },
            second = {
                Mono("远端", color = p.accent)
                IText(conflict.remoteName, t.bodySmall, color = p.ink)
                conflict.remoteDescription?.takeIf(String::isNotBlank)?.let { IText(it, t.bodySmall, color = p.ink2) }
                FolioDatum(
                    "${statusLabel(
                        conflict.remoteStatus
                    )} · ${lockLabel(conflict.remoteLock)} · ${conflict.remoteMembershipCount} 颗"
                )
            },
        )
        if (conflict.localAliases.isNotEmpty() || conflict.remoteAliases.isNotEmpty()) {
            IText(
                "旧名 · 本机 ${conflict.localAliases.joinToString(
                    "、"
                ).ifBlank { "无" }} / 远端 ${conflict.remoteAliases.joinToString("、").ifBlank { "无" }}",
                t.bodySmall,
                color = p.ink2
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FolioAction(
                "保留本机",
                { onResolve(conflict, GalaxySyncConflictChoice.KEEP_LOCAL) },
                modifier = Modifier.weight(1f).testTag("memory.sync-conflicts.keep-local")
            )
            FolioAction(
                "采用远端",
                { onResolve(conflict, GalaxySyncConflictChoice.TAKE_REMOTE) },
                modifier = Modifier.weight(1f).testTag("memory.sync-conflicts.take-remote")
            )
        }
        FolioAction(
            "归属取并集",
            { onResolve(conflict, GalaxySyncConflictChoice.UNION_MEMBERSHIPS) },
            modifier = Modifier.testTag("memory.sync-conflicts.union")
        )
        FolioDisclosure(
            "更多 · 技术信息",
            technicalOpen,
            "memory.sync-conflicts.technical.toggle",
        ) { technicalOpen = !technicalOpen }
        if (technicalOpen) {
            Column(
                Modifier.testTag("memory.sync-conflicts.technical"),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                conflict.technicalInfo.forEach { (key, value) -> FolioDatum("$key · $value") }
            }
        }
    }
}

private fun statusLabel(value: String): String = when (value) {
    "ACTIVE" -> "使用中"
    "REVIEW" -> "待整理"
    "ARCHIVED" -> "已归档"
    "MERGED" -> "已并入"
    "SPLIT" -> "已拆分"
    else -> value
}

private fun lockLabel(value: String): String = when (value) {
    "FIXED" -> "固定结构"
    "CONFIRM" -> "需要确认"
    else -> "开放整理"
}
