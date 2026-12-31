package me.rerere.rikkahub.ui.pages.software.universe.inspector

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import me.rerere.rikkahub.data.memory.universe.InspectorChangeItem
import me.rerere.rikkahub.data.memory.universe.InspectorGalaxyState
import me.rerere.rikkahub.data.memory.universe.InspectorLineageEdge
import me.rerere.rikkahub.ui.pages.software.universe.FolioAction
import me.rerere.rikkahub.ui.pages.software.universe.FolioDatum
import me.rerere.rikkahub.ui.pages.software.universe.FolioDisclosure
import me.rerere.rikkahub.ui.pages.software.universe.FolioNote
import me.rerere.rikkahub.ui.pages.software.universe.LedgerSection
import me.rerere.rikkahub.ui.pages.software.universe.PlatePair
import me.rerere.rikkahub.ui.pages.software.universe.cataloguePaper
import me.rerere.rikkahub.ui.pages.software.visual.FadingColumn
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.Mono
import me.rerere.rikkahub.ui.pages.software.visual.RoundBack

@Composable
internal fun ChangeDetailScreen(
    change: InspectorChangeItem,
    onBack: () -> Unit,
    onOpenAtom: (String) -> Unit,
    onOpenConversation: (String) -> Unit,
    onUndoRequested: (InspectorChangeItem) -> Unit,
    modifier: Modifier = Modifier,
    atomTitles: Map<String, String> = emptyMap(),
    tombstonedAtomIds: Set<String> = emptySet(),
) {
    val p = Infoset.palette
    val t = Infoset.type
    var technicalOpen by remember(change.id) { mutableStateOf(false) }
    val names =
        remember(change.id) {
            (change.beforeGalaxies + change.afterGalaxies)
                .associate { it.id to it.name }
        }

    Box(
        modifier
            .fillMaxSize()
            .cataloguePaper(p)
            .testTag("memory.inspector.detail"),
    ) {
        FadingColumn(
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
                    IText(change.headline, t.section, color = p.ink)
                    FolioDatum(change.executionSource)
                    change.reason?.takeIf(String::isNotBlank)?.let {
                        IText("“$it”", t.body, color = p.ink2)
                    }
                }
            }

            item {
                BeforeAfterSection(
                    before = change.beforeGalaxies,
                    after = change.afterGalaxies,
                )
            }

            if (change.addedAtomIds.isNotEmpty() || change.removedAtomIds.isNotEmpty()) {
                item {
                    LedgerSection("归属变化", "memory.inspector.detail.membership") {
                        IText(
                            "加入 ${change.addedAtomIds.size} · 移出 ${change.removedAtomIds.size}",
                            t.bodySmall,
                            color = p.ink2,
                        )
                        change.addedAtomIds.forEach { atomId ->
                            AtomChangeRow(
                                prefix = "加入",
                                atomId = atomId,
                                title = atomTitles[atomId],
                                tombstoned = atomId in tombstonedAtomIds,
                                onOpenAtom = onOpenAtom,
                            )
                        }
                        change.removedAtomIds.forEach { atomId ->
                            AtomChangeRow(
                                prefix = "移出",
                                atomId = atomId,
                                title = atomTitles[atomId],
                                tombstoned = atomId in tombstonedAtomIds,
                                onOpenAtom = onOpenAtom,
                            )
                        }
                    }
                }
            }

            if (change.basisLines.isNotEmpty() || change.conversationIds.isNotEmpty()) {
                item {
                    LedgerSection("变化依据", "memory.inspector.detail.basis") {
                        change.basisLines.forEach {
                            FolioNote(it)
                        }
                        change.conversationIds.forEachIndexed { index, conversationId ->
                            FolioAction(
                                "打开相关聊天 ${index + 1}",
                                onClick = { onOpenConversation(conversationId) },
                                modifier = Modifier.testTag("memory.inspector.detail.conversation"),
                            )
                        }
                    }
                }
            }

            if (change.lineage.isNotEmpty()) {
                item {
                    LedgerSection("谱系", "memory.inspector.detail.lineage") {
                        change.lineage.forEach { edge ->
                            LineageRow(edge, names)
                        }
                    }
                }
            }

            item {
                LedgerSection("撤销", "memory.inspector.detail.undo") {
                    when {
                        change.undone ->
                            IText("这次变化已经撤销。", t.bodySmall, color = p.ink2)

                        change.undoable ->
                            FolioAction(
                                "查看撤销预览",
                                onClick = { onUndoRequested(change) },
                                modifier = Modifier.testTag("memory.inspector.detail.undo.open"),
                            )

                        else ->
                            IText(
                                "这条记录当前不可直接撤销。",
                                t.bodySmall,
                                color = p.ink2,
                            )
                    }
                }
            }

            item {
                LedgerSection("更多", "memory.inspector.detail.more") {
                    FolioDisclosure(
                        "技术信息",
                        technicalOpen,
                        "memory.inspector.detail.technical.toggle",
                    ) { technicalOpen = !technicalOpen }
                    if (technicalOpen) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .testTag("memory.inspector.detail.technical"),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            change.technicalInfo.forEach { (key, value) ->
                                FolioDatum("$key · $value")
                            }
                        }
                    }
                }
            }
        }

        RoundBack(
            onBack = onBack,
            label = "返回变化记录",
            modifier =
            Modifier
                .align(Alignment.TopStart)
                .padding(start = 10.dp, top = 8.dp),
        )
    }
}

