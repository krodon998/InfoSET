package me.rerere.rikkahub.data.memory

import androidx.room.withTransaction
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
    private val clock: () -> Long = System::currentTimeMillis,
) {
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
                check(draft.copy(tags = original.tags, pinned = original.pinned) == original) {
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
            val operationId = UUID.randomUUID()
            try {
                check(repository.delete(atomId)) { "memory atom not found" }
                val after = repository.revision(memoryId, atomId)
                check(after.atom.state == MemoryAtomState.TOMBSTONED)
                val snapshot = AtomEditSnapshot(before = before, after = after)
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
