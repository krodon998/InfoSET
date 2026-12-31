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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.data.memory.universe.ChangeActorFilter
import me.rerere.rikkahub.data.memory.universe.InspectorChangeItem
import me.rerere.rikkahub.data.memory.universe.InspectorChangePage
import me.rerere.rikkahub.ui.pages.software.universe.FolioAction
import me.rerere.rikkahub.ui.pages.software.universe.FolioDatum
import me.rerere.rikkahub.ui.pages.software.universe.cataloguePaper
import me.rerere.rikkahub.ui.pages.software.universe.ledgerEntry
import me.rerere.rikkahub.ui.pages.software.visual.FadingColumn
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.Mono
import me.rerere.rikkahub.ui.pages.software.visual.RoundBack
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun ChangeListScreen(
    page: InspectorChangePage,
    filter: ChangeActorFilter,
    reviewCount: Int,
    pendingProposalCount: Int,
    syncConflictCount: Int,
    onBack: () -> Unit,
    onFilterChange: (ChangeActorFilter) -> Unit,
    onOpenChange: (InspectorChangeItem) -> Unit,
    onUndoRequested: (InspectorChangeItem) -> Unit,
    onLoadMore: () -> Unit,
    onOpenReview: () -> Unit = {},
    onOpenProposals: () -> Unit = {},
    onOpenSyncConflicts: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val p = Infoset.palette
    val t = Infoset.type
    val now = System.currentTimeMillis()
    val zone = ZoneId.systemDefault()

    Box(
        modifier
            .fillMaxSize()
            .cataloguePaper(p)
            .testTag("memory.inspector.list"),
    ) {
        FadingColumn(Modifier.fillMaxSize().padding(top = 58.dp, bottom = 10.dp)) {
            item {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    IText("Galaxy 变化记录", t.section, color = p.ink)
                    IText("每次结构变化都从同一份 Galaxy 事实记录中读取。", t.bodySmall, color = p.ink2)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item { LogCount("待整理", reviewCount, onOpenReview) }
                        item { LogCount("待决提议", pendingProposalCount, onOpenProposals) }
                        item { LogCount("同步待核对", syncConflictCount, onOpenSyncConflicts) }
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        items(ChangeActorFilter.entries, key = { it.name }) { candidate ->
                            val active = filter == candidate
                            FolioAction(
                                candidate.label(),
                                { onFilterChange(candidate) },
                                Modifier.testTag("memory.inspector.filter/${candidate.name.lowercase()}")
                                    .semantics { selected = active }
                                    .drawBehind {
                                        if (active) {
                                            val y = size.height - 5.dp.toPx()
                                            drawLine(p.accent, Offset(0f, y), Offset(size.width, y), 1.25.dp.toPx())
                                        }
                                    },
                                color = if (active) p.accent else p.ink2,
                            )
                        }
                    }
                }
            }
            if (page.items.isEmpty()) {
                item { IText("这一筛选下还没有变化。", t.body, Modifier.padding(18.dp), color = p.ink2) }
            } else {
                items(page.items, key = { it.id }) { change ->
                    ChangeEntry(change, now, zone, { onOpenChange(change) }, { onUndoRequested(change) })
                }
                if (page.hasMore) {
                    item(key = "load-more") {
                        Box(Modifier.fillMaxWidth().padding(10.dp), contentAlignment = Alignment.Center) {
                            FolioAction("继续加载", onLoadMore, Modifier.testTag("memory.inspector.load-more"))
                        }
                    }
                }
            }
        }

        RoundBack(
            onBack = onBack,
            label = "返回记忆之宇",
            modifier =
            Modifier
                .align(Alignment.TopStart)
                .padding(start = 10.dp, top = 8.dp),
        )
    }
}

@Composable
private fun ChangeEntry(
    change: InspectorChangeItem,
    now: Long,
    zone: ZoneId,
    onOpen: () -> Unit,
    onUndo: () -> Unit,
) {
    val p = Infoset.palette
    val t = Infoset.type

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
            .clickable(onClick = onOpen)
            .testTag("memory.inspector.change-card")
            .ledgerEntry(p, filled = !change.undone),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        FolioDatum("${formatInspectorTime(change.createdAt, now, zone)} · ${change.executionSource}")
        IText(change.headline, t.bodyDetail, color = p.ink)
        change.reason?.takeIf(String::isNotBlank)?.let { reason ->
            IText("“$reason”", t.bodySmall, color = p.ink2)
        }
        if (change.affectedAtomCount > 0) {
            Mono("影响 ${change.affectedAtomCount} 颗星", color = p.ink2, micro = true)
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FolioAction(
                "查看前后",
                onOpen,
                modifier = Modifier.testTag("memory.inspector.change.open"),
            )
            when {
                change.undone ->
                    Mono("已撤销", color = p.ink2, micro = true)
                change.undoable ->
                    FolioAction(
                        "撤销",
                        onUndo,
                        modifier = Modifier.testTag("memory.inspector.change.undo"),
                    )
                else ->
                    Mono("不可直接撤销", color = p.ink2, micro = true)
            }
        }
    }
}

@Composable
private fun LogCount(
    label: String,
    count: Int,
    onClick: () -> Unit,
) {
    val p = Infoset.palette
    val t = Infoset.type
    Row(
        Modifier
            .heightIn(min = 48.dp)
            .clickable(enabled = count > 0, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IText(label, t.bodySmall, color = if (count > 0) p.ink else p.ink2)
        Mono(count.toString(), color = if (count > 0) p.accent else p.ink2, micro = true)
    }
}

private fun ChangeActorFilter.label(): String =
    when (this) {
        ChangeActorFilter.ALL -> "全部"
        ChangeActorFilter.USER -> "隐"
        ChangeActorFilter.AIRE -> "Aire"
        ChangeActorFilter.AUTO -> "后台整理"
        ChangeActorFilter.MIGRATION_SYNC -> "迁移与同步"
        ChangeActorFilter.UNDOABLE -> "可撤销"
    }

private fun formatInspectorTime(
    epochMillis: Long,
    nowMillis: Long,
    zone: ZoneId,
): String {
    val delta = (nowMillis - epochMillis).coerceAtLeast(0L)
    val relative =
        when {
            delta < 60_000L -> "刚刚"
            delta < 3_600_000L -> "${delta / 60_000L} 分钟前"
            delta < 86_400_000L -> "${delta / 3_600_000L} 小时前"
            delta < 172_800_000L -> "昨天"
            else -> "${delta / 86_400_000L} 天前"
        }
    val date =
        Instant.ofEpochMilli(epochMillis)
            .atZone(zone)
            .format(DateTimeFormatter.ofPattern("M月d日 HH:mm"))
    return "$relative · $date"
}
