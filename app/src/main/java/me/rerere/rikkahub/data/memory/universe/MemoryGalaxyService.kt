package me.rerere.rikkahub.data.memory.universe

import androidx.room.withTransaction
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.ensureMemoryUniversePolicy
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.ActorAuditEventEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyAliasEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyChangeEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyLineageEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyProposalEntity
import me.rerere.rikkahub.data.memory.universe.analyzer.GalaxyNamer
import me.rerere.rikkahub.data.memory.universe.analyzer.GalaxyNamingFact
import me.rerere.rikkahub.data.memory.universe.sync.GalaxyChangeSyncFileV2
import me.rerere.rikkahub.data.memory.universe.sync.GalaxySyncConflictChoice
import me.rerere.rikkahub.data.memory.universe.sync.GalaxySyncConflictPayload
import me.rerere.rikkahub.data.memory.universe.sync.GalaxySyncFileV2
import me.rerere.rikkahub.data.memory.universe.sync.GalaxySyncV2Codec
import me.rerere.rikkahub.data.repository.PRIMARY_MEMORY_GALAXIES
import java.util.Locale
import java.util.UUID

internal enum class GalaxySyncV2ApplyResult {
    APPLIED,
    CONFLICT,
    MISSING_ATOMS,
}

internal enum class GalaxySyncV2ChangeImportResult {
    IMPORTED,
    IDENTICAL,
    CONFLICT,
}

internal data class GalaxySyncSource(
    val bindingId: String,
    val branch: String,
    val path: String,
)

