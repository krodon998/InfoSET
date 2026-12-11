package me.rerere.rikkahub.ui.pages.software.universe.inspector

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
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
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import me.rerere.rikkahub.ui.pages.software.universe.events.PhenomenaPresentation
import me.rerere.rikkahub.ui.pages.software.universe.events.PhenomenaSourceKind
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.Mono
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction
import me.rerere.rikkahub.ui.pages.software.visual.RoundBack

@Composable
internal fun EventDetailScreen(
    event: PhenomenaPresentation,
    onBack: () -> Unit,
    onOpenAtom: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = Infoset.palette
    val t = Infoset.type
    var technicalOpen by remember(event.eventId) { mutableStateOf(false) }

    Box(
        modifier
            .fillMaxSize()
            .background(p.base)
            .testTag("memory.phenomena.detail"),
    ) {
        LazyColumn(
            Modifier
                .fillMaxSize()
                .padding(top = 58.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column(
                    Modifier.padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Mono(event.kindLabel, color = p.gold, micro = true)
                    IText(event.subjectLabel, t.title, color = p.ink)
                    IText(event.summary, t.body, color = p.ink2)
                    Mono(formatOccurredAt(event.occurredAt), color = p.ink3, micro = true)
                }
            }

            item {
                EventSectionCard("为什么发生", "memory.phenomena.detail.why") {
                    if (event.facts.isEmpty()) {
                        IText("这次天象来自现有记忆事实记录。", t.bodySmall, color = p.ink2)
                    } else {
                        event.facts.forEach { fact ->
                            IText("· $fact", t.bodySmall, color = p.ink2)
                        }
                    }
                }
            }

            item {
                EventSectionCard("来源", "memory.phenomena.detail.source") {
                    IText(sourceLabel(event.route.sourceKind), t.bodySmall, color = p.ink2)
                    if (event.route.sourceKind == PhenomenaSourceKind.ATOM) {
                        QuietAction(
                            "查看记忆",
                            onClick = { onOpenAtom(event.route.sourceId) },
                            modifier = Modifier.testTag("memory.phenomena.detail.atom"),
                        )
                    }
                }
            }

            item {
                EventSectionCard("技术信息", "memory.phenomena.detail.technical") {
                    IText(
                        if (technicalOpen) "收起" else "展开",
                        t.bodySmall,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clickable { technicalOpen = !technicalOpen }
                                .testTag("memory.phenomena.detail.technical.toggle"),
                        color = p.ink2,
                    )
                    if (technicalOpen) {
                        event.technicalFacts.forEach { fact ->
                            Mono(fact, color = p.ink3, micro = true)
                        }
                    }
                }
            }
        }

        RoundBack(
            onBack = onBack,
            label = "返回",
            modifier = Modifier.align(Alignment.TopStart).padding(start = 10.dp, top = 8.dp),
        )
    }
}

@Composable
private fun EventSectionCard(
    title: String,
    testTag: String,
    content: @Composable () -> Unit,
) {
    val p = Infoset.palette
    val t = Infoset.type
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
            .background(p.paper, RoundedCornerShape(18.dp))
            .testTag(testTag)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Mono(title, color = p.ink3, micro = true)
        content()
    }
}

private fun sourceLabel(kind: PhenomenaSourceKind): String =
    when (kind) {
        PhenomenaSourceKind.CHANGE -> "Galaxy 结构变化"
        PhenomenaSourceKind.TRACE -> "一次真实 Recall"
        PhenomenaSourceKind.AUDIT -> "原子记忆操作审计"
        PhenomenaSourceKind.ATOM -> "记忆星自身事实"
        PhenomenaSourceKind.UNKNOWN -> "来源记录"
    }

private fun formatOccurredAt(value: Long): String =
    Instant.ofEpochMilli(value)
        .atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
