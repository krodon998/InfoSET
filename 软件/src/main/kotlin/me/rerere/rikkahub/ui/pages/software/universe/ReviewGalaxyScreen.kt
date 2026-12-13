package me.rerere.rikkahub.ui.pages.software.universe

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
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
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction
import me.rerere.rikkahub.ui.pages.software.visual.RoundBack
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt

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
    BackHandler(enabled = LocalAtlasTransfer.current == null, onBack = onBack)
    Box(modifier.fillMaxSize().cataloguePaper(p).testTag("memory.review.screen")) {
        LazyColumn(
            Modifier.fillMaxSize().padding(top = 58.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    IText(group.galaxy.name, t.title, color = p.ink)
                    IText("来源 · ${originLabel(group.galaxy.origin)}", t.bodySmall, color = p.ink2)
                    IText("建立于 ${date(group.galaxy.createdAt)} · ${group.memberCount} 颗", t.bodySmall, color = p.ink2)
                    IText("状态 · 待整理", t.mono, color = p.accent)
                    actionError?.takeIf(String::isNotBlank)?.let { IText(it, t.bodySmall, color = p.signal) }
                }
            }
            item {
                ReviewSection("重叠情况") {
                    group.nearestActiveGalaxyName?.let { name ->
                        IText(
                            "最接近 · $name · ${(group.nearestActiveOverlap * 100.0).roundToInt()}%",
                            t.bodySmall,
                            color = p.ink
                        )
                    } ?: IText("当前没有可比较的使用中 Galaxy。", t.bodySmall, color = p.ink2)
                    group.activeOverlaps.forEach { overlap ->
                        IText(
                            "${overlap.galaxyName} · ${(overlap.overlap * 100.0).roundToInt()}%",
                            t.bodySmall,
                            color = p.ink2
                        )
                    }
                }
            }
            item {
                ReviewSection("成员") {
                    group.rows.forEach { row ->
                        val title =
                            row.atom.topic?.takeIf(String::isNotBlank)
                                ?: row.atom.statement.lineSequence().firstOrNull().orEmpty().ifBlank { "记忆" }
                        IText("· $title", t.bodySmall, color = p.ink)
                    }
                }
            }
            item {
                ReviewSection("整理") {
                    IText("只有隐可以处理待整理 Galaxy。", t.bodySmall, color = p.ink2)
                    QuietAction(
                        "保留",
                        { onKeep(group.galaxy) },
                        modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).testTag("memory.review.keep")
                    )
                    if (activeTargets.isNotEmpty()) {
                        IText("合并到…", t.bodySmall, color = p.ink2)
                        activeTargets.forEach { target ->
                            QuietAction(
                                (if (mergeTarget?.id == target.id) "● " else "○ ") + target.name,
                                { mergeTarget = target },
                                modifier = Modifier.heightIn(
                                    min = 48.dp
                                ).widthIn(min = 48.dp).testTag("memory.review.merge.target/${target.id}"),
                            )
                        }
                        mergeTarget?.let { target ->
                            QuietAction(
                                "确认合并到 ${target.name}",
                                { onMerge(group.galaxy, target) },
                                modifier = Modifier.heightIn(
                                    min = 48.dp
                                ).widthIn(min = 48.dp).testTag("memory.review.merge.confirm"),
                            )
                        }
                    }
                    QuietAction(
                        "归档",
                        { onArchive(group.galaxy) },
                        modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).testTag("memory.review.archive")
                    )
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
    "MIGRATION", "LEGACY" -> "迁移发现"
    "SEED" -> "默认结构"
    "USER", "MANUAL" -> "手动建立"
    "SYNC" -> "同步发现"
    else -> origin
}
