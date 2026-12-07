package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.db.dao.TaskDAO
import me.rerere.rikkahub.data.db.entity.TaskEntity

class TaskRepository(private val dao: TaskDAO) {
    fun observeOwned(actor: String) = dao.observeOwned(actor)

    suspend fun readOwned(actor: String, id: String): TaskEntity? = dao.owned(actor, id)

    suspend fun create(actor: String, id: String, title: String, parentId: String? = null) {
        val text = title.trim()
        require(actor.isNotBlank() && id.isNotBlank() && text.isNotEmpty())
        val task = TaskEntity(id, actor, text, System.currentTimeMillis(), creationZone = java.time.ZoneId.systemDefault().id, parentTaskId = parentId)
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

    suspend fun retire(actor: String, id: String, delete: Boolean) = dao.retire(actor, id, delete, System.currentTimeMillis())
}
