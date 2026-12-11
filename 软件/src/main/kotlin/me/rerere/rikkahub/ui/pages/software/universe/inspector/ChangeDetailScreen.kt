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
import me.rerere.rikkahub.data.memory.universe.InspectorChangeItem
import me.rerere.rikkahub.data.memory.universe.InspectorGalaxyState
import me.rerere.rikkahub.data.memory.universe.InspectorLineageEdge
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.Mono
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction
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
            .background(p.base)
            .testTag("memory.inspector.detail"),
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
                    IText(change.headline, t.title, color = p.ink)
                    Mono(change.executionSource, color = p.ink3, micro = true)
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
                    SectionCard("归属变化", "memory.inspector.detail.membership") {
                        IText(
                            "加入 \${change.addedAtomIds.size} · 移出 \${change.removedAtomIds.size}",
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
                    SectionCard("变化依据", "memory.inspector.detail.basis") {
                        change.basisLines.forEach {
                            IText("· $it", t.bodySmall, color = p.ink2)
                        }
                        change.conversationIds.forEachIndexed { index, conversationId ->
                            QuietAction(
                                "打开相关聊天 \${index + 1}",
                                onClick = { onOpenConversation(conversationId) },
                                modifier = Modifier.testTag("memory.inspector.detail.conversation"),
                            )
                        }
                    }
                }
            }

            if (change.lineage.isNotEmpty()) {
                item {
                    SectionCard("谱系", "memory.inspector.detail.lineage") {
                        change.lineage.forEach { edge ->
                            LineageRow(edge, names)
                        }
                    }
                }
            }

            item {
                SectionCard("撤销", "memory.inspector.detail.undo") {
                    when {
                        change.undone ->
                            IText("这次变化已经撤销。", t.bodySmall, color = p.ink2)

                        change.undoable ->
                            QuietAction(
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
                SectionCard("更多", "memory.inspector.detail.more") {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { technicalOpen = !technicalOpen }
                            .testTag("memory.inspector.detail.technical.toggle"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        IText("技术信息", t.body, color = p.ink)
                        Mono(if (technicalOpen) "收起" else "展开", color = p.ink3, micro = true)
                    }
                    if (technicalOpen) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .testTag("memory.inspector.detail.technical"),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            change.technicalInfo.forEach { (key, value) ->
                                Mono("$key · $value", color = p.ink2, micro = true)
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

    SectionCard("前后", "memory.inspector.detail.before-after") {
        if (ids.isEmpty()) {
            IText("这次记录没有 Galaxy 状态快照。", t.bodySmall, color = p.ink2)
        }
        ids.forEach { id ->
            val old = beforeById[id]
            val current = afterById[id]
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                GalaxyStateCard(
                    label = "之前",
                    galaxy = old,
                    modifier = Modifier.weight(1f),
                )
                GalaxyStateCard(
                    label = "之后",
                    galaxy = current,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun GalaxyStateCard(
    label: String,
    galaxy: InspectorGalaxyState?,
    modifier: Modifier,
) {
    val p = Infoset.palette
    val t = Infoset.type
    Column(
        modifier
            .background(p.base2, RoundedCornerShape(14.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Mono(label, color = p.ink3, micro = true)
        if (galaxy == null) {
            IText("无", t.bodySmall, color = p.ink3)
            return@Column
        }
        IText(galaxy.name, t.body, color = p.ink)
        galaxy.description?.takeIf(String::isNotBlank)?.let {
            IText(it, t.bodySmall, color = p.ink2)
        }
        Mono("锁定 · \${lockLabel(galaxy.lockLevel)}", color = p.ink2, micro = true)
        Mono("状态 · \${statusLabel(galaxy.status)}", color = p.ink2, micro = true)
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
            .clickable { onOpenAtom(atomId) }
            .testTag("memory.inspector.detail.atom")
            .padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Mono(prefix, color = p.gold, micro = true)
        IText(
            if (tombstoned) "已删除的记忆" else title?.takeIf(String::isNotBlank) ?: "记忆",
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
        "$parent → $child · \${lineageLabel(edge.kind)}",
        t.bodySmall,
        color = p.ink2,
    )
}

@Composable
private fun SectionCard(
    title: String,
    tag: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = Infoset.palette
    val t = Infoset.type
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
            .background(p.paper, RoundedCornerShape(18.dp))
            .testTag(tag)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        IText(title, t.label, color = p.ink)
        content()
    }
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
