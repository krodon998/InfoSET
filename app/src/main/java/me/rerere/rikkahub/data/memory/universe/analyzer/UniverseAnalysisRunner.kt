package me.rerere.rikkahub.data.memory.universe.analyzer

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import me.rerere.rikkahub.data.ai.RecallIntent
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.memoryId
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import me.rerere.ai.provider.EmbeddingGenerationParams
import me.rerere.rikkahub.data.ai.UsageSource
import me.rerere.rikkahub.data.ai.UsageTag
import me.rerere.rikkahub.data.datastore.MemoryUniversePolicy
import me.rerere.rikkahub.data.datastore.ModelOperation
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.UniverseAutoMode
import me.rerere.rikkahub.data.datastore.enabledModelCandidates
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyProposalEntity
import me.rerere.rikkahub.data.memory.universe.GalaxyChangeCodec
import me.rerere.rikkahub.data.memory.universe.GalaxySplitGroup
import me.rerere.rikkahub.data.memory.universe.PendingGalaxyOperation
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.data.runtime.RuntimeModelExecutor
import me.rerere.rikkahub.utils.JsonInstant
import java.security.MessageDigest
import kotlin.uuid.Uuid

data class UniverseAnalysisRun(
    val skipped: Boolean,
    val result: AnalysisResult,
)

interface UniverseAnalysisSource {
    suspend fun load(memoryId: String, now: Long, policy: MemoryUniversePolicy): UniverseAnalysisInput
    suspend fun recentChanges(memoryId: String): List<RecentStructureChange>
    suspend fun proposals(memoryId: String): List<MemoryGalaxyProposalEntity>
}

interface UniverseProposalPersistence {
    suspend fun reconcile(
        memoryId: String,
        result: AnalysisResult,
        current: UniverseAnalysisInput,
        policy: MemoryUniversePolicy,
        now: Long,
    )
}

fun interface UniverseEmbeddingProvider {
    suspend fun embed(memoryId: String, statements: Map<String, String>): Map<String, List<Double>>
}

