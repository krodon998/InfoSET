package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.ui.pages.memory.universe.ArchiveAtomRow
import me.rerere.rikkahub.ui.pages.memory.universe.ArchiveFilter
import me.rerere.rikkahub.ui.pages.memory.universe.ArchiveGalaxyGroup
import me.rerere.rikkahub.ui.pages.memory.universe.ArchiveMembershipDot
import me.rerere.rikkahub.ui.pages.memory.universe.ArchiveUiState
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseGalaxy
import me.rerere.rikkahub.ui.pages.software.visual.FadingColumn
import me.rerere.rikkahub.ui.pages.software.visual.Glyph
import me.rerere.rikkahub.ui.pages.software.visual.GlyphIcon
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.Mono
import me.rerere.rikkahub.ui.pages.software.visual.focusRing
import me.rerere.rikkahub.ui.pages.software.visual.fourStar
import me.rerere.rikkahub.ui.pages.software.visual.nodeX
import me.rerere.rikkahub.ui.pages.software.visual.nodeY
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ArchiveScreen(
    state: ArchiveUiState,
    onSearchQueryChange: (String) -> Unit,
    onFilterChange: (ArchiveFilter) -> Unit,
    onSelectAtom: (ArchiveAtomRow) -> Unit,
    onToggleSelection: (ArchiveAtomRow) -> Unit,
    onSelectAllVisible: (List<String>) -> Unit,
    onClearSelection: () -> Unit,
    onAssignSelection: (String) -> Unit,
    onUnassignSelection: () -> Unit,
    onSetPrimarySelection: (String) -> Unit,
    onCreateGalaxyFromSelection: (String, String?, String?) -> Unit,
    onPinSelection: () -> Unit,
    onDeleteSelection: () -> Unit,
    onRestoreArchivedGalaxy: (UniverseGalaxy) -> Unit,
    onReviewKeep: (UniverseGalaxy) -> Unit = {},
    onReviewMerge: (UniverseGalaxy, UniverseGalaxy) -> Unit = { _, _ -> },
    onReviewArchive: (UniverseGalaxy) -> Unit = {},
    actionError: String?,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    restoreRow: AtlasAddress? = null,
    onReviewVisible: (Boolean) -> Unit = {},
    hostedToolbar: Boolean = false,
    compactIndex: Boolean = false,
    toolbarInset: Dp = 0.dp,
    dockClearance: Dp = 0.dp,
    firstGalaxyId: String? = null,
    openChapters: MutableState<List<String>> = rememberOpenChapters(state.memoryId),
) {
    val p = Infoset.palette
    val t = Infoset.type
    var archivedExpanded by rememberSaveable { mutableStateOf(false) }
    var reviewDetail by remember { mutableStateOf<ArchiveGalaxyGroup?>(null) }
    var galaxyPickerMode by remember { mutableStateOf<ArchiveGalaxyPickerMode?>(null) }
    var createGalaxyOpen by remember { mutableStateOf(false) }
    var deleteConfirmOpen by remember { mutableStateOf(false) }

    reviewDetail?.let { group ->
        DisposableEffect(group.galaxy.id) {
            onReviewVisible(true)
            onDispose { onReviewVisible(false) }
        }
        ReviewGalaxyScreen(
            group = group,
            activeTargets = state.activeGalaxyTargets,
            onBack = { reviewDetail = null },
            onKeep = { galaxy ->
                onReviewKeep(galaxy)
                reviewDetail = null
            },
            onMerge = { source, target ->
                onReviewMerge(source, target)
                reviewDetail = null
            },
            onArchive = { galaxy ->
                onReviewArchive(galaxy)
                reviewDetail = null
            },
            actionError = actionError,
            modifier = modifier,
        )
        return
    }

    // Keep the everyday archive about records. "按星系" still inventories every empty
    // galaxy, and an explicit entry from the sky always keeps the source in view.
    val chapters = remember(state.preparedGroups.active, state.currentFilter, firstGalaxyId) {
        state.preparedGroups.active.filter {
            state.currentFilter != ArchiveFilter.ALL || it.rows.isNotEmpty() || it.galaxy.id == firstGalaxyId
        }.sortedByDescending { it.galaxy.id == firstGalaxyId }
    }
    val moving = remember(state.memoryId) { mutableStateMapOf<String, ChapterMotion>() }
    val scope = rememberCoroutineScope()
    val animate = Infoset.env.atlasMotion
    val drift = rememberArchiveDrift(listState, animate)
    var opened by openChapters
    fun toggle(id: String) {
        val wasOpen = id in opened
        opened = if (wasOpen) opened - id else opened + id
        if (!animate) {
            moving.remove(id)
            return
        }
        val motion = moving.getOrPut(id) { ChapterMotion(wasOpen) }
        scope.launch {
            motion.move(!wasOpen)
            // A reversal cancels its predecessor. Only the last arrival can retire the clock.
            if (moving[id] === motion && (id in opened) != wasOpen) moving.remove(id)
        }
    }
    val selectionMode = state.selectedAtomIds.isNotEmpty()
    // Keep More open across lazy-list movement, but not across a different
    // archive/galaxy or between compact index and expanded search.
    val filterDisclosure = rememberSaveable(state.memoryId, state.scopeGalaxyId, compactIndex) {
        mutableStateOf(state.scopeGalaxyId == null && state.currentFilter in setOf(
            ArchiveFilter.DORMANT, ArchiveFilter.REVIEW_GALAXIES, ArchiveFilter.ARCHIVED_GALAXIES))
    }
    val foldDrift = compactIndex && state.currentFilter == ArchiveFilter.ALL
    val showDrift = !foldDrift || DRIFT_CHAPTER in opened
    val focus = LocalFocusManager.current
    val density = LocalDensity.current
    var barHeight by remember { mutableIntStateOf(0) }
    val bottom = dockClearance + with(density) { if (selectionMode) barHeight.toDp() + 18.dp else 26.dp }
    val openRow: (ArchiveAtomRow) -> Unit = { row ->
        if (selectionMode) {
            onToggleSelection(row)
        } else {
            focus.clearFocus()
            onSelectAtom(row)
        }
    }
    val selectedRows =
        remember(state.selectedAtomIds, state.visibleAtomIds, state.searchRows, state.preparedGroups) {
            if (!selectionMode) return@remember emptyList<ArchiveAtomRow>()
            (
                state.searchRows +
                    state.preparedGroups.active.flatMap { it.rows } +
                    state.preparedGroups.review.flatMap { it.rows } +
                    state.preparedGroups.archived.flatMap { it.rows } +
                    state.preparedGroups.drifting
                ).distinctBy { it.atom.id }
                .filter { it.atom.id in state.selectedAtomIds }
        }
    val containsMarkdown =
        selectedRows.any {
            it.atom.sourceKind.equals("MARKDOWN", ignoreCase = true)
        }
    val canRemoveFromCurrentGalaxy =
        state.currentGalaxyGroupContext != null &&
            state.activeGalaxyTargets.any {
                it.id == state.currentGalaxyGroupContext
            }

    Box(modifier.fillMaxSize().cataloguePaper(p)) {
        Column(Modifier.fillMaxSize()) {
            if (!hostedToolbar) ArchiveToolbar(state.searchQuery, onSearchQueryChange, state.visibleAtomIds.size)
            FadingColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().testTag("memory.archive.list"),
                contentPadding = PaddingValues(start = 22.dp, end = 22.dp, top = toolbarInset + 8.dp, bottom = bottom),
            ) {
                if (!compactIndex || state.currentFilter != ArchiveFilter.ALL) {
                    item("archive-filters") {
                        ArchiveFilterStrip(state.currentFilter, state.scopeGalaxyId != null, filterDisclosure, onFilterChange)
                    }
                }

                val groups = state.preparedGroups
                val empty = when {
                    state.searchQuery.isNotBlank() && state.searchRows.isEmpty() -> "没有匹配的记忆"
                    state.searchQuery.isNotBlank() -> null
                    chapters.isNotEmpty() || groups.review.isNotEmpty() ||
                        groups.archived.isNotEmpty() || groups.drifting.isNotEmpty() -> null
                    state.currentFilter == ArchiveFilter.ALL -> "这里还没有记忆"
                    else -> "这个分类里还没有记忆"
                }
                if (empty != null && actionError.isNullOrBlank()) {
                    item("archive-empty") { IText(empty, t.body, Modifier.padding(vertical = 24.dp), color = p.ink2) }
                }

                actionError?.takeIf(String::isNotBlank)?.let { message ->
                    item("archive-error") {
                        IText(
                            message,
                            t.bodySmall,
                            color = p.signal,
                            modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                                .testTag("memory.archive.error"),
                        )
                    }
                }

                if (state.searchQuery.isNotBlank()) {
                    item("archive-search-header") {
                        ArchiveSectionHeader(
                            title = "搜索结果",
                            meta = "${state.searchRows.size} 条",
                        )
                    }
                    items(
                        items = state.searchRows,
                        key = { "search-${it.atom.id}" },
                    ) { row ->
                        ArchiveAtomRowView(
                            list = listState,
                            drift = drift,
                            row = row,
                            restoreRow = restoreRow,
                            selected = row.atom.id in state.selectedAtomIds,
                            selectionMode = selectionMode,
                            onClick = { openRow(row) },
                            onLongClick = { onToggleSelection(row) },
                        )
                    }
                } else {
                    chapters.forEach { group ->
                        val id = group.galaxy.id
                        val foldable = state.foldable && group.rows.isNotEmpty()
                        val expanded = !foldable || id in opened
                        val motion = if (foldable && animate) moving[id] else null
                        item("active-header-$id") {
                            ActiveGalaxyHeader(
                                group,
                                expanded,
                                motion,
                                if (foldable) ({ toggle(id) }) else null,
                            )
                        }
                        if (expanded || motion != null) {
                            itemsIndexed(
                                items = group.rows,
                                key = { _, row -> "atom-$id-${row.atom.id}" },
                            ) { index, row ->
                                ArchiveAtomRowView(
                                    list = listState,
                                    drift = drift,
                                    row = row,
                                    restoreRow = restoreRow,
                                    selected = row.atom.id in state.selectedAtomIds,
                                    selectionMode = selectionMode,
                                    onClick = { openRow(row) },
                                    onLongClick = { onToggleSelection(row) },
                                    index = index,
                                    motion = motion,
                                )
                            }
                        }
                    }

                    if (state.preparedGroups.review.isNotEmpty()) {
                        item("review-section") {
                            ArchiveSectionHeader(
                                title = "待整理星系",
                                meta = "${state.preparedGroups.review.size} 个",
                            )
                        }
                        items(
                            items = state.preparedGroups.review,
                            key = { "review-${it.galaxy.id}" },
                        ) { group ->
                            ReviewGalaxyRow(
                                group = group,
                                onClick = { reviewDetail = group },
                            )
                        }
                    }

                    if (state.preparedGroups.drifting.isNotEmpty()) {
                        val motion = if (foldDrift && animate) moving[DRIFT_CHAPTER] else null
                        item("drifting-section") {
                            ArchiveSectionHeader(
                                title = "漂流星",
                                meta = "${state.preparedGroups.drifting.size} 颗",
                                modifier = Modifier.testTag("memory.archive.drift.toggle"),
                                stars = state.preparedGroups.drifting,
                                expanded = showDrift,
                                toggle = if (foldDrift) ({ toggle(DRIFT_CHAPTER) }) else null,
                                motion = motion,
                            )
                        }
                        if (showDrift || motion != null) itemsIndexed(
                            items = state.preparedGroups.drifting,
                            key = { _, row -> "drifting-${row.atom.id}" },
                        ) { index, row ->
                            ArchiveAtomRowView(
                                list = listState,
                                drift = drift,
                                row = row,
                                restoreRow = restoreRow,
                                selected = row.atom.id in state.selectedAtomIds,
                                selectionMode = selectionMode,
                                onClick = { openRow(row) },
                                onLongClick = { onToggleSelection(row) },
                                index = index,
                                motion = motion,
                            )
                        }
                    }

                    if (state.preparedGroups.archived.isNotEmpty()) {
                        item("archived-section") {
                            val expanded =
                                archivedExpanded ||
                                    state.currentFilter == ArchiveFilter.ARCHIVED_GALAXIES
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clickable(enabled = state.currentFilter != ArchiveFilter.ARCHIVED_GALAXIES) {
                                        archivedExpanded = !archivedExpanded
                                    }
                                    .semantics { stateDescription = if (expanded) "已展开" else "已收起" }
                                    .testTag("memory.archive.archived.toggle")
                                    .padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                IText(
                                    "已归档星系",
                                    t.title,
                                    Modifier.weight(1f),
                                    color = p.ink,
                                )
                                Mono(
                                    "${state.preparedGroups.archived.size} 个",
                                    color = p.ink2,
                                    micro = true,
                                )
                                if (state.currentFilter != ArchiveFilter.ARCHIVED_GALAXIES) ChapterArrow(expanded)
                            }
                            HorizontalDivider(color = p.lineFaint)
                        }

                        if (
                            archivedExpanded ||
                            state.currentFilter == ArchiveFilter.ARCHIVED_GALAXIES
                        ) {
                            items(
                                items = state.preparedGroups.archived,
                                key = { "archived-${it.galaxy.id}" },
                            ) { group ->
                                ArchivedGalaxyRow(
                                    group = group,
                                    onRestore = {
                                        onRestoreArchivedGalaxy(group.galaxy)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
        ArchiveSelectionBar(
            selectedCount = state.selectedAtomIds.size,
            canRemoveFromCurrentGalaxy = canRemoveFromCurrentGalaxy,
            containsMarkdown = containsMarkdown,
            onAssign = { galaxyPickerMode = ArchiveGalaxyPickerMode.ASSIGN },
            onUnassign = onUnassignSelection,
            onSetPrimary = { galaxyPickerMode = ArchiveGalaxyPickerMode.PRIMARY },
            onCreateGalaxy = { createGalaxyOpen = true },
            onPin = onPinSelection,
            onDelete = { deleteConfirmOpen = true },
            onSelectAll = { onSelectAllVisible(state.readableIds(opened, showDrift)) },
            onExit = onClearSelection,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = dockClearance).onSizeChanged {
                barHeight =
                    it.height
            },
        )
    }

    galaxyPickerMode?.let { mode ->
        ArchiveGalaxyPickerDialog(
            title =
            if (mode == ArchiveGalaxyPickerMode.ASSIGN) {
                "加入 Galaxy"
            } else {
                "设为主归属"
            },
            galaxies = state.activeGalaxyTargets,
            onSelect = { galaxy ->
                galaxyPickerMode = null
                if (mode == ArchiveGalaxyPickerMode.ASSIGN) {
                    onAssignSelection(galaxy.id)
                } else {
                    onSetPrimarySelection(galaxy.id)
                }
            },
            onDismiss = { galaxyPickerMode = null },
        )
    }

    if (createGalaxyOpen) {
        ArchiveCreateGalaxyDialog(
            onCreate = { name, description, reason ->
                createGalaxyOpen = false
                onCreateGalaxyFromSelection(name, description, reason)
            },
            onDismiss = { createGalaxyOpen = false },
        )
    }

    if (deleteConfirmOpen) {
        FolioDialog(
            onDismissRequest = { deleteConfirmOpen = false },
            title = { IText("删除选中的记忆？", t.title, color = p.ink) },
            text = {
                IText(
                    "将一次性删除 ${state.selectedAtomIds.size} 条记忆，并生成一条可整体撤销的批量操作。",
                    t.bodySmall,
                    color = p.ink2,
                )
            },
            confirmButton = {
                FolioAction(
                    "确认删除",
                    {
                        deleteConfirmOpen = false
                        onDeleteSelection()
                    },
                    color = p.signal,
                    modifier = Modifier.testTag("memory.archive.selection.delete.confirm"),
                )
            },
            dismissButton = {
                FolioAction("取消", { deleteConfirmOpen = false })
            },
        )
    }
}

internal fun archiveFilterLabel(filter: ArchiveFilter): String =
    when (filter) {
        ArchiveFilter.ALL -> "全部"
        ArchiveFilter.BY_GALAXY -> "已分类"
        ArchiveFilter.IMPORTANT -> "重要"
        ArchiveFilter.DRIFTING -> "漂流星"
        ArchiveFilter.DORMANT -> "沉睡"
        ArchiveFilter.RECENT -> "最近"
        ArchiveFilter.HAS_PROPOSAL -> "有提议"
        ArchiveFilter.HISTORY -> "历史"
        ArchiveFilter.REVIEW_GALAXIES -> "待整理星系"
        ArchiveFilter.ARCHIVED_GALAXIES -> "已归档星系"
    }

@Composable
private fun ActiveGalaxyHeader(
    group: ArchiveGalaxyGroup,
    expanded: Boolean,
    motion: ChapterMotion?,
    toggle: (() -> Unit)?,
) {
    val meta = if (group.galaxy.lockLevel != "OPEN") "锁定 · " else ""
    ArchiveSectionHeader(
        group.galaxy.name,
        "$meta${group.memberCount} 颗",
        Modifier.testTag("memory.archive.galaxy/${group.galaxy.id}"),
        galaxyId = group.galaxy.id,
        stars = if (!expanded || motion != null) group.rows else emptyList(),
        expanded = expanded,
        toggle = toggle,
        motion = motion,
    )
}

@Composable
private fun ArchiveSectionHeader(
    title: String,
    meta: String,
    modifier: Modifier = Modifier,
    galaxyId: String? = null,
    stars: List<ArchiveAtomRow> = emptyList(),
    expanded: Boolean = false,
    toggle: (() -> Unit)? = null,
    motion: ChapterMotion? = null,
) {
    val p = Infoset.palette
    val t = Infoset.type
    val large = Infoset.env.fontScale > 1.3f
    val action = if (toggle == null) {
        Modifier
    } else {
        Modifier
            .clickable(role = Role.Button, onClickLabel = if (expanded) "收起星系" else "展开星系", onClick = toggle)
            .semantics { stateDescription = if (expanded) "已展开" else "已收起" }
    }
    Column(modifier.fillMaxWidth().then(action)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CatalogueMark(
                p.accent,
                chapter = true,
                address = galaxyId?.let { AtlasAddress(null, it, false) },
            )
            Column(Modifier.weight(1f)) {
                IText(title, t.section.copy(fontSize = 19.sp, lineHeight = 26.sp), color = p.ink)
                if (large) IText(meta, t.mono, color = p.ink2)
            }
            if (!large) IText(meta, t.mono, color = p.ink2)
            if (toggle != null) ChapterArrow(expanded)
        }
        if (stars.isNotEmpty()) {
            val stamps = remember(stars) {
                stars.map { AtlasAddress(it.atom.id, it.groupGalaxyId, it.anchorInGroup, ribbon = true) }
            }
            Box(Modifier.padding(bottom = 6.dp).testTag("memory.archive.dots/${galaxyId ?: "drift"}")) {
                AtlasRibbon(galaxyId ?: "drift", stamps, motion)
            }
        }
        HorizontalDivider(thickness = .75.dp, color = p.lineFaint)
    }
}

@Composable
private fun ChapterArrow(expanded: Boolean) {
    val angle by animateFloatAsState(
        if (expanded) 90f else -90f,
        if (Infoset.env.atlasMotion) spring(.82f, 340f) else snap(),
        label = "Archive chapter",
    )
    val p = Infoset.palette
    Box(Modifier.size(30.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val u = ((angle + 90f) / 180f).coerceIn(0f, 1f)
            val r = 13.dp.toPx()
            // A closed cluster becomes two columns of ledger marks around the chevron.
            for (j in 0..11) {
                val star = Offset(nodeX(j, 12), nodeY(j, 12)) * r
                val edge = if (j < 6) 1f else -1f
                val col = Offset(edge * r, (if (j < 6) j - 2.5f else 8.5f - j) * 3.5.dp.toPx())
                val point = center + star * (1f - u) + col * u
                drawCircle(p.accent, if (j % 3 == 0) 1.2.dp.toPx() else .65.dp.toPx(), point, alpha = .68f)
                if (j % 3 == 0) fourStar(point, 4.dp.toPx(), p.accent, 4f * u * (1f - u), p.glow)
            }
        }
        GlyphIcon(Glyph.Back, p.accent, Modifier.graphicsLayer { rotationZ = angle }, size = 18.dp)
    }
}

private const val DRIFT_CHAPTER = "archive:drifting"

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ArchiveAtomRowView(
    list: LazyListState,
    drift: FloatState,
    row: ArchiveAtomRow,
    restoreRow: AtlasAddress?,
    selected: Boolean,
    selectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    index: Int = 0,
    motion: ChapterMotion? = null,
) {
    val p = Infoset.palette
    val t = Infoset.type
    val date = row.atom.occurredAt?.let(::archiveDate) ?: "来源时间未知"
    val mark = row.membershipDots.firstOrNull { it.galaxyId == row.groupGalaxyId }?.let(::archiveDotColor) ?: p.accent
    val address = AtlasAddress(row.atom.id, row.groupGalaxyId, row.anchorInGroup)
    val keyboard = LocalInputModeManager.current.inputMode == InputMode.Keyboard
    val restore = if (keyboard && address == restoreRow) {
        val requester = remember { FocusRequester() }
        LaunchedEffect(requester) { requester.requestFocus() }
        Modifier.focusRequester(requester)
    } else {
        Modifier
    }
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val status = buildList {
        if (selectionMode) add(if (selected) "已选" else "未选")
        if (row.groupGalaxyId != null) add(if (row.anchorInGroup) "主归属" else "次归属")
    }.joinToString("，")
    val flow = Infoset.env.atlasMotion
    val searchKey = "search-${row.atom.id}"
    val itemKey = when {
        row.groupGalaxyId == null -> "drifting-${row.atom.id}"
        else -> "atom-${row.groupGalaxyId}-${row.atom.id}"
    }
    Row(
        Modifier.fillMaxWidth()
            .then(if (!flow) {
                Modifier
            } else {
                Modifier.graphicsLayer {
                    val view = list.layoutInfo
                    val visible = view.visibleItemsInfo.firstOrNull {
                        it.key == itemKey || it.key == searchKey
                    }
                    val height = (view.viewportEndOffset - view.viewportStartOffset).coerceAtLeast(1)
                    val position = if (visible ==
                        null) {
                        .5f
                    } else {
                        (visible.offset + visible.size * .5f - view.viewportStartOffset) / height
                    }
                    val depth = archiveEdge(position)
                    val side = if (position > .5f) 1f else -1f
                    val lag = drift.floatValue
                    val incoming = (lag * side).coerceAtLeast(0f)
                    val roll = depth * (.55f + .45f * incoming)
                    scaleX = 1f - .095f * roll
                    scaleY = 1f - .13f * roll
                    alpha = 1f - .42f * roll
                    cameraDistance = 22f * density
                    rotationX = -side * roll * 13f
                    translationX = side * roll * 13.dp.toPx()
                    translationY = (side * roll * 11f + lag * (4f + depth * 9f)).dp.toPx()
                }
            })
            .chapterHeight(motion, index)
            .background(if (selected) p.accent.copy(alpha = .09f) else Color.Transparent)
            .focusRing(focused && keyboard)
            .then(restore)
            .combinedClickable(
                interactionSource = source,
                indication = androidx.compose.foundation.LocalIndication.current,
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .semantics { if (status.isNotEmpty()) stateDescription = status }
            .testTag("memory.archive.atom/${row.atom.id}")
            .padding(vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ChapterStar(mark, address, selected, index, motion)
        Column(Modifier.weight(1f).chapterInk(motion, index), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val title = atomDetailTitle(row.atom)
            val separateTitle = title != row.atom.statement.trim()
            if (separateTitle) IText(title, t.title, color = p.ink, maxLines = 2)
            IText(
                row.atom.statement,
                t.body.copy(lineHeight = 22.sp),
                color = if (separateTitle) p.ink2 else p.ink,
                maxLines = 2,
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IText(date, t.mono, color = p.ink2)
                if ((row.atom.importance ?: 0.0) >= .7) ArchiveBadge("重要")
                if (row.isNew) ArchiveBadge("新")
                if (row.reviewOnly) ArchiveBadge("待整理星系")
                if (row.atom.state == MemoryAtomState.DORMANT) ArchiveBadge("沉睡")
                if (row.atom.sourceKind.equals("MARKDOWN", ignoreCase = true)) ArchiveBadge("Markdown")
                row.membershipDots.forEach { dot -> MembershipColorDot(dot) }
            }
        }
    }
    HorizontalDivider(
        Modifier.padding(start = 28.dp).chapterInk(motion, index),
        thickness = .75.dp,
        color = p.lineFaint
    )
}

@Composable
private fun MembershipColorDot(dot: ArchiveMembershipDot) {
    Canvas(Modifier.padding(top = 3.dp).size(8.dp)) {
        val color = archiveDotColor(dot)
        if (dot.anchor) {
            drawCircle(color = color)
        } else {
            drawCircle(
                color = color,
                style = Stroke(width = 1.dp.toPx()),
            )
        }
    }
}

@Composable
private fun ArchiveBadge(label: String) {
    IText(label, Infoset.type.mono, color = Infoset.palette.ink2)
}

@Composable
private fun ReviewGalaxyRow(
    group: ArchiveGalaxyGroup,
    onClick: () -> Unit,
) {
    val p = Infoset.palette
    val t = Infoset.type
    Column(
        Modifier
            .fillMaxWidth()
            .drawBehind {
                val x = 10.dp.toPx()
                val unit = 4.dp.toPx()
                var y = unit
                while (y < size.height - unit) {
                    drawLine(p.line2, Offset(x, y), Offset(x, y + unit), .75.dp.toPx())
                    y += 2f * unit
                }
            }
            .clickable(onClick = onClick)
            .testTag("memory.archive.review/${group.galaxy.id}")
            .padding(start = 28.dp, top = 8.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        IText(group.galaxy.name, t.title, color = p.ink)
        IText(
            "来源 · ${archiveOriginLabel(group.galaxy.origin)} · ${archiveDate(group.galaxy.createdAt)}",
            t.bodySmall,
            color = p.ink2,
        )
        val overlap =
            group.nearestActiveGalaxyName?.takeIf { group.nearestActiveOverlap > 0.0 }?.let { activeName ->
                " · 与 $activeName 重叠 ${(group.nearestActiveOverlap * 100.0).roundToInt()}%"
            }.orEmpty()
        IText(
            "${group.memberCount} 颗$overlap",
            t.bodySmall,
            color = p.ink2,
        )
    }
}

@Composable
private fun ArchivedGalaxyRow(
    group: ArchiveGalaxyGroup,
    onRestore: () -> Unit,
) {
    val p = Infoset.palette
    val t = Infoset.type
    Row(
        Modifier
            .fillMaxWidth()
            .background(p.lineFaint)
            .testTag("memory.archive.archived/${group.galaxy.id}")
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            IText(group.galaxy.name, t.title, color = p.ink)
            if (group.galaxy.seedKey != null) ArchiveBadge("默认 Galaxy")
            IText(
                "${group.memberCount} 颗 · 归档于 ${archiveDate(group.galaxy.archivedAt)}",
                t.bodySmall,
                color = p.ink2,
            )
        }
        FolioAction(
            "恢复",
            onRestore,
            modifier =
            Modifier.heightIn(min = 48.dp).testTag(
                "memory.archive.archived.restore/${group.galaxy.id}"
            ),
        )
    }
}

private enum class ArchiveGalaxyPickerMode { ASSIGN, PRIMARY }

@Composable
private fun ArchiveGalaxyPickerDialog(
    title: String,
    galaxies: List<UniverseGalaxy>,
    onSelect: (UniverseGalaxy) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = Infoset.palette
    val t = Infoset.type
    FolioDialog(
        onDismissRequest = onDismiss,
        title = { IText(title, t.title, color = p.ink) },
        text = {
            FadingColumn(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(
                    items = galaxies,
                    key = { "archive-target-" + it.id },
                ) { galaxy ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onSelect(galaxy) }
                            .testTag("memory.archive.target/" + galaxy.id)
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IText(
                            galaxy.name,
                            t.bodySmall,
                            Modifier.weight(1f),
                            color = p.ink,
                        )
                        if (galaxy.lockLevel != "OPEN") {
                            Mono("锁定", micro = true, color = p.ink2)
                        }
                    }
                }
            }
        },
        confirmButton = {
            FolioAction("取消", onDismiss)
        },
    )
}

@Composable
private fun ArchiveCreateGalaxyDialog(
    onCreate: (String, String?, String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = Infoset.palette
    val t = Infoset.type
    var name by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var reason by remember { mutableStateOf("") }

    FolioDialog(
        onDismissRequest = onDismiss,
        title = { IText("用选中的星建立 Galaxy", t.title, color = p.ink) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FolioField(
                    value = name,
                    onValueChange = { name = it },
                    label = "Galaxy 名称",
                    singleLine = true,
                    modifier = Modifier.testTag("memory.archive.create.name"),
                )
                FolioField(
                    value = description,
                    onValueChange = { description = it },
                    label = "说明（可选）",
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.testTag("memory.archive.create.description"),
                )
                FolioField(
                    value = reason,
                    onValueChange = { reason = it },
                    label = "原因（可选）",
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.testTag("memory.archive.create.reason"),
                )
            }
        },
        confirmButton = {
            if (name.isNotBlank()) {
                FolioAction(
                    "建立",
                    {
                        onCreate(
                            name,
                            description.takeIf(String::isNotBlank),
                            reason.takeIf(String::isNotBlank),
                        )
                    },
                    modifier = Modifier.testTag("memory.archive.create.confirm"),
                )
            }
        },
        dismissButton = {
            FolioAction("取消", onDismiss)
        },
    )
}

private fun archiveDate(value: Long?): String =
    value?.let {
        Instant
            .ofEpochMilli(it)
            .atZone(ZoneId.systemDefault())
            .toLocalDate()
            .toString()
    } ?: "未知"

private fun archiveOriginLabel(origin: String): String =
    when (origin.uppercase()) {
        "AIRE", "ANALYZER" -> "Aire 建立"
        "MIGRATION", "LEGACY", "LEGACY_TOOL" -> "旧版迁入"
        "SEED" -> "默认结构"
        "USER", "MANUAL" -> "手动建立"
        else -> origin
    }

private fun archiveDotColor(dot: ArchiveMembershipDot): Color =
    archiveGalaxyColor(
        colorKey = dot.colorKey,
        fallbackKey = dot.galaxyId,
    )

private fun archiveGalaxyColor(
    colorKey: String?,
    fallbackKey: String,
): Color {
    val named = colorKey?.trim()?.lowercase()
    return when (named) {
        "gold", "amber", "金" -> Color(0xFFC8AE6A)
        "ice", "cyan", "冰" -> Color(0xFF75B6D7)
        "violet", "purple", "紫" -> Color(0xFFB0A7D5)
        "silver", "银" -> Color(0xFFA5B8E8)
        "blue", "蓝" -> Color(0xFF6F9CFF)
        "cobalt", "钴蓝" -> Color(0xFF586DE6)
        else -> {
            val palette =
                listOf(
                    Color(0xFF6F9CFF),
                    Color(0xFF75B6D7),
                    Color(0xFFA5B8E8),
                    Color(0xFFC8AE6A),
                    Color(0xFF586DE6),
                    Color(0xFFB0A7D5),
                )
            palette[(colorKey ?: fallbackKey).hashCode().ushr(1) % palette.size]
        }
    }
}

// One clock for the list. Read the filtered velocity only in the rows' draw layers.
@Composable
private fun rememberArchiveDrift(list: LazyListState, enabled: Boolean): FloatState {
    val drift = remember(list, enabled) { mutableFloatStateOf(0f) }
    LaunchedEffect(list, enabled) {
        if (!enabled) return@LaunchedEffect
        snapshotFlow { list.isScrollInProgress }.collect { scrolling ->
            if (!scrolling) return@collect
            var prior = list.layoutInfo.visibleItemsInfo.firstOrNull()
            var last = withFrameNanos { it }
            do {
                val now = withFrameNanos { it }
                val dt = ((now - last) / 1_000_000_000f).coerceIn(.001f, .06f)
                last = now
                val view = list.layoutInfo
                val old = prior
                val same = view.visibleItemsInfo.firstOrNull { it.key == old?.key }
                val delta = if (same != null && old != null) old.offset - same.offset else 0
                prior = view.visibleItemsInfo.firstOrNull()
                val screens = delta / (dt * view.viewportSize.height.coerceAtLeast(1))
                val target = if (list.isScrollInProgress) (screens / 1.65f).coerceIn(-1f, 1f) else 0f
                drift.floatValue += (target - drift.floatValue) * (1f - kotlin.math.exp(-dt * 16f))
            } while (list.isScrollInProgress || kotlin.math.abs(drift.floatValue) > .005f)
            drift.floatValue = 0f
        }
    }
    return drift
}

internal fun archiveEdge(position: Float): Float {
    val edge = ((kotlin.math.abs(position - .5f) - .21f) / .31f).coerceIn(0f, 1f)
    return edge * edge * (3f - 2f * edge)
}
