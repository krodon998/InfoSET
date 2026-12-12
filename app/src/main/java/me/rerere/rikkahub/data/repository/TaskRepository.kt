package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.db.dao.TaskDAO
import me.rerere.rikkahub.data.db.entity.TaskEntity

class TaskRepository(private val dao: TaskDAO) {
    fun observeOwned(actor: String) = dao.observeOwned(actor)

    fun observeManaged(actor: String) = dao.observeManaged(actor)

    suspend fun snapshotAll(actor: String): List<TaskEntity> = dao.allOwned(actor)

    suspend fun restoreSnapshot(actor: String, expected: List<TaskEntity>, before: List<TaskEntity>) =
        dao.restoreOwnerSnapshot(actor, expected, before, System.currentTimeMillis())

    suspend fun readOwned(actor: String, id: String): TaskEntity? = dao.owned(actor, id)

    suspend fun create(
        actor: String,
        id: String,
        title: String,
        parentId: String? = null,
        createdAt: Long = System.currentTimeMillis(),
        scheduled: java.time.LocalDate? = null,
        due: java.time.LocalDateTime? = null,
        zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
    ) {
        val text = title.trim()
        require(actor.isNotBlank() && id.isNotBlank() && text.isNotEmpty() && createdAt >= 0)
        val dueAt = due?.let {
            require(zone.rules.getValidOffsets(it).isNotEmpty())
            it.atZone(zone).toInstant().toEpochMilli()
        }
        val task = TaskEntity(
            id = id,
            ownerId = actor,
            title = text,
            createdAt = createdAt,
            creationZone = zone.id,
            scheduledFor = scheduled?.toString(),
            dueAt = dueAt,
            parentTaskId = parentId,
        )
        dao.createTask(task)
    }

    suspend fun edit(actor: String, id: String, title: String, scheduled: java.time.LocalDate?, due: java.time.LocalDateTime?, zone: java.time.ZoneId) {
        val task = requireNotNull(dao.owned(actor, id))
        val effectiveZone = task.creationZone?.let(java.time.ZoneId::of) ?: zone
        val text = title.trim()
        require(text.isNotEmpty())
        // Local times inside a DST gap do not describe an instant in this zone.
        val instant = due?.let {
            require(effectiveZone.rules.getValidOffsets(it).isNotEmpty())
            it.atZone(effectiveZone).toInstant().toEpochMilli()
        }
        check(dao.edit(actor, id, text, scheduled?.toString(), instant, effectiveZone.id) == 1)
    }

    suspend fun complete(actor: String, id: String) = dao.setCompleted(actor, id, true, System.currentTimeMillis())

    suspend fun reopen(actor: String, id: String) = dao.setCompleted(actor, id, false, System.currentTimeMillis())

    suspend fun completeBatch(actor: String, ids: List<String>) = dao.setCompletedBatch(actor, ids, true, System.currentTimeMillis())

    suspend fun reopenBatch(actor: String, ids: List<String>) = dao.setCompletedBatch(actor, ids, false, System.currentTimeMillis())

    suspend fun restore(actor: String, id: String) = dao.restoreArchived(actor, id, System.currentTimeMillis())

    suspend fun restoreBatch(actor: String, ids: List<String>) = dao.restoreArchivedBatch(actor, ids, System.currentTimeMillis())

    suspend fun retireBatch(actor: String, ids: List<String>, delete: Boolean) = dao.retireBatch(actor, ids, delete, System.currentTimeMillis())

    suspend fun retire(actor: String, id: String, delete: Boolean) = dao.retire(actor, id, delete, System.currentTimeMillis())
}