class UniverseAnalysisRunner(
    private val source: UniverseAnalysisSource,
    private val proposalPersistence: UniverseProposalPersistence,
    private val settingsStore: SettingsStore,
    private val embeddings: UniverseEmbeddingProvider? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun run(memoryId: String): UniverseAnalysisRun {
        val settings = settingsStore.awaitLoaded()
        val policy = settings.memoryUniversePolicies[memoryId] ?: MemoryUniversePolicy()
        if (policy.autoMode == UniverseAutoMode.OFF) {
            return UniverseAnalysisRun(true, emptyResult())
        }
        val now = clock()
        val input =
            source.load(memoryId, now, policy)
                .copy(graphEdgeStyles = settings.graphEdgeStyles[memoryId].orEmpty())
                .withEmbeddings(policy)
        val result = analyzeLoaded(memoryId, input, policy, now, persistObservations = true)
        proposalPersistence.reconcile(memoryId, result, input, policy, now)
        LatestNebulaState.update(memoryId, result.nebulae)
        return UniverseAnalysisRun(false, result)
    }

    suspend fun analyzeDryRun(memoryId: String): AnalysisResult {
        val settings = settingsStore.awaitLoaded()
        val policy = settings.memoryUniversePolicies[memoryId] ?: MemoryUniversePolicy()
        val now = clock()
        val input =
            source.load(memoryId, now, policy)
                .copy(graphEdgeStyles = settings.graphEdgeStyles[memoryId].orEmpty())
                .withEmbeddings(policy)
        return analyzeLoaded(memoryId, input, policy, now, persistObservations = false)
    }

    private suspend fun analyzeLoaded(
        memoryId: String,
        input: UniverseAnalysisInput,
        policy: MemoryUniversePolicy,
        now: Long,
        persistObservations: Boolean,
    ): AnalysisResult {
        val settings = settingsStore.awaitLoaded()
        val persisted = source.proposals(memoryId).mapNotNull(::proposalSnapshot)
        val observations = settings.memoryUniverseAnalyzerObservations[memoryId].orEmpty()
        val previous =
            (persisted + observations)
                .distinctBy { Triple(it.kind, it.fingerprint, it.status) }
                .sortedWith(compareBy<PreviousProposalSnapshot>({ it.kind.name }, { it.fingerprint }, { it.status }))
        val result =
            UniverseAnalyzer.analyze(
                input = input,
                previousProposals = previous,
                recentChanges = source.recentChanges(memoryId),
                policy = policy,
                now = now,
            )
        if (persistObservations) {
            val next = buildObservations(result, now)
            settingsStore.update { current ->
                current.copy(
                    memoryUniverseAnalyzerObservations =
                    if (next.isEmpty()) {
                        current.memoryUniverseAnalyzerObservations - memoryId
                    } else {
                        current.memoryUniverseAnalyzerObservations + (memoryId to next)
                    }
                )
            }
        }
        return result
    }

    private suspend fun UniverseAnalysisInput.withEmbeddings(
        policy: MemoryUniversePolicy,
    ): UniverseAnalysisInput {
        val provider = this@UniverseAnalysisRunner.embeddings ?: return this
        if (!policy.analyzer.embeddingEnabled) return this
        val settings = settingsStore.awaitLoaded()
        if (settings.enabledModelCandidates(ModelOperation.MEMORY_EMBED).isEmpty()) return this
        val texts =
            atoms.filter { it.state.name != "TOMBSTONED" }
                .associate { it.id to it.statement }
        if (texts.isEmpty()) return this
        val values =
            try {
                provider.embed(memoryId, texts)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                emptyMap<String, List<Double>>()
            }
        return copy(embeddings = values)
    }

    private fun proposalSnapshot(row: MemoryGalaxyProposalEntity): PreviousProposalSnapshot? {
        val kind = runCatching { UniverseProposalKind.valueOf(row.kind) }.getOrNull() ?: return null
        val operation =
            runCatching { JsonInstant.decodeFromString<PendingGalaxyOperation>(row.payloadJson) }
                .getOrNull() ?: return null
        val basis =
            runCatching { JsonInstant.decodeFromString<UniverseProposalBasis>(row.basisJson) }
                .getOrNull()
        return PreviousProposalSnapshot(
            kind = kind,
            fingerprint = row.fingerprint,
            status = row.status,
            memberIds = basis?.memberIds.orEmpty().toSet(),
            sourceIds = operation.sourceIds,
            targetId = operation.targetId,
            oldAtomId = operation.oldAtomId,
            newAtomId = operation.newAtomId,
            runsObserved = row.runsObserved,
            firstSeenAt = row.firstSeenAt,
            lastSeenAt = row.lastSeenAt,
            decidedAt = row.decidedAt,
            decidedByActorId = row.decidedByActorId,
        )
    }

    private fun buildObservations(
        result: AnalysisResult,
        now: Long,
    ): List<PreviousProposalSnapshot> {
        val readyKeys = result.proposals.mapTo(hashSetOf()) { it.kind to it.fingerprint }
        val observed =
            result.observations
                .filterNot { (it.kind to it.fingerprint) in readyKeys }
                .map { it.copy(lastSeenAt = now) }
        val ready =
            result.proposals.map { proposal ->
                PreviousProposalSnapshot(
                    kind = proposal.kind,
                    fingerprint = proposal.fingerprint,
                    status = "PENDING",
                    memberIds = proposal.basis.memberIds.toSet(),
                    sourceIds = proposal.payload.sourceIds,
                    targetId = proposal.payload.targetId,
                    oldAtomId = proposal.payload.oldAtomId,
                    newAtomId = proposal.payload.newAtomId,
                    runsObserved = proposal.runsObserved,
                    firstSeenAt = proposal.firstSeenAt,
                    lastSeenAt = proposal.lastSeenAt,
                )
            }
        return (observed + ready)
            .distinctBy { it.kind to it.fingerprint }
            .sortedWith(compareBy({ it.kind.name }, { it.fingerprint }))
    }

    private fun emptyResult() =
        AnalysisResult(
            proposals = emptyList(),
            nebulae = emptyList(),
            metrics = UniverseAnalysisMetrics(0, 0, 0, 0, 0, 0),
        )
}

