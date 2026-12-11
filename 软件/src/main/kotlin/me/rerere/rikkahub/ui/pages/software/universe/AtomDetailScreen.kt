package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.UniverseActor
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseSnapshot
import me.rerere.rikkahub.ui.pages.software.visual.Glyph
import me.rerere.rikkahub.ui.pages.software.visual.GlyphIcon
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.Mono
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction
import me.rerere.rikkahub.ui.pages.software.visual.RoundBack
import org.koin.compose.koinInject

internal fun atomDetailTitle(atom: MemoryAtom): String =
    atom.topic
        ?.trim()
        ?.takeIf(String::isNotEmpty)
        ?: atom.statement
            .lineSequence()
            .firstOrNull()
            ?.trim()
            ?.takeIf(String::isNotEmpty)
        ?: "原子记忆"

@Composable
internal fun AtomDetailScreen(
    memoryId: String,
    atom: MemoryAtom,
    snapshot: UniverseSnapshot,
    focusedGalaxyId: String?,
    coreResult: CoreScoreResult?,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onLocateInGalaxy: () -> Unit,
    onOpenMarkdownSource: (String, String) -> Unit,
    onOpenChatSource: (String, String?) -> Unit,
    onOpenInspectorForAtom: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val p = Infoset.palette
    val t = Infoset.type
    val zone = remember { ZoneId.systemDefault() }
    val scroll = rememberScrollState()
    var moreOpen by remember { mutableStateOf(false) }
    var membershipsOpen by remember { mutableStateOf(false) }
    var provenanceOpen by remember { mutableStateOf(true) }
    var deleteConfirmOpen by remember { mutableStateOf(false) }
    val whyHere =
        remember(atom, snapshot.version, focusedGalaxyId, coreResult) {
            buildWhyHereFacts(atom, snapshot, focusedGalaxyId, coreResult)
        }
    val memberships = snapshot.activeMembershipsByAtom[atom.id].orEmpty()
    val galaxyById = snapshot.activeGalaxies.associateBy { it.id }

    Column(
        modifier
            .fillMaxSize()
            .background(p.base)
            .testTag("memory.atom.details/${atom.id}"),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp)
                .testTag("memory.atom.detail.topbar"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RoundBack(onBack = onBack, label = "返回星图")
            Spacer(Modifier.weight(1f))
            if (
                atom.sourceKind.equals("MARKDOWN", ignoreCase = true) &&
                !atom.sourceRef.isNullOrBlank()
            ) {
                DetailGlyphAction(
                    glyph = Glyph.Pen,
                    label = "在文档中编辑",
                    onClick = { onOpenMarkdownSource(memoryId, atom.sourceRef!!) },
                )
            } else if (atom.state != MemoryAtomState.TOMBSTONED) {
                DetailGlyphAction(
                    glyph = Glyph.Pen,
                    label = "编辑记忆",
                    onClick = onEdit,
                )
            }
            Box {
                DetailGlyphAction(
                    glyph = Glyph.Menu,
                    label = "更多",
                    onClick = { moreOpen = true },
                )
                DropdownMenu(
                    expanded = moreOpen,
                    onDismissRequest = { moreOpen = false },
                ) {
                    if (
                        !atom.sourceKind.equals("MARKDOWN", ignoreCase = true) &&
                        atom.state != MemoryAtomState.TOMBSTONED
                    ) {
                        DropdownMenuItem(
                            text = { Text("删除") },
                            onClick = {
                                moreOpen = false
                                deleteConfirmOpen = true
                            },
                        )
                    }
                    if (atom.sourceKind.equals("MARKDOWN", ignoreCase = true)) {
                        DropdownMenuItem(
                            text = { Text("在文档中编辑") },
                            onClick = {
                                moreOpen = false
                                atom.sourceRef?.let { onOpenMarkdownSource(memoryId, it) }
                            },
                        )
                    }
                }
            }
        }
        HorizontalDivider(color = p.lineFaint)

        Column(
            Modifier
                .weight(1f)
                .verticalScroll(scroll)
                .padding(horizontal = 16.dp, vertical = 14.dp)
                .testTag("memory.atom.detail.body"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            IText(
                atomDetailTitle(atom),
                t.title,
                color = if (atom.pinned) p.gold else p.ink,
            )
            atom.occurredAt?.let { occurredAt ->
                Mono(
                    Instant.ofEpochMilli(occurredAt).atZone(zone).toLocalDate().toString(),
                    micro = true,
                )
            } ?: Mono("发生时间未知", micro = true)

            if (memberships.isNotEmpty()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .testTag("memory.atom.memberships"),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    memberships.forEach { membership ->
                        val galaxy = galaxyById[membership.galaxyId] ?: return@forEach
                        val anchor = snapshot.anchorByAtom[atom.id] == galaxy.id
                        MembershipChip(
                            label = galaxy.name,
                            anchor = anchor,
                            onClick = { membershipsOpen = true },
                        )
                    }
                }
            } else {
                QuietAction("游离星 · 选择 Galaxy", { membershipsOpen = true })
            }

            IText(atom.statement, t.body)

            Spacer(Modifier.height(6.dp))
            QuietAction(
                if (provenanceOpen) "收起来历" else "来历",
                { provenanceOpen = !provenanceOpen },
                modifier = Modifier.testTag("memory.atom.provenance.toggle"),
            )
            if (provenanceOpen) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    atom.sourceSummary?.takeIf(String::isNotBlank)?.let {
                        IText("来源 · $it", t.bodySmall, color = p.ink2)
                    }
                    IText(
                        "浮现 ${atom.surfaceCount} 次 · 主动召回 ${atom.recallCount} 次",
                        t.bodySmall,
                        color = p.ink2,
                    )
                    atom.lastRecalledAt?.let {
                        IText(
                            "最近一次被想起 · " +
                                Instant.ofEpochMilli(it).atZone(zone).toLocalDate().toString(),
                            t.bodySmall,
                            color = p.ink2,
                        )
                    }
                    val factors =
                        listOfNotNull(
                            atom.importance?.let { "重要性 ${"%.2f".format(it.coerceIn(0.0, 1.0))}" },
                            atom.stability?.let { "稳定性 ${"%.2f".format(it.coerceIn(0.0, 1.0))}" },
                            atom.confidence?.let { "可信 ${"%.2f".format(it.coerceIn(0.0, 1.0))}" },
                        )
                    if (factors.isNotEmpty()) {
                        IText(factors.joinToString(" · "), t.bodySmall, color = p.ink2)
                    }
                    WhyHereSection(
                        facts = whyHere,
                        modifier = Modifier.fillMaxWidth(),
                        onOpenInspector = { onOpenInspectorForAtom(atom.id) },
                    )
                }
            }

            Spacer(
                Modifier
                    .fillMaxWidth()
                    .height(24.dp)
                    .testTag("memory.atom.detail.end"),
            )
        }

        HorizontalDivider(color = p.lineFaint)
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 4.dp)
                .testTag("memory.atom.detail.actions"),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            atom.sourceRef
                ?.takeIf { atom.sourceKind == "CHAT" && it.isNotBlank() }
                ?.let { source ->
                    val conversationId = source.substringBefore('#')
                    val messageId = source.substringAfter('#', "").takeIf(String::isNotBlank)
                    QuietAction("↗ 来源", { onOpenChatSource(conversationId, messageId) })
                }
            atom.sourceRef
                ?.takeIf { atom.sourceKind.equals("MARKDOWN", true) && it.isNotBlank() }
                ?.let { source ->
                    QuietAction("↗ 来源", { onOpenMarkdownSource(memoryId, source) })
                }
            QuietAction("◎ 在星图中定位", onLocateInGalaxy)
        }
    }

    if (deleteConfirmOpen) {
        AlertDialog(
            onDismissRequest = { deleteConfirmOpen = false },
            containerColor = p.paper,
            title = { IText("删除这条记忆？", t.title) },
            text = {
                IText(
                    "正文和来源会被清除，只保留一个空记录以免关联断开",
                    t.body,
                    color = p.ink,
                )
            },
            confirmButton = {
                QuietAction(
                    "确认删除",
                    {
                        deleteConfirmOpen = false
                        onDelete()
                    },
                    color = p.signal,
                    modifier = Modifier.testTag("memory.atom.delete.confirm"),
                )
            },
            dismissButton = {
                QuietAction("取消", { deleteConfirmOpen = false })
            },
        )
    }

    if (membershipsOpen) {
        AtomMembershipEditorV2(
            memoryId = memoryId,
            atom = atom,
            snapshot = snapshot,
            service = koinInject(),
            onDismiss = { membershipsOpen = false },
        )
    }
}

