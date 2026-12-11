package me.rerere.rikkahub.ui.pages.software.universe

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.memory.universe.ChangeActorFilter
import me.rerere.rikkahub.data.memory.universe.ChangeInspectorReadModel
import me.rerere.rikkahub.data.memory.universe.GovernanceReadModel
import me.rerere.rikkahub.data.memory.universe.InspectorChangeItem
import me.rerere.rikkahub.data.memory.universe.InspectorChangePage
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.ProposalInboxItem
import me.rerere.rikkahub.data.memory.universe.StaleRevision
import me.rerere.rikkahub.data.memory.universe.SyncConflictItem
import me.rerere.rikkahub.data.memory.universe.UndoPreviewUiModel
import me.rerere.rikkahub.data.memory.universe.UniverseActor
import me.rerere.rikkahub.data.memory.universe.sync.GalaxySyncConflictChoice
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseSnapshot
import me.rerere.rikkahub.ui.pages.software.universe.inspector.ChangeDetailScreen
import me.rerere.rikkahub.ui.pages.software.universe.inspector.ChangeListScreen
import me.rerere.rikkahub.ui.pages.software.universe.inspector.EventDetailScreen
import me.rerere.rikkahub.ui.pages.software.universe.inspector.ProposalInbox
import me.rerere.rikkahub.ui.pages.software.universe.events.PhenomenaReadModel
import me.rerere.rikkahub.ui.pages.software.universe.events.PhenomenaSourceKind
import me.rerere.rikkahub.ui.pages.software.universe.inspector.SyncConflictScreen
import me.rerere.rikkahub.ui.pages.software.universe.inspector.UndoPreview

data class GovernanceEntry(
    val galaxyId: String? = null,
    val atomId: String? = null,
    val eventId: String? = null,
    val openProposals: Boolean = false,
    val openSyncConflicts: Boolean = false,
)

private sealed interface GovernanceRoute {
    data class Changes(val entry: GovernanceEntry) : GovernanceRoute
    data class Detail(val entry: GovernanceEntry, val change: InspectorChangeItem) : GovernanceRoute
    data class Proposals(val entry: GovernanceEntry) : GovernanceRoute
    data class Sync(val entry: GovernanceEntry) : GovernanceRoute
    data class Event(val entry: GovernanceEntry, val eventId: String) : GovernanceRoute
}

