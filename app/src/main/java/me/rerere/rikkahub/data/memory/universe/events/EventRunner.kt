package me.rerere.rikkahub.data.memory.universe.events

import java.time.ZoneId
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.MemoryAtomEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyChangeEntity
import me.rerere.rikkahub.data.db.entity.MemoryUniverseEventEntity
import me.rerere.rikkahub.data.memory.universe.GalaxyChangeCodec
import me.rerere.rikkahub.data.memory.universe.GalaxyChangeSnapshot
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.utils.JsonInstant

data class EventRunResult(
    val watermarkBefore: Long,
    val watermarkAfter: Long,
    val projected: Int,
    val inserted: Int,
)

interface EventWatermarkStore {
    suspend fun get(memoryId: String, defaultValue: Long): Long
    suspend fun set(memoryId: String, value: Long)
}

class SettingsEventWatermarkStore(
    private val settingsStore: SettingsStore,
) : EventWatermarkStore {
    override suspend fun get(memoryId: String, defaultValue: Long): Long =
        settingsStore.awaitLoaded().memoryUniverseEventWatermarks[memoryId] ?: defaultValue

    override suspend fun set(memoryId: String, value: Long) {
        settingsStore.update { current ->
            current.copy(
                memoryUniverseEventWatermarks =
                    current.memoryUniverseEventWatermarks + (memoryId to value)
            )
        }
    }
}

