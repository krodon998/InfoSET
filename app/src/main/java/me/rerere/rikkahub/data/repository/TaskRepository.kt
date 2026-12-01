package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.db.dao.TaskDAO
import me.rerere.rikkahub.data.db.entity.TaskEntity

class TaskRepository(private val dao: TaskDAO) {
    fun observeOwned(actor: String) = dao.observeOwned(actor)

    suspend fun create(actor: String, id: String, title: String) {
        val text = title.trim()
        require(actor.isNotBlank() && id.isNotBlank() && text.isNotEmpty())
        val task = TaskEntity(id, actor, text, System.currentTimeMillis())
        if (dao.insert(task) == -1L) check(dao.owned(actor, id)?.title == text)
    }

    suspend fun complete(actor: String, id: String) {
        if (dao.complete(actor, id, System.currentTimeMillis()) == 0) {
            check(dao.owned(actor, id)?.completedAt != null)
        }
    }
}
