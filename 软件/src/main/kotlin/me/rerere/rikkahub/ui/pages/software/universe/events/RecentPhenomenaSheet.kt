package me.rerere.rikkahub.ui.pages.software.universe.events

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.Mono
import me.rerere.rikkahub.ui.pages.software.visual.RoundBack

@Composable
internal fun RecentPhenomenaSheet(
    items: List<PhenomenaPresentation>,
    onDismiss: () -> Unit,
    onOpen: (PhenomenaPresentation) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = Infoset.palette
    val t = Infoset.type
    val zone = remember { ZoneId.systemDefault() }
    Box(
        modifier
            .fillMaxSize()
            .background(p.base.copy(alpha = .62f))
            .clickable(onClick = onDismiss)
            .testTag("memory.phenomena.scrim"),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(.68f)
                .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .background(p.paper)
                .clickable {}
                .testTag("memory.phenomena.sheet"),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RoundBack(onBack = onDismiss, label = "关闭最近天象")
                Column(Modifier.padding(start = 8.dp)) {
                    IText("最近天象 · ${items.size}", t.title, color = p.ink)
                    IText("点开任一天象，都能查看它为什么发生。", t.bodySmall, color = p.ink2)
                }
            }
            if (items.isEmpty()) {
                IText("最近还没有天象记录。", t.body, Modifier.padding(18.dp), color = p.ink2)
            } else {
                LazyColumn(
                    Modifier.fillMaxSize().padding(horizontal = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(items, key = { it.eventId }) { item ->
                        PhenomenaRow(item, zone, onOpen)
                    }
                }
            }
        }
    }
}

@Composable
private fun PhenomenaRow(
    item: PhenomenaPresentation,
    zone: ZoneId,
    onOpen: (PhenomenaPresentation) -> Unit,
) {
    val p = Infoset.palette
    val t = Infoset.type
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(17.dp))
            .background(p.base.copy(alpha = .42f))
            .clickable { onOpen(item) }
            .testTag("memory.phenomena.item.${item.eventId}")
            .padding(13.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Mono(item.kindLabel, color = p.gold, micro = true)
            Mono(if (item.seen) "已看" else "未看", color = if (item.seen) p.ink3 else p.ink2, micro = true)
        }
        IText(item.subjectLabel, t.body, color = p.ink)
        IText(item.summary, t.bodySmall, color = p.ink2)
        Mono(formatTime(item.occurredAt, zone), color = p.ink3, micro = true)
    }
}

private fun formatTime(value: Long, zone: ZoneId): String =
    Instant.ofEpochMilli(value)
        .atZone(zone)
        .format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
