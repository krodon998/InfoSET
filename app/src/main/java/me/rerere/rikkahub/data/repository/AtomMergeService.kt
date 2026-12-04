package me.rerere.rikkahub.data.repository

import androidx.room.withTransaction
import java.io.File
import java.util.UUID
import kotlinx.serialization.Serializable
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.ActorAuditEventEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore
import me.rerere.rikkahub.utils.JsonInstant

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
    directory: File,
) {
    private val snapshots = EncryptedSnapshotStore(directory, AtomMergeSnapshot.serializer())
    private val galaxy get() = database.memoryGalaxyDao()
    private val audit get() = database.daddyHomeDao()

    private suspend fun capture(memoryId: String, ids: Collection<String>): Map<String, MergeAtomState> =
        ids.associateWith { id -> MergeAtomState(atoms.revision(memoryId, id), galaxy.getMembershipsForAtom(id)) }

    suspend fun merge(memoryId: String, target: String, donors: List<String>, statement: String): String = database.withTransaction {
        require(statement.isNotBlank() && donors.isNotEmpty() && target !in donors && donors.distinct() == donors)
        check(donors.chunked(400).none { database.objectReferenceDao().referencesMemoryAtoms(it) }) {
            "Another object references a donor atom"
        }
        val inputs = (listOf(target) + donors).toSet()
        val all = atoms.getAtoms(memoryId)
        val linked = all.filter { atom -> atom.id !in inputs && atom.state != MemoryAtomState.TOMBSTONED && atom.relations.any { it in donors } }
        val before = capture(memoryId, inputs + linked.map { it.id })
        require(before.values.none {
            it.revision.atom.state == MemoryAtomState.TOMBSTONED || it.revision.atom.sourceKind == AtomicMemoryRepository.MARKDOWN_SOURCE
        }) { "Merge requires editable atoms and relations" }
        val original = before.getValue(target).revision
        val revisions = inputs.map { before.getValue(it).revision }
        val merged = original.atom.copy(
            statement = statement.trim(),
            tags = revisions.flatMap { it.atom.tags }.distinct(),
            people = revisions.flatMap { it.atom.people }.distinct(),
            relations = revisions.flatMap { it.atom.relations }.filterNot { it in inputs }.distinct(),
            pinned = revisions.any { it.atom.pinned },
        )
        atoms.validateRelations(memoryId, target, merged.relations)
        recordChange(memoryId, target, "memory_atom_merge", donors, before) {
            atoms.replaceRevision(AtomRevision(merged, revisions.flatMap { it.sources }.toSet()), original)
            linked.forEach { atom ->
                atoms.upsert(atom.copy(relations = atom.relations.map { if (it in donors) target else it }.distinct(),
                    updatedAt = maxOf(System.currentTimeMillis(), atom.updatedAt + 1)))
            }
            donors.forEach { id ->
                before.getValue(id).memberships.forEach { galaxy.insertMembership(it.copy(atomId = target)) }
                galaxy.deleteMembershipsForAtom(id)
                check(atoms.delete(id))
            }
            before.keys
        }
    }

    suspend fun split(memoryId: String, target: String, statements: List<String>): String = database.withTransaction {
        require(statements.size >= 2 && statements.none { it.isBlank() })
        val before = capture(memoryId, listOf(target))
        val original = before.getValue(target)
        val parent = original.revision.atom
        require(parent.state != MemoryAtomState.TOMBSTONED && parent.sourceKind != AtomicMemoryRepository.MARKDOWN_SOURCE)
        val children = statements.drop(1).map { UUID.randomUUID().toString() }
        recordChange(memoryId, target, "memory_atom_split", children, before) {
            atoms.replaceRevision(original.revision.copy(atom = parent.copy(statement = statements.first().trim())), original.revision)
            children.zip(statements.drop(1)).forEach { (id, statement) ->
                val now = System.currentTimeMillis()
                val child = parent.copy(id = id, statement = statement.trim(), createdAt = now, updatedAt = now,
                    recallCount = 0, lastRecalledAt = null, surfaceCount = 0, lastSurfacedAt = null,
                    positiveFeedbackCount = 0, negativeFeedbackCount = 0)
                atoms.upsert(child)
                atoms.replaceRevision(AtomRevision(child, original.revision.sources), atoms.revision(memoryId, id))
                original.memberships.forEach { galaxy.insertMembership(it.copy(atomId = id)) }
            }
            listOf(target) + children
        }
    }

    private suspend fun recordChange(
        memoryId: String, target: String, action: String, related: List<String>, before: Map<String, MergeAtomState>,
        apply: suspend () -> Collection<String>,
    ): String {
        val operation = UUID.randomUUID()
        val baseline = AtomMergeSnapshot(before)
        try {
            snapshots.write(operation, baseline)
            check(snapshots.read(operation) == baseline)
            val finished = baseline.copy(after = capture(memoryId, apply()))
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

    suspend fun undo(memoryId: String, reference: String, expectedAction: String): String = database.withTransaction {
        val receipt = requireNotNull(audit.atomOperationReceipt(memoryId, DADDY_ACTOR_ID, reference))
        require(expectedAction == "memory_atom_merge" || expectedAction == "memory_atom_split")
        require(receipt.action == expectedAction && receipt.result == "SUCCEEDED")
        val undoAction = if (expectedAction == "memory_atom_merge") "memory_atom_undo_merge" else "memory_atom_undo_split"
        audit.restoredAtomChange(memoryId, DADDY_ACTOR_ID, reference, undoAction)?.let { return@withTransaction it }
        val snapshot = snapshots.read(UUID.fromString(reference))
        check(snapshot.after.isNotEmpty() && snapshot.after.keys.containsAll(snapshot.before.keys))
        val current = capture(memoryId, snapshot.after.keys)
        check(current == snapshot.after) { "Atoms, sources or galaxy membership changed since merge" }
        val children = snapshot.after.keys - snapshot.before.keys
        if (children.isNotEmpty()) {
            check(children.chunked(400).none { database.objectReferenceDao().referencesMemoryAtoms(it) })
            check(atoms.getAtoms(memoryId).none { atom -> atom.id !in children && atom.relations.any { it in children } }) {
                "A retained atom references a split result"
            }
            for (id in children) {
                galaxy.deleteMembershipsForAtom(id)
                check(atoms.delete(id))
            }
        }
        val originals = snapshot.before.values.map { it.revision.atom.id }.toSet()
        for ((id, prior) in snapshot.before) {
            atoms.validateRelations(memoryId, id, prior.revision.atom.relations.filterNot { it in originals })
            atoms.replaceRevision(prior.revision, current.getValue(id).revision)
            galaxy.replaceAtomMemberships(id, prior.memberships)
        }
        val operation = UUID.randomUUID().toString()
        audit.upsertAuditEvent(ActorAuditEventEntity(
            id = operation, actorId = DADDY_ACTOR_ID, action = undoAction,
            capability = DaddyCapability.MEMORY_WRITE.name, executionSource = "CHAT_TOOL", sourceRef = memoryId,
            targetRef = receipt.targetRef, result = "SUCCEEDED", detail = reference, occurredAt = System.currentTimeMillis(),
        ))
        operation
    }
}
