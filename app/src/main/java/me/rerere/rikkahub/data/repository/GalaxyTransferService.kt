package me.rerere.rikkahub.data.repository

import androidx.room.withTransaction
import java.io.File
import java.util.UUID
import kotlinx.serialization.Serializable
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.*
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore

@Serializable
private data class GalaxyState(val galaxy: MemoryGalaxyEntity, val members: List<MemoryGalaxyMembershipEntity>)

@Serializable
private data class GalaxyChange(
    val library: String, val actor: String, val source: String, val target: String,
    val before: List<GalaxyState>, val after: List<GalaxyState>,
    val affected: List<String> = emptyList(),
)

internal class GalaxyTransferService(private val db: AppDatabase, directory: File) {
    private val dao get() = db.memoryGalaxyDao()
    private val snapshots = EncryptedSnapshotStore(directory, GalaxyChange.serializer())

    private suspend fun capture(library: String, source: String, target: String) =
        capture(library, listOf(source, target))

    private suspend fun capture(library: String, ids: List<String>) =
        ids.mapNotNull { id -> dao.getGalaxy(id)?.let { row ->
            require(row.memoryId == library)
            GalaxyState(row, dao.getMembershipsForGalaxy(id))
        } }

    suspend fun transfer(library: String, actor: String, source: String, target: String?,
                         newName: String?, atomIds: Set<String>?): Pair<String, String> = db.withTransaction {
        val id = UUID.randomUUID()
        val targetId = target ?: UUID.randomUUID().toString()
        require(source != targetId)
        val before = capture(library, source, targetId)
        val from = before.first { it.galaxy.id == source }
        val now = System.currentTimeMillis()
        if (target == null) {
            val name = requireNotNull(newName).trim()
            require(name.isNotEmpty() && dao.findByName(library, name) == null)
            dao.upsertGalaxy(MemoryGalaxyEntity(targetId, library, name, createdByActorId = actor, createdAt = now, updatedAt = now))
        } else require(before.any { it.galaxy.id == target })
        val selected = if (atomIds == null) from.members else from.members.filter { it.atomId in atomIds }.also {
            require(atomIds.isNotEmpty() && it.size == atomIds.size && it.size < from.members.size) { "拆分需选择原星系的一部分成员" }
        }
        for (member in selected) {
            dao.insertMembership(member.copy(galaxyId = targetId, addedByActorId = actor, createdAt = now))
            check(dao.deleteMembership(source, member.atomId) == 1)
        }
        if (atomIds == null) check(dao.deleteGalaxy(source) == 1)
        val change = GalaxyChange(library, actor, source, targetId, before, capture(library, source, targetId))
        snapshots.write(id, change)
        check(snapshots.read(id) == change)
        record(id.toString(), actor, library, "galaxy_transfer", targetId)
        id.toString() to targetId
    }

    /** New topic groups are generated from the live membership of one galaxy. Other groups stay intact. */
    suspend fun plan(library: String, source: String): Map<String, List<String>> = db.withTransaction {
        require(dao.getGalaxy(source)?.memoryId == library)
        val groups = sortedMapOf<String, MutableList<String>>()
        for (member in dao.getMembershipsForGalaxy(source)) {
            val atom = requireNotNull(db.memoryAtomDao().getAtom(member.atomId))
            if (atom.state == "TOMBSTONED") continue
            val label = atom.topic?.trim()?.takeIf { it.isNotEmpty() } ?: "未分类"
            groups.getOrPut(label) { mutableListOf() }.add(atom.id)
        }
        groups
    }

    suspend fun recluster(library: String, actor: String, source: String, expected: Map<String, List<String>>): String =
        db.withTransaction {
            val plan = plan(library, source)
            require(plan == expected && plan.size > 1) { "分组建议已变化，或来源只有一种主题" }
            val original = requireNotNull(dao.getGalaxy(source))
            val labels = plan.keys.toList()
            val ids = labels.map { UUID.randomUUID().toString() }
            val affected = listOf(source) + ids
            val before = capture(library, affected)
            val members = before.single().members.associateBy { it.atomId }
            val now = System.currentTimeMillis()
            for ((index, label) in labels.withIndex()) {
                val id = ids[index]
                val name = original.name + " · " + label
                require(dao.findByName(library, name) == null) { "该主题的星系已存在" }
                dao.upsertGalaxy(MemoryGalaxyEntity(id, library, name, createdByActorId = actor, createdAt = now, updatedAt = now))
                for (atomId in plan.getValue(label)) {
                    check(dao.insertMembership(members.getValue(atomId).copy(galaxyId = id, addedByActorId = actor, createdAt = now)) != -1L)
                    check(dao.deleteMembership(source, atomId) == 1)
                }
            }
            if (dao.getMembershipsForGalaxy(source).isEmpty()) check(dao.deleteGalaxy(source) == 1)
            val key = UUID.randomUUID()
            val snapshot = GalaxyChange(library, actor, source, ids.first(), before, capture(library, affected), affected)
            snapshots.write(key, snapshot)
            check(snapshots.read(key) == snapshot)
            record(key.toString(), actor, library, "galaxy_transfer", source)
            key.toString()
        }

    suspend fun undo(library: String, actor: String, receipt: String) = db.withTransaction {
        val id = UUID.fromString(receipt).toString()
        val change = snapshots.read(UUID.fromString(id))
        check(change.library == library && change.actor == actor)
        check(db.daddyHomeDao().hasGalaxyReceipt(id, actor, library, "galaxy_transfer"))
        val undoId = "undo/$id"
        if (db.daddyHomeDao().hasGalaxyReceipt(undoId, actor, library, "galaxy_transfer_undo")) return@withTransaction
        val affected = change.affected.ifEmpty { listOf(change.source, change.target) }
        check(capture(library, affected) == change.after) { "星系或成员已有变动，保留现状" }
        for (state in change.after) dao.deleteGalaxy(state.galaxy.id)
        for (state in change.before) {
            dao.upsertGalaxy(state.galaxy)
            for (member in state.members) check(dao.insertMembership(member) != -1L)
        }
        check(capture(library, affected) == change.before)
        record(undoId, actor, library, "galaxy_transfer_undo", id)
    }

    private suspend fun record(id: String, actor: String, library: String, action: String, target: String) {
        db.daddyHomeDao().upsertAuditEvent(ActorAuditEventEntity(id = id, actorId = actor, action = action,
            executionSource = "CHAT_TOOL", sourceRef = library, targetRef = target, result = "SUCCEEDED", occurredAt = System.currentTimeMillis()))
    }
}