class MemoryGalaxyService(
    private val database: AppDatabase,
    private val clock: () -> Long = java.lang.System::currentTimeMillis,
    private val idFactory: () -> String = { UUID.randomUUID().toString() },
    private val settingsStore: SettingsStore? = null,
    private val galaxyNamer: GalaxyNamer? = null,
) {
    private data class Checked(
        val resolution: GalaxyResolution.Resolved,
        val decision: LockDecision,
    ) {
        val row get() = resolution.galaxy
    }

    private class Mutation {
        val rows = linkedMapOf<String, MemoryGalaxyEntity>()
        val memberships = linkedMapOf<Pair<String, String>, MemoryGalaxyMembershipEntity?>()
        val aliases = mutableListOf<MemoryGalaxyAliasEntity>()
        val removedAliases = mutableListOf<MemoryGalaxyAliasEntity>()
        val lineage = mutableListOf<Triple<String, String, String>>()
        val restoredLineage = mutableListOf<MemoryGalaxyLineageEntity>()
        val removedLineage = mutableListOf<MemoryGalaxyLineageEntity>()

        fun members(
            before: Collection<MemoryGalaxyMembershipEntity>,
            after: Collection<MemoryGalaxyMembershipEntity>,
        ) {
            val old = before.associateBy { it.galaxyId to it.atomId }
            val next = after.associateBy { it.galaxyId to it.atomId }
            for (key in old.keys + next.keys) {
                if (old[key] != next[key]) memberships[key] = next[key]
            }
        }

        fun changedIds(): Set<String> =
            buildSet {
                addAll(rows.keys)
                addAll(memberships.keys.map { it.first })
                addAll(aliases.map { it.galaxyId })
                addAll(removedAliases.map { it.galaxyId })
                for ((parent, child, _) in lineage) {
                    add(parent)
                    add(child)
                }
                for (edge in restoredLineage + removedLineage) {
                    add(edge.parentId)
                    add(edge.childId)
                }
            }
    }

    private val galaxyDao get() = database.memoryGalaxyDao()
    private val universeDao get() = database.memoryUniverseDao()
    private val atomDao get() = database.memoryAtomDao()
    private val auditDao get() = database.daddyHomeDao()
    private val resolver = GalaxyResolver(galaxyDao, universeDao)
    private val codec = GalaxyChangeCodec()
    private val json =
        Json {
            encodeDefaults = true
            ignoreUnknownKeys = true
        }
    private val syncV2Codec = GalaxySyncV2Codec(json)
    private val bootstrapMutex = Mutex()
    private val bootstrappedLibraries = mutableSetOf<String>()

    suspend fun resolve(library: String, galaxyId: String): GalaxyResolution =
        database.withTransaction { resolveReference(library, galaxyId) }

    suspend fun aliases(library: String, galaxyId: String): List<String> =
        database.withTransaction {
            val row = resolved(library, galaxyId).galaxy
            universeDao.aliasesForGalaxy(row.id).map { it.alias }
        }

    suspend fun memberships(library: String, atomId: String): List<MemoryGalaxyMembershipEntity> =
        database.withTransaction {
            val rows = allRows(library)
            atomMembers(library, atomId, rows)
        }

    suspend fun history(
        library: String,
        galaxyId: String? = null,
        atomId: String? = null,
        page: Int = 0,
        pageSize: Int = 50,
    ): List<MemoryGalaxyChangeEntity> =
        readHistory(library, galaxyId, atomId, page.toLong() * pageSize, pageSize) { it }

    internal suspend fun <T : Any> readHistory(
        library: String,
        galaxyId: String?,
        atomId: String?,
        skip: Long,
        limit: Int,
        project: (MemoryGalaxyChangeEntity) -> T?,
    ): List<T> =
        database.withTransaction {
            require(skip >= 0)
            require(limit in 1..100)
            val galaxyIds =
                galaxyId?.let { reference ->
                    when (val resolution = resolveReference(library, reference)) {
                        is GalaxyResolution.Resolved -> resolution.path.toSet()
                        is GalaxyResolution.Split ->
                            (resolution.path + resolution.children.map { it.id }).toSet()
                    }
                }
            if (atomId != null) {
                val atom = atomDao.getAtom(atomId) ?: throw NotFound(atomId)
                if (atom.memoryId != library) throw CrossLibrary(atomId, library, atom.memoryId)
            }
            val matched = ArrayList<T>(limit)
            var remaining = skip
            var offset = 0
            while (matched.size < limit) {
                val ids = universeDao.changeIds(library, limit = 128, offset = offset)
                if (ids.isEmpty()) break
                for (id in ids) {
                    val change = universeDao.change(id) ?: continue
                    val matchesGalaxy =
                        galaxyIds == null ||
                            runCatching {
                                json.decodeFromString<List<String>>(change.galaxyIdsJson)
                                    .any { it in galaxyIds }
                            }.getOrDefault(false)
                    if (!matchesGalaxy) continue
                    val matchesAtom =
                        atomId == null ||
                            runCatching {
                                val before = codec.decode(change.beforeJson)
                                val after = codec.decode(change.afterJson)
                                // Receipts can contain full or overlapping galaxy snapshots.
                                // Only a changed membership belongs in an individual atom's
                                // history; mere presence includes unrelated/no-op receipts.
                                atomId in changedAtoms(before, after)
                            }.getOrDefault(false)
                    if (!matchesAtom) continue
                    val item = project(change) ?: continue
                    if (remaining > 0) {
                        remaining--
                        continue
                    }
                    matched += item
                    if (matched.size == limit) break
                }
                offset += ids.size
                if (ids.size < 128) break
            }
            matched
        }

    suspend fun pendingProposals(library: String): List<MemoryGalaxyProposalEntity> =
        database.withTransaction {
            require(library.isNotBlank())
            universeDao.proposalsByStatus(library, "PENDING")
        }

    suspend fun proposal(
        library: String,
        proposalId: String,
    ): MemoryGalaxyProposalEntity? =
        database.withTransaction {
            universeDao.proposal(proposalId)?.also { proposal ->
                if (proposal.memoryId != library) {
                    throw CrossLibrary(proposalId, library, proposal.memoryId)
                }
            }
        }

    suspend fun change(
        library: String,
        changeId: String,
    ): MemoryGalaxyChangeEntity? =
        database.withTransaction {
            universeDao.change(changeId)?.also { change ->
                if (change.memoryId != library) {
                    throw CrossLibrary(changeId, library, change.memoryId)
                }
            }
        }

    suspend fun calibrationSummary(library: String): CalibrationSummary =
        database.withTransaction {
            require(library.isNotBlank())
            val proposals = universeDao.proposalsForAnalysis(library)
            CalibrationSummary(
                total = proposals.size,
                accepted = proposals.count { it.status == "ACCEPTED" },
                rejected = proposals.count { it.status == "REJECTED" },
                expired = proposals.count { it.status == "EXPIRED" },
                stale = proposals.count { it.status == "STALE" },
                pending = proposals.count { it.status == "PENDING" },
                kindDistribution =
                    proposals
                        .groupingBy { it.kind }
                        .eachCount()
                        .toSortedMap(),
            )
        }

    suspend fun defaultSeedStatuses(library: String): List<DefaultSeedStatus> =
        database.withTransaction {
            require(library.isNotBlank())
            val rows = galaxyDao.getGalaxies(library).associateBy { it.id }
            PRIMARY_MEMORY_GALAXIES.mapNotNull { spec ->
                val row = galaxyDao.findBySeedKey(library, spec.seedKey) ?: return@mapNotNull null
                val targets =
                    when (row.status) {
                        "MERGED" ->
                            listOfNotNull(
                                row.redirectToId
                                    ?.let(rows::get)
                                    ?.name
                            )
                        "SPLIT" ->
                            universeDao.lineageByParent(row.id)
                                .asSequence()
                                .filter { it.kind == "SPLIT" }
                                .mapNotNull { rows[it.childId]?.name }
                                .distinct()
                                .toList()
                        else -> emptyList()
                    }
                DefaultSeedStatus(
                    seedKey = spec.seedKey,
                    galaxyId = row.id,
                    displayName = row.name,
                    status = row.status,
                    revision = row.revision,
                    targetNames = targets,
                )
            }
        }

    suspend fun ensureUniverseBootstrap(library: String) {
        require(library.isNotBlank()) { "library must not be blank" }
        bootstrapMutex.withLock {
            if (library in bootstrappedLibraries) return
            try {
                database.withTransaction {
                    val before = if (universeDao.hasMigration(library)) null else captureLibrarySnapshot(library)
                    val now = clock()
                    var createdAny = false
                    for (spec in PRIMARY_MEMORY_GALAXIES) {
                        if (galaxyDao.findBySeedKey(library, spec.seedKey) != null) continue
                        val id =
                            UUID.nameUUIDFromBytes(
                                ("infoset-primary-galaxy:" + library + ":" + spec.name).toByteArray()
                            ).toString()
                        val occupied = galaxyDao.getGalaxy(id)
                        if (occupied != null) continue
                        val inserted =
                            galaxyDao.insertGalaxyIfAbsent(
                                MemoryGalaxyEntity(
                                    id = id,
                                    memoryId = library,
                                    name = spec.name,
                                    description = spec.description,
                                    colorKey = spec.colorKey,
                                    createdByActorId = UniverseActor.Migration.id,
                                    createdAt = now,
                                    updatedAt = now,
                                    seedKey = spec.seedKey,
                                    origin = "SEED",
                                    status = "ACTIVE",
                                    lockLevel = "CONFIRM",
                                    revision = 1,
                                )
                            )
                        createdAny = createdAny || inserted != -1L
                    }
                    if (before != null) {
                        val after = captureLibrarySnapshot(library)
                        val seedIds =
                            PRIMARY_MEMORY_GALAXIES.mapNotNull { spec ->
                                galaxyDao.findBySeedKey(library, spec.seedKey)?.id
                            }
                        val reviewRows = galaxyDao.getGalaxies(library).filter { it.status == "REVIEW" }
                        val anchorCount =
                            galaxyDao.getGalaxies(library).sumOf { row ->
                                galaxyDao.getMembershipsForGalaxy(row.id).count { it.role == "ANCHOR" }
                            }
                        val basis =
                            buildJsonObject {
                                put("seed_ids", json.encodeToString(seedIds))
                                put(
                                    "review",
                                    json.encodeToString(
                                        reviewRows.map { mapOf("id" to it.id, "name" to it.name) }
                                    ),
                                )
                                put("anchor_count", anchorCount)
                                put("created_missing_seed", createdAny)
                            }
                        val changeId = idFactory()
                        universeDao.insertChange(
                            MemoryGalaxyChangeEntity(
                                id = changeId,
                                memoryId = library,
                                kind = "MIGRATION",
                                actorKind = UniverseActor.Migration.kind.name,
                                actorId = UniverseActor.Migration.id,
                                basisJson = basis.toString(),
                                beforeJson = codec.encode(before),
                                afterJson = codec.encode(after),
                                galaxyIdsJson = json.encodeToString(after.galaxies.map { it.id }.sorted()),
                                affectedAtomCount = 0,
                                createdAt = now,
                            )
                        )
                        auditDao.upsertAuditEvent(
                            ActorAuditEventEntity(
                                id = "memory-galaxy:" + changeId,
                                actorId = UniverseActor.Migration.id,
                                action = "MEMORY_GALAXY_MIGRATION",
                                capability = "MEMORY_WRITE",
                                executionSource = UniverseActor.Migration.executionSource,
                                sourceRef = library,
                                result = "SUCCEEDED",
                                detail = changeId,
                                occurredAt = now,
                            )
                        )
                    }
                }
                settingsStore?.update { settings ->
                    settings.ensureMemoryUniversePolicy(library, clock())
                }
                bootstrappedLibraries += library
            } catch (failure: Throwable) {
                bootstrappedLibraries -= library
                throw failure
            }
        }
    }

    private suspend fun resolveReference(library: String, reference: String): GalaxyResolution {
        require(library.isNotBlank() && reference.isNotBlank())
        if (galaxyDao.getGalaxy(reference) != null) return resolver.resolve(library, reference)
        val key = aliasKey(reference)
        val rows = galaxyDao.getGalaxies(library)
        val current = rows.filter { it.status in visibleStatuses && aliasKey(it.name) == key }
        val ids =
            if (current.isNotEmpty()) {
                current.map { it.id }
            } else {
                rows.filter { aliasKey(it.name) == key }.map { it.id } +
                    universeDao.aliasesByKey(library, key).map { it.galaxyId }
            }
        if (ids.isEmpty()) throw NotFound(reference)
        val matches =
            ids.distinct().map { resolver.resolve(library, it) }.distinctBy {
                when (it) {
                    is GalaxyResolution.Resolved -> it.galaxy.id
                    is GalaxyResolution.Split -> it.source.id
                }
            }
        if (matches.size != 1) throw AmbiguousGalaxyName(reference, ids.distinct())
        return matches.single()
    }

    private suspend fun resolved(library: String, id: String): GalaxyResolution.Resolved =
        when (val value = resolveReference(library, id)) {
            is GalaxyResolution.Resolved -> value
            is GalaxyResolution.Split ->
                throw SplitResolutionRequiresSelection(value.source.id, value.children.map { it.id })
        }

    private fun enforce(
        actor: UniverseActor,
        operation: GalaxyOperation,
        row: MemoryGalaxyEntity,
        membership: MemoryGalaxyMembershipEntity? = null,
    ): LockDecision =
        when (val result = GalaxyLockPolicy.check(actor, operation, row, membership)) {
            LockDecision.Allow, LockDecision.NeedsUserConfirmation -> result
            LockDecision.LockedByUser -> throw LockedByUser(row.id)
            is LockDecision.Deny ->
                if (row.status == "REVIEW") {
                    throw ReviewRequiresUser(row.id)
                } else {
                    throw ActorNotAllowed(actor.kind, operation)
                }
        }

    private fun checkRevision(row: MemoryGalaxyEntity, expected: Int?) {
        if (expected != null && row.revision != expected) {
            throw StaleRevision(row.id, expected, row.revision)
        }
    }

    private fun checkStatus(row: MemoryGalaxyEntity, allowed: Set<String>) {
        if (row.status == "REVIEW" && row.status !in allowed) throw ReviewRequiresUser(row.id)
        if (row.status !in allowed) throw InvalidGalaxyState(row.id, row.status)
    }

    private suspend fun checked(
        library: String,
        actor: UniverseActor,
        operation: GalaxyOperation,
        id: String,
        expected: Int?,
        allowed: Set<String> = setOf("ACTIVE"),
    ): Checked {
        val result = resolved(library, id)
        if (actor is UniverseActor.Auto && hasPendingSyncConflict(library, result.galaxy.id)) {
            throw SyncConflictPending(result.galaxy.id)
        }
        val decision = enforce(actor, operation, result.galaxy)
        checkStatus(result.galaxy, allowed)
        checkRevision(result.galaxy, expected)
        return Checked(result, decision)
    }

    private fun requireHuman(actor: UniverseActor, operation: GalaxyOperation) {
        if (actor !is UniverseActor.Aire && actor !== UniverseActor.User) {
            throw ActorNotAllowed(actor.kind, operation)
        }
    }

    private fun requireReason(actor: UniverseActor, reason: String?) {
        require(actor !is UniverseActor.Aire || !reason.isNullOrBlank()) { "Aire must provide a reason" }
    }

    private fun direct(value: Checked) {
        check(value.decision == LockDecision.Allow) { "confirmation must be handled before mutation" }
    }

    private suspend fun transact(block: suspend () -> ChangeReceipt): ChangeReceipt {
        val result = database.withTransaction { block() }
        if (result.changeId.isEmpty() && result.proposalId != null) {
            throw NeedsUserConfirmation(result.proposalId)
        }
        return result
    }

    private suspend fun allRows(library: String) =
        galaxyDao.getGalaxies(library).associateBy { it.id }

    private suspend fun atomMembers(
        library: String,
        atomId: String,
        rows: Map<String, MemoryGalaxyEntity>,
    ): List<MemoryGalaxyMembershipEntity> {
        val atom = atomDao.getAtom(atomId) ?: throw NotFound(atomId)
        if (atom.memoryId != library) throw CrossLibrary(atomId, library, atom.memoryId)
        val members = galaxyDao.getMembershipsForAtom(atomId)
        for (member in members) {
            if (member.galaxyId !in rows) {
                val row = galaxyDao.getGalaxy(member.galaxyId) ?: throw NotFound(member.galaxyId)
                throw CrossLibrary(row.id, library, row.memoryId)
            }
        }
        return members
    }

    private fun normalizeAnchor(
        members: Collection<MemoryGalaxyMembershipEntity>,
        rows: Map<String, MemoryGalaxyEntity>,
        now: Long,
        preferred: String? = null,
    ): List<MemoryGalaxyMembershipEntity> {
        val active = members.filter { rows[it.galaxyId]?.status == "ACTIVE" }
        val anchor =
            active.firstOrNull { it.galaxyId == preferred }
                ?: active.filter { it.role == "ANCHOR" }.minWithOrNull(memberOrder)
                ?: active.minWithOrNull(memberOrder)
        return members.map { member ->
            val role = if (member.galaxyId == anchor?.galaxyId) "ANCHOR" else "MEMBER"
            if (member.role == role) member else member.copy(role = role, updatedAt = now)
        }
    }

    private fun checkExplicitAnchor(
        actor: UniverseActor,
        members: Collection<MemoryGalaxyMembershipEntity>,
        rows: Map<String, MemoryGalaxyEntity>,
        target: String,
    ) {
        for (member in members) {
            if (member.role == "ANCHOR" && member.galaxyId != target) {
                val row = rows.getValue(member.galaxyId)
                if (row.status == "ACTIVE") enforce(actor, GalaxyOperation.SET_ANCHOR, row)
            }
        }
    }

    private fun membership(
        actor: UniverseActor,
        galaxyId: String,
        atomId: String,
        now: Long,
    ): MemoryGalaxyMembershipEntity =
        MemoryGalaxyMembershipEntity(
            galaxyId = galaxyId,
            atomId = atomId,
            addedByActorId = actor.id,
            createdAt = now,
            origin = origin(actor),
            locked = actor === UniverseActor.User || actor is UniverseActor.Aire,
            updatedAt = now,
        )

    private fun origin(actor: UniverseActor): String =
        when (actor) {
            UniverseActor.User -> "MANUAL"
            is UniverseActor.Aire -> "AIRE"
            is UniverseActor.Auto -> "AUTO"
            else -> "LEGACY"
        }

    private fun newGalaxy(
        library: String,
        actor: UniverseActor,
        id: String,
        name: String,
        description: String?,
        colorKey: String?,
        formHint: String?,
        now: Long,
    ) =
        MemoryGalaxyEntity(
            id = id,
            memoryId = library,
            name = name.trim().also { require(it.isNotEmpty()) },
            description = normalized(description),
            colorKey = normalized(colorKey),
            createdByActorId = actor.id,
            createdAt = now,
            updatedAt = now,
            origin = origin(actor),
            lockLevel = if (actor === UniverseActor.User) "CONFIRM" else "OPEN",
            formHint = normalized(formHint),
            manualHoldUntil = now + HOLD_MS,
        )

    private fun requireUniqueName(
        rows: Collection<MemoryGalaxyEntity>,
        name: String,
        except: String? = null,
    ) {
        val key = aliasKey(name)
        require(key.isNotEmpty()) { "galaxy name must not be blank" }
        require(rows.none { it.id != except && it.status in visibleStatuses && aliasKey(it.name) == key }) {
            "galaxy name already exists"
        }
    }

    private suspend fun requireNewId(library: String, id: String) {
        require(id.isNotBlank())
        val old = galaxyDao.getGalaxy(id) ?: return
        if (old.memoryId != library) throw CrossLibrary(id, library, old.memoryId)
        error("galaxy id already exists: " + id)
    }

    private fun alias(library: String, id: String, name: String, now: Long) =
        MemoryGalaxyAliasEntity(library, id, name, aliasKey(name), "FORMER_NAME", now)

    suspend fun create(
        library: String,
        actor: UniverseActor,
        name: String,
        description: String? = null,
        colorKey: String? = null,
        formHint: String? = null,
        atomIds: Collection<String> = emptyList(),
        reason: String? = null,
        id: String = idFactory(),
        basis: JsonObject = buildJsonObject {},
        proposalId: String? = null,
    ): ChangeReceipt =
        transact {
            require(library.isNotBlank())
            requireHuman(actor, GalaxyOperation.CREATE)
            requireReason(actor, reason)
            val rows = allRows(library)
            requireUniqueName(rows.values, name)
            requireNewId(library, id)
            val now = clock()
            val row = newGalaxy(library, actor, id, name, description, colorKey, formHint, now)
            val plan = Mutation()
            plan.rows[id] = row
            for (atomId in atomIds.distinct()) {
                val old = atomMembers(library, atomId, rows)
                val next = old + membership(actor, id, atomId, now)
                plan.members(old, normalizeAnchor(next, rows + (id to row), now))
            }
            commit(
                library = library,
                kind = "CREATE",
                actor = actor,
                reason = reason,
                plan = plan,
                primary = id,
                basis = basis,
                proposalId = proposalId,
            )
        }

    suspend fun rename(
        library: String,
        actor: UniverseActor,
        galaxyId: String,
        name: String,
        expectedRevision: Int? = null,
        reason: String? = null,
    ): ChangeReceipt =
        transact {
            val value = checked(library, actor, GalaxyOperation.RENAME, galaxyId, expectedRevision)
            direct(value)
            val row = value.row
            requireUniqueName(allRows(library).values, name, row.id)
            val plan = Mutation()
            plan.rows[row.id] = row.copy(name = name.trim())
            if (name.trim() != row.name) {
                plan.aliases += alias(library, row.id, row.name, clock())
            }
            commit(library, "RENAME", actor, reason, plan, row.id, value.resolution.resolvedFrom)
        }

    suspend fun describe(
        library: String,
        actor: UniverseActor,
        galaxyId: String,
        description: String?,
        expectedRevision: Int? = null,
        reason: String? = null,
    ): ChangeReceipt =
        edit(library, actor, galaxyId, GalaxyOperation.DESCRIBE, "DESCRIBE", expectedRevision, reason) {
            it.copy(description = normalized(description))
        }

    suspend fun setVisual(
        library: String,
        actor: UniverseActor,
        galaxyId: String,
        colorKey: String?,
        formHint: String? = null,
        expectedRevision: Int? = null,
        reason: String? = null,
    ): ChangeReceipt =
        edit(library, actor, galaxyId, GalaxyOperation.SET_VISUAL, "VISUAL", expectedRevision, reason) {
            it.copy(colorKey = normalized(colorKey), formHint = normalized(formHint))
        }

    suspend fun updateDetails(
        library: String,
        actor: UniverseActor,
        galaxyId: String,
        name: String,
        description: String?,
        colorKey: String?,
        expectedRevision: Int? = null,
        reason: String? = null,
    ): ChangeReceipt =
        transact {
            val value = checked(library, actor, GalaxyOperation.RENAME, galaxyId, expectedRevision)
            direct(value)
            val row = value.row
            requireUniqueName(allRows(library).values, name, row.id)
            val next = row.copy(name = name.trim(), description = normalized(description), colorKey = normalized(colorKey))
            val plan = Mutation()
            plan.rows[row.id] = next
            if (next.name != row.name) {
                plan.aliases += alias(library, row.id, row.name, clock())
            }
            val kind = if (next.name != row.name) "RENAME" else if (next.description != row.description) "DESCRIBE" else "VISUAL"
            commit(library, kind, actor, reason, plan, row.id, value.resolution.resolvedFrom)
        }

    private suspend fun edit(
        library: String,
        actor: UniverseActor,
        id: String,
        operation: GalaxyOperation,
        kind: String,
        expected: Int?,
        reason: String?,
        allowed: Set<String> = setOf("ACTIVE"),
        transform: (MemoryGalaxyEntity) -> MemoryGalaxyEntity,
    ): ChangeReceipt =
        transact {
            val value = checked(library, actor, operation, id, expected, allowed)
            direct(value)
            val plan = Mutation()
            plan.rows[value.row.id] = transform(value.row)
            commit(library, kind, actor, reason, plan, value.row.id, value.resolution.resolvedFrom)
        }

    suspend fun lock(
        library: String,
        actor: UniverseActor,
        galaxyId: String,
        level: String,
        expectedRevision: Int? = null,
        note: String? = null,
    ): ChangeReceipt {
        require(level == "CONFIRM" || level == "FIXED")
        return edit(library, actor, galaxyId, GalaxyOperation.LOCK, "LOCK", expectedRevision, note) {
            it.copy(lockLevel = level, lockedByActorId = actor.id, lockedAt = clock())
        }
    }

    suspend fun unlock(
        library: String,
        actor: UniverseActor,
        galaxyId: String,
        expectedRevision: Int? = null,
        note: String? = null,
    ): ChangeReceipt =
        edit(library, actor, galaxyId, GalaxyOperation.UNLOCK, "UNLOCK", expectedRevision, note, setOf("ACTIVE", "ARCHIVED")) {
            it.copy(lockLevel = "OPEN", lockedByActorId = null, lockedAt = null)
        }

    suspend fun archive(
        library: String,
        actor: UniverseActor,
        galaxyId: String,
        expectedRevision: Int? = null,
        reason: String? = null,
    ): ChangeReceipt =
        transact {
            val value = checked(library, actor, GalaxyOperation.ARCHIVE, galaxyId, expectedRevision, visibleStatuses)
            val row = value.row
            if (value.decision == LockDecision.NeedsUserConfirmation) {
                return@transact propose(
                    library, actor,
                    PendingGalaxyOperation("ARCHIVE", listOf(row.id), reason = reason, expectedRevisions = mapOf(row.id to row.revision)),
                )
            }
            val now = clock()
            val plan = Mutation()
            plan.rows[row.id] = row.copy(status = "ARCHIVED", archivedAt = now, manualHoldUntil = now + HOLD_MS)
            planStatusMemberships(library, plan, now)
            commit(library, "ARCHIVE", actor, reason, plan, row.id, value.resolution.resolvedFrom)
        }

    /** Explicit user removal detaches every membership; other ACTIVE memberships survive
     * with their anchor normalized. The ordinary receipt retains exact edges for restoration. */
    internal suspend fun archiveAndDetach(
        library: String, galaxyId: String, expectedRevision: Int, reason: String,
    ): ChangeReceipt = transact {
        val actor = UniverseActor.User
        val value = checked(library, actor, GalaxyOperation.ARCHIVE, galaxyId, expectedRevision, visibleStatuses)
        direct(value)
        val row = value.row
        val now = clock()
        val plan = Mutation()
        plan.rows[row.id] = row.copy(status = "ARCHIVED", archivedAt = now, manualHoldUntil = now + HOLD_MS)
        val rows = allRows(library)
        for (member in galaxyDao.getMembershipsForGalaxy(row.id)) {
            val before = atomMembers(library, member.atomId, rows)
            val remaining = before.filterNot { it.galaxyId == row.id }
            plan.members(before, normalizeAnchor(remaining, rows + plan.rows, now))
        }
        commit(library, "ARCHIVE", actor, reason, plan, row.id, value.resolution.resolvedFrom)
    }

    suspend fun restore(
        library: String,
        actor: UniverseActor,
        galaxyId: String,
        expectedRevision: Int? = null,
        reason: String? = null,
    ): ChangeReceipt =
        transact {
            val value = checked(library, actor, GalaxyOperation.RESTORE, galaxyId, expectedRevision, setOf("ARCHIVED"))
            direct(value)
            val now = clock()
            val row = value.row
            val plan = Mutation()
            plan.rows[row.id] = row.copy(status = "ACTIVE", archivedAt = null, manualHoldUntil = now + HOLD_MS)
            requireUniqueName(allRows(library).values, row.name, row.id)
            planStatusMemberships(library, plan, now)
            commit(library, "RESTORE", actor, reason, plan, row.id, value.resolution.resolvedFrom)
        }

    suspend fun reviewKeep(
        library: String,
        actor: UniverseActor,
        galaxyId: String,
        expectedRevision: Int? = null,
        reason: String? = null,
    ): ChangeReceipt =
        transact {
            val value = checked(library, actor, GalaxyOperation.REVIEW_KEEP, galaxyId, expectedRevision, setOf("REVIEW"))
            direct(value)
            val row = value.row
            val now = clock()
            val plan = Mutation()
            plan.rows[row.id] =
                row.copy(
                    status = "ACTIVE",
                    lockLevel = "CONFIRM",
                    lockedByActorId = null,
                    lockedAt = null,
                    manualHoldUntil = now + HOLD_MS,
                )
            planStatusMemberships(library, plan, now, preferKept = row.id)
            commit(library, "REVIEW_KEEP", actor, reason, plan, row.id)
        }

    suspend fun restoreDefaultSeeds(
        library: String,
        actor: UniverseActor = UniverseActor.User,
    ): ChangeReceipt =
        transact {
            if (actor !== UniverseActor.User) throw ActorNotAllowed(actor.kind, GalaxyOperation.RESTORE)
            val rows = allRows(library).values
            val now = clock()
            val plan = Mutation()
            for (row in rows.filter { it.seedKey != null && it.status == "ARCHIVED" }) {
                requireUniqueName(rows + plan.rows.values, row.name, row.id)
                plan.rows[row.id] = row.copy(status = "ACTIVE", archivedAt = null, manualHoldUntil = now + HOLD_MS)
            }
            planStatusMemberships(library, plan, now)
            commit(library, "RESTORE", actor, "restore_default_seeds", plan, plan.rows.keys.firstOrNull())
        }

    private suspend fun planStatusMemberships(
        library: String,
        plan: Mutation,
        now: Long,
        preferKept: String? = null,
    ) {
        val rows = allRows(library)
        val nextRows = rows + plan.rows
        val affected = plan.rows.keys.flatMap { galaxyDao.getMembershipsForGalaxy(it) }.map { it.atomId }.distinct()
        for (atomId in affected) {
            val old = atomMembers(library, atomId, rows)
            val hasAnchor = old.any { it.role == "ANCHOR" && rows[it.galaxyId]?.status == "ACTIVE" }
            val preferred = preferKept?.takeUnless { hasAnchor }
            plan.members(old, normalizeAnchor(old, nextRows, now, preferred))
        }
    }

    suspend fun seedRole(library: String, seedKey: String): MemoryGalaxyEntity? =
        database.withTransaction {
            val seed = galaxyDao.findBySeedKey(library, seedKey) ?: return@withTransaction null
            val candidates = activeDescendants(library, seed.id, emptySet()).distinctBy { it.id }
            val sizes = candidates.associate { it.id to galaxyDao.getMembershipsForGalaxy(it.id).size }
            candidates.sortedWith(compareByDescending<MemoryGalaxyEntity> { sizes.getValue(it.id) }.thenBy { it.id }).firstOrNull()
        }

    private suspend fun activeDescendants(
        library: String,
        id: String,
        visited: Set<String>,
    ): List<MemoryGalaxyEntity> {
        if (id in visited) throw ResolutionCycle(visited.toList() + id)
        if (visited.size >= 32) throw ResolutionDepthExceeded(visited.toList() + id)
        return when (val value = resolver.resolve(library, id)) {
            is GalaxyResolution.Resolved -> listOf(value.galaxy).filter { it.status == "ACTIVE" }
            is GalaxyResolution.Split ->
                value.children.flatMap { activeDescendants(library, it.id, visited + value.path) }
        }
    }

    suspend fun assign(
        library: String,
        actor: UniverseActor,
        atomIds: Collection<String>,
        galaxyId: String,
        anchor: Boolean = false,
        expectedRevision: Int? = null,
        reason: String? = null,
        basis: JsonObject = buildJsonObject {},
        proposalId: String? = null,
    ): ChangeReceipt =
        transact {
            val value = checked(library, actor, GalaxyOperation.ASSIGN, galaxyId, expectedRevision)
            direct(value)
            if (actor is UniverseActor.Auto && anchor) throw ActorNotAllowed(actor.kind, GalaxyOperation.SET_ANCHOR)
            val row = value.row
            val rows = allRows(library)
            val removed = if (actor is UniverseActor.Auto) {
                manuallyRemoved(library, row.id, atomIds)
            } else emptySet()
            val now = clock()
            val plan = Mutation()
            for (atomId in atomIds.distinct()) {
                val old = atomMembers(library, atomId, rows)
                val existing = old.firstOrNull { it.galaxyId == row.id }
                if (actor is UniverseActor.Auto) {
                    if (existing != null || atomId in removed) continue
                }
                if (anchor) checkExplicitAnchor(actor, old, rows, row.id)
                val added =
                    if (existing == null) {
                        membership(actor, row.id, atomId, now)
                    } else {
                        existing.copy(addedByActorId = actor.id, origin = origin(actor), locked = true, updatedAt = now)
                    }
                val next = old.filterNot { it.galaxyId == row.id } + added
                plan.members(old, normalizeAnchor(next, rows, now, row.id.takeIf { anchor }))
            }
            commit(
                library = library,
                kind = "ASSIGN",
                actor = actor,
                reason = reason,
                plan = plan,
                primary = row.id,
                resolvedFrom = value.resolution.resolvedFrom,
                basis = basis,
                proposalId = proposalId,
            )
        }

    // For each atom only its newest effective manual transition matters. Never hold a
    // list of decoded snapshots while checking a whole batch of automatic assignments.
    private suspend fun manuallyRemoved(
        library: String,
        galaxyId: String,
        atomIds: Collection<String>,
    ): Set<String> {
        val pending = atomIds.toMutableSet()
        val removed = mutableSetOf<String>()
        fun members(snapshot: String): Set<String> =
            codec.decode(snapshot).memberships.asSequence()
                .filter { it.galaxyId == galaxyId && it.atomId in pending }
                .map { it.atomId }.toSet()

        var offset = 0
        while (pending.isNotEmpty()) {
            val ids = universeDao.manualMembershipChangeIds(library, limit = 128, offset = offset)
            for (id in ids) {
                val row = universeDao.change(id) ?: continue
                val (before, after) = runCatching {
                    members(row.beforeJson) to members(row.afterJson)
                }.getOrNull() ?: continue
                for (atom in before) if (atom !in after) {
                    removed += atom
                    pending -= atom
                }
                for (atom in after) if (atom !in before) pending -= atom
                if (pending.isEmpty()) break
            }
            if (ids.size < 128) break
            offset += ids.size
        }
        return removed
    }

    suspend fun unassign(
        library: String,
        actor: UniverseActor,
        atomIds: Collection<String>,
        galaxyId: String,
        expectedRevision: Int? = null,
        reason: String? = null,
    ): ChangeReceipt =
        transact {
            val value = checked(library, actor, GalaxyOperation.UNASSIGN, galaxyId, expectedRevision)
            direct(value)
            val row = value.row
            val rows = allRows(library)
            val now = clock()
            val plan = Mutation()
            for (atomId in atomIds.distinct()) {
                val old = atomMembers(library, atomId, rows)
                val next = old.filterNot { it.galaxyId == row.id }
                // A classified atom may only lose its last active home via the explicit
                // galaxy dissolution/removal workflow, not ordinary membership editing.
                require(old.none { rows[it.galaxyId]?.status == "ACTIVE" } ||
                    next.any { rows[it.galaxyId]?.status == "ACTIVE" }) {
                    "Choose another active galaxy before removing the last home"
                }
                plan.members(old, normalizeAnchor(next, rows, now))
            }
            commit(library, "UNASSIGN", actor, reason, plan, row.id, value.resolution.resolvedFrom)
        }

    /**
     * A classified atom cannot fall through to drift during an ordinary move.
     * Validate both endpoints and snapshot both in a single reversible change;
     * preserve every unrelated membership and the existing anchor preference.
     */
    internal suspend fun transferMemberships(
        library: String,
        actor: UniverseActor,
        atomIds: Collection<String>,
        sourceId: String,
        targetId: String,
        sourceRevision: Int,
        targetRevision: Int,
        reason: String,
    ): ChangeReceipt = transact {
        requireHuman(actor, GalaxyOperation.SET_MEMBERSHIPS)
        requireReason(actor, reason)
        require(atomIds.isNotEmpty())
        val source = checked(library, actor, GalaxyOperation.UNASSIGN, sourceId, sourceRevision)
        val target = checked(library, actor, GalaxyOperation.ASSIGN, targetId, targetRevision)
        direct(source)
        direct(target)
        val from = source.row
        val to = target.row
        require(from.id != to.id && from.id == sourceId && to.id == targetId) {
            "Transfer requires distinct current galaxy IDs"
        }
        check(from.lockLevel != "FIXED" && to.lockLevel != "FIXED")
        check(!hasPendingSyncConflict(library, from.id) && !hasPendingSyncConflict(library, to.id))
        val rows = allRows(library)
        val now = clock()
        val plan = Mutation()
        for (atomId in atomIds.distinct()) {
            val old = atomMembers(library, atomId, rows)
            val removed = old.singleOrNull { it.galaxyId == from.id }
                ?: error("Atom is no longer in its transfer source")
            val already = old.firstOrNull { it.galaxyId == to.id }
            val next = old.filterNot { it.galaxyId == from.id } +
                listOfNotNull(if (already == null) membership(actor, to.id, atomId, now) else null)
            // If another membership was the anchor, keep it. Otherwise move that
            // anchor together with its atom, rather than promoting an unrelated one.
            plan.members(old, normalizeAnchor(next, rows, now, to.id.takeIf { removed.role == "ANCHOR" }))
        }
        commit(library, "UNASSIGN", actor, reason, plan, from.id, basis = buildJsonObject {
            put("mode", "transfer")
            put("targetGalaxyId", to.id)
        })
    }

    suspend fun setMemberships(
        library: String,
        actor: UniverseActor,
        atomId: String,
        galaxyIds: Collection<String>,
        anchorId: String? = null,
        expectedRevisions: Map<String, Int> = emptyMap(),
        reason: String? = null,
    ): ChangeReceipt =
        transact {
            requireHuman(actor, GalaxyOperation.SET_MEMBERSHIPS)
            val rows = allRows(library)
            val old = atomMembers(library, atomId, rows)
            val requested = linkedSetOf<String>()
            val redirectedFrom = linkedSetOf<String>()
            for (id in galaxyIds) {
                val resolution = resolved(library, id)
                val row = resolution.galaxy
                checkStatus(row, setOf("ACTIVE"))
                if (old.none { it.galaxyId == row.id }) enforce(actor, GalaxyOperation.SET_MEMBERSHIPS, row)
                checkRevision(row, expectedRevisions[id] ?: expectedRevisions[row.id])
                resolution.resolvedFrom?.let { redirectedFrom += it }
                requested += row.id
            }
            val currentActive = old.filter { rows[it.galaxyId]?.status == "ACTIVE" }.map { it.galaxyId }.toSet()
            require(currentActive.isEmpty() || requested.isNotEmpty()) {
                "Choose another active galaxy before removing the last home"
            }
            val removed = currentActive - requested
            val added = requested - currentActive
            for (id in removed + added) {
                val row = rows.getValue(id)
                enforce(actor, GalaxyOperation.SET_MEMBERSHIPS, row)
                checkRevision(row, expectedRevisions[id])
            }
            val anchor =
                anchorId?.let {
                    val resolution = resolved(library, it)
                    resolution.resolvedFrom?.let { from -> redirectedFrom += from }
                    resolution.galaxy.id
                }
            if (anchor != null) {
                require(anchor in requested) { "anchor must be a selected ACTIVE membership" }
                enforce(actor, GalaxyOperation.SET_ANCHOR, rows.getValue(anchor))
                checkExplicitAnchor(actor, old, rows, anchor)
            }
            val now = clock()
            val next =
                old.filterNot { it.galaxyId in removed } +
                    added.map { membership(actor, it, atomId, now) }
            val plan = Mutation()
            plan.members(old, normalizeAnchor(next, rows, now, anchor))
            commit(
                library, if (removed.isNotEmpty()) "UNASSIGN" else "ASSIGN", actor, reason,
                plan,
                anchor ?: requested.firstOrNull() ?: removed.firstOrNull(),
                resolvedFrom = redirectedFrom.firstOrNull(),
                basis =
                    buildJsonObject {
                        put("mode", "replace")
                        if (redirectedFrom.isNotEmpty()) {
                            put("resolved_from_ids", json.encodeToString(redirectedFrom.toList()))
                        }
                    },
            )
        }

    suspend fun setAnchor(
        library: String,
        actor: UniverseActor,
        atomId: String,
        galaxyId: String,
        expectedRevision: Int? = null,
        reason: String? = null,
    ): ChangeReceipt =
        transact {
            val value = checked(library, actor, GalaxyOperation.SET_ANCHOR, galaxyId, expectedRevision)
            direct(value)
            val row = value.row
            val rows = allRows(library)
            val old = atomMembers(library, atomId, rows)
            require(old.any { it.galaxyId == row.id }) { "anchor must already be a membership" }
            checkExplicitAnchor(actor, old, rows, row.id)
            val plan = Mutation()
            plan.members(old, normalizeAnchor(old, rows, clock(), row.id))
            commit(library, "SET_ANCHOR", actor, reason, plan, row.id, value.resolution.resolvedFrom)
        }

    private suspend fun followAtomId(
        library: String,
        actor: UniverseActor,
        oldAtomId: String,
        newAtomId: String,
        galaxyIds: Collection<String>,
        reason: String?,
        expectedRevisions: Map<String, Int>,
        proposalId: String,
        proposalBasis: String,
    ): ChangeReceipt =
        transact {
            requireHuman(actor, GalaxyOperation.ACCEPT_PROPOSAL)
            val oldAtom = atomDao.getAtom(oldAtomId) ?: throw NotFound(oldAtomId)
            val newAtom = atomDao.getAtom(newAtomId) ?: throw NotFound(newAtomId)
            if (oldAtom.memoryId != library) throw CrossLibrary(oldAtomId, library, oldAtom.memoryId)
            if (newAtom.memoryId != library) throw CrossLibrary(newAtomId, library, newAtom.memoryId)
            require(oldAtomId != newAtomId) { "FOLLOW_ATOM_ID requires distinct atoms" }

            val rows = allRows(library)
            val targets =
                galaxyIds.distinct().map { id ->
                    val value = checked(
                        library = library,
                        actor = actor,
                        operation = GalaxyOperation.ASSIGN,
                        id = id,
                        expected = expectedRevisions[id],
                    )
                    direct(value)
                    value.row
                }
            val now = clock()
            val oldMembers = atomMembers(library, oldAtomId, rows)
            val newMembers = atomMembers(library, newAtomId, rows)
            val oldByGalaxy = oldMembers.associateBy { it.galaxyId }
            val targetIds = targets.mapTo(linkedSetOf()) { it.id }
            val copied =
                targetIds.mapNotNull { galaxyId ->
                    oldByGalaxy[galaxyId]?.copy(
                        atomId = newAtomId,
                        addedByActorId = actor.id,
                        createdAt = now,
                        origin = origin(actor),
                        locked = true,
                        role = "MEMBER",
                        updatedAt = now,
                    )
                }
            val merged =
                (newMembers.filterNot { it.galaxyId in targetIds } + copied)
                    .distinctBy { it.galaxyId }
            val preferred =
                oldMembers.firstOrNull { it.role == "ANCHOR" && it.galaxyId in targetIds }?.galaxyId
            val plan = Mutation()
            plan.members(newMembers, normalizeAnchor(merged, rows, now, preferred))
            commit(
                library = library,
                kind = "FOLLOW_ATOM_ID",
                actor = actor,
                reason = reason,
                plan = plan,
                primary = preferred ?: targetIds.firstOrNull(),
                basis =
                    buildJsonObject {
                        put("proposal_id", proposalId)
                        put("old_atom_id", oldAtomId)
                        put("new_atom_id", newAtomId)
                        put("analysis_basis", proposalBasis)
                    },
                proposalId = proposalId,
            )
        }

    suspend fun merge(
        library: String,
        actor: UniverseActor,
        sourceIds: Collection<String>,
        targetId: String,
        reason: String? = null,
        expectedRevisions: Map<String, Int> = emptyMap(),
    ): ChangeReceipt =
        transact {
            requireHuman(actor, GalaxyOperation.MERGE)
            requireReason(actor, reason)
            require(sourceIds.isNotEmpty())
            val target = checked(library, actor, GalaxyOperation.MERGE, targetId, expectedRevisions[targetId])
            checkRevision(target.row, expectedRevisions[target.row.id])
            val sources =
                sourceIds.map { id ->
                    checked(library, actor, GalaxyOperation.MERGE, id, expectedRevisions[id], visibleStatuses).also {
                        checkRevision(it.row, expectedRevisions[it.row.id])
                    }
                }.distinctBy { it.row.id }
            require(sources.none { it.row.id == target.row.id }) { "cannot merge a galaxy into itself" }
            val sourceRows = sources.map { it.row }
            val sourceSet = sourceRows.map { it.id }.toSet()
            if ((sources + target).any { it.decision == LockDecision.NeedsUserConfirmation }) {
                return@transact propose(
                    library, actor,
                    PendingGalaxyOperation(
                        kind = "MERGE",
                        sourceIds = sourceSet.sorted(),
                        targetId = target.row.id,
                        reason = reason,
                        expectedRevisions = (sourceRows + target.row).associate { it.id to it.revision }.toSortedMap(),
                    ),
                )
            }
            val rows = allRows(library)
            val now = clock()
            val plan = Mutation()
            val targetRow = target.row.copy(manualHoldUntil = now + HOLD_MS)
            plan.rows[targetRow.id] = targetRow
            for (source in sourceRows) {
                plan.rows[source.id] =
                    source.copy(status = "MERGED", redirectToId = targetRow.id, archivedAt = null, manualHoldUntil = now + HOLD_MS)
                plan.aliases += alias(library, targetRow.id, source.name, now)
                plan.aliases += universeDao.aliasesForGalaxy(source.id).map {
                    it.copy(galaxyId = targetRow.id, kind = "FORMER_NAME", createdAt = now)
                }
                plan.lineage += Triple(source.id, targetRow.id, "MERGE")
            }
            val affected = sourceSet.flatMap { galaxyDao.getMembershipsForGalaxy(it) }.map { it.atomId }.distinct()
            for (atomId in affected) {
                val old = atomMembers(library, atomId, rows)
                val moved = old.filter { it.galaxyId in sourceSet }
                val from = moved.filter { it.role == "ANCHOR" }.minWithOrNull(memberOrder) ?: moved.minWithOrNull(memberOrder)!!
                val existing = old.firstOrNull { it.galaxyId == targetRow.id }
                val next =
                    old.filterNot { it.galaxyId in sourceSet || it.galaxyId == targetRow.id } +
                        (existing ?: from.copy(galaxyId = targetRow.id, updatedAt = now))
                val preferred = targetRow.id.takeIf { moved.any { member -> member.role == "ANCHOR" } }
                plan.members(old, normalizeAnchor(next, rows + plan.rows, now, preferred))
            }
            commit(library, "MERGE", actor, reason, plan, targetRow.id, target.resolution.resolvedFrom)
        }

    suspend fun split(
        library: String,
        actor: UniverseActor,
        galaxyId: String,
        groups: List<GalaxySplitGroup>,
        retireSource: Boolean,
        reason: String? = null,
        expectedRevision: Int? = null,
    ): ChangeReceipt =
        transact {
            requireHuman(actor, GalaxyOperation.SPLIT)
            requireReason(actor, reason)
            val source = checked(library, actor, GalaxyOperation.SPLIT, galaxyId, expectedRevision)
            val row = source.row
            require(groups.isNotEmpty() && groups.all { it.atomIds.isNotEmpty() }) { "split groups must contain atoms" }
            require(groups.size >= (if (retireSource) 2 else 1))
            val sourceMembers = galaxyDao.getMembershipsForGalaxy(row.id)
            val sourceAtoms = sourceMembers.map { it.atomId }.toSet()
            val selected = groups.flatMap { it.atomIds }.toSet()
            require(sourceAtoms.containsAll(selected)) { "split atoms must belong to source" }
            require(if (retireSource) selected == sourceAtoms else selected.size < sourceAtoms.size) {
                "full split must cover all members; spin-off must leave members in source"
            }
            val rows = allRows(library)
            val now = clock()
            val children = linkedMapOf<String, Pair<MemoryGalaxyEntity, GalaxySplitGroup>>()
            for (group in groups) {
                val id = group.id ?: idFactory()
                require(id !in children && id != row.id)
                val existing = galaxyDao.getGalaxy(id)
                val child =
                    if (existing == null) {
                        requireUniqueName(rows.values + children.values.map { it.first }, group.name)
                        newGalaxy(
                            library,
                            actor,
                            id,
                            group.name,
                            group.description,
                            group.colorKey,
                            group.formHint,
                            now,
                        )
                    } else {
                        if (existing.memoryId != library) throw CrossLibrary(existing.id, library, existing.memoryId)
                        checkStatus(existing, setOf("ACTIVE"))
                        direct(Checked(GalaxyResolution.Resolved(existing, listOf(existing.id)), enforce(actor, GalaxyOperation.SPLIT, existing)))
                        existing
                    }
                children[id] = child to group
            }
            if (source.decision == LockDecision.NeedsUserConfirmation) {
                return@transact propose(
                    library, actor,
                    PendingGalaxyOperation(
                        kind = "SPLIT",
                        sourceIds = listOf(row.id),
                        groups = groups,
                        retireSource = retireSource,
                        reason = reason,
                        expectedRevisions = mapOf(row.id to row.revision),
                    ),
                )
            }
            val kind = if (retireSource) "SPLIT" else "SPIN_OFF"
            val plan = Mutation()
            plan.rows[row.id] = row.copy(status = if (retireSource) "SPLIT" else "ACTIVE", manualHoldUntil = now + HOLD_MS)
            for ((id, child) in children) {
                plan.rows[id] = child.first
                plan.lineage += Triple(row.id, id, kind)
            }
            val ordered = children.entries.sortedWith(compareByDescending<Map.Entry<String, Pair<MemoryGalaxyEntity, GalaxySplitGroup>>> {
                it.value.second.atomIds.size
            }.thenBy { it.key })
            for (atomId in selected) {
                val old = atomMembers(library, atomId, rows)
                val original = old.first { it.galaxyId == row.id }
                val destinations = ordered.filter { atomId in it.value.second.atomIds }.map { it.key }
                val next =
                    old.filterNot { it.galaxyId == row.id } +
                        destinations.map { id -> original.copy(galaxyId = id, role = "MEMBER", updatedAt = now) }
                val preferred = destinations.first().takeIf { original.role == "ANCHOR" }
                plan.members(old, normalizeAnchor(next, rows + plan.rows, now, preferred))
            }
            commit(library, kind, actor, reason, plan, row.id, source.resolution.resolvedFrom)
        }

    private suspend fun propose(
        library: String,
        actor: UniverseActor,
        operation: PendingGalaxyOperation,
    ): ChangeReceipt {
        check(actor is UniverseActor.Aire)
        val payload = json.encodeToString(operation)
        val fingerprint = UUID.nameUUIDFromBytes((actor.id + ":" + payload).toByteArray(Charsets.UTF_8)).toString()
        val existing = universeDao.proposalByFingerprint(library, operation.kind, fingerprint)
        if (existing?.status == "PENDING") {
            return ChangeReceipt("", proposalId = existing.id, undoable = false)
        }
        val id = idFactory()
        val now = clock()
        val basis =
            buildJsonObject {
                put("requestedBy", "aire")
                put("actorId", actor.id)
                put("reason", operation.reason)
                put("revisions", json.encodeToString(operation.expectedRevisions))
            }
        universeDao.upsertProposal(
            MemoryGalaxyProposalEntity(
                id = id,
                memoryId = library,
                kind = operation.kind,
                status = "PENDING",
                fingerprint = if (existing == null) fingerprint else fingerprint + ":" + id,
                payloadJson = payload,
                basisJson = basis.toString(),
                score = 1.0,
                runsObserved = 1,
                firstSeenAt = now,
                lastSeenAt = now,
                createdAt = now,
                updatedAt = now,
            )
        )
        auditDao.upsertAuditEvent(
            ActorAuditEventEntity(
                id = "memory-galaxy-proposal:" + id,
                actorId = actor.id,
                action = "MEMORY_GALAXY_PROPOSE_" + operation.kind,
                capability = "MEMORY_WRITE",
                executionSource = actor.executionSource,
                sourceRef = library,
                targetRef = operation.targetId ?: operation.sourceIds.firstOrNull(),
                result = "NEEDS_USER",
                detail = id,
                occurredAt = now,
            )
        )
        return ChangeReceipt("", proposalId = id, undoable = false)
    }

    private suspend fun birthNaming(
        library: String,
        proposalId: String,
        operation: PendingGalaxyOperation,
    ): Pair<String, String?>? {
        if (operation.kind != "BIRTH") return null
        val atoms =
            operation.atomIds.distinct().map { id ->
                val row = atomDao.getAtom(id) ?: throw NotFound(id)
                if (row.memoryId != library) throw CrossLibrary(id, library, row.memoryId)
                require(row.state != "TOMBSTONED") { "BIRTH proposal contains tombstoned atom" }
                GalaxyNamingFact(
                    id = row.id,
                    statement = row.statement,
                    tags = decodeStringList(row.tagsJson),
                    topic = row.topic,
                    people = decodeStringList(row.peopleJson),
                )
            }
        val suggestion =
            galaxyNamer?.name(library, proposalId, atoms, clock())
                ?: GalaxyNamer.fallback(atoms, clock())
        val rows = allRows(library).values
        return uniqueBirthName(rows, suggestion.name) to suggestion.description
    }

    private fun uniqueBirthName(
        rows: Collection<MemoryGalaxyEntity>,
        preferred: String,
    ): String {
        val base = preferred.trim().takeIf(String::isNotEmpty) ?: "未命名星系"
        val occupied = rows.filter { it.status in visibleStatuses }.mapTo(hashSetOf()) { aliasKey(it.name) }
        if (aliasKey(base) !in occupied) return base
        var suffix = 2
        while (suffix < 10_000) {
            val candidate = "$base · $suffix"
            if (aliasKey(candidate) !in occupied) return candidate
            suffix += 1
        }
        error("unable to allocate unique galaxy name")
    }

    private fun decodeStringList(value: String?): List<String> =
        value?.let { raw ->
            runCatching { json.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())
        }.orEmpty()

    suspend fun acceptProposal(
        library: String,
        actor: UniverseActor,
        proposalId: String,
    ): ChangeReceipt {
        requireHuman(actor, GalaxyOperation.ACCEPT_PROPOSAL)
        val preflight = universeDao.proposal(proposalId) ?: throw NotFound(proposalId)
        if (preflight.memoryId != library) throw CrossLibrary(proposalId, library, preflight.memoryId)
        require(preflight.status == "PENDING") { "proposal is already decided" }
        val preflightOperation = json.decodeFromString<PendingGalaxyOperation>(preflight.payloadJson)
        require(preflightOperation.kind == preflight.kind) { "proposal payload kind mismatch" }
        val preparedBirthName = birthNaming(library, proposalId, preflightOperation)

        var stale: StaleRevision? = null
        var accepted: ChangeReceipt? = null
        database.withTransaction {
            val proposal = universeDao.proposal(proposalId) ?: throw NotFound(proposalId)
            if (proposal.memoryId != library) throw CrossLibrary(proposalId, library, proposal.memoryId)
            require(proposal.status == "PENDING") { "proposal is already decided" }
            val operation = json.decodeFromString<PendingGalaxyOperation>(proposal.payloadJson)
            require(operation.kind == proposal.kind) { "proposal payload kind mismatch" }
            if (actor is UniverseActor.Aire) {
                val affected =
                    (operation.sourceIds + listOfNotNull(operation.targetId) + operation.expectedRevisions.keys)
                        .distinct()
                        .mapNotNull { galaxyDao.getGalaxy(it) }
                if (affected.any { it.lockLevel != "OPEN" || it.status == "REVIEW" }) {
                    throw NeedsUserConfirmation(proposal.id)
                }
            }
            for ((id, expected) in operation.expectedRevisions) {
                val current = galaxyDao.getGalaxy(id) ?: throw NotFound(id)
                if (current.memoryId != library) throw CrossLibrary(id, library, current.memoryId)
                if (current.revision != expected) {
                    universeDao.updateProposalStatus(
                        id = proposal.id,
                        status = "STALE",
                        decidedAt = clock(),
                        actorId = actor.id,
                        note = "revision changed",
                        appliedChangeId = null,
                        updatedAt = clock(),
                    )
                    recordProposalDecision(
                        library = library,
                        actor = actor,
                        proposal = proposal,
                        kind = "ACCEPT_PROPOSAL",
                        result = "STALE",
                        appliedChangeId = null,
                    )
                    stale = StaleRevision(id, expected, current.revision)
                    return@withTransaction
                }
            }
            val receipt =
                when (operation.kind) {
                    "BIRTH" -> {
                        val (name, description) =
                            preparedBirthName ?: error("BIRTH naming was not prepared")
                        val atomIds = operation.atomIds.distinct()
                        require(atomIds.isNotEmpty()) { "BIRTH requires atoms" }
                        create(
                            library = library,
                            actor = actor,
                            name = name,
                            description = description,
                            atomIds = atomIds,
                            reason = operation.reason,
                            id = deterministicBirthId(library, atomIds),
                            basis =
                                buildJsonObject {
                                    put("proposal_id", proposal.id)
                                    put("analysis_basis", proposal.basisJson)
                                },
                            proposalId = proposal.id,
                        )
                    }
                    "CAPTURE" ->
                        assign(
                            library = library,
                            actor = actor,
                            atomIds = operation.atomIds,
                            galaxyId = requireNotNull(operation.targetId),
                            anchor = true,
                            expectedRevision = operation.expectedRevisions[operation.targetId],
                            reason = operation.reason,
                            basis =
                                buildJsonObject {
                                    put("proposal_id", proposal.id)
                                    put("analysis_basis", proposal.basisJson)
                                },
                            proposalId = proposal.id,
                        )
                    "FOLLOW_ATOM_ID" ->
                        followAtomId(
                            library = library,
                            actor = actor,
                            oldAtomId = requireNotNull(operation.oldAtomId),
                            newAtomId = requireNotNull(operation.newAtomId),
                            galaxyIds = operation.sourceIds,
                            reason = operation.reason,
                            expectedRevisions = operation.expectedRevisions,
                            proposalId = proposal.id,
                            proposalBasis = proposal.basisJson,
                        )
                    "MERGE" ->
                        merge(
                            library = library,
                            actor = actor,
                            sourceIds = operation.sourceIds,
                            targetId = requireNotNull(operation.targetId),
                            reason = operation.reason,
                            expectedRevisions = operation.expectedRevisions,
                        )
                    "SPLIT" ->
                        split(
                            library = library,
                            actor = actor,
                            galaxyId = operation.sourceIds.single(),
                            groups = operation.groups,
                            retireSource = operation.retireSource,
                            reason = operation.reason,
                            expectedRevision = operation.expectedRevisions[operation.sourceIds.single()],
                        )
                    "ARCHIVE" ->
                        archive(
                            library = library,
                            actor = actor,
                            galaxyId = operation.sourceIds.single(),
                            expectedRevision = operation.expectedRevisions[operation.sourceIds.single()],
                            reason = operation.reason,
                        )
                    "UNDO" ->
                        undo(
                            library = library,
                            actor = actor,
                            changeId = requireNotNull(operation.undoChangeId),
                            cascade = false,
                        )
                    else -> error("proposal kind is not implemented: " + operation.kind)
                }
            universeDao.updateProposalStatus(
                id = proposal.id,
                status = "ACCEPTED",
                decidedAt = clock(),
                actorId = actor.id,
                note = operation.reason,
                appliedChangeId = receipt.changeId,
                updatedAt = clock(),
            )
            recordProposalDecision(
                library = library,
                actor = actor,
                proposal = proposal,
                kind = "ACCEPT_PROPOSAL",
                result = "SUCCEEDED",
                appliedChangeId = receipt.changeId,
                extraGalaxyId = receipt.galaxyId,
            )
            accepted = receipt.copy(proposalId = proposal.id)
        }
        stale?.let { throw it }
        return requireNotNull(accepted)
    }

    suspend fun rejectProposal(
        library: String,
        actor: UniverseActor,
        proposalId: String,
        note: String? = null,
    ): ChangeReceipt =
        database.withTransaction {
            requireHuman(actor, GalaxyOperation.REJECT_PROPOSAL)
            if (actor is UniverseActor.Aire) require(!note.isNullOrBlank()) { "Aire must provide a rejection note" }
            val proposal = universeDao.proposal(proposalId) ?: throw NotFound(proposalId)
            if (proposal.memoryId != library) throw CrossLibrary(proposalId, library, proposal.memoryId)
            require(proposal.status == "PENDING") { "proposal is already decided" }
            universeDao.updateProposalStatus(
                id = proposal.id,
                status = "REJECTED",
                decidedAt = clock(),
                actorId = actor.id,
                note = note,
                appliedChangeId = null,
                updatedAt = clock(),
            )
            recordProposalDecision(
                library = library,
                actor = actor,
                proposal = proposal,
                kind = "REJECT_PROPOSAL",
                result = "SUCCEEDED",
                appliedChangeId = null,
                decisionNote = note,
            )
        }

    private suspend fun recordProposalDecision(
        library: String,
        actor: UniverseActor,
        proposal: MemoryGalaxyProposalEntity,
        kind: String,
        result: String,
        appliedChangeId: String?,
        decisionNote: String? = null,
        extraGalaxyId: String? = null,
    ): ChangeReceipt {
        val operation = json.decodeFromString<PendingGalaxyOperation>(proposal.payloadJson)
        val ids =
            (operation.sourceIds + listOfNotNull(operation.targetId, extraGalaxyId))
                .distinct()
                .sorted()
        val snapshot = captureSnapshot(library, ids)
        val changeId = idFactory()
        val now = clock()
        universeDao.insertChange(
            MemoryGalaxyChangeEntity(
                id = changeId,
                memoryId = library,
                kind = kind,
                actorKind = actor.kind.name,
                actorId = actor.id,
                reason = decisionNote ?: proposal.decisionNote,
                basisJson =
                    buildJsonObject {
                        put("proposal_id", proposal.id)
                        appliedChangeId?.let { put("applied_change_id", it) }
                        put("result", result)
                    }.toString(),
                beforeJson = codec.encode(snapshot),
                afterJson = codec.encode(snapshot),
                galaxyIdsJson = json.encodeToString(ids),
                affectedAtomCount = 0,
                proposalId = proposal.id,
                createdAt = now,
            )
        )
        auditDao.upsertAuditEvent(
            ActorAuditEventEntity(
                id = "memory-galaxy:" + changeId,
                actorId = actor.id,
                action = "MEMORY_GALAXY_" + kind,
                capability = "MEMORY_WRITE",
                executionSource = actor.executionSource,
                sourceRef = library,
                targetRef = ids.firstOrNull(),
                result = result,
                detail = proposal.id,
                occurredAt = now,
            )
        )
        return ChangeReceipt(
            changeId = changeId,
            galaxyId = ids.firstOrNull(),
            proposalId = proposal.id,
            summary = kind,
            undoable = false,
        )
    }

    internal suspend fun previewUndo(
        library: String,
        actor: UniverseActor,
        changeId: String,
    ): UndoPreviewResult =
        database.withTransaction {
            val change = universeDao.change(changeId) ?: throw NotFound(changeId)
            if (change.memoryId != library) throw CrossLibrary(changeId, library, change.memoryId)

            val before = runCatching { codec.decode(change.beforeJson) }.getOrNull()
            val after = runCatching { codec.decode(change.afterJson) }.getOrNull()
            val impact =
                if (before == null || after == null) {
                    UndoImpact(emptyList(), change.affectedAtomCount)
                } else {
                    UndoImpact(
                        galaxyNames =
                            (before.galaxies + after.galaxies)
                                .map { it.name }
                                .filter(String::isNotBlank)
                                .distinct(),
                        affectedAtomCount = changedAtoms(before, after).size,
                    )
                }

            if (change.undoneByChangeId != null) {
                return@withTransaction UndoPreviewResult.Unavailable(
                    changeId = change.id,
                    impact = impact,
                    reason = "这次变化已经撤销。",
                )
            }
            if (change.kind in setOf("MIGRATION", "UNDO", "FOLLOW_ATOM_ID", "ACCEPT_PROPOSAL", "REJECT_PROPOSAL")) {
                return@withTransaction UndoPreviewResult.Unavailable(
                    changeId = change.id,
                    impact = impact,
                    reason = "这类记录需要手动恢复，不能单独撤销。",
                )
            }
            if (before == null || after == null) {
                return@withTransaction UndoPreviewResult.Unavailable(
                    changeId = change.id,
                    impact = impact,
                    reason = "这次变化缺少可安全还原的前后快照。",
                )
            }
            if (actor !== UniverseActor.User && actor !is UniverseActor.Aire) {
                return@withTransaction UndoPreviewResult.Unavailable(
                    changeId = change.id,
                    impact = impact,
                    reason = "当前执行者不能撤销这次变化。",
                )
            }
            if (
                actor is UniverseActor.Aire &&
                    change.actorKind != "AUTO" &&
                    (change.actorKind != "AIRE" || change.actorId != actor.id)
            ) {
                return@withTransaction UndoPreviewResult.Unavailable(
                    changeId = change.id,
                    impact = impact,
                    reason =
                        if (change.actorKind == "USER") {
                            "需要隐确认后才能撤销这次变化。"
                        } else {
                            "Aire 只能撤销自己的变化或后台整理产生的变化。"
                        },
                )
            }

            val ids =
                runCatching { json.decodeFromString<List<String>>(change.galaxyIdsJson) }
                    .getOrDefault(emptyList())
            val affectedAtoms = changedAtoms(before, after)
            val missingOrTombstoned =
                affectedAtoms.firstOrNull { atomId ->
                    val atom = atomDao.getAtom(atomId)
                    atom == null || atom.state == "TOMBSTONED"
                }
            if (missingOrTombstoned != null) {
                return@withTransaction UndoPreviewResult.Unavailable(
                    changeId = change.id,
                    impact = impact,
                    reason = "涉及已删除的记忆，当前无法安全直接还原。",
                )
            }
            if (codec.semanticallyEquals(before, after)) {
                return@withTransaction UndoPreviewResult.Unavailable(
                    changeId = change.id,
                    impact = impact,
                    reason = "这次记录没有需要恢复的结构变化。",
                )
            }

            val current = captureSnapshot(library, ids)
            if (codec.semanticallyEquals(after, current)) {
                return@withTransaction UndoPreviewResult.Direct(change.id, impact)
            }

            val later = laterChanges(library, change, ids.toSet(), affectedAtoms)
            if (later.isNotEmpty() && actor === UniverseActor.User) {
                return@withTransaction UndoPreviewResult.CascadeRequired(
                    changeId = change.id,
                    impact = impact,
                    laterChangeIds = later,
                )
            }

            UndoPreviewResult.Unavailable(
                changeId = change.id,
                impact = impact,
                reason = "当前结构已经发生后续变化，无法安全直接撤销。",
            )
        }

    suspend fun undo(
        library: String,
        actor: UniverseActor,
        changeId: String,
        cascade: Boolean = false,
    ): ChangeReceipt {
        if (!cascade) {
            return transact { undoOne(library, actor, changeId, allowProposal = true) }
        }
        if (actor !== UniverseActor.User) {
            throw ActorNotAllowed(actor.kind, GalaxyOperation.UNDO)
        }
        return database.withTransaction {
            val root = universeDao.change(changeId) ?: throw NotFound(changeId)
            if (root.memoryId != library) throw CrossLibrary(changeId, library, root.memoryId)
            root.undoneByChangeId?.let { return@withTransaction ChangeReceipt(it, undoable = false) }
            val before = codec.decode(root.beforeJson)
            val after = codec.decode(root.afterJson)
            val ids = json.decodeFromString<List<String>>(root.galaxyIdsJson).toSet()
            val atoms = changedAtoms(before, after)
            val later = laterChanges(library, root, ids, atoms)
            var receipt: ChangeReceipt? = null
            for (id in later + changeId) {
                receipt = undoOne(
                    library,
                    actor,
                    id,
                    allowProposal = false,
                    allowRevisionDrift = true,
                )
            }
            requireNotNull(receipt)
        }
    }

    private suspend fun undoOne(
        library: String,
        actor: UniverseActor,
        changeId: String,
        allowProposal: Boolean,
        allowRevisionDrift: Boolean = false,
    ): ChangeReceipt {
        requireHuman(actor, GalaxyOperation.UNDO)
        val change = universeDao.change(changeId) ?: throw NotFound(changeId)
        if (change.memoryId != library) throw CrossLibrary(changeId, library, change.memoryId)
        change.undoneByChangeId?.let { return ChangeReceipt(it, undoable = false) }
        require(change.kind !in setOf("MIGRATION", "UNDO", "FOLLOW_ATOM_ID", "ACCEPT_PROPOSAL", "REJECT_PROPOSAL")) {
            "change cannot be undone independently"
        }
        if (actor is UniverseActor.Aire && change.actorKind != "AUTO" &&
            (change.actorKind != "AIRE" || change.actorId != actor.id)
        ) {
            if (change.actorKind != "USER" || !allowProposal) {
                throw ActorNotAllowed(actor.kind, GalaxyOperation.UNDO)
            }
            return propose(
                library,
                actor,
                PendingGalaxyOperation("UNDO", emptyList(), undoChangeId = changeId),
            )
        }
        val before = codec.decode(change.beforeJson)
        val after = codec.decode(change.afterJson)
        if (codec.semanticallyEquals(before, after)) return ChangeReceipt(changeId, undoable = false)
        val ids = json.decodeFromString<List<String>>(change.galaxyIdsJson)
        val current = captureSnapshot(library, ids)
        val matchesAfter =
            codec.semanticallyEquals(after, current) ||
                (
                    allowRevisionDrift &&
                        codec.semanticallyEqualsIgnoringRevision(after, current)
                )
        if (!matchesAfter) {
            throw UndoConflict(laterChanges(library, change, ids.toSet(), changedAtoms(before, after)))
        }
        val plan = restorationPlan(before, current, clock())
        val affectedAtoms = changedAtoms(before, after)
        val rows = allRows(library)
        for (atomId in affectedAtoms) {
            val existing = atomMembers(library, atomId, rows)
            val next =
                existing.filterNot { (it.galaxyId to it.atomId) in plan.memberships } +
                    plan.memberships.values.filterNotNull().filter { it.atomId == atomId }
            if (next.count { it.role == "ANCHOR" } > 1 ||
                next.any {
                    it.role == "ANCHOR" &&
                        (plan.rows[it.galaxyId] ?: rows[it.galaxyId])?.status != "ACTIVE"
                }
            ) {
                throw UndoConflict(laterChanges(library, change, ids.toSet(), affectedAtoms))
            }
        }
        val receipt =
            commit(
                library = library,
                kind = "UNDO",
                actor = actor,
                reason = "undo:" + changeId,
                plan = plan,
                primary = ids.firstOrNull(),
                undoOfChangeId = changeId,
                undoable = false,
            )
        check(universeDao.markChangeUndone(changeId, receipt.changeId) == 1)
        return receipt
    }

    private suspend fun syncFileFor(row: MemoryGalaxyEntity): GalaxySyncFileV2 =
        syncV2Codec.galaxyFile(
            galaxy = row,
            memberships = galaxyDao.getMembershipsForGalaxy(row.id),
            aliases = universeDao.aliasesForGalaxy(row.id),
        )

    private suspend fun hasPendingSyncConflict(
        library: String,
        galaxyId: String,
    ): Boolean =
        universeDao.proposalsByStatus(library, "PENDING")
            .asSequence()
            .filter { it.kind == "SYNC_CONFLICT" }
            .mapNotNull {
                runCatching { json.decodeFromString<GalaxySyncConflictPayload>(it.payloadJson) }
                    .getOrNull()
            }
            .any { it.local.galaxy.id == galaxyId || it.remote.galaxy.id == galaxyId }

    internal suspend fun recordSyncConflict(
        library: String,
        local: GalaxySyncFileV2?,
        remote: GalaxySyncFileV2,
        source: GalaxySyncSource,
        localHash: String?,
        remoteHash: String,
    ): String =
        database.withTransaction {
            require(library.isNotBlank() && remoteHash.isNotBlank())
            require(remote.galaxy.memoryId == library)
            val localFile =
                local
                    ?: galaxyDao.getGalaxy(remote.galaxy.id)?.takeIf { it.memoryId == library }?.let { syncFileFor(it) }
                    ?: remote.galaxy.seedKey
                        ?.let { galaxyDao.findBySeedKey(library, it) }
                        ?.takeIf { it.id != remote.galaxy.id }
                        ?.let { syncFileFor(it) }
                    ?: galaxyDao.getGalaxies(library)
                        .firstOrNull {
                            it.id != remote.galaxy.id &&
                                it.status in visibleStatuses &&
                                aliasKey(it.name) == aliasKey(remote.galaxy.name)
                        }
                        ?.let { syncFileFor(it) }
                    ?: error("sync conflict has no local organization fact")
            require(localFile.galaxy.memoryId == library)
            val canonicalLocal = syncV2Codec.encodeGalaxy(localFile)
            val canonicalRemote = syncV2Codec.encodeGalaxy(remote)
            val effectiveLocalHash =
                localHash
                    ?: java.security.MessageDigest.getInstance("SHA-256")
                        .digest(canonicalLocal.toByteArray(Charsets.UTF_8))
                        .joinToString("") { "%02x".format(it) }
            val fingerprint =
                UUID.nameUUIDFromBytes(
                    (
                        "sync-conflict:" +
                            library +
                            ":" +
                            remote.galaxy.id +
                            ":" +
                            listOf(effectiveLocalHash, remoteHash).sorted().joinToString(":")
                    ).toByteArray(Charsets.UTF_8)
                ).toString()
            val existing = universeDao.proposalByFingerprint(library, "SYNC_CONFLICT", fingerprint)
            if (existing != null) return@withTransaction existing.id

            val id = idFactory()
            val now = clock()
            val payload = json.encodeToString(GalaxySyncConflictPayload(localFile, remote))
            val basis =
                buildJsonObject {
                    put("binding", source.bindingId)
                    put("branch", source.branch)
                    put("path", source.path)
                    put("localHash", effectiveLocalHash)
                    put("remoteHash", remoteHash)
                    put("syncedFrom", "github")
                }
            universeDao.upsertProposal(
                MemoryGalaxyProposalEntity(
                    id = id,
                    memoryId = library,
                    kind = "SYNC_CONFLICT",
                    status = "PENDING",
                    fingerprint = fingerprint,
                    payloadJson = payload,
                    basisJson = basis.toString(),
                    score = 1.0,
                    runsObserved = 1,
                    firstSeenAt = now,
                    lastSeenAt = now,
                    createdAt = now,
                    updatedAt = now,
                )
            )
            auditDao.upsertAuditEvent(
                ActorAuditEventEntity(
                    id = "memory-galaxy-sync-conflict:" + id,
                    actorId = "github-sync-v2",
                    action = "MEMORY_GALAXY_SYNC_CONFLICT",
                    capability = "MEMORY_WRITE",
                    executionSource = "MEMORY_SYNC",
                    sourceRef = library,
                    targetRef = remote.galaxy.id,
                    result = "NEEDS_USER",
                    detail = source.path,
                    occurredAt = now,
                )
            )
            id
        }

    internal suspend fun resolvedSyncConflictChoice(
        library: String,
        galaxyId: String,
        remoteHash: String,
    ): GalaxySyncConflictChoice? =
        database.withTransaction {
            var offset = 0
            var resolved: GalaxySyncConflictChoice? = null
            while (resolved == null) {
                val batch = universeDao.syncResolutionBases(library, limit = 32, offset = offset)
                for (raw in batch) {
                    val basis = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: continue
                    if (basis["sync_remote_hash"]?.jsonPrimitive?.contentOrNull != remoteHash) continue
                    if (basis["sync_conflict_galaxy_id"]?.jsonPrimitive?.contentOrNull != galaxyId) continue
                    val choice = basis["sync_choice"]?.jsonPrimitive?.contentOrNull ?: continue
                    resolved = runCatching { GalaxySyncConflictChoice.valueOf(choice) }.getOrNull()
                    if (resolved != null) break
                }
                offset += batch.size
                if (batch.size < 32) break
            }
            resolved
        }

    suspend fun resolveSyncConflict(
        proposalId: String,
        choice: GalaxySyncConflictChoice,
    ): ChangeReceipt {
        var result: ChangeReceipt? = null
        database.withTransaction {
            val proposal = universeDao.proposal(proposalId) ?: throw NotFound(proposalId)
            require(proposal.kind == "SYNC_CONFLICT") { "proposal is not a sync conflict" }
            require(proposal.status == "PENDING") { "proposal is already decided" }
            val payload = json.decodeFromString<GalaxySyncConflictPayload>(proposal.payloadJson)
            val basis = json.parseToJsonElement(proposal.basisJson).jsonObject
            val library = proposal.memoryId
            val localId = payload.local.galaxy.id
            val remoteId = payload.remote.galaxy.id
            val current = galaxyDao.getGalaxy(localId) ?: throw NotFound(localId)
            if (current.memoryId != library) throw CrossLibrary(current.id, library, current.memoryId)
            if (current.revision != payload.local.galaxy.revision) {
                universeDao.updateProposalStatus(
                    id = proposal.id,
                    status = "STALE",
                    decidedAt = clock(),
                    actorId = UniverseActor.User.id,
                    note = "local revision changed",
                    appliedChangeId = null,
                    updatedAt = clock(),
                )
                throw StaleRevision(current.id, payload.local.galaxy.revision, current.revision)
            }

            val resolutionBasis =
                buildJsonObject {
                    put("proposal_id", proposal.id)
                    put("sync_choice", choice.name)
                    put("sync_conflict_galaxy_id", remoteId)
                    basis["localHash"]?.let { put("sync_local_hash", it) }
                    basis["remoteHash"]?.let { put("sync_remote_hash", it) }
                    basis["binding"]?.let { put("binding", it) }
                    basis["branch"]?.let { put("branch", it) }
                    basis["path"]?.let { put("path", it) }
                }

            val receipt =
                when (choice) {
                    GalaxySyncConflictChoice.KEEP_LOCAL -> {
                        val plan = Mutation()
                        plan.rows[current.id] = current
                        commit(
                            library = library,
                            kind = "SYNC_RESOLVE",
                            actor = UniverseActor.User,
                            reason = "sync conflict: keep local",
                            plan = plan,
                            primary = current.id,
                            basis = resolutionBasis,
                            proposalId = proposal.id,
                            undoable = false,
                        )
                    }

                    GalaxySyncConflictChoice.TAKE_REMOTE -> {
                        require(localId == remoteId) { "remote seed identity cannot replace another record" }
                        require(current.seedKey == payload.remote.galaxy.seedKey) {
                            "seed identity is immutable"
                        }
                        val before = captureSnapshot(library, listOf(current.id))
                        val applied =
                            applySyncedGalaxyV2(
                                library = library,
                                file = payload.remote,
                                expectedRevision = current.revision,
                                source =
                                    GalaxySyncSource(
                                        bindingId = basis["binding"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                                        branch = basis["branch"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                                        path = basis["path"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                                    ),
                            )
                        check(applied == GalaxySyncV2ApplyResult.APPLIED) { "remote sync state is no longer applicable" }
                        applyLatestRemoteLineage(library, current.id)
                        val after = captureSnapshot(library, listOf(current.id))
                        recordDirectSyncResolve(
                            library = library,
                            proposalId = proposal.id,
                            galaxyId = current.id,
                            before = before,
                            after = after,
                            basis = resolutionBasis,
                            reason = "sync conflict: take remote",
                        )
                    }

                    GalaxySyncConflictChoice.UNION_MEMBERSHIPS -> {
                        require(localId == remoteId) { "membership union requires the same galaxy id" }
                        require(current.seedKey == payload.remote.galaxy.seedKey) {
                            "seed identity is immutable"
                        }
                        val rows = allRows(library)
                        val now = clock()
                        val plan = Mutation()
                        plan.rows[current.id] = current
                        val localMembers = galaxyDao.getMembershipsForGalaxy(current.id).associateBy { it.atomId }
                        val remoteMembers = payload.remote.memberships.associateBy { it.atomId }
                        for (atomId in (localMembers.keys + remoteMembers.keys).sorted()) {
                            val remoteMember = remoteMembers[atomId]
                            if (remoteMember != null) {
                                val atom = atomDao.getAtom(atomId) ?: throw NotFound(atomId)
                                if (atom.memoryId != library) throw CrossLibrary(atom.id, library, atom.memoryId)
                            }
                            val oldForAtom = galaxyDao.getMembershipsForAtom(atomId)
                            val selected = localMembers[atomId] ?: remoteMember ?: continue
                            val next =
                                oldForAtom.filterNot { it.galaxyId == current.id } +
                                    selected.copy(galaxyId = current.id, updatedAt = maxOf(selected.updatedAt, now))
                            val preferred =
                                current.id.takeIf {
                                    (localMembers[atomId]?.role == "ANCHOR") ||
                                        (localMembers[atomId] == null && remoteMember?.role == "ANCHOR")
                                }
                            plan.members(oldForAtom, normalizeAnchor(next, rows, now, preferred))
                        }
                        commit(
                            library = library,
                            kind = "SYNC_RESOLVE",
                            actor = UniverseActor.User,
                            reason = "sync conflict: union memberships",
                            plan = plan,
                            primary = current.id,
                            basis = resolutionBasis,
                            proposalId = proposal.id,
                            undoable = false,
                        )
                    }
                }

            universeDao.updateProposalStatus(
                id = proposal.id,
                status = "ACCEPTED",
                decidedAt = clock(),
                actorId = UniverseActor.User.id,
                note = choice.name,
                appliedChangeId = receipt.changeId,
                updatedAt = clock(),
            )
            result = receipt.copy(proposalId = proposal.id)
        }
        return requireNotNull(result)
    }

    private suspend fun recordDirectSyncResolve(
        library: String,
        proposalId: String,
        galaxyId: String,
        before: GalaxyChangeSnapshot,
        after: GalaxyChangeSnapshot,
        basis: JsonObject,
        reason: String,
    ): ChangeReceipt {
        val id = idFactory()
        val now = clock()
        universeDao.insertChange(
            MemoryGalaxyChangeEntity(
                id = id,
                memoryId = library,
                kind = "SYNC_RESOLVE",
                actorKind = UniverseActor.User.kind.name,
                actorId = UniverseActor.User.id,
                reason = reason,
                basisJson = basis.toString(),
                beforeJson = codec.encode(before),
                afterJson = codec.encode(after),
                galaxyIdsJson = json.encodeToString(listOf(galaxyId)),
                affectedAtomCount = changedAtoms(before, after).size,
                proposalId = proposalId,
                createdAt = now,
            )
        )
        auditDao.upsertAuditEvent(
            ActorAuditEventEntity(
                id = "memory-galaxy:" + id,
                actorId = UniverseActor.User.id,
                action = "MEMORY_GALAXY_SYNC_RESOLVE",
                capability = "MEMORY_WRITE",
                executionSource = UniverseActor.User.executionSource,
                sourceRef = library,
                targetRef = galaxyId,
                result = "SUCCEEDED",
                detail = proposalId,
                occurredAt = now,
            )
        )
        return ChangeReceipt(
            changeId = id,
            galaxyId = galaxyId,
            proposalId = proposalId,
            summary = "SYNC_RESOLVE",
            undoable = false,
        )
    }

    private suspend fun applyLatestRemoteLineage(
        library: String,
        galaxyId: String,
    ) {
        var offset = 0
        var latest: GalaxyChangeSnapshot? = null
        while (true) {
            val batch = universeDao.changeIds(library, limit = 128, offset = offset)
            for (id in batch) {
                val change = universeDao.change(id) ?: continue
                val basis =
                    runCatching {
                        change.basisJson?.let { json.parseToJsonElement(it).jsonObject }
                    }.getOrNull()
                if (basis?.containsKey("syncedFrom") != true) continue
                val ids =
                    runCatching { json.decodeFromString<List<String>>(change.galaxyIdsJson) }
                        .getOrDefault(emptyList())
                if (galaxyId !in ids) continue
                latest = runCatching { codec.decode(change.afterJson) }.getOrNull()
                if (latest != null) break
            }
            if (latest != null || batch.size < 128) break
            offset += batch.size
        }
        val desired = latest?.lineage?.filter { it.parentId == galaxyId || it.childId == galaxyId } ?: return
        val existing =
            (universeDao.lineageByParent(galaxyId) + universeDao.lineageByChild(galaxyId))
                .distinct()
        val desiredKeys = desired.map { Triple(it.parentId, it.childId, it.changeId) }.toSet()
        for (edge in existing) {
            if (Triple(edge.parentId, edge.childId, edge.changeId) !in desiredKeys) {
                universeDao.deleteLineage(edge.parentId, edge.childId, edge.changeId)
            }
        }
        for (edge in desired) universeDao.insertLineageIfAbsent(edge)
    }

    internal suspend fun applySyncedGalaxyV2(
        library: String,
        file: GalaxySyncFileV2,
        expectedRevision: Int?,
        source: GalaxySyncSource,
    ): GalaxySyncV2ApplyResult =
        database.withTransaction {
            require(library.isNotBlank())
            val desired = file.galaxy
            require(desired.id.isNotBlank() && desired.name.isNotBlank())
            require(desired.memoryId == library) { "synced galaxy belongs to another library" }
            require(desired.status in setOf("ACTIVE", "REVIEW", "ARCHIVED", "MERGED", "SPLIT")) {
                "unknown galaxy status"
            }
            require(file.memberships.all { it.galaxyId == desired.id })
            require(file.aliases.all { it.galaxyId == desired.id && it.memoryId == library })

            val current = galaxyDao.getGalaxy(desired.id)
            if (current != null && current.memoryId != library) return@withTransaction GalaxySyncV2ApplyResult.CONFLICT
            if ((current == null) != (expectedRevision == null)) return@withTransaction GalaxySyncV2ApplyResult.CONFLICT
            if (current != null && current.revision != expectedRevision) return@withTransaction GalaxySyncV2ApplyResult.CONFLICT
            if (current != null && current.seedKey != desired.seedKey) return@withTransaction GalaxySyncV2ApplyResult.CONFLICT
            if (
                desired.seedKey != null &&
                    galaxyDao.findBySeedKey(library, desired.seedKey)?.id?.let { it != desired.id } == true
            ) {
                return@withTransaction GalaxySyncV2ApplyResult.CONFLICT
            }

            val duplicateName =
                galaxyDao.getGalaxies(library).any {
                    it.id != desired.id &&
                        it.status in visibleStatuses &&
                        desired.status in visibleStatuses &&
                        aliasKey(it.name) == aliasKey(desired.name)
                }
            if (duplicateName) return@withTransaction GalaxySyncV2ApplyResult.CONFLICT
            if (desired.status != "ACTIVE" && file.memberships.any { it.role == "ANCHOR" }) {
                return@withTransaction GalaxySyncV2ApplyResult.CONFLICT
            }
            if (file.memberships.any { it.role !in setOf("ANCHOR", "MEMBER") }) {
                return@withTransaction GalaxySyncV2ApplyResult.CONFLICT
            }

            for (member in file.memberships) {
                val atom = atomDao.getAtom(member.atomId) ?: return@withTransaction GalaxySyncV2ApplyResult.MISSING_ATOMS
                if (atom.memoryId != library) return@withTransaction GalaxySyncV2ApplyResult.CONFLICT
            }

            if (current == null) galaxyDao.insertGalaxy(desired) else galaxyDao.upsertGalaxy(desired)

            val oldMemberships = galaxyDao.getMembershipsForGalaxy(desired.id)
            val remoteByAtom = file.memberships.associateBy { it.atomId }
            for (old in oldMemberships) {
                if (old.atomId !in remoteByAtom) galaxyDao.deleteMembership(old.galaxyId, old.atomId)
            }
            for (member in file.memberships) galaxyDao.upsertMembership(member)

            for (member in file.memberships.filter { it.role == "ANCHOR" }) {
                galaxyDao.getMembershipsForAtom(member.atomId)
                    .filter { it.galaxyId != desired.id && it.role == "ANCHOR" }
                    .forEach { other ->
                        galaxyDao.upsertMembership(
                            other.copy(
                                role = "MEMBER",
                                updatedAt = maxOf(other.updatedAt, member.updatedAt),
                            )
                        )
                    }
            }

            val remoteAliases = file.aliases.associateBy { it.aliasKey }
            for (old in universeDao.aliasesForGalaxy(desired.id)) {
                if (old.aliasKey !in remoteAliases) universeDao.deleteAlias(old.galaxyId, old.aliasKey)
            }
            for (alias in file.aliases) universeDao.upsertAlias(alias)

            val syncActor = UniverseActor.Sync(UniverseActorKind.SYNC, "github-sync-v2")
            auditDao.upsertAuditEvent(
                ActorAuditEventEntity(
                    id = "memory-galaxy-sync-v2:" + desired.id + ":" + desired.revision,
                    actorId = syncActor.id,
                    action = "MEMORY_GALAXY_SYNC_V2_APPLY",
                    capability = "MEMORY_WRITE",
                    executionSource = syncActor.executionSource,
                    sourceRef = library,
                    targetRef = desired.id,
                    result = "SUCCEEDED",
                    detail = source.path,
                    occurredAt = clock(),
                )
            )
            GalaxySyncV2ApplyResult.APPLIED
        }

    internal suspend fun importSyncedChange(
        library: String,
        file: GalaxyChangeSyncFileV2,
        source: GalaxySyncSource,
    ): GalaxySyncV2ChangeImportResult =
        database.withTransaction {
            require(library.isNotBlank())
            val remote = file.change.toEntity()
            require(remote.id.isNotBlank() && remote.memoryId == library)
            val existing = universeDao.change(remote.id)
            if (existing != null) {
                val localCanonical = syncV2Codec.encodeChange(syncV2Codec.changeFile(existing))
                val remoteCanonical = syncV2Codec.encodeChange(file)
                return@withTransaction if (localCanonical == remoteCanonical) {
                    GalaxySyncV2ChangeImportResult.IDENTICAL
                } else {
                    GalaxySyncV2ChangeImportResult.CONFLICT
                }
            }

            val basis =
                runCatching {
                    remote.basisJson?.let { json.parseToJsonElement(it).jsonObject }
                }.getOrNull() ?: JsonObject(emptyMap())
            val importedBasis =
                buildJsonObject {
                    basis.forEach { (key, value) -> put(key, value) }
                    put(
                        "syncedFrom",
                        buildJsonObject {
                            put("bindingId", source.bindingId)
                            put("branch", source.branch)
                            put("path", source.path)
                        },
                    )
                }
            universeDao.insertChange(remote.copy(basisJson = importedBasis.toString()))
            val affectedIds =
                runCatching { json.decodeFromString<List<String>>(remote.galaxyIdsJson) }
                    .getOrDefault(emptyList())
            val blocked = affectedIds.any { hasPendingSyncConflict(library, it) }
            if (!blocked) {
                val before = codec.decode(remote.beforeJson)
                val after = codec.decode(remote.afterJson)
                val afterKeys =
                    after.lineage
                        .map { Triple(it.parentId, it.childId, it.changeId) }
                        .toSet()
                for (edge in before.lineage) {
                    if (Triple(edge.parentId, edge.childId, edge.changeId) !in afterKeys) {
                        universeDao.deleteLineage(edge.parentId, edge.childId, edge.changeId)
                    }
                }
                for (edge in after.lineage) universeDao.insertLineageIfAbsent(edge)
            }

            val syncActor = UniverseActor.Sync(UniverseActorKind.SYNC, "github-sync-v2")
            auditDao.upsertAuditEvent(
                ActorAuditEventEntity(
                    id = "memory-galaxy-sync-change:" + remote.id,
                    actorId = syncActor.id,
                    action = "MEMORY_GALAXY_SYNC_CHANGE_IMPORT",
                    capability = "MEMORY_WRITE",
                    executionSource = syncActor.executionSource,
                    sourceRef = library,
                    targetRef = remote.id,
                    result = "SUCCEEDED",
                    detail = source.path,
                    occurredAt = clock(),
                )
            )
            GalaxySyncV2ChangeImportResult.IMPORTED
        }

    internal suspend fun applySyncedGalaxyV1(
        library: String,
        id: String,
        name: String,
        description: String?,
        colorKey: String?,
        createdByActorId: String,
        createdAt: Long,
        updatedAt: Long,
        atomIds: Set<String>,
        expectedRevision: Int?,
        expectAbsent: Boolean,
    ): ChangeReceipt =
        database.withTransaction {
            require(library.isNotBlank() && id.isNotBlank() && name.isNotBlank())
            val current = galaxyDao.getGalaxy(id)
            if (expectAbsent) {
                check(current == null) { "galaxy appeared while applying sync" }
            } else {
                val row = current ?: throw NotFound(id)
                if (row.memoryId != library) throw CrossLibrary(id, library, row.memoryId)
                checkStatus(row, setOf("ACTIVE", "REVIEW"))
                checkRevision(row, expectedRevision)
                direct(
                    Checked(
                        GalaxyResolution.Resolved(row, listOf(row.id)),
                        enforce(
                            UniverseActor.Sync(UniverseActorKind.AIRE, createdByActorId),
                            GalaxyOperation.SYNC_APPLY,
                            row,
                        ),
                    )
                )
            }
            for (atomId in atomIds) {
                val atom = atomDao.getAtom(atomId) ?: throw NotFound(atomId)
                if (atom.memoryId != library) throw CrossLibrary(atomId, library, atom.memoryId)
            }

            val actor = UniverseActor.Sync(UniverseActorKind.AIRE, createdByActorId)
            val now = clock()
            val desired =
                if (current == null) {
                    MemoryGalaxyEntity(
                        id = id,
                        memoryId = library,
                        name = name.trim(),
                        description = normalized(description),
                        colorKey = normalized(colorKey),
                        createdByActorId = createdByActorId,
                        createdAt = createdAt,
                        updatedAt = updatedAt,
                        origin = "LEGACY_TOOL",
                        status = "REVIEW",
                        lockLevel = "OPEN",
                    )
                } else {
                    requireUniqueName(allRows(library).values, name, id)
                    current.copy(
                        name = name.trim(),
                        description = normalized(description),
                        colorKey = normalized(colorKey),
                        createdByActorId = createdByActorId,
                        createdAt = createdAt,
                        updatedAt = updatedAt,
                    )
                }

            val rows = allRows(library) + (id to desired)
            val oldMemberships = galaxyDao.getMembershipsForGalaxy(id)
            val byAtom = oldMemberships.associateBy { it.atomId }
            val plan = Mutation()
            plan.rows[id] = desired
            for (atomId in (byAtom.keys + atomIds).sorted()) {
                val oldForAtom = galaxyDao.getMembershipsForAtom(atomId)
                val syncedMembership =
                    if (atomId in atomIds) {
                        byAtom[atomId]
                            ?.copy(role = "MEMBER", updatedAt = updatedAt)
                            ?: MemoryGalaxyMembershipEntity(
                                galaxyId = id,
                                atomId = atomId,
                                addedByActorId = createdByActorId,
                                createdAt = updatedAt,
                                role = "MEMBER",
                                origin = "LEGACY",
                                updatedAt = updatedAt,
                            )
                    } else {
                        null
                    }
                val next =
                    oldForAtom.filterNot { it.galaxyId == id } + listOfNotNull(syncedMembership)
                plan.members(oldForAtom, normalizeAnchor(next, rows, now))
            }
            commit(
                library = library,
                kind = "SYNC_RESOLVE",
                actor = actor,
                reason = "github_v1_apply",
                plan = plan,
                primary = id,
                basis =
                    buildJsonObject {
                        put("sync_version", 1)
                        put("remote_created_by_actor_id", createdByActorId)
                    },
                undoable = false,
                persistedUpdatedAt = updatedAt,
            )
        }

    internal suspend fun moveMembershipsForAtomOperation(
        library: String,
        operations: List<AtomMembershipBridgeOperation>,
        actor: UniverseActor,
        atomOperationId: String,
    ): ChangeReceipt {
        require(library.isNotBlank())
        require(atomOperationId.isNotBlank())
        val rows = allRows(library)
        val touchedAtoms =
            operations.flatMap { operation ->
                when (operation) {
                    is AtomMembershipBridgeOperation.Copy ->
                        listOf(operation.sourceAtomId, operation.targetAtomId)
                    is AtomMembershipBridgeOperation.Replace -> listOf(operation.atomId)
                    is AtomMembershipBridgeOperation.Clear -> listOf(operation.atomId)
                }
            }.distinct()
        val original =
            touchedAtoms.associateWith { atomId ->
                atomMembers(library, atomId, rows)
            }
        val working = original.mapValuesTo(linkedMapOf()) { (_, memberships) -> memberships.toList() }
        val now = clock()

        for (operation in operations) {
            when (operation) {
                is AtomMembershipBridgeOperation.Copy -> {
                    require(operation.sourceAtomId != operation.targetAtomId)
                    val source = working.getValue(operation.sourceAtomId)
                    val target = working.getValue(operation.targetAtomId)
                    val targetByGalaxy = target.associateBy { it.galaxyId }.toMutableMap()
                    val targetHadAnchor =
                        target.any { member ->
                            member.role == "ANCHOR" && rows[member.galaxyId]?.status == "ACTIVE"
                        }
                    for (sourceMember in source) {
                        if (sourceMember.galaxyId in targetByGalaxy) continue
                        targetByGalaxy[sourceMember.galaxyId] =
                            sourceMember.copy(
                                atomId = operation.targetAtomId,
                                addedByActorId = actor.id,
                                role = if (targetHadAnchor) "MEMBER" else sourceMember.role,
                                updatedAt = now,
                            )
                    }
                    working[operation.targetAtomId] =
                        normalizeAnchor(targetByGalaxy.values, rows, now)
                    if (operation.removeSource) {
                        working[operation.sourceAtomId] = emptyList()
                    }
                }

                is AtomMembershipBridgeOperation.Replace -> {
                    val restored =
                        operation.memberships.map { member ->
                            val row = rows[member.galaxyId] ?: throw NotFound(member.galaxyId)
                            if (row.memoryId != library) {
                                throw CrossLibrary(row.id, library, row.memoryId)
                            }
                            member.copy(atomId = operation.atomId)
                        }
                    val anchors = restored.filter { it.role == "ANCHOR" }
                    require(anchors.size <= 1) { "atom membership snapshot contains multiple anchors" }
                    working[operation.atomId] =
                        if (anchors.any { rows[it.galaxyId]?.status != "ACTIVE" }) {
                            normalizeAnchor(restored, rows, now)
                        } else {
                            restored
                        }
                }

                is AtomMembershipBridgeOperation.Clear -> {
                    working[operation.atomId] = emptyList()
                }
            }
        }

        val plan = Mutation()
        for (atomId in touchedAtoms) {
            plan.members(original.getValue(atomId), working.getValue(atomId))
        }
        return commit(
            library = library,
            kind = "FOLLOW_ATOM_ID",
            actor = actor,
            reason = "atom operation membership bridge",
            plan = plan,
            primary = plan.changedIds().firstOrNull(),
            basis =
                buildJsonObject {
                    put("atom_operation_audit_id", atomOperationId)
                    put("operation_count", operations.size)
                },
            undoable = false,
        )
    }

    internal suspend fun undoLegacyTransfer(
        library: String,
        actor: UniverseActor,
        receipt: String,
        beforeGalaxies: List<MemoryGalaxyEntity>,
        beforeMemberships: List<MemoryGalaxyMembershipEntity>,
        afterGalaxies: List<MemoryGalaxyEntity>,
        afterMemberships: List<MemoryGalaxyMembershipEntity>,
    ): ChangeReceipt =
        transact {
            requireHuman(actor, GalaxyOperation.UNDO)
            val ids = (beforeGalaxies.map { it.id } + afterGalaxies.map { it.id }).distinct()
            val expectedAfter = codec.snapshot(afterGalaxies, afterMemberships)
            val currentRows = ids.mapNotNull { galaxyDao.getGalaxy(it) }
            val currentMemberships = ids.flatMap { galaxyDao.getMembershipsForGalaxy(it) }
            val current = codec.snapshot(currentRows, currentMemberships)
            if (!codec.semanticallyEquals(expectedAfter, current)) {
                throw UndoConflict(emptyList())
            }
            val before = codec.snapshot(beforeGalaxies, beforeMemberships)
            val plan = restorationPlan(before, current, clock())
            val result =
                commit(
                    library = library,
                    kind = "UNDO",
                    actor = actor,
                    reason = "legacy-transfer:" + receipt,
                    plan = plan,
                    primary = beforeGalaxies.firstOrNull()?.id ?: afterGalaxies.firstOrNull()?.id,
                    basis = buildJsonObject { put("legacy_receipt", receipt) },
                    undoable = false,
                )
            auditDao.upsertAuditEvent(
                ActorAuditEventEntity(
                    id = "undo/" + receipt,
                    actorId = actor.id,
                    action = "galaxy_transfer_undo",
                    executionSource = "CHAT_TOOL",
                    sourceRef = library,
                    targetRef = receipt,
                    result = "SUCCEEDED",
                    detail = result.changeId,
                    occurredAt = clock(),
                )
            )
            result
        }

    private fun restorationPlan(
        before: GalaxyChangeSnapshot,
        current: GalaxyChangeSnapshot,
        now: Long,
    ): Mutation {
        val plan = Mutation()
        val previous = before.galaxies.associateBy { it.id }
        for (row in current.galaxies) {
            val desired = previous[row.id] ?: row.copy(status = "ARCHIVED", redirectToId = null, archivedAt = now)
            plan.rows[row.id] = desired
        }
        for ((id, row) in previous) {
            if (id !in plan.rows) plan.rows[id] = row
        }
        plan.members(current.memberships, before.memberships)
        val oldAliasKeys = before.aliases.map { it.galaxyId to it.aliasKey }.toSet()
        plan.removedAliases += current.aliases.filter { (it.galaxyId to it.aliasKey) !in oldAliasKeys }
        plan.aliases += before.aliases.filter { it !in current.aliases }
        plan.removedLineage += current.lineage.filter { it !in before.lineage }
        plan.restoredLineage += before.lineage.filter { it !in current.lineage }
        return plan
    }

    private fun changedAtoms(before: GalaxyChangeSnapshot, after: GalaxyChangeSnapshot): Set<String> {
        val old = before.memberships.associateBy { it.galaxyId to it.atomId }
        val next = after.memberships.associateBy { it.galaxyId to it.atomId }
        return (old.keys + next.keys).filter { old[it] != next[it] }.map { it.second }.toSet()
    }

    private suspend fun laterChanges(
        library: String,
        change: MemoryGalaxyChangeEntity,
        galaxyIds: Set<String>,
        atomIds: Set<String>,
    ): List<String> =
        universeDao.activeChangeIdsAfter(library, change.id).filter { id ->
            val later = universeDao.change(id) ?: throw NotFound(id)
            val snapshots =
                runCatching {
                    codec.decode(later.beforeJson) to codec.decode(later.afterJson)
                }.getOrNull()
            if (snapshots != null && codec.semanticallyEquals(snapshots.first, snapshots.second)) {
                return@filter false
            }
            val ids = runCatching { json.decodeFromString<List<String>>(later.galaxyIdsJson) }.getOrDefault(emptyList())
            ids.any { it in galaxyIds } ||
                (snapshots != null && changedAtoms(snapshots.first, snapshots.second).any { it in atomIds })
        }

    private suspend fun captureLibrarySnapshot(library: String): GalaxyChangeSnapshot {
        val rows = galaxyDao.getGalaxies(library)
        val ids = rows.map { it.id }
        val memberships = ids.flatMap { galaxyDao.getMembershipsForGalaxy(it) }
        val aliases = ids.flatMap { universeDao.aliasesForGalaxy(it) }
        val lineage = ids.flatMap { universeDao.lineageByParent(it) + universeDao.lineageByChild(it) }
        return codec.snapshot(rows, memberships, aliases, lineage)
    }

    private suspend fun captureSnapshot(library: String, galaxyIds: Collection<String>): GalaxyChangeSnapshot {
        val ids = galaxyIds.distinct().sorted()
        val rows = ids.mapNotNull { galaxyDao.getGalaxy(it) }
        for (row in rows) {
            if (row.memoryId != library) throw CrossLibrary(row.id, library, row.memoryId)
        }
        val memberships = ids.flatMap { galaxyDao.getMembershipsForGalaxy(it) }
        val aliases = ids.flatMap { universeDao.aliasesForGalaxy(it) }
        val lineage = ids.flatMap { universeDao.lineageByParent(it) + universeDao.lineageByChild(it) }
        return codec.snapshot(rows, memberships, aliases, lineage)
    }

    /*
     * Every public mutation enters transact first. Only this commit path changes persisted
     * organization rows, and the before/after receipt and actor audit are in the same transaction.
     * Undo restores semantic fields without reusing an old optimistic-concurrency revision;
     * newly-created galaxies are archived on reversal, never physically deleted.
     */
    private suspend fun commit(
        library: String,
        kind: String,
        actor: UniverseActor,
        reason: String?,
        plan: Mutation,
        primary: String?,
        resolvedFrom: String? = null,
        basis: JsonObject = buildJsonObject {},
        proposalId: String? = null,
        undoOfChangeId: String? = null,
        undoable: Boolean = true,
        persistedUpdatedAt: Long? = null,
    ): ChangeReceipt {
        val changed = plan.changedIds()
        val ids = (changed + listOfNotNull(primary)).sorted()
        val before = captureSnapshot(library, ids)
        val oldRows = before.galaxies.associateBy { it.id }
        val now = clock()
        val changeId = idFactory()
        for (id in changed.sorted()) {
            val old = oldRows[id]
            val desired = plan.rows[id] ?: requireNotNull(old) { "missing organization row" }
            require(desired.id == id && desired.memoryId == library)
            if (old == null) {
                galaxyDao.insertGalaxy(
                    desired.copy(
                        revision = 1,
                        updatedAt = persistedUpdatedAt ?: now,
                    )
                )
            } else {
                check(desired.seedKey == old.seedKey) { "seed identity is immutable" }
                updateRevision(old, desired, persistedUpdatedAt ?: now)
            }
        }
        for ((key, member) in plan.memberships) {
            if (member == null) {
                galaxyDao.deleteMembership(key.first, key.second)
            } else {
                val atom = atomDao.getAtom(member.atomId) ?: throw NotFound(member.atomId)
                if (atom.memoryId != library) throw CrossLibrary(atom.id, library, atom.memoryId)
                galaxyDao.upsertMembership(member)
            }
        }
        for (alias in plan.removedAliases) universeDao.deleteAlias(alias.galaxyId, alias.aliasKey)
        for (alias in plan.aliases.distinctBy { it.galaxyId to it.aliasKey }) universeDao.upsertAlias(alias)
        for (edge in plan.removedLineage) universeDao.deleteLineage(edge.parentId, edge.childId, edge.changeId)
        for (edge in plan.restoredLineage) universeDao.insertLineage(edge)
        for ((parent, child, edgeKind) in plan.lineage) {
            universeDao.insertLineage(MemoryGalaxyLineageEntity(library, parent, child, edgeKind, changeId, now))
        }
        val after = captureSnapshot(library, ids)
        val provenance =
            buildJsonObject {
                basis.forEach { (key, value) -> put(key, value) }
                put("actorKind", actor.kind.name)
                put("actorId", actor.id)
                if (actor is UniverseActor.Auto) put("via", actor.via)
                if (actor is UniverseActor.Sync) put("remoteActorKind", actor.remoteActorKind.name)
                if (actor === UniverseActor.User) {
                    val overridden = before.galaxies.filter { it.id in changed && it.lockLevel == "FIXED" }.map { it.id }
                    if (overridden.isNotEmpty()) put("overrodeLocks", json.encodeToString(overridden))
                }
            }
        universeDao.insertChange(
            MemoryGalaxyChangeEntity(
                id = changeId,
                memoryId = library,
                kind = kind,
                actorKind = actor.kind.name,
                actorId = actor.id,
                reason = reason,
                basisJson = provenance.toString(),
                beforeJson = codec.encode(before),
                afterJson = codec.encode(after),
                galaxyIdsJson = json.encodeToString(ids),
                affectedAtomCount = changedAtoms(before, after).size,
                proposalId = proposalId,
                undoOfChangeId = undoOfChangeId,
                createdAt = now,
            )
        )
        auditDao.upsertAuditEvent(
            ActorAuditEventEntity(
                id = "memory-galaxy:" + changeId,
                actorId = actor.id,
                action = "MEMORY_GALAXY_" + kind,
                capability = "MEMORY_WRITE",
                executionSource = actor.executionSource,
                sourceRef = library,
                targetRef = primary,
                result = if (changed.isEmpty()) "NO_OP" else "SUCCEEDED",
                detail = changeId,
                occurredAt = now,
            )
        )
        return ChangeReceipt(
            changeId = changeId,
            galaxyId = primary,
            revision = after.galaxies.firstOrNull { it.id == primary }?.revision,
            resolvedFrom = resolvedFrom,
            proposalId = proposalId,
            summary = kind,
            undoable = undoable && changed.isNotEmpty(),
        )
    }

    private suspend fun updateRevision(
        old: MemoryGalaxyEntity,
        desired: MemoryGalaxyEntity,
        now: Long,
    ) {
        val count =
            galaxyDao.updateGalaxyIfRevision(
                id = old.id,
                memoryId = old.memoryId,
                expectedRevision = old.revision,
                name = desired.name,
                description = desired.description,
                colorKey = desired.colorKey,
                createdByActorId = desired.createdByActorId,
                createdAt = desired.createdAt,
                origin = desired.origin,
                status = desired.status,
                redirectToId = desired.redirectToId,
                archivedAt = desired.archivedAt,
                lockLevel = desired.lockLevel,
                lockedByActorId = desired.lockedByActorId,
                lockedAt = desired.lockedAt,
                manualHoldUntil = desired.manualHoldUntil,
                formHint = desired.formHint,
                updatedAt = now,
                revision = Math.addExact(old.revision, 1),
            )
        if (count != 1) {
            throw StaleRevision(old.id, old.revision, galaxyDao.getGalaxy(old.id)?.revision ?: -1)
        }
    }

    companion object {
        internal fun deterministicBirthId(
            memoryId: String,
            coreAtomIds: Collection<String>,
        ): String {
            require(memoryId.isNotBlank()) { "memoryId must not be blank" }
            val ordered =
                coreAtomIds
                    .map { it.trim().also { id -> require(id.isNotEmpty()) { "core atom id must not be blank" } } }
                    .distinct()
                    .sorted()
            require(ordered.isNotEmpty()) { "BIRTH requires at least one core atom" }
            val source = "infoset-auto-galaxy:$memoryId:" + ordered.joinToString(",")
            return UUID.nameUUIDFromBytes(source.toByteArray(Charsets.UTF_8)).toString()
        }

        private const val HOLD_MS = 30L * 24 * 60 * 60 * 1000
        val visibleStatuses = setOf("ACTIVE", "REVIEW")
        val memberOrder =
            compareBy<MemoryGalaxyMembershipEntity> {
                when (it.origin) {
                    "MANUAL" -> 0
                    "AIRE" -> 1
                    "LEGACY" -> 2
                    else -> 3
                }
            }.thenBy { it.createdAt }.thenBy { it.galaxyId }

        fun normalized(value: String?): String? = value?.trim()?.takeIf { it.isNotEmpty() }

        fun aliasKey(value: String): String =
            value.filterNot { it.isWhitespace() }.lowercase(Locale.ROOT)
    }
}