class EventRunner(
    private val database: AppDatabase,
    private val atoms: AtomicMemoryRepository,
    private val galaxyService: MemoryGalaxyService,
    private val watermarks: EventWatermarkStore,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val codec = GalaxyChangeCodec()

    suspend fun run(memoryId: String): EventRunResult = runAt(memoryId, clock())

    private suspend fun runAt(
        memoryId: String,
        now: Long,
    ): EventRunResult {
        val watermark = watermarks.get(memoryId, now - REBUILD_WINDOW_MS)
        val through = now
        val atomFacts = atoms.getAtoms(memoryId)
        val factsById = atomFacts.associateBy { it.id }

        val createdRows = readCreatedAtoms(memoryId, watermark, through)
        val changes = readChanges(memoryId, watermark, through)
        val audits = readAudits(memoryId, watermark, through)
        val recallFrom = minOf(watermark, now - FLARE_LOOKBACK_MS)
        val recalls = readRecalls(memoryId, recallFrom, through)

        val existing =
            database.memoryUniverseDao()
                .eventsSinceForProjection(memoryId, now - HISTORY_LOOKBACK_MS, through)
                .mapNotNull { row ->
                    runCatching {
                        EventHistorySource(
                            kind = UniverseEventKind.valueOf(row.kind),
                            subjectId = row.subjectId,
                            relatedIds = JsonInstant.decodeFromString(row.relatedIdsJson),
                            occurredAt = row.occurredAt,
                        )
                    }.getOrNull()
                }

        val usGalaxy = galaxyService.seedRole(memoryId, "us")
        val usMemberships =
            usGalaxy?.let { galaxy ->
                database.memoryGalaxyDao().getMembershipsForGalaxy(galaxy.id).map {
                    EventMembershipRef(atomId = it.atomId, galaxyId = it.galaxyId)
                }
            }.orEmpty()

        val projected =
            EventProjector.project(
                EventProjectorInput(
                    memoryId = memoryId,
                    now = now,
                    fromInclusive = watermark,
                    atoms = createdRows.map { row -> row.toEventSource(factsById[row.id]) },
                    atomFacts = atomFacts.map { it.toEventSource() },
                    recalls =
                        recalls.map { row ->
                            EventRecallSource(
                                traceId = row.traceId,
                                atomId = row.atomId,
                                injected = row.injected,
                                lexicalScore = row.lexicalScore,
                                relationScore = row.relationScore,
                                stateAtSelection = row.stateAtSelection,
                                mode = row.mode,
                                createdAt = row.createdAt,
                                destination = row.destination,
                                query = row.query,
                                conversationId = row.conversationId,
                            )
                        },
                    changes = changes.map { row -> row.toEventSource() },
                    audits =
                        audits.map { row ->
                            EventAtomAuditSource(
                                id = row.id,
                                action = row.action,
                                actorId = row.actorId,
                                executionSource = row.executionSource,
                                sourceRef = row.sourceRef,
                                targetRef = row.targetRef,
                                result = row.result,
                                detail = row.detail,
                                occurredAt = row.occurredAt,
                            )
                        },
                    currentMemberships = usMemberships,
                    usSeedGalaxyId = usGalaxy?.id,
                    existingEvents = existing,
                    zoneId = ZoneId.systemDefault().id,
                )
            )

        var inserted = 0
        val eventDao = database.memoryUniverseDao()
        projected.forEach { event ->
            if (
                eventDao.insertEvent(
                    MemoryUniverseEventEntity(
                        id = event.id,
                        memoryId = event.memoryId,
                        kind = event.kind.name,
                        subjectKind = event.subjectKind,
                        subjectId = event.subjectId,
                        relatedIdsJson = JsonInstant.encodeToString(event.relatedIds),
                        occurredAt = event.occurredAt,
                        sourceKind = event.sourceKind,
                        sourceId = event.sourceId,
                        intensity = event.intensity,
                        payloadJson = event.payloadJson,
                        seenAt = null,
                        createdAt = now,
                    )
                ) != -1L
            ) {
                inserted += 1
            }
        }

        val sourceMax =
            buildList {
                createdRows.filter { it.createdAt >= watermark }.maxOfOrNull { it.createdAt }?.let(::add)
                changes.filter { it.createdAt >= watermark }.maxOfOrNull { it.createdAt }?.let(::add)
                audits.filter { it.occurredAt >= watermark }.maxOfOrNull { it.occurredAt }?.let(::add)
                recalls.filter { it.createdAt >= watermark }.maxOfOrNull { it.createdAt }?.let(::add)
            }.maxOrNull()
        val nextWatermark = maxOf(watermark, sourceMax ?: watermark)

        watermarks.set(memoryId, nextWatermark)

        return EventRunResult(
            watermarkBefore = watermark,
            watermarkAfter = nextWatermark,
            projected = projected.size,
            inserted = inserted,
        )
    }

    suspend fun rebuild(memoryId: String): EventRunResult {
        val now = clock()
        database.memoryUniverseDao().clearEvents(memoryId)
        val reset = now - REBUILD_WINDOW_MS
        watermarks.set(memoryId, reset)
        val result = runAt(memoryId, now)
        database.memoryUniverseDao().markAllEventsSeen(memoryId, now)
        return result
    }

    private suspend fun readCreatedAtoms(
        memoryId: String,
        fromInclusive: Long,
        throughInclusive: Long,
    ): List<MemoryAtomEntity> {
        val result = mutableListOf<MemoryAtomEntity>()
        var offset = 0
        while (true) {
            val page =
                database.memoryAtomDao().eventAtomsCreated(
                    memoryId = memoryId,
                    fromInclusive = fromInclusive,
                    throughInclusive = throughInclusive,
                    limit = PAGE_SIZE,
                    offset = offset,
                )
            result += page
            if (page.size < PAGE_SIZE) break
            offset += page.size
        }
        return result
    }

    private suspend fun readRecalls(
        memoryId: String,
        fromInclusive: Long,
        throughInclusive: Long,
    ): List<me.rerere.rikkahub.data.db.dao.MemoryEventRecallRow> {
        val result = mutableListOf<me.rerere.rikkahub.data.db.dao.MemoryEventRecallRow>()
        var offset = 0
        while (true) {
            val page =
                database.memoryAtomDao().eventRecallRows(
                    memoryId = memoryId,
                    fromInclusive = fromInclusive,
                    throughInclusive = throughInclusive,
                    limit = PAGE_SIZE,
                    offset = offset,
                )
            result += page
            if (page.size < PAGE_SIZE) break
            offset += page.size
        }
        return result
    }

    private suspend fun readChanges(
        memoryId: String,
        fromInclusive: Long,
        throughInclusive: Long,
    ): List<MemoryGalaxyChangeEntity> {
        val result = mutableListOf<MemoryGalaxyChangeEntity>()
        var offset = 0
        while (true) {
            val page =
                database.memoryUniverseDao().changesForEvents(
                    memoryId = memoryId,
                    fromInclusive = fromInclusive,
                    throughInclusive = throughInclusive,
                    limit = PAGE_SIZE,
                    offset = offset,
                )
            result += page
            if (page.size < PAGE_SIZE) break
            offset += page.size
        }
        return result
    }

    private suspend fun readAudits(
        memoryId: String,
        fromInclusive: Long,
        throughInclusive: Long,
    ): List<me.rerere.rikkahub.data.db.entity.ActorAuditEventEntity> {
        val result = mutableListOf<me.rerere.rikkahub.data.db.entity.ActorAuditEventEntity>()
        var offset = 0
        while (true) {
            val page =
                database.daddyHomeDao().atomEventAudits(
                    memoryId = memoryId,
                    fromInclusive = fromInclusive,
                    throughInclusive = throughInclusive,
                    limit = PAGE_SIZE,
                    offset = offset,
                )
            result += page
            if (page.size < PAGE_SIZE) break
            offset += page.size
        }
        return result
    }

    private suspend fun MemoryGalaxyChangeEntity.toEventSource(): EventGalaxyChangeSource {
        val proposalKind =
            proposalId?.let { database.memoryUniverseDao().proposal(it)?.kind }
        val undoKind =
            undoOfChangeId?.let { database.memoryUniverseDao().change(it)?.kind }
        return EventGalaxyChangeSource(
            id = id,
            kind = kind,
            actorKind = actorKind,
            actorId = actorId,
            reason = reason,
            before = codec.decode(beforeJson).toEventSnapshot(),
            after = codec.decode(afterJson).toEventSnapshot(),
            affectedAtomCount = affectedAtomCount,
            createdAt = createdAt,
            galaxyIds =
                runCatching { JsonInstant.decodeFromString<List<String>>(galaxyIdsJson) }
                    .getOrDefault(emptyList()),
            proposalId = proposalId,
            proposalKind = proposalKind,
            undoOfChangeId = undoOfChangeId,
            undoOfKind = undoKind,
        )
    }

    private fun GalaxyChangeSnapshot.toEventSnapshot() =
        EventGalaxySnapshot(
            galaxies =
                galaxies.map {
                    EventGalaxyRef(
                        id = it.id,
                        status = it.status,
                        redirectToId = it.redirectToId,
                    )
                },
            memberships =
                memberships.map {
                    EventMembershipRef(
                        atomId = it.atomId,
                        galaxyId = it.galaxyId,
                    )
                },
        )

    private fun MemoryAtomEntity.toEventSource(fact: MemoryAtom?): EventAtomSource =
        fact?.toEventSource()
            ?: EventAtomSource(
                id = id,
                memoryId = memoryId,
                createdAt = createdAt,
                occurredAt = occurredAt,
                sourceKind = sourceKind,
                sourceRef = sourceRef,
                pinned = pinned,
                importance = importance,
            )

    private fun MemoryAtom.toEventSource() =
        EventAtomSource(
            id = id,
            memoryId = memoryId,
            createdAt = createdAt,
            occurredAt = occurredAt,
            sourceKind = sourceKind,
            sourceRef = sourceRef,
            pinned = pinned,
            importance = importance,
            relations = relations,
        )

    companion object {
        private const val PAGE_SIZE = 250
        private const val HOUR_MS = 60L * 60 * 1000
        private const val DAY_MS = 24L * HOUR_MS
        private const val REBUILD_WINDOW_MS = 30L * DAY_MS
        private const val FLARE_LOOKBACK_MS = 63L * DAY_MS
        private const val HISTORY_LOOKBACK_MS = 7L * DAY_MS
    }
}