@Composable
internal fun GovernanceOverlayHost(
    memoryId: String,
    snapshot: UniverseSnapshot,
    entry: GovernanceEntry,
    service: MemoryGalaxyService,
    onDismiss: () -> Unit,
    onOpenAtom: (String) -> Unit,
    onOpenChatSource: (String, String?) -> Unit,
    onOpenReview: () -> Unit = {},
    onManualRestoreRequested: (String) -> Unit = {},
) {
    val inspector = remember(service) { ChangeInspectorReadModel(service) }
    val governance = remember(service) { GovernanceReadModel(service) }
    val scope = rememberCoroutineScope()
    var route by remember(entry) {
        mutableStateOf<GovernanceRoute>(
            when {
                entry.eventId != null -> GovernanceRoute.Event(entry, entry.eventId)
                entry.openProposals -> GovernanceRoute.Proposals(entry)
                entry.openSyncConflicts -> GovernanceRoute.Sync(entry)
                else -> GovernanceRoute.Changes(entry)
            }
        )
    }
    var filter by remember(entry) { mutableStateOf(ChangeActorFilter.ALL) }
    var page by remember(entry) { mutableStateOf(InspectorChangePage(0, emptyList(), false)) }
    var actionError by remember(entry) { mutableStateOf<String?>(null) }
    var undoPreview by remember(entry) { mutableStateOf<UndoPreviewUiModel?>(null) }
    var proposalItems by remember(entry) { mutableStateOf<List<ProposalInboxItem>>(emptyList()) }
    var syncItems by remember(entry) { mutableStateOf<List<SyncConflictItem>>(emptyList()) }
    var eventChange by remember(entry) { mutableStateOf<InspectorChangeItem?>(null) }
    var refreshToken by remember(entry) { mutableIntStateOf(0) }

    fun refresh() {
        actionError = null
        refreshToken += 1
    }

    fun humanError(error: Throwable): String =
        when (error) {
            is StaleRevision -> "Galaxy 已经发生变化，请按最新状态重新确认。"
            else -> error.message?.takeIf(String::isNotBlank) ?: "操作没有完成，请重新确认当前状态。"
        }

    val currentEntry = when (val current = route) {
        is GovernanceRoute.Changes -> current.entry
        is GovernanceRoute.Detail -> current.entry
        is GovernanceRoute.Proposals -> current.entry
        is GovernanceRoute.Sync -> current.entry
        is GovernanceRoute.Event -> current.entry
    }

    LaunchedEffect(route, filter, snapshot.version, refreshToken) {
        val current = route
        if (current is GovernanceRoute.Changes) {
            page =
                inspector.loadPage(
                    library = memoryId,
                    filter = filter,
                    galaxyId = current.entry.galaxyId,
                    atomId = current.entry.atomId,
                    page = 0,
                )
        }
    }

    LaunchedEffect(route, snapshot.version, refreshToken) {
        when (val current = route) {
            is GovernanceRoute.Proposals -> proposalItems = governance.proposals(memoryId)
            is GovernanceRoute.Sync -> syncItems = governance.syncConflicts(memoryId)
            is GovernanceRoute.Event -> {
                val event = snapshot.events.firstOrNull { it.id == current.eventId }
                val presentation =
                    event?.let {
                        PhenomenaReadModel.present(
                            event = it,
                            atomLabels = snapshot.atoms.associate { atom -> atom.id to atomDetailTitle(atom) },
                            galaxyLabels = snapshot.activeGalaxies.associate { galaxy -> galaxy.id to galaxy.name },
                        )
                    }
                eventChange =
                    if (presentation?.route?.sourceKind == PhenomenaSourceKind.CHANGE) {
                        inspector.loadById(memoryId, presentation.route.sourceId)
                    } else {
                        null
                    }
            }
            else -> Unit
        }
    }

    BackHandler(enabled = true) {
        when (route) {
            is GovernanceRoute.Changes -> onDismiss()
            is GovernanceRoute.Event -> onDismiss()
            is GovernanceRoute.Detail, is GovernanceRoute.Proposals, is GovernanceRoute.Sync ->
                route = GovernanceRoute.Changes(currentEntry)
        }
    }

    when (val current = route) {
        is GovernanceRoute.Changes ->
            ChangeListScreen(
                page = page,
                filter = filter,
                reviewCount = snapshot.reviewGalaxies.size,
                pendingProposalCount = snapshot.pendingProposals.count { it.kind != "SYNC_CONFLICT" },
                syncConflictCount = snapshot.pendingProposals.count { it.kind == "SYNC_CONFLICT" },
                onBack = onDismiss,
                onFilterChange = { next ->
                    filter = next
                    page = InspectorChangePage(0, emptyList(), false)
                },
                onOpenChange = { route = GovernanceRoute.Detail(current.entry, it) },
                onUndoRequested = { change ->
                    scope.launch {
                        runCatching { governance.undoPreview(memoryId, change.id) }
                            .onSuccess { undoPreview = it; actionError = null }
                            .onFailure { actionError = humanError(it) }
                    }
                },
                onLoadMore = {
                    scope.launch {
                        val nextPageIndex = page.page + 1
                        runCatching {
                            inspector.loadPage(
                                library = memoryId,
                                filter = filter,
                                galaxyId = current.entry.galaxyId,
                                atomId = current.entry.atomId,
                                page = nextPageIndex,
                            )
                        }.onSuccess { next ->
                            page = InspectorChangePage(next.page, page.items + next.items, next.hasMore)
                        }.onFailure { actionError = humanError(it) }
                    }
                },
                onOpenReview = onOpenReview,
                onOpenProposals = { route = GovernanceRoute.Proposals(current.entry) },
                onOpenSyncConflicts = { route = GovernanceRoute.Sync(current.entry) },
            )

        is GovernanceRoute.Detail ->
            ChangeDetailScreen(
                change = current.change,
                onBack = { route = GovernanceRoute.Changes(current.entry) },
                onOpenAtom = { atomId -> onDismiss(); onOpenAtom(atomId) },
                onOpenConversation = { conversationId -> onOpenChatSource(conversationId, null) },
                onUndoRequested = { change ->
                    scope.launch {
                        runCatching { governance.undoPreview(memoryId, change.id) }
                            .onSuccess { undoPreview = it; actionError = null }
                            .onFailure { actionError = humanError(it) }
                    }
                },
                atomTitles = snapshot.atoms.associate { it.id to atomDetailTitle(it) },
            )

        is GovernanceRoute.Proposals ->
            ProposalInbox(
                proposals = proposalItems,
                onBack = { route = GovernanceRoute.Changes(current.entry) },
                onAccept = { proposal ->
                    scope.launch {
                        runCatching { service.acceptProposal(memoryId, UniverseActor.User, proposal.id) }
                            .onSuccess { refresh(); proposalItems = governance.proposals(memoryId) }
                            .onFailure { actionError = humanError(it); proposalItems = governance.proposals(memoryId) }
                    }
                },
                onReject = { proposal ->
                    scope.launch {
                        runCatching { service.rejectProposal(memoryId, UniverseActor.User, proposal.id) }
                            .onSuccess { refresh(); proposalItems = governance.proposals(memoryId) }
                            .onFailure { actionError = humanError(it); proposalItems = governance.proposals(memoryId) }
                    }
                },
                actionError = actionError,
            )

        is GovernanceRoute.Sync ->
            SyncConflictScreen(
                conflicts = syncItems,
                onBack = { route = GovernanceRoute.Changes(current.entry) },
                onResolve = { conflict, choice: GalaxySyncConflictChoice ->
                    scope.launch {
                        runCatching { service.resolveSyncConflict(conflict.proposalId, choice) }
                            .onSuccess { refresh(); syncItems = governance.syncConflicts(memoryId) }
                            .onFailure { actionError = humanError(it); syncItems = governance.syncConflicts(memoryId) }
                    }
                },
                actionError = actionError,
            )


        is GovernanceRoute.Event -> {
            val raw = snapshot.events.firstOrNull { it.id == current.eventId }
            val presentation =
                raw?.let {
                    PhenomenaReadModel.present(
                        event = it,
                        atomLabels = snapshot.atoms.associate { atom -> atom.id to atomDetailTitle(atom) },
                        galaxyLabels = snapshot.activeGalaxies.associate { galaxy -> galaxy.id to galaxy.name },
                    )
                }
            val change = eventChange
            if (presentation != null && presentation.route.sourceKind == PhenomenaSourceKind.CHANGE && change != null) {
                ChangeDetailScreen(
                    change = change,
                    onBack = onDismiss,
                    onOpenAtom = { atomId -> onDismiss(); onOpenAtom(atomId) },
                    onOpenConversation = { conversationId -> onOpenChatSource(conversationId, null) },
                    onUndoRequested = { selected ->
                        scope.launch {
                            runCatching { governance.undoPreview(memoryId, selected.id) }
                                .onSuccess { undoPreview = it; actionError = null }
                                .onFailure { actionError = humanError(it) }
                        }
                    },
                    atomTitles = snapshot.atoms.associate { it.id to atomDetailTitle(it) },
                )
            } else if (presentation != null) {
                EventDetailScreen(
                    event = presentation,
                    onBack = onDismiss,
                    onOpenAtom = { atomId -> onDismiss(); onOpenAtom(atomId) },
                )
            }
        }
    }

    undoPreview?.let { preview ->
        UndoPreview(
            preview = preview,
            onDismiss = { undoPreview = null },
            onUndoDirect = { changeId ->
                scope.launch {
                    runCatching { service.undo(memoryId, UniverseActor.User, changeId, cascade = false) }
                        .onSuccess { undoPreview = null; route = GovernanceRoute.Changes(currentEntry); refresh() }
                        .onFailure { actionError = humanError(it) }
                }
            },
            onUndoCascade = { changeId ->
                scope.launch {
                    runCatching { service.undo(memoryId, UniverseActor.User, changeId, cascade = true) }
                        .onSuccess { undoPreview = null; route = GovernanceRoute.Changes(currentEntry); refresh() }
                        .onFailure { actionError = humanError(it) }
                }
            },
            onManualRestore = { changeId ->
                undoPreview = null
                onManualRestoreRequested(changeId)
            },
            actionError = actionError,
        )
    }
}