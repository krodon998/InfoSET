package me.rerere.rikkahub.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import me.rerere.rikkahub.data.db.entity.NavigationOriginEntity

@Dao
interface NavigationOriginDAO {
    @Insert
    suspend fun insert(origin: NavigationOriginEntity)

    @Query("SELECT * FROM navigation_origin WHERE id = :id LIMIT 1")
    suspend fun get(id: String): NavigationOriginEntity?

    @Query(
        "SELECT * FROM navigation_origin WHERE actor_id = :actorId " +
            "ORDER BY created_at DESC, id DESC"
    )
    suspend fun listForActor(actorId: String): List<NavigationOriginEntity>

    @Query(
        "SELECT * FROM navigation_origin WHERE actor_id = :actorId " +
            "ORDER BY created_at DESC, id DESC"
    )
    fun observeForActor(actorId: String): Flow<List<NavigationOriginEntity>>

    @Query(
        "UPDATE navigation_origin SET source_state_json = :sourceStateJson, updated_at = :updatedAt " +
            "WHERE id = :id"
    )
    suspend fun updateSourceState(id: String, sourceStateJson: String, updatedAt: Long): Int

    @Query(
        "UPDATE navigation_origin SET status = :status, updated_at = :updatedAt WHERE id = :id"
    )
    suspend fun updateStatus(id: String, status: String, updatedAt: Long): Int
}
