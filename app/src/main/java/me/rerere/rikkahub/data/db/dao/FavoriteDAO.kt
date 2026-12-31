package me.rerere.rikkahub.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import me.rerere.rikkahub.data.db.entity.FavoriteEntity

data class FavoriteNodeContent(val refKey: String, val title: String, val messages: String, val selected: Int, val refJson: String)

@Dao
interface FavoriteDAO {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(favorite: FavoriteEntity)

    @Query("SELECT * FROM favorites ORDER BY created_at DESC")
    fun listAll(): Flow<List<FavoriteEntity>>

    @Query("SELECT * FROM favorites WHERE type = :type ORDER BY created_at DESC")
    fun listByType(type: String): Flow<List<FavoriteEntity>>

    @Query("""SELECT f.ref_key AS refKey, f.ref_json AS refJson, c.title, n.messages, n.select_index AS selected
        FROM favorites f JOIN message_node n ON n.id = substr(f.ref_key, -36)
            AND f.ref_key = 'node:' || n.conversation_id || ':' || n.id
        JOIN conversationentity c ON c.id = n.conversation_id
        WHERE f.type = 'node'""")
    fun observeFavoriteNodes(): Flow<List<FavoriteNodeContent>>

    @Query("SELECT * FROM favorites WHERE type = 'node' AND ref_key LIKE 'node:' || :conversationId || ':%' ORDER BY id")
    suspend fun favoritesInWindow(conversationId: String): List<FavoriteEntity>

    @Query("SELECT ref_key FROM favorites WHERE type = :type")
    suspend fun getRefKeysByType(type: String): List<String>

    @Query(
        "SELECT substr(ref_key, length('node:' || :conversationId || ':') + 1) FROM favorites WHERE ref_key LIKE 'node:' || :conversationId || ':%'"
    )
    suspend fun getFavoriteNodeIdsOfConversation(conversationId: String): List<String>

    @Query("SELECT ref_key FROM favorites WHERE ref_key IN (:refKeys)")
    suspend fun getExistingRefKeys(refKeys: List<String>): List<String>

    @Query("DELETE FROM favorites WHERE ref_key LIKE 'node:' || :conversationId || ':%'")
    suspend fun deleteNodeFavoritesOfConversation(conversationId: String): Int

    @Query("DELETE FROM favorites WHERE ref_key IN (:refKeys)")
    suspend fun deleteByRefKeys(refKeys: List<String>): Int

    @Query("SELECT * FROM favorites WHERE ref_key = :refKey LIMIT 1")
    suspend fun getByRefKey(refKey: String): FavoriteEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM favorites WHERE ref_key = :refKey)")
    suspend fun existsByRefKey(refKey: String): Boolean

    @Query("DELETE FROM favorites WHERE ref_key = :refKey")
    suspend fun deleteByRefKey(refKey: String): Int

    @Query("DELETE FROM favorites WHERE id = :id")
    suspend fun deleteById(id: String): Int
}
