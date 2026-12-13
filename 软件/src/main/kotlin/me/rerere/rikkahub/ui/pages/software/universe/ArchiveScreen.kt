package me.rerere.rikkahub.ui.pages.software.universe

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.ui.pages.memory.universe.ArchiveAtomRow
import me.rerere.rikkahub.ui.pages.memory.universe.ArchiveFilter
import me.rerere.rikkahub.ui.pages.memory.universe.ArchiveGalaxyGroup
import me.rerere.rikkahub.ui.pages.memory.universe.ArchiveMembershipDot
import me.rerere.rikkahub.ui.pages.memory.universe.ArchiveUiState
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseGalaxy
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.Mono
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction
import me.rerere.rikkahub.ui.pages.software.visual.focusRing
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
    onSelectAllVisible: () -> Unit,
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

    val selectionMode = state.selectedAtomIds.isNotEmpty()
    val focus = LocalFocusManager.current
    val density = LocalDensity.current
    var barHeight by remember { mutableIntStateOf(0) }
    val bottom = with(density) { if (selectionMode) barHeight.toDp() + 18.dp else 26.dp }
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
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().testTag("memory.archive.list"),
            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = bottom),
        ) {
            item("archive-title") {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (density.fontScale <= 1.3f && state.searchQuery.isEmpty()) {
                        Column(Modifier.weight(1f)) {
                            IText("记忆档案", t.title, color = p.ink)
                            IText("${state.visibleAtomIds.size} 条", t.mono, color = p.ink2)
                        }
                    }
                    AtlasSearchField(
                        state.searchQuery,
                        onSearchQueryChange,
                        "搜索记忆",
                        Modifier.weight(1.2f).testTag("memory.archive.search"),
                    )
                }
                if (density.fontScale > 1.3f && state.searchQuery.isEmpty()) {
                    CatalogueMasthead(state.visibleAtomIds.size)
                }
            }
            item("archive-filters") {
                FlowRow(
                    Modifier.fillMaxWidth().selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    ArchiveFilter.entries.forEach { filter ->
                        CatalogueFilter(filter, state.currentFilter == filter) { onFilterChange(filter) }
                    }
                }
            }

            val groups = state.preparedGroups
            val empty = when {
                state.searchQuery.isNotBlank() && state.searchRows.isEmpty() -> "没有匹配的记忆"
                state.searchQuery.isNotBlank() -> null
                groups.active.isNotEmpty() || groups.review.isNotEmpty() ||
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
                        row = row,
                        restoreRow = restoreRow,
                        selected = row.atom.id in state.selectedAtomIds,
                        selectionMode = selectionMode,
                        onClick = { openRow(row) },
                        onLongClick = { onToggleSelection(row) },
                    )
                }
            } else {
                state.preparedGroups.active.forEach { group ->
                    item("active-header-${group.galaxy.id}") {
                        ActiveGalaxyHeader(group)
                    }
                    items(
                        items = group.rows,
                        key = { "atom-${group.galaxy.id}-${it.atom.id}" },
                    ) { row ->
                        ArchiveAtomRowView(
                            row = row,
                            restoreRow = restoreRow,
                            selected = row.atom.id in state.selectedAtomIds,
                            selectionMode = selectionMode,
                            onClick = { openRow(row) },
                            onLongClick = { onToggleSelection(row) },
                        )
                    }
                }

                if (state.preparedGroups.review.isNotEmpty()) {
                    item("review-section") {
                        ArchiveSectionHeader(
                            title = "历史 / 待整理 Galaxy",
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
                    item("drifting-section") {
                        ArchiveSectionHeader(
                            title = "漂流星",
                            meta = "${state.preparedGroups.drifting.size} 颗",
                        )
                    }
                    items(
                        items = state.preparedGroups.drifting,
                        key = { "drifting-${it.atom.id}" },
                    ) { row ->
                        ArchiveAtomRowView(
                            row = row,
                            restoreRow = restoreRow,
                            selected = row.atom.id in state.selectedAtomIds,
                            selectionMode = selectionMode,
                            onClick = { openRow(row) },
                            onLongClick = { onToggleSelection(row) },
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
                                .clickable {
                                    archivedExpanded = !archivedExpanded
                                }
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
                                "${state.preparedGroups.archived.size} · ${if (expanded) "收起" else "展开"}",
                                color = p.ink2,
                                micro = true,
                            )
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
            onSelectAll = onSelectAllVisible,
            onExit = onClearSelection,
            modifier = Modifier.align(Alignment.BottomCenter).onSizeChanged { barHeight = it.height },
        )
    }

    reviewDetail?.let { group ->
        ReviewGalaxyDetail(
            group = group,
            onDismiss = { reviewDetail = null },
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
        ArchiveFilter.BY_GALAXY -> "按星系"
        ArchiveFilter.DRIFTING -> "漂流星"
        ArchiveFilter.DORMANT -> "沉睡"
        ArchiveFilter.RECENT -> "最近"
        ArchiveFilter.HAS_PROPOSAL -> "有提议"
        ArchiveFilter.HISTORY -> "历史"
        ArchiveFilter.REVIEW_GALAXIES -> "待整理星系"
        ArchiveFilter.ARCHIVED_GALAXIES -> "已归档星系"
    }

@Composable
private fun ActiveGalaxyHeader(group: ArchiveGalaxyGroup) {
    val meta = if (group.galaxy.lockLevel != "OPEN") "锁定 · " else ""
    ArchiveSectionHeader(
        group.galaxy.name,
        "$meta${group.memberCount} 颗",
        Modifier.testTag("memory.archive.galaxy/${group.galaxy.id}"),
        galaxyId = group.galaxy.id,
    )
}

@Composable
private fun ArchiveSectionHeader(
    title: String,
    meta: String,
    modifier: Modifier = Modifier,
    galaxyId: String? = null,
) {
    val p = Infoset.palette
    val t = Infoset.type
    val large = Infoset.env.fontScale > 1.3f
    Column(modifier.fillMaxWidth().padding(top = 10.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CatalogueMark(
                p.accent,
                chapter = true,
                address = galaxyId?.let { AtlasAddress(null, it, false) },
            )
            Column(Modifier.weight(1f)) {
                IText(title, t.title.copy(fontSize = 16.sp), color = p.ink)
                if (large) IText(meta, t.mono, color = p.ink2)
            }
            if (!large) IText(meta, t.mono, color = p.ink2)
        }
        HorizontalDivider(thickness = .75.dp, color = p.line)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ArchiveAtomRowView(
    row: ArchiveAtomRow,
    restoreRow: AtlasAddress?,
    selected: Boolean,
    selectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val p = Infoset.palette
    val t = Infoset.type
    val date = archiveDate(row.atom.occurredAt ?: row.atom.createdAt)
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
    Row(
        Modifier.fillMaxWidth()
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
        CatalogueMark(mark, address = address, selected = selected)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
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
                if (row.atom.pinned) ArchiveBadge("置顶")
                if (row.isNew) ArchiveBadge("新")
                if (row.reviewOnly) ArchiveBadge("在待整理 Galaxy 中")
                if (row.atom.state == MemoryAtomState.DORMANT) ArchiveBadge("沉睡")
                if (row.atom.sourceKind.equals("MARKDOWN", ignoreCase = true)) ArchiveBadge("Markdown")
                row.membershipDots.forEach { dot -> MembershipColorDot(dot) }
            }
        }
    }
    HorizontalDivider(Modifier.padding(start = 28.dp), thickness = .75.dp, color = p.lineFaint)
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
            group.nearestActiveGalaxyName?.let { activeName ->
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

@Composable
private fun ReviewGalaxyDetail(
    group: ArchiveGalaxyGroup,
    onDismiss: () -> Unit,
) {
    val p = Infoset.palette
    val t = Infoset.type
    FolioDialog(
        onDismissRequest = onDismiss,
        title = {
            IText(
                group.galaxy.name,
                t.title,
                color = p.ink,
            )
        },
        text = {
            Column(
                Modifier
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                IText(
                    "来源 · ${archiveOriginLabel(group.galaxy.origin)}",
                    t.bodySmall,
                    color = p.ink2,
                )
                IText(
                    "建立于 ${archiveDate(group.galaxy.createdAt)} · ${group.memberCount} 颗",
                    t.bodySmall,
                    color = p.ink2,
                )
                group.nearestActiveGalaxyName?.let { name ->
                    IText(
                        "与最接近的 $name 重叠 ${(group.nearestActiveOverlap * 100.0).roundToInt()}%",
                        t.bodySmall,
                        color = p.ink2,
                    )
                }
                HorizontalDivider(color = p.lineFaint)
                group.rows.take(12).forEach { row ->
                    IText(
                        "· " + atomDetailTitle(row.atom),
                        t.bodySmall,
                        color = p.ink,
                        maxLines = 1,
                    )
                }
                if (group.rows.size > 12) {
                    Mono(
                        "另有 ${group.rows.size - 12} 颗",
                        micro = true,
                        color = p.ink2,
                    )
                }
            }
        },
        confirmButton = {
            FolioAction(
                "关闭",
                onDismiss,
                modifier =
                Modifier.testTag(
                    "memory.archive.review.close"
                ),
            )
        },
    )
}

private enum class ArchiveGalaxyPickerMode {
    ASSIGN,
    PRIMARY,
}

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
            LazyColumn(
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
        "MIGRATION", "LEGACY" -> "迁移发现"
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
        "blue", "cobalt", "蓝" -> Color(0xFF6F9CFF)
        else -> {
            val palette =
                listOf(
                    Color(0xFF6F9CFF),
                    Color(0xFF75B6D7),
                    Color(0xFFA5B8E8),
                    Color(0xFFC8AE6A),
                    Color(0xFF7FA4C4),
                    Color(0xFFB0A7D5),
                )
            palette[(colorKey ?: fallbackKey).hashCode().ushr(1) % palette.size]
        }
    }
}
