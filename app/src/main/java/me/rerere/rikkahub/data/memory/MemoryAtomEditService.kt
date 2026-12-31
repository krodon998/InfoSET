package me.rerere.rikkahub.data.memory

import androidx.room.withTransaction
import kotlinx.coroutines.flow.first
import kotlin.uuid.Uuid
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.getAssistantById
import me.rerere.rikkahub.data.repository.AtomQueue
import me.rerere.rikkahub.data.repository.AtomRevision
import me.rerere.rikkahub.data.repository.AtomRecycleProof
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.atomDigest
import me.rerere.rikkahub.data.repository.memoryId
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.ActorAuditEventEntity
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.repository.AtomEditSnapshot
import me.rerere.rikkahub.data.repository.AtomSnapshotStore
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.data.repository.DaddyCapability
import java.util.UUID

internal data class MemoryAtomEditDraft(
    val statement: String,
    val topic: String?,
    val occurredAt: Long?,
    val people: List<String>,
    val place: String?,
    val event: String?,
    val change: String?,
    val reflection: String?,
    val importance: Double?,
    val stability: Double?,
    val confidence: Double?,
    val tags: List<String>,
    val relations: List<String>,
    val pinned: Boolean,
) {
    companion object {
        fun from(atom: MemoryAtom) =
            MemoryAtomEditDraft(
                statement = atom.statement,
                topic = atom.topic,
                occurredAt = atom.occurredAt,
                people = atom.people,
                place = atom.place,
                event = atom.event,
                change = atom.change,
                reflection = atom.reflection,
                importance = atom.importance,
                stability = atom.stability,
                confidence = atom.confidence,
                tags = atom.tags,
                relations = atom.relations,
                pinned = atom.pinned,
            )
    }
}

internal sealed interface MemoryAtomEditResult {
    data class Success(
        val atom: MemoryAtom,
        val operationId: String,
    ) : MemoryAtomEditResult

    data class Conflict(
        val current: MemoryAtom,
        val attempted: MemoryAtomEditDraft,
    ) : MemoryAtomEditResult
}

