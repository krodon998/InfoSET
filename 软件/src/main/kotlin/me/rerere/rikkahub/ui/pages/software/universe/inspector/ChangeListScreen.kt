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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import me.rerere.rikkahub.data.memory.universe.ChangeActorFilter
import me.rerere.rikkahub.data.memory.universe.InspectorChangeItem
import me.rerere.rikkahub.data.memory.universe.InspectorChangePage
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.Mono
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction
import me.rerere.rikkahub.ui.pages.software.visual.RoundBack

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
            .background(p.base)
            .testTag("memory.inspector.list"),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(top = 56.dp),
        ) {
            Column(
                Modifier.padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                IText("Galaxy 变化记录", t.title, color = p.ink)
                IText("每次结构变化都从同一份 Galaxy 事实记录中读取。", t.bodySmall, color = p.ink2)

                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        CounterPill("待整理", reviewCount, onOpenReview)
                    }
                    item {
                        CounterPill("待决提议", pendingProposalCount, onOpenProposals)
                    }
                    item {
                        CounterPill("同步待核对", syncConflictCount, onOpenSyncConflicts)
                    }
                }

                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(ChangeActorFilter.entries, key = { it.name }) { candidate ->
                        FilterChip(
                            selected = filter == candidate,
                            onClick = { onFilterChange(candidate) },
                            label = { Text(candidate.label()) },
                            modifier =
                                Modifier.testTag(
                                    "memory.inspector.filter/${candidate.name.lowercase()}"
                                ),
                        )
                    }
                }
            }

            if (page.items.isEmpty()) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 28.dp),
                ) {
                    IText("这一筛选下还没有变化。", t.body, color = p.ink2)
                }
            } else {
                LazyColumn(
                    Modifier
                        .fillMaxSize()
                        .padding(top = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(
                        items = page.items,
                        key = { it.id },
                    ) { change ->
                        ChangeCard(
                            change = change,
                            now = now,
                            zone = zone,
                            onOpen = { onOpenChange(change) },
                            onUndo = { onUndoRequested(change) },
                        )
                    }
                    if (page.hasMore) {
                        item(key = "load-more") {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                QuietAction(
                                    "继续加载",
                                    onLoadMore,
                                    modifier = Modifier.testTag("memory.inspector.load-more"),
                                )
                            }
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
private fun ChangeCard(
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
            .background(p.paper, RoundedCornerShape(18.dp))
            .clickable(onClick = onOpen)
            .testTag("memory.inspector.change-card")
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        IText(change.headline, t.body, color = p.ink)
        Mono(
            "${formatInspectorTime(change.createdAt, now, zone)} · ${change.executionSource}",
            color = p.ink3,
            micro = true,
        )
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
            QuietAction(
                "查看前后",
                onOpen,
                modifier = Modifier.testTag("memory.inspector.change.open"),
            )
            when {
                change.undone ->
                    Mono("已撤销", color = p.ink3, micro = true)
                change.undoable ->
                    QuietAction(
                        "撤销",
                        onUndo,
                        modifier = Modifier.testTag("memory.inspector.change.undo"),
                    )
                else ->
                    Mono("不可直接撤销", color = p.ink3, micro = true)
            }
        }
    }
}

@Composable
private fun CounterPill(
    label: String,
    count: Int,
    onClick: () -> Unit,
) {
    val p = Infoset.palette
    val t = Infoset.type
    Row(
        Modifier
            .background(p.paper, RoundedCornerShape(14.dp))
            .clickable(enabled = count > 0, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IText(label, t.bodySmall, color = if (count > 0) p.ink else p.ink3)
        Mono(count.toString(), color = if (count > 0) p.gold else p.ink3, micro = true)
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
