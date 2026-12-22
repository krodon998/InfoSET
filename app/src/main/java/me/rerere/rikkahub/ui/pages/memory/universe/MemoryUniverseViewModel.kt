package me.rerere.rikkahub.ui.pages.memory.universe

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.memory.universe.analyzer.AnalyzerNebula
import me.rerere.rikkahub.data.memory.universe.analyzer.LatestNebulaState
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository

@OptIn(FlowPreview::class)
class MemoryUniverseViewModel(
    private val memoryId: String,
    atoms: AtomicMemoryRepository,
    database: AppDatabase,
) : ViewModel() {
    private val galaxyDao = database.memoryGalaxyDao()
    private val universeDao = database.memoryUniverseDao()
    private val atomDao = database.memoryAtomDao()
    private val objectReferenceDao = database.objectReferenceDao()

    // Observe only the inputs. Acknowledging a phenomenon must not schedule another projection.
    internal val phenomenonSources = database.invalidationTracker
        .createFlow("memory_atom", "memory_galaxy_change", "memory_recall_trace", "memory_recall_candidate")
        .debounce(180L)
        .conflate()

    private val sourceEdgeCounts =
        database.invalidationTracker
            .createFlow("object_reference_edge")
            .conflate()
            .mapLatest {
                objectReferenceDao
                    .countLibraryAtomSourceEdges(memoryId)
                    .associate { row -> row.atomId to row.sourceEdgeCount }
            }

    private val recallCount30d =
        database.invalidationTracker
            .createFlow("memory_recall_trace", "memory_recall_candidate")
            .conflate()
            .mapLatest {
                atomDao
                    .recentInjectedRecallCounts(
                        memoryId = memoryId,
                        since = System.currentTimeMillis() - THIRTY_DAYS_MILLIS,
                    )
                    .associate { row -> row.atomId to row.count }
            }

    private val p9Stats =
        combine(sourceEdgeCounts, recallCount30d) { sourceCounts, recallCounts ->
            P9Stats(
                sourceEdgeCounts = sourceCounts,
                recallCount30d = recallCounts,
            )
        }

    private val events =
        database.invalidationTracker
            .createFlow("memory_universe_event")
            .conflate()
            .mapLatest {
                val now = System.currentTimeMillis()
                universeDao.events(memoryId, now, 200, 0)
                    .takeWhile { it.occurredAt >= now - 10L * 86_400_000L }
            }

    private val changes =
        database.invalidationTracker
            .createFlow("memory_galaxy_change")
            .conflate()
            .mapLatest {
                universeDao.atlasChanges(memoryId, RECENT_CHANGE_LIMIT)
            }

    private val proposals =
        database.invalidationTracker
            .createFlow("memory_galaxy_proposal")
            .conflate()
            .mapLatest {
                universeDao.proposalsByStatus(memoryId, "PENDING")
            }

    private val lineage =
        database.invalidationTracker
            .createFlow("memory_galaxy_lineage")
            .conflate()
            .mapLatest {
                universeDao.lineage(memoryId)
            }

    private val aliases =
        database.invalidationTracker
            .createFlow("memory_galaxy_alias")
            .conflate()
            .mapLatest {
                universeDao.aliases(memoryId)
            }

    private val topology =
        combine(
            galaxyDao.observeGalaxies(memoryId),
            galaxyDao.observeMemberships(memoryId),
            lineage,
            aliases,
        ) { galaxyRows, membershipRows, lineageRows, aliasRows ->
            TopologyInput(
                galaxies = galaxyRows.map { it.galaxy },
                memberships = membershipRows,
                lineage = lineageRows,
                aliases = aliasRows,
            )
        }

    private val p9DetailInputs =
        combine(proposals, changes, p9Stats) { proposalRows, changeRows, p9Rows ->
            P9DetailInput(
                proposals = proposalRows,
                changes = changeRows,
                sourceEdgeCounts = p9Rows.sourceEdgeCounts,
                recallCount30d = p9Rows.recallCount30d,
            )
        }

    private val archiveControls = MutableStateFlow(ArchiveControls())

    val latestNebulae: StateFlow<List<AnalyzerNebula>> =
        LatestNebulaState.observe(memoryId)
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(stopTimeoutMillis = 0, replayExpirationMillis = 0),
                initialValue = LatestNebulaState.latest(memoryId),
            )

    val snapshot: StateFlow<UniverseSnapshot> =
        combine(
            atoms.observeVisibleAtoms(memoryId),
            topology,
            events,
            p9DetailInputs,
        ) { atomRows, topologyRows, eventRows, p9Rows ->
            SnapshotInput(
                atoms = atomRows,
                galaxies = topologyRows.galaxies,
                memberships = topologyRows.memberships,
                lineage = topologyRows.lineage,
                aliases = topologyRows.aliases,
                events = eventRows,
                proposals = p9Rows.proposals,
                changes = p9Rows.changes,
                sourceEdgeCounts = p9Rows.sourceEdgeCounts,
                recallCount30d = p9Rows.recallCount30d,
            )
        }
            .debounce(SNAPSHOT_DEBOUNCE_MS)
            .conflate()
            .mapLatest { input ->
                withContext(Dispatchers.Default) {
                    buildUniverseSnapshot(
                        memoryId = memoryId,
                        atoms = input.atoms,
                        galaxies = input.galaxies,
                        memberships = input.memberships,
                        events = input.events,
                        proposals = input.proposals,
                        lineage = input.lineage,
                        aliases = input.aliases,
                        changes = input.changes,
                        sourceEdgeCounts = input.sourceEdgeCounts,
                        recallCount30d = input.recallCount30d,
                    )
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(stopTimeoutMillis = 0, replayExpirationMillis = 0),
                initialValue = UniverseSnapshot.empty(memoryId),
            )

    val archiveState: StateFlow<ArchiveUiState> =
        combine(snapshot, archiveControls) { currentSnapshot, controls ->
            currentSnapshot to controls
        }
            .mapLatest { (currentSnapshot, controls) ->
                withContext(Dispatchers.Default) {
                    buildArchiveUiState(
                        snapshot = currentSnapshot,
                        controls = controls,
                    )
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(stopTimeoutMillis = 0, replayExpirationMillis = 0),
                initialValue = ArchiveUiState.empty(memoryId),
            )

    fun markEventsSeen(ids: Collection<String>) {
        if (ids.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            ids.filter(String::isNotBlank).distinct().chunked(180).forEach {
                universeDao.markEventsSeen(memoryId, it, System.currentTimeMillis())
            }
        }
    }

    fun markSeen(
        eventId: String,
        seenAt: Long = System.currentTimeMillis(),
    ) {
        if (eventId.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            universeDao.markEventSeen(eventId, seenAt)
        }
    }

    fun updateArchiveSearchQuery(query: String) {
        archiveControls.update { it.copy(searchQuery = query) }
    }

    fun showArchiveScope(galaxyId: String?) {
        archiveControls.update { current ->
            if (current.scopeGalaxyId == galaxyId) current else ArchiveControls(scopeGalaxyId = galaxyId)
        }
    }

    fun updateArchiveFilter(filter: ArchiveFilter) {
        archiveControls.update { it.copy(currentFilter = filter) }
    }

    fun toggleArchiveSelection(atomId: String) {
        archiveControls.update { controls ->
            val selected = controls.selectedAtomIds.toMutableSet()
            if (!selected.add(atomId)) selected.remove(atomId)
            controls.copy(selectedAtomIds = selected)
        }
    }

    fun replaceArchiveSelection(atomIds: Collection<String>) {
        archiveControls.update {
            it.copy(selectedAtomIds = atomIds.toCollection(linkedSetOf()))
        }
    }

    fun selectAllVisibleArchiveAtoms() {
        replaceArchiveSelection(archiveState.value.visibleAtomIds)
    }

    fun clearArchiveSelection() {
        archiveControls.update {
            it.copy(
                selectedAtomIds = emptySet(),
                currentGalaxyGroupContext = null,
            )
        }
    }

    fun highlightArchiveAtom(atomId: String?) {
        archiveControls.update { it.copy(highlightedAtomId = atomId) }
    }

    fun setArchiveGalaxyGroupContext(galaxyId: String?) {
        archiveControls.update { it.copy(currentGalaxyGroupContext = galaxyId) }
    }

    private data class TopologyInput(
        val galaxies: List<me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity>,
        val memberships: List<me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity>,
        val lineage: List<me.rerere.rikkahub.data.db.entity.MemoryGalaxyLineageEntity>,
        val aliases: List<me.rerere.rikkahub.data.db.entity.MemoryGalaxyAliasEntity>,
    )

    private data class SnapshotInput(
        val atoms: List<me.rerere.rikkahub.data.model.MemoryAtom>,
        val galaxies: List<me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity>,
        val memberships: List<me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity>,
        val lineage: List<me.rerere.rikkahub.data.db.entity.MemoryGalaxyLineageEntity>,
        val aliases: List<me.rerere.rikkahub.data.db.entity.MemoryGalaxyAliasEntity>,
        val events: List<me.rerere.rikkahub.data.db.entity.MemoryUniverseEventEntity>,
        val proposals: List<me.rerere.rikkahub.data.db.entity.MemoryGalaxyProposalEntity>,
        val changes: List<me.rerere.rikkahub.data.db.entity.MemoryGalaxyChangeEntity>,
        val sourceEdgeCounts: Map<String, Int>,
        val recallCount30d: Map<String, Int>,
    )

    private data class P9Stats(
        val sourceEdgeCounts: Map<String, Int>,
        val recallCount30d: Map<String, Int>,
    )

    private data class P9DetailInput(
        val proposals: List<me.rerere.rikkahub.data.db.entity.MemoryGalaxyProposalEntity>,
        val changes: List<me.rerere.rikkahub.data.db.entity.MemoryGalaxyChangeEntity>,
        val sourceEdgeCounts: Map<String, Int>,
        val recallCount30d: Map<String, Int>,
    )

    private companion object {
        const val SNAPSHOT_DEBOUNCE_MS = 150L
        const val THIRTY_DAYS_MILLIS = 30L * 24L * 60L * 60L * 1000L
        const val RECENT_CHANGE_LIMIT = 100
    }
}
