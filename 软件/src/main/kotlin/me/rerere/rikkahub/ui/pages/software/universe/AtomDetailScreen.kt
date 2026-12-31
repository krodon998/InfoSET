package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.UniverseActor
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseSnapshot
import me.rerere.rikkahub.ui.pages.memory.universe.AtomSourcePreview
import me.rerere.rikkahub.ui.pages.software.visual.Glyph
import me.rerere.rikkahub.ui.pages.software.visual.GlyphIcon
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.Mono
import me.rerere.rikkahub.ui.pages.software.visual.RoundBack
import me.rerere.rikkahub.ui.pages.software.visual.archivePaper
import me.rerere.rikkahub.ui.pages.software.visual.fadingScroll
import me.rerere.rikkahub.ui.pages.software.visual.focusRing
import org.koin.compose.koinInject
import java.time.Instant
import java.time.ZoneId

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
    flight: SpecimenFlight? = null,
    fromArchive: Boolean = false,
    allowLocate: Boolean = true,
    scroll: ScrollState = rememberScrollState(),
    resolvedSources: List<AtomSourcePreview>? = null,
) {
    val p = Infoset.palette
    val t = Infoset.type
    val zone = remember { ZoneId.systemDefault() }
    val keyboard = LocalInputModeManager.current.inputMode == InputMode.Keyboard
    val titleFocus = remember(atom.id) { FocusRequester() }
    var titleFocused by remember(atom.id) { mutableStateOf(false) }
    LaunchedEffect(atom.id) { if (keyboard && scroll.value == 0) titleFocus.requestFocus() }
    val date = remember(atom.occurredAt, zone) {
        atom.occurredAt?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate().toString() } ?: "发生时间未知"
    }
    var membershipsOpen by remember { mutableStateOf(false) }
    var provenanceOpen by remember { mutableStateOf(true) }
    var deleteConfirmOpen by remember { mutableStateOf(false) }
    val whyHere =
        remember(atom, snapshot.version, focusedGalaxyId, coreResult) {
            buildWhyHereFacts(atom, snapshot, focusedGalaxyId, coreResult)
        }
    val memberships = snapshot.activeMembershipsByAtom[atom.id].orEmpty()
        .sortedByDescending { it.galaxyId == snapshot.anchorByAtom[atom.id] }
    val galaxyById = snapshot.activeGalaxies.associateBy { it.id }

    Column(
        modifier
            .fillMaxSize()
            .specimenReveal(flight)
            .cataloguePaper(p)
            .testTag("memory.atom.details/${atom.id}"),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp)
                .testTag("memory.atom.detail.topbar"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RoundBack(onBack = onBack, label = if (fromArchive) "返回档案" else "返回星图")
            Spacer(Modifier.width(8.dp))
            SpecimenMark(flight, (atom.importance ?: 0.0) >= .7)
            IText(
                if ((atom.importance ?: 0.0) >= .7) "重要记忆" else "记忆标本",
                t.label,
                Modifier.weight(1f).padding(start = 6.dp),
                color = p.ink2,
            )
            Box(Modifier.size(48.dp).testTag("memory.atom.history")
                .clickable(role = Role.Button, onClickLabel = "查看变化记录") { onOpenInspectorForAtom(atom.id) }
                .semantics { contentDescription = "变化记录" }, contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(19.dp)) {
                    val r = size.minDimension * .44f
                    drawCircle(p.ink2, r, center, style = Stroke(1.15.dp.toPx()))
                    drawLine(p.ink2, center, center - Offset(0f, r * .63f), 1.3.dp.toPx())
                    drawLine(p.ink2, center, center + Offset(r * .46f, r * .24f), 1.3.dp.toPx())
                }
            }
            val sourceRef = atom.sourceRef
            if (
                atom.sourceKind.equals("MARKDOWN", ignoreCase = true) &&
                !sourceRef.isNullOrBlank()
            ) {
                DetailGlyphAction(
                    glyph = Glyph.Pen,
                    label = "在文档中编辑",
                    onClick = { onOpenMarkdownSource(memoryId, sourceRef) },
                )
            } else if (atom.state != MemoryAtomState.TOMBSTONED) {
                DetailGlyphAction(
                    glyph = Glyph.Pen,
                    label = "编辑记忆",
                    onClick = onEdit,
                )
            }
            if (!atom.sourceKind.equals("MARKDOWN", ignoreCase = true) && atom.state != MemoryAtomState.TOMBSTONED) {
                DetailGlyphAction(
                    glyph = Glyph.Trash,
                    label = "删除记忆",
                    onClick = { deleteConfirmOpen = true },
                    modifier = Modifier.testTag("memory.atom.delete"),
                )
            }
        }
        HorizontalDivider(color = p.lineFaint)

        Column(
            Modifier
                .weight(1f)
                .align(Alignment.CenterHorizontally)
                .widthIn(max = 700.dp)
                .fillMaxWidth()
                .specimenReveal(flight, text = true)
                .testTag("memory.atom.detail.body")
                .fadingScroll(scroll)
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            IText(
                atom.statement,
                t.bodyDetail,
                Modifier.focusRequester(titleFocus).onFocusChanged { titleFocused = it.isFocused }
                    .focusRing(titleFocused && keyboard).focusable().semantics { heading() },
                color = archivePaper(p).ink,
                maxLines = Int.MAX_VALUE,
            )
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
                        MembershipLabel(
                            label = galaxy.name,
                            anchor = anchor,
                            onClick = { membershipsOpen = true },
                        )
                    }
                }
            } else {
                FolioAction("游离星 · 选择 Galaxy", { membershipsOpen = true })
            }

            FolioDatum(date)
            FolioRule()
            if (resolvedSources != null) {
                FolioDatum("原话 · ${resolvedSources.size}")
                resolvedSources.forEach { source ->
                    var expanded by remember(source.key) { mutableStateOf(false) }
                    FolioDisclosure(
                        (source.day ?: "发生时间未知") + " · " + source.label,
                        expanded, "memory.atom.source.${source.key.hashCode()}",
                    ) { expanded = !expanded }
                    if (expanded) {
                        androidx.compose.foundation.text.selection.SelectionContainer {
                            IText(source.preview, t.bodyDetail, Modifier.padding(start = 10.dp),
                                color = archivePaper(p).ink)
                        }
                        when {
                            source.conversationId != null && source.messageId != null ->
                                FolioAction("↗ 查看原消息", { onOpenChatSource(source.conversationId, source.messageId) })
                            source.markdownPath != null ->
                                FolioAction("↗ 查看来源文档", { onOpenMarkdownSource(memoryId, source.markdownPath) })
                            else -> Unit
                        }
                    }
                }
            } else atom.sourceExcerpt?.takeIf { it.isNotBlank() && it !in atom.statement }?.let { evidence ->
                Spacer(Modifier.height(14.dp))
                FolioDatum("原话")
                androidx.compose.foundation.text.selection.SelectionContainer {
                    IText(evidence, t.bodyDetail,
                        Modifier.padding(start = 10.dp, top = 6.dp).testTag("memory.atom.evidence"),
                        color = archivePaper(p).ink)
                }
            }
            Spacer(Modifier.height(8.dp))
            FolioRule()
            FolioDisclosure(
                if (provenanceOpen) "收起来历" else "来历",
                provenanceOpen,
                "memory.atom.provenance.toggle",
            ) { provenanceOpen = !provenanceOpen }
            if (provenanceOpen) {
                Column(Modifier.padding(start = 9.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    me.rerere.rikkahub.ui.pages.assistant.detail.AtomVectorRebindControl(memoryId, atom)
                    atom.sourceSummary?.takeIf { resolvedSources == null && it.isNotBlank() }?.let {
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
                        FolioDatum(factors.joinToString(" · "))
                    }
                    Spacer(Modifier.height(5.dp))
                    WhyHereSection(
                        facts = whyHere,
                        modifier = Modifier.fillMaxWidth(),
                        onOpenInspector = null,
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
            atom.sourceRef.takeIf { resolvedSources == null }
                ?.takeIf { atom.sourceKind.equals("CHAT", ignoreCase = true) && it.isNotBlank() }
                ?.let { source ->
                    val conversationId = source.substringBefore('#').removePrefix("CHAT:").trim()
                    val messageId = source.substringAfter('#', "").takeIf(String::isNotBlank)
                    FolioAction(
                        "↗ 来源",
                        { onOpenChatSource(conversationId, messageId) },
                        modifier = Modifier.testTag("memory.atom.chatSource")
                    )
                }
            atom.sourceRef.takeIf { resolvedSources == null }
                ?.takeIf { atom.sourceKind.equals("MARKDOWN", true) && it.isNotBlank() }
                ?.let { source ->
                    FolioAction("↗ 来源", { onOpenMarkdownSource(memoryId, source) })
                }
            if (allowLocate) FolioAction("◎ 在星图中定位", onLocateInGalaxy)
        }
    }

    if (deleteConfirmOpen) {
        FolioDialog(
            onDismissRequest = { deleteConfirmOpen = false },
            title = { IText("删除这条记忆？", t.title) },
            text = {
                IText(
                    "正文和来源会被清除，只保留一个空记录以免关联断开",
                    t.body,
                    color = p.ink,
                )
            },
            confirmButton = {
                FolioAction(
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
                FolioAction("取消", { deleteConfirmOpen = false })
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
private fun MembershipLabel(
    label: String,
    anchor: Boolean,
    onClick: () -> Unit,
) {
    val p = Infoset.palette
    val t = Infoset.type
    Row(
        Modifier.atlasAction((if (anchor) "主归属 · " else "其他归属 · ") + label, onClick)
            .padding(end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IText(if (anchor) "● " else "○ ", t.label, color = if (anchor) p.accent else p.ink2)
        IText(label, t.label, color = if (anchor) p.accent else p.ink2)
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
    Box(
        modifier.size(48.dp).atlasAction(label, onClick),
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

    FolioDialog(
        onDismissRequest = onDismiss,
        title = { IText("Galaxy 归属", t.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                snapshot.activeGalaxies.forEach { galaxy ->
                    val selected = galaxy.id in draft
                    FolioAction(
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
                        FolioAction(
                            if (anchor == galaxy.id) "● 主归属 · ${galaxy.name}" else "设为主归属 · ${galaxy.name}",
                            { anchor = galaxy.id },
                            enabled = anchor != galaxy.id,
                        )
                    }
                }
                if (currentIds.isNotEmpty() && draft.isEmpty()) IText("请至少保留一个星系，或加入另一个星系。", t.bodySmall, color = p.signal)
                if (failed) IText("Galaxy 归属没有保存。", t.bodySmall, color = p.signal)
            }
        },
        confirmButton = {
            FolioAction(
                "保存",
                {
                    if (saving || (currentIds.isNotEmpty() && draft.isEmpty())) return@FolioAction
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
                enabled = !saving && (currentIds.isEmpty() || draft.isNotEmpty()),
            )
        },
        dismissButton = { FolioAction("取消", onDismiss) },
    )
}
