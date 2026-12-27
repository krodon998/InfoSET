package me.rerere.rikkahub.data.db.dao

import androidx.room.*
import me.rerere.rikkahub.data.db.entity.TaskTransition
import kotlinx.coroutines.flow.Flow
import me.rerere.rikkahub.data.db.entity.TaskEntity

@Dao
abstract class TaskDAO {
    @Query("SELECT * FROM todo_task WHERE ownerId = :actor AND archivedAt IS NULL AND deletedAt IS NULL ORDER BY createdAt DESC, id")
    abstract fun observeOwned(actor: String): Flow<List<TaskEntity>>

    @Query("SELECT * FROM todo_task WHERE ownerId = :actor AND deletedAt IS NULL ORDER BY createdAt DESC, id")
    abstract fun observeManaged(actor: String): Flow<List<TaskEntity>>

    @Query("SELECT * FROM todo_task WHERE ownerId = :actor ORDER BY id")
    abstract suspend fun allOwned(actor: String): List<TaskEntity>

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
        val days = task.repeatDays ?: 0
        if (done && days > 0 && task.dueAt != null) {
            val zone = task.creationZone ?: "UTC"
            val next = me.rerere.rikkahub.data.repository.nextDue(requireNotNull(task.dueAt),zone,days,now)
            val day = java.time.Instant.ofEpochMilli(next).atZone(java.time.ZoneId.of(zone)).toLocalDate()
            val notice = task.noticeAt?.let { at ->
                if ((task.noticeDays ?: 0) > 0) {
                    me.rerere.rikkahub.data.repository.nextDue(at, zone, checkNotNull(task.noticeDays), now)
                } else null
            }
            update(task.copy(dueAt = next, scheduledFor = day.toString(), noticeAt = notice,
                noticeDays = task.noticeDays.takeIf { notice != null }, alarmTone = task.alarmTone.takeIf { notice != null }))
            append(TaskTransition(taskId=task.id, actor=actor,timestamp=now,action="complete_repeat",source=source))
            return
        }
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
    open suspend fun reviseTask(task: TaskEntity, expected: TaskEntity) {
        check(active(expected.ownerId,expected.id)==expected)
        require(task.id == expected.id && task.ownerId == expected.ownerId)
        update(task)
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

    /** The selected public task must still be the exact row that the caller checked. */
    @Transaction
    open suspend fun setCompletedIfUnchanged(expected: TaskEntity, done: Boolean, now: Long) {
        check(active(expected.ownerId, expected.id) == expected)
        if ((expected.completedAt != null) != done) setCompleted(expected.ownerId, expected.id, done, now)
    }

    // Undo conversion only while the new public row is untouched. Never delete user work.
    @Transaction
    open suspend fun archiveUnchangedTask(expected: TaskEntity, now: Long): Boolean {
        val current = owned(expected.ownerId, expected.id) ?: return false
        if (current.copy(archivedAt = null) != expected ||
            allOwned(expected.ownerId).any { it.parentTaskId == expected.id }) return false
        if (current.archivedAt == null) retire(expected.ownerId, expected.id, false, now)
        return true
    }

    @Transaction
    open suspend fun restoreOwnerSnapshot(
        actor: String,
        expected: List<TaskEntity>,
        before: List<TaskEntity>,
        now: Long,
    ) {
        check(allOwned(actor) == expected) { "Tasks changed after this rollback receipt" }
        require(expected.map { it.id } == before.map { it.id }) { "Task identity set changed" }
        for ((old, current) in before.zip(expected)) {
            if (old != current) {
                update(old)
                append(TaskTransition(taskId = old.id, actor = actor, timestamp = now, action = "rollback", source = "receipt"))
            }
        }
    }

    @Transaction
    open suspend fun setCompletedBatch(actor: String, ids: List<String>, done: Boolean, now: Long) {
        require(ids.isNotEmpty() && ids.size <= 100 && ids.distinct().size == ids.size)
        for (id in ids) setCompleted(actor, id, done, now)
    }

    @Transaction
    open suspend fun restoreArchived(actor: String, id: String, now: Long) {
        val task = requireNotNull(owned(actor, id))
        require(task.deletedAt == null && task.archivedAt != null)
        task.parentTaskId?.let { active(actor, it) }
        update(task.copy(archivedAt = null))
        append(TaskTransition(taskId = id, actor = actor, timestamp = now, action = "restore", source = "manual"))
    }

    @Transaction
    open suspend fun restoreArchivedBatch(actor: String, ids: List<String>, now: Long) {
        require(ids.isNotEmpty() && ids.size <= 100 && ids.distinct().size == ids.size)
        val remaining = ids.toMutableSet()
        while (remaining.isNotEmpty()) {
            var next: String? = null
            for (id in remaining) {
                val parent = requireNotNull(owned(actor, id)).parentTaskId
                if (parent !in remaining) { next = id; break }
            }
            val id = requireNotNull(next) { "Task hierarchy contains a cycle" }
            restoreArchived(actor, id, now)
            remaining.remove(id)
        }
    }

    @Transaction
    open suspend fun retireBatch(actor: String, ids: List<String>, delete: Boolean, now: Long) {
        require(ids.isNotEmpty() && ids.size <= 100 && ids.distinct().size == ids.size)
        val remaining = ids.toMutableSet()
        while (remaining.isNotEmpty()) {
            var leaf: String? = null
            for (id in remaining) {
                if (children(actor, id).none { it.id in remaining }) { leaf = id; break }
            }
            val id = requireNotNull(leaf) { "Task hierarchy contains a cycle" }
            retire(actor, id, delete, now)
            remaining.remove(id)
        }
    }

    @Query("SELECT COUNT(*) FROM todo_task WHERE ownerId = :actor AND parentTaskId = :id AND deletedAt IS NULL")
    protected abstract suspend fun retainedChildren(actor: String, id: String): Int

    @Transaction
    open suspend fun purgeRetired(actor: String, id: String, now: Long) {
        val task = requireNotNull(owned(actor, id))
        check(task.archivedAt != null && task.deletedAt == null && retainedChildren(actor, id) == 0)
        erase(task, actor, id, now)
    }

    private suspend fun erase(task: TaskEntity, actor: String, id: String, now: Long) {
        update(task.copy(deletedAt = now, title = "", noticeAt = null, noticeDays = null, alarmTone = null,
            swatch = null, details = null, repeatDays = null, remindMinutes = null, reminderId = null,
            scheduledFor = null, dueAt = null))
        append(TaskTransition(taskId = id, actor = actor, timestamp = now, action = "delete", source = "manual"))
    }

    @Transaction
    open suspend fun retire(actor: String, id: String, delete: Boolean, now: Long) {
        val task = active(actor, id)
        require(children(actor, id).isEmpty())
        if (delete) return erase(task, actor, id, now)
        update(task.copy(archivedAt = now))
        append(TaskTransition(taskId = id, actor = actor, timestamp = now, action = "archive", source = "manual"))
    }
}

data class TaskReferenceChoice(val id: String, val title: String)
