package me.rerere.rikkahub.data.memory.universe

import androidx.room.withTransaction
import java.util.UUID
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.ActorAuditEventEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyChangeEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity

class MemoryGalaxyService(
    private val database: AppDatabase,
    private val clock: () -> Long = java.lang.System::currentTimeMillis,
    private val idFactory: () -> String = { UUID.randomUUID().toString() },
) {
    internal data class WriteContext(
        val library: String,
        val actor: UniverseActor,
        val operation: GalaxyOperation,
        val resolution: GalaxyResolution.Resolved,
        val lockDecision: LockDecision,
    ) {
        val galaxy
            get() = resolution.galaxy

        val resolvedFrom: String?
            get() = resolution.resolvedFrom
    }

    private val galaxyDao
        get() = database.memoryGalaxyDao()

    private val universeDao
        get() = database.memoryUniverseDao()

    private val auditDao
        get() = database.daddyHomeDao()

    private val resolver = GalaxyResolver(galaxyDao, universeDao)
    private val changeCodec = GalaxyChangeCodec()
    private val json = Json { encodeDefaults = true }

    suspend fun resolve(library: String, galaxyId: String): GalaxyResolution =
        resolver.resolve(library, galaxyId)

    /*
     * Foundation for every P2 business write. Business methods added in the next slice run their
     * mutation inside this same Room transaction after resolve -> same-library -> lock policy ->
     * expectedRevision. Proposal-producing CONFIRM operations inspect lockDecision and write the
     * proposal in this transaction instead of calling the direct mutation path.
     */
    internal suspend fun <T> withGalaxyWriteTransaction(
        library: String,
        actor: UniverseActor,
        operation: GalaxyOperation,
        galaxyId: String,
        expectedRevision: Int?,
        membership: MemoryGalaxyMembershipEntity? = null,
        block: suspend WriteContext.() -> T,
    ): T =
        database.withTransaction {
            val resolution = resolver.resolve(library, galaxyId)
            val resolved =
                when (resolution) {
                    is GalaxyResolution.Resolved -> resolution
                    is GalaxyResolution.Split ->
                        throw SplitResolutionRequiresSelection(
                            galaxyId = resolution.source.id,
                            childIds = resolution.children.map { it.id },
                        )
                }
            val lockDecision =
                GalaxyLockPolicy.check(
                    actor = actor,
                    op = operation,
                    galaxy = resolved.galaxy,
                    membership = membership,
                )
            if (expectedRevision != null && resolved.galaxy.revision != expectedRevision) {
                throw StaleRevision(
                    galaxyId = resolved.galaxy.id,
                    expectedRevision = expectedRevision,
                    currentRevision = resolved.galaxy.revision,
                )
            }
            block(
                WriteContext(
                    library = library,
                    actor = actor,
                    operation = operation,
                    resolution = resolved,
                    lockDecision = lockDecision,
                )
            )
        }

    internal suspend fun captureSnapshot(galaxyIds: Collection<String>): GalaxyChangeSnapshot {
        val ids = galaxyIds.distinct().sorted()
        val galaxies = ids.mapNotNull { galaxyDao.getGalaxy(it) }
        val memberships = ids.flatMap { galaxyDao.getMembershipsForGalaxy(it) }
        return changeCodec.snapshot(galaxies, memberships)
    }

    internal suspend fun recordChangeAndAudit(
        library: String,
        kind: String,
        actor: UniverseActor,
        reason: String?,
        basisJson: String?,
        before: GalaxyChangeSnapshot,
        after: GalaxyChangeSnapshot,
        galaxyIds: Collection<String>,
        affectedAtomCount: Int,
        galaxyId: String?,
        revision: Int?,
        resolvedFrom: String? = null,
        proposalId: String? = null,
        undoOfChangeId: String? = null,
        summary: String? = null,
        undoable: Boolean = true,
    ): ChangeReceipt {
        val changeId = idFactory()
        val now = clock()
        universeDao.insertChange(
            MemoryGalaxyChangeEntity(
                id = changeId,
                memoryId = library,
                kind = kind,
                actorKind = actor.kind.name,
                actorId = actor.id,
                reason = reason,
                basisJson = basisJson,
                beforeJson = changeCodec.encode(before),
                afterJson = changeCodec.encode(after),
                galaxyIdsJson = json.encodeToString(galaxyIds.distinct().sorted()),
                affectedAtomCount = affectedAtomCount,
                proposalId = proposalId,
                undoOfChangeId = undoOfChangeId,
                createdAt = now,
            )
        )
        auditDao.upsertAuditEvent(
            ActorAuditEventEntity(
                id = "memory-galaxy:" + changeId,
                actorId = actor.id,
                action = "MEMORY_GALAXY_" + kind.uppercase(),
                capability = "MEMORY_WRITE",
                executionSource = actor.executionSource,
                sourceRef = library,
                targetRef = galaxyId,
                result = "SUCCEEDED",
                detail = changeId,
                occurredAt = now,
            )
        )
        return ChangeReceipt(
            changeId = changeId,
            galaxyId = galaxyId,
            revision = revision,
            resolvedFrom = resolvedFrom,
            proposalId = proposalId,
            summary = summary,
            undoable = undoable,
        )
    }

    internal fun newId(): String = idFactory()

    internal fun now(): Long = clock()
}