internal class MemoryAtomEditService(
    private val database: AppDatabase,
    private val repository: AtomicMemoryRepository,
    private val snapshots: AtomSnapshotStore,
    private val settings: SettingsStore,
    private val chats: ConversationRepository,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Human-authored memory; no fabricated conversation ID or timestamp.
     * The optional source note is a local original owned by this newly created atom. */
    suspend fun createManual(
        library: String, owner: String, statement: String, occurredAt: Long?,
        sourceNote: String?, galaxyId: String?, expectedGalaxyRevision: Int?,
        galaxies: me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService,
    ): MemoryAtom = database.withTransaction {
        requireRecycleOwner(library, owner)
        val clean = statement.trim()
        val note = sourceNote?.trim()?.takeIf(String::isNotBlank)
        require(clean.length in 1..4000 && (note?.length ?: 0) <= 4000) { "记忆或来源说明过长" }
        val guard = me.rerere.rikkahub.data.ai.RecallIntent("")
        require(!guard.maintenanceRestricted(clean) && note?.let { !guard.maintenanceRestricted(it) } != false) {
            "此内容不适合写入可召回的记忆"
        }
        val now = clock()
        val id = Uuid.random().toString()
        val atom = MemoryAtom(id, library, clean, occurredAt = occurredAt, sourceKind = "MANUAL",
            sourceRef = id, sourceExcerpt = note, createdAt = now, updatedAt = now)
        repository.upsert(atom)
        if (galaxyId != null) galaxies.assign(library,
            me.rerere.rikkahub.data.memory.universe.UniverseActor.User,
            listOf(id), galaxyId, anchor = true, expectedRevision = requireNotNull(expectedGalaxyRevision),
            reason = "手写记忆")
        val saved = requireNotNull(repository.getAtom(library, id))
        check(saved == atom)
        database.daddyHomeDao().upsertAuditEvent(ActorAuditEventEntity(
            id = UUID.randomUUID().toString(), actorId = USER_ACTOR_ID, action = "memory_atom_create",
            capability = DaddyCapability.MEMORY_WRITE.name, executionSource = EXECUTION_SOURCE,
            sourceRef = library, targetRef = id, result = "SUCCEEDED", detail = owner, occurredAt = now,
        ))
        saved
    }

    suspend fun update(
        memoryId: String,
        atomId: String,
        expectedUpdatedAt: Long,
        draft: MemoryAtomEditDraft,
        reviewActor: String? = null,
    ): MemoryAtomEditResult =
        database.withTransaction {
            val current =
                repository.getAtom(memoryId, atomId)
                    ?: error("memory atom not found")
            if (current.updatedAt != expectedUpdatedAt) {
                return@withTransaction MemoryAtomEditResult.Conflict(current, draft)
            }
            if (current.sourceKind == AtomicMemoryRepository.MARKDOWN_SOURCE) {
                check(current.state != MemoryAtomState.TOMBSTONED)
                val original = MemoryAtomEditDraft.from(current)
                check(draft.copy(tags = original.tags, pinned = original.pinned, importance = original.importance) == original) {
                    "Edit ledger text at its source"
                }
            } else checkEditable(current)
            val statement = draft.statement.trim()
            require(statement.isNotEmpty()) { "statement must not be blank" }
            draft.importance?.let { require(it in 0.0..1.0) }
            draft.stability?.let { require(it in 0.0..1.0) }
            draft.confidence?.let { require(it in 0.0..1.0) }
            val relations = repository.validateRelations(memoryId, atomId, draft.relations)
            val before = repository.revision(memoryId, atomId)
            val next =
                current.copy(
                    statement = statement,
                    topic = draft.topic?.trim()?.takeIf(String::isNotEmpty),
                    occurredAt = draft.occurredAt,
                    people = draft.people.map(String::trim).filter(String::isNotEmpty).distinct(),
                    place = draft.place?.trim()?.takeIf(String::isNotEmpty),
                    event = draft.event?.trim()?.takeIf(String::isNotEmpty),
                    change = draft.change?.trim()?.takeIf(String::isNotEmpty),
                    reflection = draft.reflection?.trim()?.takeIf(String::isNotEmpty),
                    importance = draft.importance,
                    stability = draft.stability,
                    confidence = draft.confidence,
                    tags = draft.tags.map(String::trim).filter(String::isNotEmpty).distinct(),
                    relations = relations,
                    pinned = draft.pinned,
                    // UI edits never take source ownership and never alter recall/lifecycle facts.
                    sourceKind = current.sourceKind,
                    sourceRef = current.sourceRef,
                    sourceExcerpt = current.sourceExcerpt,
                    recallCount = current.recallCount,
                    lastRecalledAt = current.lastRecalledAt,
                    surfaceCount = current.surfaceCount,
                    lastSurfacedAt = current.lastSurfacedAt,
                    activation = current.activation,
                    positiveFeedbackCount = current.positiveFeedbackCount,
                    negativeFeedbackCount = current.negativeFeedbackCount,
                    state = current.state,
                    createdAt = current.createdAt,
                    updatedAt = maxOf(clock(), current.updatedAt + 1),
                )
            val operationId = UUID.randomUUID()
            try {
                repository.upsert(next)
                val after = repository.revision(memoryId, atomId)
                check(after.sources == before.sources) { "UI edit changed atom provenance" }
                val snapshot = AtomEditSnapshot(before = before, after = after)
                snapshots.write(operationId, snapshot)
                check(snapshots.read(operationId) == snapshot)
                database.daddyHomeDao().upsertAuditEvent(
                    ActorAuditEventEntity(
                        id = operationId.toString(),
                        actorId = reviewActor ?: USER_ACTOR_ID,
                        action = ACTION_UPDATE,
                        capability = DaddyCapability.MEMORY_WRITE.name,
                        executionSource = if (reviewActor == null) EXECUTION_SOURCE else "GALAXY_REVIEW",
                        sourceRef = memoryId,
                        targetRef = atomId,
                        result = "SUCCEEDED",
                        detail = null,
                        occurredAt = clock(),
                    )
                )
                MemoryAtomEditResult.Success(after.atom, operationId.toString())
            } catch (failure: Throwable) {
                snapshots.discard(operationId)
                throw failure
            }
        }

    suspend fun delete(
        memoryId: String,
        atomId: String,
        expectedUpdatedAt: Long,
        owner: String? = null,
    ): MemoryAtomEditResult =
        database.withTransaction {
            val current =
                repository.getAtom(memoryId, atomId)
                    ?: error("memory atom not found")
            if (current.updatedAt != expectedUpdatedAt) {
                return@withTransaction MemoryAtomEditResult.Conflict(
                    current = current,
                    attempted = MemoryAtomEditDraft.from(current),
                )
            }
            checkEditable(current)
            val before = repository.revision(memoryId, atomId)
            // New user-facing deletes must be recoverable from currently eligible evidence.
            // Legacy internal callers keep their historical tombstone behavior, without a
            // falsely recoverable receipt.
            val proof = owner?.let { recycleProof(memoryId, it, before) }
            val operationId = UUID.randomUUID()
            try {
                check(repository.delete(atomId)) { "memory atom not found" }
                val after = repository.revision(memoryId, atomId)
                check(after.atom.state == MemoryAtomState.TOMBSTONED)
                val snapshot = AtomEditSnapshot(before = before, after = after, recycle = proof)
                snapshots.write(operationId, snapshot)
                check(snapshots.read(operationId) == snapshot)
                database.daddyHomeDao().upsertAuditEvent(
                    ActorAuditEventEntity(
                        id = operationId.toString(),
                        actorId = USER_ACTOR_ID,
                        action = ACTION_DELETE,
                        capability = DaddyCapability.MEMORY_WRITE.name,
                        executionSource = EXECUTION_SOURCE,
                        sourceRef = memoryId,
                        targetRef = atomId,
                        result = "SUCCEEDED",
                        detail = owner,
                        occurredAt = clock(),
                    )
                )
                MemoryAtomEditResult.Success(after.atom, operationId.toString())
            } catch (failure: Throwable) {
                snapshots.discard(operationId)
                throw failure
            }
        }

    private suspend fun requireRecycleOwner(library: String, owner: String) {
        val actor = requireNotNull(settings.awaitLoaded().getAssistantById(Uuid.parse(owner)))
        require(actor.enableMemory && !actor.isSecretary && actor.memoryId == library) {
            "记忆库范围已变更"
        }
    }

    /** Only a real local manual creation by this owner is a non-chat source.
     * Merged/foreign manual source IDs cannot borrow this proof. */
    internal suspend fun manualSourceProof(library: String, owner: String, revision: AtomRevision): String {
        requireRecycleOwner(library, owner)
        val atom = revision.atom
        require(atom.memoryId == library && atom.sourceKind == "MANUAL" && atom.sourceRef == atom.id &&
            ("MANUAL" to atom.id) in revision.sources && revision.sources.count { it.first == "MANUAL" } == 1)
        require(database.daddyHomeDao().hasManualAtomCreation(library, atom.id, owner)) {
            "手写来源的拥有者无法确认"
        }
        require(!me.rerere.rikkahub.data.ai.RecallIntent("").maintenanceRestricted(atom))
        return atomDigest("${atom.id}/${atom.sourceExcerpt.orEmpty()}")
    }

    // Recompute from actual eligible messages, never revive a snapshot after the
    // original was edited, moved into an archive-only branch, hidden or withdrawn.
    private suspend fun recycleProof(library: String, owner: String, revision: AtomRevision): AtomRecycleProof {
        requireRecycleOwner(library, owner)
        require(revision.atom.memoryId == library && (revision.scope == "library" ||
            revision.scope == "assistant:$owner" ||
            (revision.scope.startsWith("conversation:") && revision.sources.isNotEmpty() &&
                revision.sources.all { it.second.substringBefore('#') == revision.scope.removePrefix("conversation:") }))) {
            "此原子的独立授权范围无法安全恢复"
        }
        val actorId = Uuid.parse(owner)
        val excluded = chats.observeBranchMetadata(actorId).first().mapNotNull { it.join?.archiveId?.toString() }.toSet()
        val guard = me.rerere.rikkahub.data.ai.RecallIntent("", excluded)
        require(!guard.maintenanceRestricted(revision.atom)) { "此记忆不在可恢复范围内" }
        val sourceProof = linkedMapOf<String, String>()
        // Some legacy atoms contain an authentic conversation locator but no
        // message locator or stored source edge. For a human's explicit soft
        // delete, verify ownership of that existing window; do not invent a
        // message or add a source edge. The encrypted revision remains exact.
        val legacyPrimary = revision.atom.sourceRef?.takeIf {
            revision.atom.sourceKind == AtomicMemoryRepository.CHAT_SOURCE && '#' !in it &&
                runCatching { Uuid.parse(it) }.isSuccess
        }?.let { AtomicMemoryRepository.CHAT_SOURCE to it }
        for ((kind, ref) in revision.sources + listOfNotNull(legacyPrimary)) {
            // Manual originals are self-owned, never external chat links. The
            // encrypted before/after snapshot and tombstone CAS protect the
            // local source note. Foreign manual IDs still cannot be restored.
            if (kind == "MANUAL" && ref == revision.atom.id && revision.atom.sourceKind == "MANUAL" &&
                revision.atom.sourceRef == ref) {
                sourceProof["MANUAL:$ref"] = manualSourceProof(library, owner, revision)
                continue
            }
            require(kind == AtomicMemoryRepository.CHAT_SOURCE && ref.substringBefore('#') !in excluded)
            if ('#' !in ref) {
                // Only an actual old locator, owned by this same user/assistant.
                // A missing exact message never falls back to this route.
                val conversationId = Uuid.parse(ref)
                val chat = requireNotNull(chats.getConversationById(conversationId))
                require(chat.assistantId == actorId)
                // This is NOT an original-message proof. Bind only the
                // authentic window identity and its owner. Additional messages
                // are irrelevant; removal/owner or archive permission change
                // makes recomputing this proof fail.
                sourceProof["LEGACY_CHAT:$ref"] = atomDigest("legacy-window-owner:$ref:$owner")
                continue
            }
            val chat = requireNotNull(chats.getConversationById(Uuid.parse(ref.substringBefore('#'))))
            require(chat.assistantId == actorId)
            val text = requireNotNull(AtomQueue.sourceText(chat, ref)) { "原文已撤回或不再可见" }
            sourceProof[ref] = atomDigest("$ref/$text")
        }
        require(revision.atom.sourceKind == null || sourceProof.isNotEmpty()) { "来源无法验证" }
        val membershipDao = database.memoryGalaxyDao()
        val members = membershipDao.getMembershipsForAtom(revision.atom.id).sortedBy { it.galaxyId }
        val homes = members.mapNotNull { member ->
            val galaxy = requireNotNull(membershipDao.getGalaxy(member.galaxyId))
            require(galaxy.memoryId == library)
            galaxy.id.takeIf { galaxy.status == "ACTIVE" }
        }.toSet()
        return AtomRecycleProof(owner, sourceProof, members, homes)
    }

    fun removed(library: String, owner: String) =
        database.daddyHomeDao().removedAtomReceipts(library, owner)

    private suspend fun recycleSnapshot(library: String, owner: String, id: String):
        Pair<ActorAuditEventEntity, AtomEditSnapshot> {
        requireRecycleOwner(library, owner)
        val event = requireNotNull(database.daddyHomeDao().removedAtomReceipt(library, owner, id))
        val snapshot = snapshots.read(UUID.fromString(id))
        require(snapshot.recycle?.owner == owner &&
            snapshot.before.atom.memoryId == library && snapshot.before.atom.id == event.targetRef)
        val current = repository.revision(library, snapshot.before.atom.id)
        check(current == snapshot.after && current.atom.state == MemoryAtomState.TOMBSTONED) {
            "原子已经变化，不能恢复旧版本"
        }
        return event to snapshot
    }

    suspend fun previewRemoved(library: String, owner: String, id: String): String = database.withTransaction {
        val (_, snapshot) = recycleSnapshot(library, owner, id)
        check(recycleProof(library, owner, snapshot.before) == snapshot.recycle) {
            "原文或星系归属已变化，不能恢复"
        }
        snapshot.before.atom.statement
    }

    suspend fun restoreRemoved(library: String, owner: String, id: String) {
        database.withTransaction {
            val (event, snapshot) = recycleSnapshot(library, owner, id)
            check(recycleProof(library, owner, snapshot.before) == snapshot.recycle) {
                "原文或星系归属已变化，不能恢复"
            }
            repository.validateRelations(library, snapshot.before.atom.id, snapshot.before.atom.relations)
            requireRecycleOwner(library, owner)
            repository.replaceRevision(snapshot.before, snapshot.after)
            database.daddyHomeDao().upsertAuditEvent(event.copy(result = "UNDONE"))
        }
        snapshots.discard(UUID.fromString(id))
    }

    suspend fun finalizeRemoved(library: String, owner: String, id: String) {
        database.withTransaction {
            val (event, _) = recycleSnapshot(library, owner, id)
            // The stable tombstone remains; no chat source is deleted.
            database.daddyHomeDao().upsertAuditEvent(event.copy(result = "FINALIZED"))
        }
        snapshots.discard(UUID.fromString(id))
    }

    private fun checkEditable(atom: MemoryAtom) {
        check(atom.memoryId.isNotBlank())
        check(atom.sourceKind != AtomicMemoryRepository.MARKDOWN_SOURCE) {
            "Markdown-projected atoms must be edited through their source file"
        }
        check(atom.state != MemoryAtomState.TOMBSTONED) {
            "A tombstoned memory atom cannot be edited"
        }
    }

    companion object {
        const val USER_ACTOR_ID = "user:self"
        const val EXECUTION_SOURCE = "MEMORY_UNIVERSE_UI"
        const val ACTION_UPDATE = "memory_atom_update"
        const val ACTION_DELETE = "memory_atom_delete"
    }
}
