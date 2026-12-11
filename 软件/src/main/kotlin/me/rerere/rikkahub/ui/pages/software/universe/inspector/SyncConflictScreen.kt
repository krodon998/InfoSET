package me.rerere.rikkahub.ui.pages.software.universe.inspector

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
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
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.Mono
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction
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
    Box(modifier.fillMaxSize().background(p.base).testTag("memory.sync-conflicts")) {
        Column(Modifier.fillMaxSize().padding(top = 56.dp)) {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                IText("同步待核对", t.title, color = p.ink)
                IText("选择本机、远端，或只合并双方的记忆归属。", t.bodySmall, color = p.ink2)
                actionError?.takeIf(String::isNotBlank)?.let { IText(it, t.bodySmall, color = p.ink2) }
            }
            if (conflicts.isEmpty()) {
                IText("现在没有同步冲突。", t.body, Modifier.padding(18.dp), color = p.ink2)
            } else {
                LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(conflicts, key = { it.proposalId }) { conflict -> SyncConflictCard(conflict, onResolve) }
                }
            }
        }
        RoundBack(onBack, "返回变化记录", Modifier.align(Alignment.TopStart).padding(start = 10.dp, top = 8.dp))
    }
}

@Composable
private fun SyncConflictCard(conflict: SyncConflictItem, onResolve: (SyncConflictItem, GalaxySyncConflictChoice) -> Unit) {
    val p = Infoset.palette
    val t = Infoset.type
    var technicalOpen by remember(conflict.proposalId) { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp).background(p.paper, RoundedCornerShape(18.dp))
            .testTag("memory.sync-conflicts.card").padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        IText(conflict.galaxyName, t.title, color = p.ink)
        conflict.diffLines.forEach { IText("· $it", t.bodySmall, color = p.ink2) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Mono("本机", color = p.gold, micro = true)
                IText(conflict.localName, t.bodySmall, color = p.ink)
                conflict.localDescription?.takeIf(String::isNotBlank)?.let { IText(it, t.bodySmall, color = p.ink2) }
                Mono("${statusLabel(conflict.localStatus)} · ${lockLabel(conflict.localLock)} · ${conflict.localMembershipCount} 颗", color = p.ink3, micro = true)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Mono("远端", color = p.gold, micro = true)
                IText(conflict.remoteName, t.bodySmall, color = p.ink)
                conflict.remoteDescription?.takeIf(String::isNotBlank)?.let { IText(it, t.bodySmall, color = p.ink2) }
                Mono("${statusLabel(conflict.remoteStatus)} · ${lockLabel(conflict.remoteLock)} · ${conflict.remoteMembershipCount} 颗", color = p.ink3, micro = true)
            }
        }
        if (conflict.localAliases.isNotEmpty() || conflict.remoteAliases.isNotEmpty()) {
            IText("旧名 · 本机 ${conflict.localAliases.joinToString("、").ifBlank { "无" }} / 远端 ${conflict.remoteAliases.joinToString("、").ifBlank { "无" }}", t.bodySmall, color = p.ink2)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            QuietAction("保留本机", { onResolve(conflict, GalaxySyncConflictChoice.KEEP_LOCAL) }, modifier = Modifier.testTag("memory.sync-conflicts.keep-local"))
            QuietAction("采用远端", { onResolve(conflict, GalaxySyncConflictChoice.TAKE_REMOTE) }, modifier = Modifier.testTag("memory.sync-conflicts.take-remote"))
        }
        QuietAction("归属取并集", { onResolve(conflict, GalaxySyncConflictChoice.UNION_MEMBERSHIPS) }, modifier = Modifier.testTag("memory.sync-conflicts.union"))
        Row(
            Modifier.fillMaxWidth().clickable { technicalOpen = !technicalOpen }.testTag("memory.sync-conflicts.technical.toggle"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            IText("更多 · 技术信息", t.bodySmall, color = p.ink2)
            Mono(if (technicalOpen) "收起" else "展开", color = p.ink3, micro = true)
        }
        if (technicalOpen) {
            Column(Modifier.testTag("memory.sync-conflicts.technical"), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                conflict.technicalInfo.forEach { (key, value) -> Mono("$key · $value", color = p.ink2, micro = true) }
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