@Composable
private fun BeforeAfterSection(
    before: List<InspectorGalaxyState>,
    after: List<InspectorGalaxyState>,
) {
    val p = Infoset.palette
    val t = Infoset.type
    val beforeById = before.associateBy { it.id }
    val afterById = after.associateBy { it.id }
    val ids = (beforeById.keys + afterById.keys).toList()

    LedgerSection("前后", "memory.inspector.detail.before-after") {
        if (ids.isEmpty()) {
            IText("这次记录没有 Galaxy 状态快照。", t.bodySmall, color = p.ink2)
        }
        ids.forEach { id ->
            val old = beforeById[id]
            val current = afterById[id]
            PlatePair(
                first = { GalaxyPlate("之前", old) },
                second = { GalaxyPlate("之后", current) },
            )
        }
    }
}

@Composable
private fun GalaxyPlate(
    label: String,
    galaxy: InspectorGalaxyState?,
) {
    val p = Infoset.palette
    val t = Infoset.type
    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        IText(label, t.label, color = p.accent)
        if (galaxy == null) {
            IText("无", t.bodySmall, color = p.ink2)
            return@Column
        }
        IText(galaxy.name, t.body, color = p.ink)
        galaxy.description?.takeIf(String::isNotBlank)?.let {
            IText(it, t.bodySmall, color = p.ink2)
        }
        FolioDatum("锁定 · ${lockLabel(galaxy.lockLevel)}")
        FolioDatum("状态 · ${statusLabel(galaxy.status)}")
    }
}

@Composable
private fun AtomChangeRow(
    prefix: String,
    atomId: String,
    title: String?,
    tombstoned: Boolean,
    onOpenAtom: (String) -> Unit,
) {
    val p = Infoset.palette
    val t = Infoset.type
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp).clickable { onOpenAtom(atomId) }
            .testTag("memory.inspector.detail.atom")
            .padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Mono(prefix, color = p.gold, micro = true)
        IText(
            if (tombstoned || title.isNullOrBlank()) "已删除的记忆" else title,
            t.bodySmall,
            color = p.ink,
        )
    }
}

@Composable
private fun LineageRow(
    edge: InspectorLineageEdge,
    names: Map<String, String>,
) {
    val p = Infoset.palette
    val t = Infoset.type
    val parent = names[edge.parentId] ?: "原 Galaxy"
    val child = names[edge.childId] ?: "新 Galaxy"
    IText(
        "$parent → $child · ${lineageLabel(edge.kind)}",
        t.bodySmall,
        color = p.ink2,
    )
}

private fun lockLabel(value: String): String =
    when (value) {
        "FIXED" -> "固定结构"
        "CONFIRM" -> "需要确认"
        else -> "开放整理"
    }

private fun statusLabel(value: String): String =
    when (value) {
        "ACTIVE" -> "使用中"
        "REVIEW" -> "待整理"
        "ARCHIVED" -> "已归档"
        "MERGED" -> "已并入"
        "SPLIT" -> "已拆分"
        else -> value
    }

private fun lineageLabel(value: String): String =
    when (value) {
        "MERGE" -> "并入"
        "SPLIT" -> "拆分"
        "SPIN_OFF" -> "分出"
        else -> "结构变化"
    }
