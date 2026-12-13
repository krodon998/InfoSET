package me.rerere.rikkahub.ui.pages.software.universe.events

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.data.memory.universe.events.UniverseEventKind
import me.rerere.rikkahub.ui.pages.software.universe.FolioDatum
import me.rerere.rikkahub.ui.pages.software.universe.FolioRule
import me.rerere.rikkahub.ui.pages.software.universe.folioDrawer
import me.rerere.rikkahub.ui.pages.software.universe.ledgerEntry
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.Mono
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction
import me.rerere.rikkahub.ui.pages.software.visual.RoundBack
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun RecentPhenomenaSheet(
    items: List<PhenomenaPresentation>,
    onDismiss: () -> Unit,
    onOpen: (PhenomenaPresentation) -> Unit,
    modifier: Modifier = Modifier,
    replayable: Set<String> = emptySet(),
    onReplay: (String) -> Unit = {},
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
                .fillMaxHeight(if (LocalDensity.current.fontScale >= 1.6f) .90f else .72f)
                .folioDrawer()
                .background(p.sheet)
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
                    FolioRule()
                }
            }
            if (items.isEmpty()) {
                IText("最近还没有天象记录。", t.body, Modifier.padding(18.dp), color = p.ink2)
            } else {
                LazyColumn(
                    Modifier.fillMaxSize().padding(horizontal = 12.dp),
                ) {
                    item {
                        val tip = if (replayable.isEmpty()) {
                            "点开记录查看缘由。星体在当前视野内、动效开启时可回看。"
                        } else {
                            "点「回看」在星图上观看，点记录查看缘由。"
                        }
                        IText(tip, t.bodySmall, Modifier.padding(8.dp), color = p.ink2)
                    }
                    items(items, key = { it.eventId }) { item ->
                        PhenomenaRow(item, zone, onOpen, onReplay.takeIf { item.eventId in replayable })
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
    onReplay: ((String) -> Unit)?,
) {
    val p = Infoset.palette
    val t = Infoset.type
    Column(
        Modifier
            .fillMaxWidth()
            .clickable { onOpen(item) }
            .testTag("memory.phenomena.item.${item.eventId}")
            .ledgerEntry(p, filled = !item.seen),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            PhenomenonGlyph(item.kind)
            IText(item.kindLabel, t.label, Modifier.weight(1f), color = p.accent)
            if (onReplay != null) {
                QuietAction(
                    "回看",
                    { onReplay(item.eventId) },
                    Modifier.heightIn(min = 48.dp).testTag("memory.phenomena.replay." + item.eventId),
                    color = p.accent,
                )
            }
            IText(if (item.seen) "已看" else "未看", t.label, color = if (item.seen) p.ink2 else p.ink)
        }
        FolioDatum(formatTime(item.occurredAt, zone))
        IText(item.subjectLabel, t.bodyDetail, color = p.ink)
        IText(item.summary, t.bodySmall, color = p.ink2)
    }
}

private fun formatTime(value: Long, zone: ZoneId): String =
    Instant.ofEpochMilli(value)
        .atZone(zone)
        .format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))

/** Printed silhouettes also appear beside the selected event's title. */
@Composable
internal fun PhenomenonGlyph(kind: UniverseEventKind?) {
    val ink = Infoset.palette.accent
    Canvas(Modifier.size(24.dp).clearAndSetSemantics {}) {
        val r = size.minDimension * .34f
        val pen = 1.25.dp.toPx()
        val rim = Stroke(pen)
        val unit = Offset(r, 0f)
        val box = center - Offset(r, r)
        val bounds = Size(2f * r, 2f * r)
        when (kind) {
            UniverseEventKind.COMET -> {
                drawArc(ink, 165f, 165f, false, box, bounds, style = rim)
                drawCircle(ink, r * .31f, center + Offset(r * .86f, -r * .5f))
            }
            UniverseEventKind.FLARE, UniverseEventKind.IGNITE, UniverseEventKind.STARBURST -> {
                drawCircle(ink, r * .56f, style = rim)
                drawArc(ink, 273f, 89f, false, box, bounds, style = rim)
            }
            UniverseEventKind.LENS -> {
                drawOval(ink, center - Offset(r, r * .48f), Size(2f * r, .96f * r), style = rim)
                drawCircle(ink, r * .21f, center + unit)
                drawCircle(ink, r * .21f, center - unit)
            }
            UniverseEventKind.GALAXY_MERGE, UniverseEventKind.ATOM_MERGE, UniverseEventKind.GALAXY_UNSPLIT -> {
                drawCircle(ink, r * .69f, center - unit * .35f, style = rim)
                drawCircle(ink, r * .69f, center + unit * .35f, style = rim)
            }
            UniverseEventKind.GALAXY_SPLIT, UniverseEventKind.ATOM_SPLIT, UniverseEventKind.GALAXY_UNMERGE -> {
                drawCircle(ink, r * .39f, center - unit * .65f, style = rim)
                drawCircle(ink, r * .39f, center + unit * .65f, style = rim)
            }
            UniverseEventKind.CAPTURE -> {
                drawArc(ink, 95f, 240f, false, box, bounds, style = rim)
                drawCircle(ink, r * .27f, center + unit * .4f)
            }
            UniverseEventKind.ANNIVERSARY -> {
                drawCircle(ink, r, style = rim)
                drawCircle(ink, r * .44f, style = rim)
            }
            UniverseEventKind.GALAXY_BORN -> {
                drawCircle(ink, r, style = rim)
                drawCircle(ink, r * .25f)
            }
            null -> drawCircle(ink, r * .36f)
        }
    }
}
