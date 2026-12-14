package me.rerere.rikkahub.ui.pages.software.universe

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.ui.pages.memory.universe.ArchiveGalaxyGroup
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseGalaxy
import me.rerere.rikkahub.ui.pages.software.visual.FadingColumn
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction
import me.rerere.rikkahub.ui.pages.software.visual.RoundBack
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReviewGalaxyScreen(
    group: ArchiveGalaxyGroup,
    activeTargets: List<UniverseGalaxy>,
    onBack: () -> Unit,
    onKeep: (UniverseGalaxy) -> Unit,
    onMerge: (UniverseGalaxy, UniverseGalaxy) -> Unit,
    onArchive: (UniverseGalaxy) -> Unit,
    actionError: String? = null,
    modifier: Modifier = Modifier,
) {
    val p = Infoset.palette
    val t = Infoset.type
    var mergeTarget by remember(group.galaxy.id) { mutableStateOf<UniverseGalaxy?>(null) }
    var choosing by remember(group.galaxy.id) { mutableStateOf(false) }
    BackHandler(enabled = LocalAtlasTransfer.current == null, onBack = onBack)
    Box(modifier.fillMaxSize().cataloguePaper(p).testTag("memory.review.screen")) {
        FadingColumn(
            Modifier.fillMaxSize().padding(top = 58.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    IText(group.galaxy.name, t.section, color = p.ink)
                    IText(
                        "${originLabel(
                            group.galaxy.origin
                        )} · ${date(group.galaxy.createdAt)} · ${group.memberCount} 颗记忆",
                        t.bodySmall,
                        color = p.ink2
                    )
                    actionError?.takeIf(String::isNotBlank)?.let { IText(it, t.bodySmall, color = p.signal) }
                }
            }

            item {
                ReviewSection("整理星系") {
                    IText(if (group.memberCount == 0) {
                        "这个星系是空的。保留后可放入记忆，归档后可恢复。"
                    } else {
                        "保留会把它放回星图。合并会把记忆移入另一个星系。归档后仍可恢复。"
                    }, t.bodySmall, color = p.ink2)
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        QuietAction(
                            "保留",
                            { onKeep(group.galaxy) },
                            Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).testTag("memory.review.keep")
                        )
                        if (activeTargets.isNotEmpty()) {
                            QuietAction(
                                if (choosing) "收起" else "合并到…",
                                { choosing = !choosing },
                                Modifier.heightIn(min = 48.dp).testTag("memory.review.merge")
                            )
                        }
                        QuietAction(
                            "归档",
                            { onArchive(group.galaxy) },
                            Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).testTag("memory.review.archive")
                        )
                    }
                    if (choosing) {
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            activeTargets.forEach { target ->
                                QuietAction(
                                    (if (mergeTarget?.id == target.id) "● " else "○ ") + target.name,
                                    { mergeTarget = target },
                                    Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp)
                                        .testTag("memory.review.merge.target/${target.id}")
                                )
                            }
                        }
                        mergeTarget?.let { target ->
                            QuietAction(
                                "确认合并到 ${target.name}",
                                { onMerge(group.galaxy, target) },
                                Modifier.heightIn(min = 48.dp).testTag("memory.review.merge.confirm")
                            )
                        }
                    }
                }
            }
            if (group.rows.isNotEmpty()) {
                item {
                    ReviewSection("星系中的记忆") {
                        group.rows.forEach { row -> IText(atomDetailTitle(row.atom), t.body, color = p.ink) }
                    }
                }
            }
            val shared = group.activeOverlaps.filter { it.overlap > 0.0 }.sortedByDescending { it.overlap }
            if (shared.isNotEmpty()) {
                item {
                    ReviewSection("共同记忆") {
                        shared.forEach { overlap ->
                            IText(
                                "${overlap.galaxyName} · ${(overlap.overlap * 100.0).roundToInt()}%",
                                t.bodySmall,
                                color = p.ink2
                            )
                        }
                    }
                }
            }
        }
        RoundBack(
            onBack = onBack,
            label = "返回档案",
            modifier = Modifier.align(Alignment.TopStart).padding(start = 10.dp, top = 8.dp),
        )
    }
}

@Composable
private fun ReviewSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    val p = Infoset.palette
    val t = Infoset.type
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        HorizontalDivider(thickness = .75.dp, color = p.line)
        IText(title, t.label, color = p.accent)
        content()
    }
}

private fun date(value: Long): String =
    Instant.ofEpochMilli(value).atZone(ZoneId.systemDefault()).toLocalDate().toString()

private fun originLabel(origin: String): String = when (origin.uppercase()) {
    "AIRE", "ANALYZER" -> "Aire 建立"
    "MIGRATION", "LEGACY", "LEGACY_TOOL" -> "旧版迁入"
    "SEED" -> "默认结构"
    "USER", "MANUAL" -> "手动建立"
    "SYNC" -> "同步发现"
    else -> origin
}
