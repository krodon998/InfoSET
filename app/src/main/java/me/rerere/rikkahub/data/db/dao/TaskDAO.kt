package me.rerere.rikkahub.data.db.dao

import androidx.room.*
import me.rerere.rikkahub.data.db.entity.TaskTransition
import kotlinx.coroutines.flow.Flow
import me.rerere.rikkahub.data.db.entity.TaskEntity

@Dao
abstract class TaskDAO {
    @Query("SELECT * FROM todo_task WHERE ownerId = :actor AND archivedAt IS NULL AND deletedAt IS NULL ORDER BY createdAt DESC, id")
    abstract fun observeOwned(actor: String): Flow<List<TaskEntity>>

    @Query("""UPDATE todo_task SET title = :title, scheduledFor = :scheduled, dueAt = :due,
        creationZone = COALESCE(creationZone, :zone) WHERE ownerId = :actor AND id = :id
        AND archivedAt IS NULL AND deletedAt IS NULL AND (creationZone IS NULL OR creationZone = :zone)""")
    abstract suspend fun edit(actor: String, id: String, title: String, scheduled: String?, due: Long?, zone: String): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insert(task: TaskEntity): Long

    @Query("SELECT * FROM todo_task WHERE ownerId = :actor AND id = :id")
    abstract suspend fun owned(actor: String, id: String): TaskEntity?

    @Query("""SELECT t.id, t.title FROM todo_task t WHERE t.ownerId = :actor
        AND t.archivedAt IS NULL AND t.deletedAt IS NULL AND NOT EXISTS (
            SELECT 1 FROM object_source_state s WHERE s.source_app_id = 'infoset.todo'
            AND s.source_object_type = 'task' AND s.source_object_id = t.id)
        ORDER BY t.createdAt DESC, t.id""")
    abstract fun referenceChoices(actor: String): Flow<List<TaskReferenceChoice>>

    @Update
    protected abstract suspend fun update(task: TaskEntity)

    @Insert
    protected abstract suspend fun append(event: TaskTransition)

    @Query("SELECT * FROM todo_task WHERE ownerId = :actor AND parentTaskId = :parent AND archivedAt IS NULL AND deletedAt IS NULL ORDER BY createdAt, id")
    abstract suspend fun children(actor: String, parent: String): List<TaskEntity>

    private suspend fun active(actor: String, id: String): TaskEntity =
        requireNotNull(owned(actor, id)?.takeIf { it.archivedAt == null && it.deletedAt == null })

    private suspend fun change(task: TaskEntity, done: Boolean, actor: String, now: Long, source: String) {
        if ((task.completedAt != null) == done) return
        update(task.copy(completedAt = now.takeIf { done }, completedBy = actor.takeIf { done }))
        append(TaskTransition(taskId = task.id, actor = actor, timestamp = now,
            action = if (done) "complete" else "reopen", source = source))
    }

    private suspend fun ancestors(parent: String?, done: Boolean, actor: String, now: Long) {
        var id = parent
        val visited = mutableSetOf<String>()
        while (id != null) {
            check(visited.add(id))
            val task = active(actor, id)
            if (done && children(actor, id).any { it.completedAt == null }) return
            change(task, done, actor, now, "child")
            id = task.parentTaskId
        }
    }

    @Transaction
    open suspend fun createTask(task: TaskEntity) {
        require(task.id != task.parentTaskId)
        task.parentTaskId?.let { active(task.ownerId, it) }
        if (insert(task) == -1L) {
            val existing = active(task.ownerId, task.id)
            check(existing.title == task.title && existing.parentTaskId == task.parentTaskId)
            return
        }
        ancestors(task.parentTaskId, false, task.ownerId, task.createdAt)
    }

    @Transaction
    open suspend fun setCompleted(actor: String, id: String, done: Boolean, now: Long) {
        val root = active(actor, id)
        val pending = ArrayDeque<TaskEntity>()
        val visited = mutableSetOf<String>()
        pending.add(root)
        while (pending.isNotEmpty()) {
            val task = pending.removeFirst()
            check(visited.add(task.id))
            change(task, done, actor, now, if (task.id == id) "manual" else "parent")
            if (done) pending.addAll(children(actor, task.id))
        }
        ancestors(root.parentTaskId, done, actor, now)
    }

    @Transaction
    open suspend fun retire(actor: String, id: String, delete: Boolean, now: Long) {
        val task = active(actor, id)
        require(children(actor, id).isEmpty())
        update(if (delete) task.copy(deletedAt = now, title = "", scheduledFor = null, dueAt = null)
            else task.copy(archivedAt = now))
        append(TaskTransition(taskId = id, actor = actor, timestamp = now,
            action = if (delete) "delete" else "archive", source = "manual"))
    }
}

data class TaskReferenceChoice(val id: String, val title: String)