@Composable
private fun MembershipChip(
    label: String,
    anchor: Boolean,
    onClick: () -> Unit,
) {
    val p = Infoset.palette
    val t = Infoset.type
    val source = remember { MutableInteractionSource() }
    Box(
        Modifier
            .heightIn(min = 36.dp)
            .clip(RoundedCornerShape(50))
            .background(if (anchor) p.accent.copy(alpha = .16f) else p.paper)
            .clickable(
                interactionSource = source,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp, vertical = 7.dp),
    ) {
        IText((if (anchor) "● " else "○ ") + label, t.label, color = if (anchor) p.accent else p.ink2)
    }
}

@Composable
internal fun DetailGlyphAction(
    glyph: Glyph,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = Infoset.palette
    val source = remember { MutableInteractionSource() }
    Box(
        modifier
            .size(48.dp)
            .clip(RoundedCornerShape(50))
            .clickable(
                interactionSource = source,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        GlyphIcon(glyph, p.ink, size = 18.dp)
    }
}

@Composable
private fun AtomMembershipEditorV2(
    memoryId: String,
    atom: MemoryAtom,
    snapshot: UniverseSnapshot,
    service: MemoryGalaxyService,
    onDismiss: () -> Unit,
) {
    val p = Infoset.palette
    val t = Infoset.type
    val current = snapshot.activeMembershipsByAtom[atom.id].orEmpty()
    val currentIds = current.mapTo(linkedSetOf()) { it.galaxyId }
    var draft by remember(atom.id, snapshot.version) { mutableStateOf<Set<String>>(currentIds) }
    var anchor by
        remember(atom.id, snapshot.version) {
            mutableStateOf(snapshot.anchorByAtom[atom.id]?.takeIf { it in currentIds })
        }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = p.paper,
        title = { IText("Galaxy 归属", t.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                snapshot.activeGalaxies.forEach { galaxy ->
                    val selected = galaxy.id in draft
                    QuietAction(
                        (if (selected) "✓ " else "○ ") + galaxy.name,
                        {
                            draft =
                                if (selected) {
                                    val next = draft - galaxy.id
                                    if (anchor == galaxy.id) anchor = next.firstOrNull()
                                    next
                                } else {
                                    draft + galaxy.id
                                }
                            if (anchor == null && draft.isNotEmpty()) anchor = draft.first()
                        },
                    )
                    if (selected) {
                        QuietAction(
                            if (anchor == galaxy.id) "● 主归属 · ${galaxy.name}" else "设为主归属 · ${galaxy.name}",
                            { anchor = galaxy.id },
                            enabled = anchor != galaxy.id,
                        )
                    }
                }
                if (failed) IText("Galaxy 归属没有保存。", t.bodySmall, color = p.signal)
            }
        },
        confirmButton = {
            QuietAction(
                "保存",
                {
                    if (saving) return@QuietAction
                    saving = true
                    failed = false
                    scope.launch {
                        runCatching {
                            service.setMemberships(
                                library = memoryId,
                                actor = UniverseActor.User,
                                atomId = atom.id,
                                galaxyIds = draft,
                                anchorId = anchor?.takeIf { it in draft },
                                expectedRevisions =
                                    snapshot.activeGalaxies.associate { it.id to it.revision },
                                reason = "MEMORY_UNIVERSE_UI",
                            )
                        }.onSuccess {
                            onDismiss()
                        }.onFailure {
                            failed = true
                        }
                        saving = false
                    }
                },
                enabled = !saving,
            )
        },
        dismissButton = { QuietAction("取消", onDismiss) },
    )
}
