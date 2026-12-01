package me.rerere.rikkahub.data.db.dao

import androidx.room.*
import kotlinx.coroutines.flow.Flow
import me.rerere.rikkahub.data.db.entity.TaskEntity

@Dao
interface TaskDAO {
    @Query("SELECT * FROM todo_task WHERE ownerId = :actor ORDER BY createdAt DESC, id")
    fun observeOwned(actor: String): Flow<List<TaskEntity>>

    @Query("""UPDATE todo_task SET title = :title, scheduledFor = :scheduled, dueAt = :due,
        creationZone = COALESCE(creationZone, :zone) WHERE ownerId = :actor AND id = :id
        AND (creationZone IS NULL OR creationZone = :zone)""")
    suspend fun edit(actor: String, id: String, title: String, scheduled: String?, due: Long?, zone: String): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(task: TaskEntity): Long

    @Query("SELECT * FROM todo_task WHERE ownerId = :actor AND id = :id")
    suspend fun owned(actor: String, id: String): TaskEntity?

    @Query("UPDATE todo_task SET completedAt = :now, completedBy = :actor WHERE id = :id AND ownerId = :actor AND completedAt IS NULL")
    suspend fun complete(actor: String, id: String, now: Long): Int
}
