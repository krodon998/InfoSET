package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.db.dao.TaskDAO
import me.rerere.rikkahub.data.db.entity.TaskEntity

class TaskRepository(private val dao: TaskDAO) {
    fun observeOwned(actor: String) = dao.observeOwned(actor)

    suspend fun create(actor: String, id: String, title: String) {
        val text = title.trim()
        require(actor.isNotBlank() && id.isNotBlank() && text.isNotEmpty())
        val task = TaskEntity(id, actor, text, System.currentTimeMillis(), creationZone = java.time.ZoneId.systemDefault().id)
        if (dao.insert(task) == -1L) check(dao.owned(actor, id)?.title == text)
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

    suspend fun complete(actor: String, id: String) {
        if (dao.complete(actor, id, System.currentTimeMillis()) == 0) {
            check(dao.owned(actor, id)?.completedAt != null)
        }
    }
}
