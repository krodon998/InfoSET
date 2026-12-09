package me.rerere.rikkahub.ui.pages.memory.universe

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository

@OptIn(FlowPreview::class)
class MemoryUniverseViewModel(
    private val memoryId: String,
    atoms: AtomicMemoryRepository,
    database: AppDatabase,
) : ViewModel() {
    private val galaxyDao = database.memoryGalaxyDao()
    private val universeDao = database.memoryUniverseDao()

    private val events =
        database.invalidationTracker
            .createFlow("memory_universe_event")
            .conflate()
            .mapLatest {
                universeDao.events(
                    memoryId = memoryId,
                    through = Long.MAX_VALUE,
                    limit = Int.MAX_VALUE,
                    offset = 0,
                )
            }

    private val proposals =
        database.invalidationTracker
            .createFlow("memory_galaxy_proposal")
            .conflate()
            .mapLatest {
                universeDao.proposalsForAnalysis(memoryId)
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

    val snapshot: StateFlow<UniverseSnapshot> =
        combine(
            atoms.observeAtoms(memoryId),
            topology,
            events,
            proposals,
        ) { atomRows, topologyRows, eventRows, proposalRows ->
            SnapshotInput(
                atoms = atomRows,
                galaxies = topologyRows.galaxies,
                memberships = topologyRows.memberships,
                lineage = topologyRows.lineage,
                aliases = topologyRows.aliases,
                events = eventRows,
                proposals = proposalRows,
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
                    )
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000),
                initialValue = UniverseSnapshot.empty(memoryId),
            )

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
    )

    private companion object {
        const val SNAPSHOT_DEBOUNCE_MS = 150L
    }
}
