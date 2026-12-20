package me.rerere.rikkahub.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import me.rerere.rikkahub.data.db.entity.LifeRandomDrawEntity
import me.rerere.rikkahub.data.db.entity.LifeRandomPoolEntity
import me.rerere.rikkahub.data.db.entity.LifeRandomPoolMemberEntity

// Join eligibility in SQLite. Large pools should not load the source registry or issue one
// query per reward. DISTINCT keeps a source shared by two selected pools at one ticket.
private const val DRAWABLE = """
    FROM life_random_pool_member m
    JOIN source_object_registry s ON m.source_object_id = s.object_id
    WHERE m.enabled = 1 AND m.pool_id IN (:pools) AND s.document_version > 0
      AND s.state != 'CONFLICT' AND (:previous IS NULL OR m.source_object_id != :previous)
"""

internal const val SKY_HISTORY_LIMIT = 10

@Dao
interface LifeRandomDAO {
    @Query("""DELETE FROM life_random_pool_member WHERE pool_id = :pool AND source_object_id = :id
        AND NOT EXISTS (SELECT 1 FROM life_random_draw WHERE source_object_id = :id)""")
    suspend fun removeUndrawnImport(pool: String, id: String): Int

    @Query("SELECT * FROM life_random_pool ORDER BY adult_only, created_at, pool_id")
    fun observePools(): Flow<List<LifeRandomPoolEntity>>

    @Query("SELECT * FROM life_random_pool ORDER BY adult_only, created_at, pool_id")
    suspend fun allPools(): List<LifeRandomPoolEntity>

    @Query("SELECT * FROM life_random_pool WHERE pool_id = :poolId LIMIT 1")
    suspend fun getPool(poolId: String): LifeRandomPoolEntity?

    @Upsert
    suspend fun upsertPool(pool: LifeRandomPoolEntity)

    @Query("SELECT DISTINCT m.pool_id " + DRAWABLE + " ORDER BY m.pool_id")
    suspend fun drawablePools(pools: List<String>, previous: String?): List<String>

    @Query("SELECT COUNT(DISTINCT m.source_object_id) " + DRAWABLE)
    suspend fun drawableCount(pools: List<String>, previous: String?): Long

    @Query("SELECT DISTINCT m.source_object_id " + DRAWABLE + " ORDER BY m.source_object_id LIMIT 1 OFFSET :position")
    suspend fun drawableAt(pools: List<String>, previous: String?, position: Long): String?

    @Query("SELECT * FROM life_random_pool_member ORDER BY pool_id, source_object_id")
    suspend fun allMembers(): List<LifeRandomPoolMemberEntity>

    @Query("SELECT * FROM life_random_pool_member WHERE source_object_id = :sourceObjectId ORDER BY pool_id")
    suspend fun membersForSource(sourceObjectId: String): List<LifeRandomPoolMemberEntity>

    @Upsert
    suspend fun upsertMember(member: LifeRandomPoolMemberEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertDraw(draw: LifeRandomDrawEntity)

    // draw_id is random. The rowid resolves draws saved in the same millisecond in insertion order.
    @Query("SELECT * FROM life_random_draw ORDER BY drawn_at DESC, rowid DESC LIMIT MIN(MAX(:limit, 0), 10)")
    fun observeHistory(limit: Int = SKY_HISTORY_LIMIT): Flow<List<LifeRandomDrawEntity>>

    @Query("SELECT * FROM life_random_draw WHERE favorite = 1 ORDER BY drawn_at DESC, rowid DESC LIMIT 11 OFFSET :offset")
    fun observeSavedDraws(offset: Int): Flow<List<LifeRandomDrawEntity>>

    // A saved snapshot is also the user's bookmark. Keep it independently of the history window.
    @Query("""DELETE FROM life_random_draw WHERE favorite = 0 AND rowid NOT IN (
        SELECT rowid FROM life_random_draw ORDER BY drawn_at DESC, rowid DESC LIMIT 10
    )""")
    suspend fun trimHistory(): Int

    @Query("SELECT * FROM life_random_draw WHERE draw_id = :drawId LIMIT 1")
    suspend fun getDraw(drawId: String): LifeRandomDrawEntity?

    @Query("UPDATE life_random_draw SET favorite = :favorite WHERE draw_id = :drawId")
    suspend fun setFavorite(drawId: String, favorite: Boolean): Int
}
