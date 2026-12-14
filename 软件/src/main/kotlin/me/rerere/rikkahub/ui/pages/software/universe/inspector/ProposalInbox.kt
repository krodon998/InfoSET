package me.rerere.rikkahub.ui.pages.software.universe.inspector

import androidx.compose.foundation.background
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.data.memory.universe.ProposalInboxItem
import me.rerere.rikkahub.data.memory.universe.ProposalInboxKind
import me.rerere.rikkahub.ui.pages.software.universe.FolioAction
import me.rerere.rikkahub.ui.pages.software.universe.FolioDatum
import me.rerere.rikkahub.ui.pages.software.universe.FolioNote
import me.rerere.rikkahub.ui.pages.software.universe.FolioRule
import me.rerere.rikkahub.ui.pages.software.universe.cataloguePaper
import me.rerere.rikkahub.ui.pages.software.universe.ledgerEntry
import me.rerere.rikkahub.ui.pages.software.visual.FadingColumn
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.Mono
import me.rerere.rikkahub.ui.pages.software.visual.RoundBack
import java.time.Instant
import java.time.ZoneId

@Composable
internal fun ProposalInbox(
    proposals: List<ProposalInboxItem>,
    onBack: () -> Unit,
    onAccept: (ProposalInboxItem) -> Unit,
    onReject: (ProposalInboxItem) -> Unit,
    actionError: String? = null,
    modifier: Modifier = Modifier,
) {
    val p = Infoset.palette
    val t = Infoset.type
    Box(
        modifier.fillMaxSize().cataloguePaper(p).testTag("memory.proposals.inbox"),
    ) {
        FadingColumn(Modifier.fillMaxSize().padding(top = 58.dp, bottom = 12.dp)) {
            item {
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    IText("待决提议", t.section, color = p.ink)
                    IText("这些变化只在隐确认后执行。", t.bodySmall, color = p.ink2)
                    actionError?.takeIf(String::isNotBlank)?.let { IText(it, t.bodySmall, color = p.signal) }
                    FolioRule()
                }
            }
            if (proposals.isEmpty()) {
                item { IText("现在没有待决提议。", t.body, Modifier.padding(18.dp), color = p.ink2) }
            } else {
                items(proposals, key = { it.id }) { proposal ->
                    ProposalCard(proposal, { onAccept(proposal) }, { onReject(proposal) })
                }
            }
        }
        RoundBack(
            onBack = onBack,
            label = "返回变化记录",
            modifier = Modifier.align(Alignment.TopStart).padding(start = 10.dp, top = 8.dp),
        )
    }
}

@Composable
private fun ProposalCard(proposal: ProposalInboxItem, onAccept: () -> Unit, onReject: () -> Unit) {
    val p = Infoset.palette
    val t = Infoset.type
    val zone = ZoneId.systemDefault()
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp)
            .testTag("memory.proposals.card").ledgerEntry(p, filled = false),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        IText(proposal.category.label(), t.label, color = if (proposal.category ==
            ProposalInboxKind.AIRE_REQUEST) {
            p.gold
        } else {
            p.accent
        })
        IText(proposal.kind.kindLabel(), t.bodyDetail, color = p.ink)
        proposal.reason?.takeIf(String::isNotBlank)?.let { IText("“$it”", t.bodySmall, color = p.ink2) }
        if (proposal.targetNames.isNotEmpty()) {
            IText(
                "涉及 " + proposal.targetNames.joinToString("、"),
                t.bodySmall,
                color = p.ink2
            )
        }
        if (proposal.atomCount > 0) Mono("涉及 ${proposal.atomCount} 颗记忆星", color = p.ink2, micro = true)
        proposal.basisLines.forEach { FolioNote(it) }
        FolioDatum("评分 ${"%.2f".format(proposal.score)} · 连续观察 ${proposal.runsObserved} 次")
        FolioDatum("首次 ${date(proposal.firstSeenAt, zone)} · 最近 ${date(proposal.lastSeenAt, zone)}")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FolioAction("接受", onAccept, modifier = Modifier.testTag("memory.proposals.accept"))
            FolioAction("拒绝", onReject, modifier = Modifier.testTag("memory.proposals.reject"))
        }
    }
}

private fun ProposalInboxKind.label(): String = when (this) {
    ProposalInboxKind.ANALYZER -> "分析器提议"
    ProposalInboxKind.AIRE_REQUEST -> "Aire 请求"
    ProposalInboxKind.UNDO_REQUEST -> "撤销请求"
}

private fun String.kindLabel(): String = when (uppercase()) {
    "BIRTH" -> "建立 Galaxy"
    "CAPTURE" -> "调整主归属"
    "MERGE" -> "合并 Galaxy"
    "SPLIT" -> "拆分 Galaxy"
    "ARCHIVE" -> "归档 Galaxy"
    "FOLLOW_ATOM_ID" -> "跟随记忆替换"
    "UNDO" -> "撤销结构变化"
    else -> replace('_', ' ')
}

private fun date(value: Long, zone: ZoneId): String =
    Instant.ofEpochMilli(value).atZone(zone).toLocalDate().toString()
