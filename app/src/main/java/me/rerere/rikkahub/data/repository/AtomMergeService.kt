package me.rerere.rikkahub.data.repository

import androidx.room.withTransaction
import kotlinx.serialization.Serializable
import kotlinx.coroutines.flow.first
import kotlin.uuid.Uuid
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.getAssistantById
import me.rerere.rikkahub.data.ai.RecallIntent
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.ActorAuditEventEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity
import me.rerere.rikkahub.data.memory.universe.AtomMembershipBridgeOperation
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.UniverseActor
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore
import me.rerere.rikkahub.utils.JsonInstant
import java.io.File
import java.util.UUID

@Serializable
internal data class MergeAtomState(val revision: AtomRevision, val memberships: List<MemoryGalaxyMembershipEntity>)

@Serializable
internal data class AtomMergeSnapshot(
    val before: Map<String, MergeAtomState>,
    val after: Map<String, MergeAtomState> = emptyMap(),
)

internal class AtomMergeService(
    private val database: AppDatabase,
    private val atoms: AtomicMemoryRepository,
    private val galaxyService: MemoryGalaxyService,
    directory: File,
    private val candidateSettings: (suspend () -> Settings)? = null,
    private val candidateArchive: ConversationRepository? = null,
) {
    private val snapshots = EncryptedSnapshotStore(directory, AtomMergeSnapshot.serializer())
    private val galaxy get() = database.memoryGalaxyDao()
    private val audit get() = database.daddyHomeDao()

    private suspend fun capture(memoryId: String, ids: Collection<String>): Map<String, MergeAtomState> =
        ids.associateWith { id -> MergeAtomState(atoms.revision(memoryId, id), galaxy.getMembershipsForAtom(id)) }

    suspend fun merge(memoryId: String, target: String, donors: List<String>, statement: String, preserveReviewLocks: Boolean = false): String = database.withTransaction {
        require(statement.isNotBlank() && donors.isNotEmpty() && target !in donors && donors.distinct() == donors)
        check(donors.chunked(400).none { database.objectReferenceDao().referencesMemoryAtoms(it) }) {
            "Another object references a donor atom"
        }
        val inputs = (listOf(target) + donors).toSet()
        val linkedIds = atoms.incomingRelationOwners(memoryId, donors.toSet()) - inputs
        val linked = atoms.visibleAtomsById(memoryId, linkedIds)
        val before = capture(memoryId, inputs + linked.map { it.id })
        require(before.values.none {
            it.revision.atom.state == MemoryAtomState.TOMBSTONED ||
                it.revision.atom.sourceKind == AtomicMemoryRepository.MARKDOWN_SOURCE
        }) { "Merge requires editable atoms and relations" }
        if (preserveReviewLocks) {
            val keep = before.getValue(target).memberships
            check(donors.all { donor -> before.getValue(donor).memberships.filter { it.locked }.all { locked ->
                keep.any { equivalentReviewLock(it, locked) }
            } }) { "不同人工归属必须保留原条" }
        }
        val original = before.getValue(target).revision
        val revisions = inputs.map { before.getValue(it).revision }
        require(revisions.all { it.scope == original.scope }) { "先统一所选原子的适用范围" }
        val merged = original.atom.copy(
            statement = statement.trim(),
            tags = revisions.flatMap { it.atom.tags }.distinct(),
            people = revisions.flatMap { it.atom.people }.distinct(),
            relations = revisions.flatMap { it.atom.relations }.filterNot { it in inputs }.distinct(),
            pinned = revisions.any { it.atom.pinned },
            sourceExcerpt = revisions.mapNotNull { it.atom.sourceExcerpt }.distinct()
                .joinToString("\n").safePrefix(4800).ifBlank { null },
        )
        atoms.validateRelations(memoryId, target, merged.relations)
        recordChange(memoryId, target, "memory_atom_merge", donors, before) { operationId ->
            atoms.replaceRevision(
                AtomRevision(merged, revisions.flatMap { it.sources }.toSet(), original.scope),
                original
            )
            linked.forEach { atom ->
                atoms.upsert(atom.copy(
                    relations = atom.relations.map { if (it in donors) target else it }.distinct(),
                    updatedAt = maxOf(System.currentTimeMillis(), atom.updatedAt + 1)
                ))
            }
            galaxyService.moveMembershipsForAtomOperation(
                library = memoryId,
                operations =
                donors.map { id ->
                    AtomMembershipBridgeOperation.Copy(
                        sourceAtomId = id,
                        targetAtomId = target,
                        removeSource = true,
                    )
                },
                actor = UniverseActor.Aire(DADDY_ACTOR_ID),
                atomOperationId = operationId,
            )
            donors.forEach { id -> check(atoms.delete(id)) }
            if (preserveReviewLocks) requirePreservedReviewLocks(before, capture(memoryId, before.keys), target)
            before.keys
        }
    }

    /** Verified review-only split: independent children, one exact source edge each.
     * Callers cannot pass a cached proof; the resolver runs within this transaction. */
    internal suspend fun verifiedReviewSplit(library: String, expected: AtomRevision,
        resolve: suspend (AtomRevision) -> VerifiedAtomSplit?): Pair<String, List<String>> = database.withTransaction {
        val target = expected.atom.id
        val before = capture(library, listOf(target))
        val actual = before.getValue(target)
        check(actual.revision == expected)
        val parent = actual.revision.atom
        check(parent.memoryId == library && expected.scope == "library" &&
            parent.state == MemoryAtomState.ACTIVE && !parent.pinned && parent.relations.isEmpty())
        check(!database.objectReferenceDao().referencesMemoryAtoms(listOf(target)))
        check(atoms.getAtoms(library).none { it.id != target && it.state != MemoryAtomState.TOMBSTONED && target in it.relations })
        for (home in actual.memberships) {
            val g = galaxy.getGalaxy(home.galaxyId)
            check(!home.locked && g?.let { it.memoryId == library && it.status == "ACTIVE" && it.lockLevel != "FIXED" } == true)
        }
        val proof = requireNotNull(resolve(actual.revision))
        check(proof.parentId == target && proof.parentVersion == parent.updatedAt &&
            expected.sources == setOf("CHAT" to proof.source) && proof.children.size == 2)
        // Splitting an already represented source fact must not fabricate another atom.
        val facts = proof.children.map { it.candidate.fact }.toSet()
        check(atoms.getAtoms(library).none {
            it.id != target && it.state != MemoryAtomState.TOMBSTONED &&
                it.sourceRef == proof.source && it.statement in facts
        }) { "该原话的独立记忆已存在" }
        val childId = UUID.randomUUID().toString()
        val ids = listOf(target, childId)
        val receipt = recordChange(library, target, "memory_atom_split", listOf(childId), before) { operationId ->
            for ((index, entry) in proof.children.withIndex()) {
                val candidate = entry.candidate
                check(candidate.source == proof.source && candidate.sources == setOf(proof.source) &&
                    candidate.stamp == proof.sourceStamp)
                val now = System.currentTimeMillis()
                val row = parent.copy(id = ids[index], statement = candidate.fact,
                    sourceExcerpt = candidate.sourceExcerpt, createdAt = if (index == 0) parent.createdAt else now,
                    updatedAt = if (index == 0) parent.updatedAt else now,
                    recallCount = if (index == 0) parent.recallCount else 0,
                    lastRecalledAt = if (index == 0) parent.lastRecalledAt else null,
                    surfaceCount = if (index == 0) parent.surfaceCount else 0,
                    lastSurfacedAt = if (index == 0) parent.lastSurfacedAt else null,
                    positiveFeedbackCount = if (index == 0) parent.positiveFeedbackCount else 0,
                    negativeFeedbackCount = if (index == 0) parent.negativeFeedbackCount else 0)
                val revision = AtomRevision(row, setOf("CHAT" to proof.source), "library")
                if (index == 0) atoms.replaceRevision(revision, actual.revision)
                else atoms.insertRevision(revision)
            }
            galaxyService.moveMembershipsForAtomOperation(library,
                listOf(AtomMembershipBridgeOperation.Copy(sourceAtomId = target, targetAtomId = childId)),
                UniverseActor.Aire(DADDY_ACTOR_ID), operationId)
            ids
        }
        receipt to ids
    }

    suspend fun split(memoryId: String, target: String, statements: List<String>): String = database.withTransaction {
        require(statements.size >= 2 && statements.none { it.isBlank() })
        val before = capture(memoryId, listOf(target))
        val original = before.getValue(target)
        val parent = original.revision.atom
        require(
            parent.state != MemoryAtomState.TOMBSTONED && parent.sourceKind != AtomicMemoryRepository.MARKDOWN_SOURCE
        )
        val children = statements.drop(1).map { UUID.randomUUID().toString() }
        recordChange(memoryId, target, "memory_atom_split", children, before) { operationId ->
            atoms.replaceRevision(
                original.revision.copy(atom = parent.copy(statement = statements.first().trim())),
                original.revision
            )
            children.zip(statements.drop(1)).forEach { (id, statement) ->
                val now = System.currentTimeMillis()
                val child = parent.copy(id = id, statement = statement.trim(), createdAt = now, updatedAt = now,
                    recallCount = 0, lastRecalledAt = null, surfaceCount = 0, lastSurfacedAt = null,
                    positiveFeedbackCount = 0, negativeFeedbackCount = 0)
                atoms.upsert(child)
                atoms.replaceRevision(
                    AtomRevision(child, original.revision.sources, original.revision.scope),
                    atoms.revision(memoryId, id),
                )
            }
            galaxyService.moveMembershipsForAtomOperation(
                library = memoryId,
                operations =
                children.map { id ->
                    AtomMembershipBridgeOperation.Copy(
                        sourceAtomId = target,
                        targetAtomId = id,
                    )
                },
                actor = UniverseActor.Aire(DADDY_ACTOR_ID),
                atomOperationId = operationId,
            )
            listOf(target) + children
        }
    }

    suspend fun exportSelection(memoryId: String, ids: List<String>): List<AtomRevision> = database.withTransaction {
        require(ids.size in 1..500 && ids.distinct() == ids)
        ids.map { id ->
            atoms.revision(memoryId, id).also { require(it.atom.state != MemoryAtomState.TOMBSTONED) }
        }
    }

    suspend fun importSelection(
        memoryId: String,
        rows: List<AtomRevision>,
        validateSource: suspend (String, String) -> Unit,
    ): Pair<String?, Int> = database.withTransaction {
        val ids = rows.map { it.atom.id }
        require(ids.size in 1..500 && ids.distinct() == ids)
        val new = rows.filter { row ->
            val atom = row.atom
            require(
                atom.memoryId == memoryId && atom.state != MemoryAtomState.TOMBSTONED && atom.statement.isNotBlank()
            )
            require(
                atom.id.isNotBlank() && atom.activation in 0.0..1.0 && atom.importance?.let { it in 0.0..1.0 } != false
            )
            val existing = database.memoryAtomDao().getAtom(atom.id)
            if (existing == null) {
                require(!atom.id.startsWith("md_") && atom.sourceKind != AtomicMemoryRepository.MARKDOWN_SOURCE) {
                    "Import the Markdown file to recreate its projected atoms"
                }
                true
            } else {
                require(existing.memoryId == memoryId && atoms.revision(memoryId, atom.id) == row) {
                    "Atom identity exists with a different revision"
                }
                false
            }
        }
        if (new.isEmpty()) return@withTransaction null to 0
        val newIds = new.map { it.atom.id }.toSet()
        for (row in new) {
            val atom = row.atom
            require((atom.sourceKind == null) == (atom.sourceRef == null))
            if (atom.sourceKind != null) require((atom.sourceKind to requireNotNull(atom.sourceRef)) in row.sources)
            for ((kind, ref) in row.sources) validateSource(kind, ref)
            require(atom.id !in atom.relations && atom.relations.distinct() == atom.relations)
            atoms.validateRelations(memoryId, atom.id, atom.relations.filterNot { it in newIds })
        }
        val op = recordChange(memoryId, new.first().atom.id, "memory_atom_import", newIds.toList(), emptyMap()) { _ ->
            new.forEach { atoms.insertRevision(it) }
            newIds
        }
        op to new.size
    }

    suspend fun changeProvenance(
        library: String,
        versions: Map<String, Long>,
        scope: String?,
        primary: Pair<String, String>?,
        remove: Set<Pair<String, String>>,
        validate: suspend (String, String) -> Unit,
    ): String = database.withTransaction {
        require(versions.size in 1..500 && (scope != null || primary != null || remove.isNotEmpty()))
        val before = capture(library, versions.keys)
        primary?.let { (kind, ref) ->
            require(kind != AtomicMemoryRepository.MARKDOWN_SOURCE)
            validate(kind, ref)
        }
        recordChange(library, versions.keys.first(), "memory_atom_provenance", versions.keys.toList(), before) { _ ->
            for ((id, state) in before) {
                val prior = state.revision
                val atom = prior.atom
                require(atom.updatedAt == versions[id] && atom.state != MemoryAtomState.TOMBSTONED &&
                    atom.sourceKind != AtomicMemoryRepository.MARKDOWN_SOURCE && prior.sources.containsAll(remove))
                val sources = (prior.sources - remove) + listOfNotNull(primary)
                val chosen = primary ?: (atom.sourceKind to atom.sourceRef).let { pair ->
                    sources.firstOrNull { it.first == pair.first && it.second == pair.second } ?: sources.firstOrNull()
                }
                val edited = atom.copy(
                    sourceKind = chosen?.first,
                    sourceRef = chosen?.second,
                    sourceExcerpt = atom.sourceExcerpt.takeIf {
                        atom.sourceRef == chosen?.second &&
                            atom.sourceKind == chosen?.first && remove.none { item -> item in prior.sources }
                    }
                )
                atoms.replaceRevision(AtomRevision(edited, sources, scope ?: prior.scope), prior)
            }
            versions.keys
        }
    }

    suspend fun editSelection(
        memoryId: String,
        ids: List<String>,
        edit: suspend (String) -> Unit,
    ): String = editSelectionScoped(memoryId, ids, "memory_atom_batch", edit)

    /** Review may edit text while retaining an exact locked membership, but may
     * not alter any pre-existing locked assignment even with a model proposal. */
    internal suspend fun editReviewSelection(memoryId: String, ids: List<String>, edit: suspend (String) -> Unit): String =
        editSelectionScoped(memoryId, ids, "memory_atom_batch", edit, preserveReviewLocks = true)

    private fun equivalentReviewLock(a: MemoryGalaxyMembershipEntity, b: MemoryGalaxyMembershipEntity): Boolean =
        a.locked && b.locked && a.galaxyId == b.galaxyId && a.role == b.role &&
            a.origin == b.origin && a.addedByActorId == b.addedByActorId && a.confidence == b.confidence

    private fun requirePreservedReviewLocks(before: Map<String, MergeAtomState>, after: Map<String, MergeAtomState>,
        mergeTarget: String? = null) {
        // A verified same-home consolidation may represent two equivalent
        // intentional placements with the target's *existing* unchanged lock.
        // No distinct home/anchor/owner/intent is removed, promoted or relocked.
        // Both original locked memberships remain in the reversible snapshot.
        val targetBefore = mergeTarget?.let(before::get)
        val targetAfter = mergeTarget?.let(after::get)
        check(before.all { (id, saved) ->
            val locks = saved.memberships.filter { it.locked }
            val live = after[id]
            if (locks.isEmpty()) true
            else if (live?.revision?.atom?.state != MemoryAtomState.TOMBSTONED)
                live != null && locks.all { it in live.memberships }
            else if (mergeTarget != null && id != mergeTarget && targetAfter != null && targetAfter.revision.atom.state != MemoryAtomState.TOMBSTONED) {
                locks.all { donor -> targetBefore?.memberships.orEmpty().any { retained ->
                    equivalentReviewLock(retained, donor) && retained in targetAfter?.memberships.orEmpty()
                } }
            } else false
        }) { "复核不能更改已锁定归属；独立人工归属须保留原条" }
    }

    internal suspend fun editGalaxyRemovalSelection(memoryId: String, ids: List<String>, edit: suspend (String) -> Unit): String =
        editSelectionScoped(memoryId, ids, "memory_atom_galaxy_removal", edit)

    private suspend fun editSelectionScoped(memoryId: String, ids: List<String>, action: String,
        edit: suspend (String) -> Unit, preserveReviewLocks: Boolean = false): String = database.withTransaction {
        require(ids.size in 1..500 && ids.distinct() == ids)
        val before = capture(memoryId, ids)
        require(before.values.none {
            it.revision.atom.state == MemoryAtomState.TOMBSTONED ||
                it.revision.atom.sourceKind == AtomicMemoryRepository.MARKDOWN_SOURCE
        })
        recordChange(memoryId, ids.first(), action, ids, before) { _ ->
            ids.forEach { edit(it) }
            if (preserveReviewLocks) requirePreservedReviewLocks(before, capture(memoryId, ids))
            ids
        }
    }

    /** A merge folds fresh evidence into an existing fact, preserving all earlier source edges. */
    suspend fun prepareCategories(library: String) = galaxyService.ensureUniverseBootstrap(library)

    private fun category(tags: List<String>): String? = when {
        "聊天上下文" in tags || "创作设定" in tags -> "long_arcs"
        "共同经历" in tags || "约定" in tags -> "us"
        "助手" in tags -> "about_aire"
        "计划" in tags -> "current_focus"
        "其他人事物" in tags -> "others"
        tags.any { it in setOf("个人资料", "日常", "偏好") } -> "about_yin"
        else -> null
    }

    /** A target mutation needs fresh, authorized old and new original evidence.
     * The explicit ID/version is a proposal, not authority over an excluded atom. */
    private suspend fun authorizeCandidateTarget(library: String, actorId: Uuid?, row: AtomCandidate,
        before: MergeAtomState) {
        val archive = requireNotNull(candidateArchive) { "缺少旧原子的来源权限，请另存或重新核对" }
        val readSettings = requireNotNull(candidateSettings) { "缺少旧原子的来源权限，请另存或重新核对" }
        val settings = readSettings()
        val actor = requireNotNull(actorId?.let { settings.getAssistantById(it) }) { "无法核对当前原子的所属角色" }
        require(actor.memoryId == library && actor.enableMemory && !actor.isSecretary)
        val old = before.revision.atom
        val members = galaxy.getGalaxies(library).associateBy { it.id }
        require(old.state == MemoryAtomState.ACTIVE && !old.pinned && before.revision.scope == "library" &&
            before.memberships.all { membership -> members[membership.galaxyId]?.let {
                it.status == "ACTIVE" && it.lockLevel != "FIXED"
            } == true }) { "旧原子或所属星系受保护，不能更新" }
        val excludedWindows = settings.assistants.filter { it.memoryId == library }.flatMap { assistant ->
            archive.observeBranchMetadata(assistant.id).first().mapNotNull { it.join?.archiveId?.toString() }
        }.toSet()
        val guard = RecallIntent("", excludedWindows)
        val scopes = atoms.recallScopes(library)
        require(old.id !in scopes && old.id !in atoms.excludedSources(library, guard) &&
            !guard.maintenanceRestricted(old) && !guard.personal(old)) { "旧原子的来源或范围不允许更新" }
        val oldEdges = before.revision.sources
        val newEdges = row.sources.mapTo(linkedSetOf()) { AtomicMemoryRepository.CHAT_SOURCE to it }
        // A shared library is not blanket permission to change another assistant's
        // original. Check ownership before reading any original text.
        for ((kind, ref) in oldEdges + newEdges) {
            require(kind == AtomicMemoryRepository.CHAT_SOURCE)
            val window = requireNotNull(reviewChatReference(ref)).first
            require(window !in excludedWindows && archive.atomHeader(Uuid.parse(window))?.assistantId == actor.id) {
                "来源已归档、隐藏或属于其他角色，不能更新旧原子"
            }
        }
        val candidate = MemoryAtom(id = "candidate-proof/${UUID.randomUUID()}", memoryId = library,
            statement = row.statement, tags = row.tags, sourceKind = AtomicMemoryRepository.CHAT_SOURCE,
            sourceRef = row.source, sourceExcerpt = evidenceExcerpt(listOf(row)), createdAt = 0, updatedAt = 0)
        val selected = listOf(old, candidate)
        val claims = mutableMapOf<String, ReviewClaimAttribution>()
        val proofs = liveReviewSourceFingerprints(archive, settings, actor, selected,
            mapOf(old.id to oldEdges, candidate.id to newEdges), scopes, excludedWindows,
            claimAuthors = claims, requireModelEnabled = false)
        require(proofs.keys.containsAll(selected.map { it.id }) && sameVerifiedAuthor(selected, claims)) {
            "无法核对新旧原话属于同一说话人，请另存或重新核对"
        }
    }

    /** Automatic attachment is limited to an exact, stable personal preference
     * with no event identity. Reuse the same native source/author gate before
     * enqueueing; the transactional writer checks everything again. */
    suspend fun canAutoAttachStableFact(library: String, actorId: Uuid, row: AtomCandidate): Boolean {
        if (row.action != "merge" || row.target == null || row.confidence < .9 || row.conflict ||
            row.needsInterpretation || row.stamp == null || row.speaker != null ||
            !row.evidence.all { it.stamp != null } ||
            !Regex("^(?:我|隐)(?:不喜欢|喜欢|偏好|习惯|偏爱)").containsMatchIn(row.fact) ||
            Regex("今天|昨天|上次|当时|那次|这次|最近|现在|曾经|改成|变成|\\d{2,}年").containsMatchIn(row.fact)) return false
        return try {
            val before = capture(library, listOf(row.target)).getValue(row.target)
            val old = before.revision.atom
            if (old.updatedAt != row.version || old.statement != row.fact ||
                old.event != null || old.place != null || old.change != null ||
                old.people.isNotEmpty() || old.occurredAt != null ||
                old.negativeFeedbackCount != 0 || !old.tags.any { it == "偏好" || it == "个人资料" || it == "日常" }) false
            else {
                authorizeCandidateTarget(library, actorId, row, before)
                true
            }
        } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
        catch (_: Exception) { false }
    }

    suspend fun commitCandidates(
        library: String,
        rows: List<AtomCandidate>,
        key: String,
        actorId: Uuid? = null,
        acceptLocalSemanticProof: Boolean = false,
        validate: suspend (AtomCandidate) -> Unit,
    ): String = database.withTransaction {
        require(rows.size in 1..200 && key.length in 1..200)
        val fingerprint = atomDigest(JsonInstant.encodeToString(rows))
        val operation = UUID.nameUUIDFromBytes("candidate/$library/$key".toByteArray())
        audit.atomOperationReceipt(library, DADDY_ACTOR_ID, operation.toString())?.let {
            check(it.action == "memory_atom_batch" && it.targetRef == fingerprint) { "批次键已用于其他操作" }
            return@withTransaction operation.toString()
        }
        // Every create has its own authorized source and durable object identity.
        // Equal statements are not permission to find and mutate some old atom,
        // or fold independent speakers/events even inside this batch.
        val existing = rows.mapNotNull { it.target }.distinct()
        val before = capture(library, existing)
        for (row in rows) {
            require(row.statement.isNotBlank() && row.statement.length <= 2000)
            require(row.context.size <= 4 && row.fact.length <= 2000 && extractableMemory(row.fact))
            require(row.evidence.all { it.source.substringBefore('#') == row.source.substringBefore('#') &&
                it.quote.isNotBlank() && extractableMemory(it.quote) })
            require(row.interpretation == null || row.interpretation ==
                supportedInterpretation(row.interpretation, row.statement, row.context.map { it.quote }, row.speaker ?: "隐") ||
                (acceptLocalSemanticProof && row.validLocalInterpretation()))
            require(acceptLocalSemanticProof || row.semanticAuthority == null && row.semanticProof == null)
            require(me.rerere.rikkahub.data.ai.tools.findForbiddenMemoryContent(row.statement) == null)
            require(row.action in setOf("create", "merge", "update"))
            require((row.action == "create") == (row.target == null))
            row.target?.let { id ->
                val original = before.getValue(id).revision
                require(original.atom.updatedAt == row.version && original.atom.state != MemoryAtomState.TOMBSTONED)
                require(
                    original.atom.sourceKind != AtomicMemoryRepository.MARKDOWN_SOURCE && original.scope == "library"
                )
                authorizeCandidateTarget(library, actorId, row, before.getValue(id))
            }
            row.ledgerId?.let { ledgerId ->
                val entry = atoms.getAtom(library, ledgerId)
                require(row.action == "create" && entry?.sourceRef == AIRE_LEDGER_LOCAL &&
                    entry.sourceKind == AtomicMemoryRepository.MARKDOWN_SOURCE && entry.state == MemoryAtomState.ACTIVE) {
                    "账本条目已变化，请跳过旧建议后重新核对"
                }
            }
            validate(row)
        }
        require(rows.filter { it.action == "update" }.all { edit ->
            val same = rows.filter { it.target == edit.target }
            same.count { it.action == "update" } == 1 && same.all { it.fact == edit.fact }
        })
        recordChange(library, fingerprint, "memory_atom_batch", existing, before, operation) { _ ->
            val now = System.currentTimeMillis()
            val result = existing.toMutableSet()
            val placements = mutableMapOf<String, MutableList<String>>()
            for ((index, row) in rows.withIndex()) {
                val group = listOf(row)
                val evidence = AtomicMemoryRepository.CHAT_SOURCE to row.source
                val sources = group.flatMap { it.sources }.mapTo(linkedSetOf()) { AtomicMemoryRepository.CHAT_SOURCE to it }
                val target = row.target
                if (target == null) {
                    val id = UUID.nameUUIDFromBytes("$operation/$index".toByteArray()).toString()
                    val atom = me.rerere.rikkahub.data.model.MemoryAtom(
                        id = id,
                        memoryId = library,
                        statement = row.fact,
                        topic = row.topic?.takeIf { it in evidenceTopics },
                        tags = group.flatMap { it.tags }.distinct(),
                        // The source's sent time is available from its durable
                        // CHAT source edge. It is not the date of the fact/event.
                        occurredAt = null,
                        change = if (group.any { it.ledgerId != null }) "与长期账本对照后保留的聊天原话" else null,
                        sourceKind = evidence.first,
                        sourceRef = evidence.second,
                        sourceExcerpt = evidenceExcerpt(group),
                        createdAt = now,
                        updatedAt = now,
                    )
                    atoms.insertRevision(AtomRevision(atom, sources))
                    category(atom.tags)?.let { placements.getOrPut(it) { mutableListOf() }.add(id) }
                    result += id
                } else {
                    val current = atoms.revision(library, target)
                    val edited = if (row.action ==
                        "update") {
                        current.atom.copy(statement = row.fact, tags = (current.atom.tags + row.tags).distinct(),
                            topic = row.topic?.takeIf { it in evidenceTopics } ?: current.atom.topic,
                            sourceKind = evidence.first, sourceRef = evidence.second, sourceExcerpt = evidenceExcerpt(group))
                    } else {
                        current.atom.copy(sourceExcerpt = evidenceExcerpt(group, current.atom.sourceExcerpt))
                    }
                    atoms.replaceRevision(current.copy(atom = edited, sources = current.sources + sources), current)
                }
            }
            for ((seed, ids) in placements) {
                val dest = galaxy.findBySeedKey(library, seed) ?: continue
                if (dest.status != "ACTIVE" || dest.lockLevel != "OPEN" || (dest.manualHoldUntil ?: 0L) > now) continue
                galaxyService.assign(library, UniverseActor.Auto(DADDY_ACTOR_ID, "consolidation"),
                    ids, dest.id, reason = "按来源窗口的证据标签归类")
            }
            result
        }
    }

    private suspend fun recordChange(
        memoryId: String,
        target: String,
        action: String,
        related: List<String>,
        before: Map<String, MergeAtomState>,
        operation: UUID = UUID.randomUUID(),
        apply: suspend (operationId: String) -> Collection<String>,
    ): String {
        val baseline = AtomMergeSnapshot(before)
        try {
            snapshots.write(operation, baseline)
            check(snapshots.read(operation) == baseline)
            val finished = baseline.copy(after = capture(memoryId, apply(operation.toString())))
            snapshots.write(operation, finished)
            check(snapshots.read(operation) == finished)
            audit.upsertAuditEvent(ActorAuditEventEntity(
                id = operation.toString(), actorId = DADDY_ACTOR_ID, action = action,
                capability = DaddyCapability.MEMORY_WRITE.name, executionSource = "CHAT_TOOL",
                sourceRef = memoryId, targetRef = target, result = "SUCCEEDED",
                detail = JsonInstant.encodeToString(related), occurredAt = System.currentTimeMillis(),
            ))
            return operation.toString()
        } catch (failure: Throwable) {
            snapshots.discard(operation)
            throw failure
        }
    }

    /** Used only by the user-facing recycle operation after its receipt is verified. */
    internal suspend fun finalizeRecycleBatch(memoryId: String, reference: String) {
        val receipt = requireNotNull(audit.atomOperationReceipt(memoryId, DADDY_ACTOR_ID, reference))
        check(receipt.action in setOf("memory_atom_batch", "memory_atom_galaxy_removal") && receipt.result == "SUCCEEDED")
        audit.upsertAuditEvent(receipt.copy(result = "FINALIZED"))
    }

    internal fun discardRecycleSnapshot(reference: String) = snapshots.discard(UUID.fromString(reference))

    suspend fun undo(
        memoryId: String,
        reference: String,
        expectedAction: String,
        validateSource: (
            suspend (String, String) -> Unit
        )? = null
    ): String {
        require(expectedAction != "memory_atom_galaxy_removal")
        return undoScoped(memoryId, reference, expectedAction, null, validateSource)
    }

    // A reviewed edit is a genuine batch receipt, not the separate atom editor's
    // update/delete receipt. Verify its complete original revision inside the
    // same Room transaction as the compare-and-swap restoration.
    internal suspend fun undoReviewSplit(memoryId: String, reference: String,
        validateBefore: suspend (MergeAtomState) -> Unit, validateAfter: suspend (MergeAtomState) -> Unit): String =
        undoScoped(memoryId, reference, "memory_atom_split", null, null, validateBefore, validateAfter, preserveReviewLocks = true)

    internal suspend fun undoReviewMergeOrMove(memoryId: String, reference: String, action: String,
        validateBefore: suspend (MergeAtomState) -> Unit): String {
        require(action in setOf("memory_atom_merge", "memory_atom_batch"))
        return undoScoped(memoryId, reference, action, null, null, validateBefore, preserveReviewLocks = true)
    }

    internal suspend fun undoReviewAtomEdit(memoryId: String, reference: String,
        validateRevision: suspend (AtomRevision) -> Unit): String =
        undoScoped(memoryId, reference, "memory_atom_batch", validateRevision, null, preserveReviewLocks = true)

    internal suspend fun undoDreamChange(library: String, reference: String, action: String,
        validateBefore: suspend (MergeAtomState) -> Unit): String {
        require(action == "memory_atom_batch" || action == "memory_atom_merge")
        return undoScoped(library, reference, action, null, null, validateBefore)
    }

    internal suspend fun undoGalaxyRemoval(memoryId: String, reference: String,
        validateRevision: suspend (AtomRevision) -> Unit, validateSource: suspend (String, String) -> Unit): String =
        undoScoped(memoryId, reference, "memory_atom_galaxy_removal", validateRevision, validateSource)

    private suspend fun undoScoped(memoryId: String, reference: String, expectedAction: String,
        validateRevision: (suspend (AtomRevision) -> Unit)?, validateSource: (suspend (String, String) -> Unit)?,
        validateBefore: (suspend (MergeAtomState) -> Unit)? = null,
        validateAfter: (suspend (MergeAtomState) -> Unit)? = null,
        preserveReviewLocks: Boolean = false): String =
        database.withTransaction {
        val receipt = requireNotNull(audit.atomOperationReceipt(memoryId, DADDY_ACTOR_ID, reference))
        require(
            expectedAction in
                setOf(
                    "memory_atom_merge",
                    "memory_atom_split",
                    "memory_atom_batch",
                    "memory_atom_import",
                    "memory_atom_provenance",
                    "memory_atom_galaxy_removal"
                )
        )
        require(receipt.action == expectedAction && receipt.result == "SUCCEEDED")
        val undoAction = expectedAction.replace("memory_atom_", "memory_atom_undo_")
        audit.restoredAtomChange(memoryId, DADDY_ACTOR_ID, reference, undoAction)?.let { return@withTransaction it }
        val snapshot = snapshots.read(UUID.fromString(reference))
        check(snapshot.after.isNotEmpty() && snapshot.after.keys.containsAll(snapshot.before.keys))
        val current = capture(memoryId, snapshot.after.keys)
        check(current == snapshot.after) { "Atoms, sources or galaxy membership changed since merge" }
        if (preserveReviewLocks) {
            // Preserve any lock predating the operation. A lock created by that
            // exact receipt (e.g. human-confirmed destination) is reversible;
            // an independently added/changed lock cannot pass the CAS above.
            requirePreservedReviewLocks(snapshot.before, current, receipt.targetRef.takeIf { expectedAction == "memory_atom_merge" })
            check(current.all { (id, now) -> now.memberships.filter { it.locked }.all { locked ->
                val prior = snapshot.before[id]?.memberships.orEmpty()
                locked in prior || (expectedAction == "memory_atom_batch" && prior.none { it.galaxyId == locked.galaxyId })
            } }) { "撤回复核不能改写已有锁定归属" }
        }
        if (validateBefore != null) for (saved in snapshot.before.values) validateBefore(saved)
        if (validateAfter != null) for (saved in current.values) validateAfter(saved)
        if (validateRevision != null) for (saved in snapshot.before.values) validateRevision(saved.revision)
        if (expectedAction == "memory_atom_provenance" || validateSource != null) {
            for ((id, saved) in snapshot.before) {
                for ((kind, ref) in saved.revision.sources - current.getValue(id).revision.sources) {
                    requireNotNull(validateSource).invoke(kind, ref)
                }
            }
        }
        val children = snapshot.after.keys - snapshot.before.keys
        if (children.isNotEmpty()) {
            check(children.chunked(400).none { database.objectReferenceDao().referencesMemoryAtoms(it) })
            check(
                atoms.getAtoms(memoryId).none { atom -> atom.id !in children && atom.relations.any { it in children } }
            ) {
                "A retained atom references a split result"
            }
        }
        val originals = snapshot.before.values.map { it.revision.atom.id }.toSet()
        for ((id, prior) in snapshot.before) {
            atoms.validateRelations(memoryId, id, prior.revision.atom.relations.filterNot { it in originals })
            atoms.replaceRevision(prior.revision, current.getValue(id).revision)
        }
        val operation = UUID.randomUUID().toString()
        galaxyService.moveMembershipsForAtomOperation(
            library = memoryId,
            operations =
            children.map { AtomMembershipBridgeOperation.Clear(it) } +
                snapshot.before.map { (id, prior) ->
                    AtomMembershipBridgeOperation.Replace(id, prior.memberships)
                },
            actor = UniverseActor.Aire(DADDY_ACTOR_ID),
            atomOperationId = operation,
        )
        for (id in children) check(atoms.delete(id))
        audit.upsertAuditEvent(ActorAuditEventEntity(
            id = operation, actorId = DADDY_ACTOR_ID, action = undoAction,
            capability = DaddyCapability.MEMORY_WRITE.name, executionSource = "CHAT_TOOL", sourceRef = memoryId,
            targetRef = receipt.targetRef, result = "SUCCEEDED", detail = reference, occurredAt = System.currentTimeMillis(),
        ))
        operation
    }
}