class RoomUniverseAnalysisSource(
    private val database: AppDatabase,
    private val atoms: AtomicMemoryRepository,
) : UniverseAnalysisSource {
    private val codec = GalaxyChangeCodec()

    override suspend fun load(
        memoryId: String,
        now: Long,
        policy: MemoryUniversePolicy,
    ): UniverseAnalysisInput {
        val galaxyDao = database.memoryGalaxyDao()
        val atomDao = database.memoryAtomDao()
        val atomRows = atoms.getAtoms(memoryId)
        val galaxies = galaxyDao.getGalaxies(memoryId)
        val memberships =
            galaxies.flatMap { galaxy ->
                galaxyDao.getMembershipsForGalaxy(galaxy.id).map { membership ->
                    ActiveGalaxyMembership(
                        atomId = membership.atomId,
                        galaxyId = membership.galaxyId,
                        role = membership.role,
                    )
                }
            }
        val sources =
            atomRows.flatMap { atom ->
                atoms.sourcesOf(memoryId, atom.id).flatMap { (kind, ref) ->
                    when (kind) {
                        AtomicMemoryRepository.CHAT_SOURCE -> buildList {
                            if ('#' in ref) add(SourceAffinityRef(atom.id, SourceAffinityKind.MESSAGE, ref))
                            add(SourceAffinityRef(atom.id, SourceAffinityKind.CONVERSATION, ref.substringBefore('#')))
                        }
                        AtomicMemoryRepository.MARKDOWN_SOURCE ->
                            listOf(SourceAffinityRef(atom.id, SourceAffinityKind.MARKDOWN, ref))
                        else -> emptyList()
                    }
                }
            }
        val coRecall =
            atomDao.analyzerCoRecallPairs(
                memoryId = memoryId,
                since = now - policy.analyzer.coRecallWindowDays.toLong() * DAY_MS,
            ).map { RecallCoOccurrence(it.atomA, it.atomB, it.count) }
        return UniverseAnalysisInput(
            memoryId = memoryId,
            atoms = atomRows,
            galaxies =
            galaxies.map {
                GalaxyAnalysisSnapshot(
                    id = it.id,
                    status = it.status,
                    revision = it.revision,
                    lockLevel = it.lockLevel,
                    manualHoldUntil = it.manualHoldUntil,
                )
            },
            memberships = memberships,
            coRecall = coRecall,
            sources = sources,
        )
    }

    override suspend fun recentChanges(memoryId: String): List<RecentStructureChange> {
        val dao = database.memoryUniverseDao()
        // Reuse atom IDs across repeated snapshots without keeping the decoded rows.
        val canonicalIds = mutableMapOf<String, String>()
        return dao.recentStructureIds(memoryId, limit = 500).mapNotNull { id ->
            val change = dao.change(id)?.takeIf { it.memoryId == memoryId } ?: return@mapNotNull null
            runCatching {
                val members = linkedSetOf<String>()
                for (raw in listOf(change.beforeJson, change.afterJson)) {
                    for (member in codec.decode(raw).memberships) {
                        members += canonicalIds.getOrPut(member.atomId) { member.atomId }
                    }
                }
                RecentStructureChange(
                    kind = change.kind,
                    actorKind = change.actorKind,
                    galaxyIds = JsonInstant.decodeFromString<List<String>>(change.galaxyIdsJson).toSet(),
                    memberIds = members,
                    occurredAt = change.createdAt,
                )
            }.getOrNull()
        }
    }

    override suspend fun proposals(memoryId: String): List<MemoryGalaxyProposalEntity> =
        database.memoryUniverseDao().proposalsForAnalysis(memoryId)

    companion object {
        private const val DAY_MS = 24L * 60 * 60 * 1000
    }
}

class RoomUniverseProposalPersistence(
    private val database: AppDatabase,
) : UniverseProposalPersistence {
    override suspend fun reconcile(
        memoryId: String,
        result: AnalysisResult,
        current: UniverseAnalysisInput,
        policy: MemoryUniversePolicy,
        now: Long,
    ) {
        val dao = database.memoryUniverseDao()
        val galaxyById = current.galaxies.associateBy { it.id }
        val seen = mutableSetOf<Pair<String, String>>()
        result.proposals.forEach { proposal ->
            val kind = proposal.kind.name
            seen += kind to proposal.fingerprint
            val existing = dao.proposalByFingerprint(memoryId, kind, proposal.fingerprint)
            if (existing?.status in setOf("ACCEPTED", "REJECTED", "EXPIRED", "STALE")) return@forEach
            val operation = proposal.toPendingOperation()
            val encodedPayload = JsonInstant.encodeToString(operation)
            if (existing?.status == "PENDING") {
                val oldOperation =
                    runCatching { JsonInstant.decodeFromString<PendingGalaxyOperation>(existing.payloadJson) }
                        .getOrNull()
                val revisionChanged =
                    oldOperation == null ||
                        oldOperation.expectedRevisions != operation.expectedRevisions
                if (revisionChanged) {
                    dao.updateProposalStatus(
                        existing.id,
                        "STALE",
                        now,
                        null,
                        "target revision changed",
                        null,
                        now,
                    )
                    return@forEach
                }
                if (existing.expiresAt?.let { now >= it } == true) {
                    dao.updateProposalStatus(
                        existing.id,
                        "EXPIRED",
                        now,
                        null,
                        "proposal ttl elapsed",
                        null,
                        now,
                    )
                    return@forEach
                }
            }
            val expiresAt =
                existing?.expiresAt
                    ?: ((existing?.firstSeenAt ?: proposal.firstSeenAt) +
                        policy.proposalTtlDays.toLong() * DAY_MS)
            dao.upsertProposal(
                MemoryGalaxyProposalEntity(
                    id = existing?.id ?: deterministicProposalId(memoryId, kind, proposal.fingerprint),
                    memoryId = memoryId,
                    kind = kind,
                    status = "PENDING",
                    fingerprint = proposal.fingerprint,
                    payloadJson = encodedPayload,
                    basisJson = JsonInstant.encodeToString(proposal.basis),
                    score = proposal.score,
                    runsObserved = proposal.runsObserved,
                    firstSeenAt = existing?.firstSeenAt ?: proposal.firstSeenAt,
                    lastSeenAt = proposal.lastSeenAt,
                    expiresAt = expiresAt,
                    createdAt = existing?.createdAt ?: now,
                    updatedAt = now,
                )
            )
        }

        dao.proposalsByStatus(memoryId, "PENDING").forEach { pending ->
            if ((pending.kind to pending.fingerprint) in seen) return@forEach
            val operation =
                runCatching { JsonInstant.decodeFromString<PendingGalaxyOperation>(pending.payloadJson) }
                    .getOrNull()
            val stale =
                operation == null ||
                    operation.expectedRevisions.any { (id, revision) ->
                        val galaxy = galaxyById[id]
                        galaxy == null || galaxy.status != "ACTIVE" || galaxy.revision != revision
                    } ||
                    operation.sourceIds.any { id -> galaxyById[id]?.status != "ACTIVE" } ||
                    operation.targetId?.let { id -> galaxyById[id]?.status != "ACTIVE" } == true
            when {
                stale ->
                    dao.updateProposalStatus(
                        pending.id,
                        "STALE",
                        now,
                        null,
                        "analysis target changed",
                        null,
                        now,
                    )
                pending.expiresAt?.let { now >= it } == true ||
                    now - pending.lastSeenAt >= policy.proposalTtlDays.toLong() * DAY_MS ->
                    dao.updateProposalStatus(
                        pending.id,
                        "EXPIRED",
                        now,
                        null,
                        "proposal ttl elapsed",
                        null,
                        now,
                    )
            }
        }
    }

    private fun AnalyzerProposal.toPendingOperation() =
        PendingGalaxyOperation(
            kind = kind.name,
            sourceIds = payload.sourceIds,
            targetId = payload.targetId,
            groups =
            payload.groups.map {
                GalaxySplitGroup(
                    name = it.name,
                    atomIds = it.atomIds.toSet(),
                )
            },
            retireSource = payload.retireSource,
            reason = "universe analyzer proposal",
            expectedRevisions = payload.expectedRevisions,
            atomIds = payload.atomIds,
            oldAtomId = payload.oldAtomId,
            newAtomId = payload.newAtomId,
        )

    private fun deterministicProposalId(
        memoryId: String,
        kind: String,
        fingerprint: String,
    ): String {
        val digest =
            MessageDigest.getInstance("SHA-256")
                .digest("$memoryId\u001f$kind\u001f$fingerprint".toByteArray())
                .joinToString("") { "%02x".format(it) }
        return "proposal_" + digest.take(32)
    }

    companion object {
        private const val DAY_MS = 24L * 60 * 60 * 1000
    }
}

class RuntimeUniverseEmbeddingProvider(
    private val atoms: AtomicMemoryRepository,
    private val chats: ConversationRepository,
    private val runtime: RuntimeModelExecutor,
    private val settingsStore: SettingsStore,
) : UniverseEmbeddingProvider {
    override suspend fun embed(
        memoryId: String,
        statements: Map<String, String>,
    ): Map<String, List<Double>> {
        val settings = settingsStore.awaitLoaded()
        if (settings.enabledModelCandidates(ModelOperation.MEMORY_EMBED).isEmpty()) return emptyMap()
        suspend fun visible(ids: Set<String>): Set<String> {
            if (ids.isEmpty()) return emptySet()
            val current = settingsStore.awaitLoaded()
            val owners = current.assistants.filter { it.memoryId == memoryId }
            if (owners.none { it.enableMemory } ||
                current.enabledModelCandidates(ModelOperation.MEMORY_EMBED).isEmpty()) return emptySet()
            val guard = RecallIntent("", owners.flatMap { owner ->
                chats.observeBranchMetadata(owner.id).first().mapNotNull { it.join?.archiveId?.toString() }
            }.toSet())
            val blocked = atoms.excludedSources(memoryId, guard) + atoms.recallScopes(memoryId).keys
            return embeddingIds(memoryId, statements, atoms.visibleAtomsById(memoryId, ids), blocked, guard)
        }
        val eligible = visible(statements.keys)
        if (eligible.isEmpty()) return emptyMap()
        val taskId = "memory-universe-embed:$memoryId:${Uuid.random()}"
        return runtime.executeSingleStep(
            taskId = taskId,
            operation = ModelOperation.MEMORY_EMBED,
            checkpointRef = taskId,
            usageTag = UsageTag(UsageSource.MEMORY),
            request = { step ->
                val ordered = statements.filterKeys { it in eligible }.toSortedMap()
                val result = linkedMapOf<String, List<Double>>()
                for (candidates in ordered.entries.chunked(24)) {
                    val permitted = visible(candidates.map { it.key }.toSet())
                    val batch = candidates.filter { it.key in permitted }
                    if (batch.isEmpty()) continue
                    val texts = batch.map { it.value.take(4096) }
                    val vectors =
                        step.provider.generateEmbedding(
                            step.providerSetting,
                            EmbeddingGenerationParams(step.model, texts),
                        ).embeddings
                    require(vectors.size == batch.size)
                    batch.zip(vectors).forEach { (entry, vector) ->
                        require(vector.isNotEmpty() && vector.all(Float::isFinite))
                        result[entry.key] = AnalyzerVector(DoubleArray(vector.size) { vector[it].toDouble() })
                    }
                }
                val retained = visible(result.keys)
                result.filterKeys { it in retained }
            },
        )
    }
}
