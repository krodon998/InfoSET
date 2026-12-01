package me.rerere.rikkahub.data.db.dao

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow
import me.rerere.rikkahub.data.db.entity.HabitatRoomObjectEntity
import me.rerere.rikkahub.data.db.entity.HabitatRoomPlacementEntity

data class HabitatRoomObjectWithPlacement(
    @Embedded val objectRow: HabitatRoomObjectEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "object_id",
    )
    val placement: HabitatRoomPlacementEntity?,
)

@Dao
interface HabitatRoomDAO {
    @Transaction
    @Query(
        "SELECT * FROM habitat_room_object " +
            "WHERE owner_actor_id = :actorId ORDER BY updated_at DESC, id"
    )
    fun observeObjects(actorId: String): Flow<List<HabitatRoomObjectWithPlacement>>

    @Query("SELECT * FROM habitat_room_object WHERE id = :id LIMIT 1")
    suspend fun getObject(id: String): HabitatRoomObjectEntity?

    @Query("SELECT * FROM habitat_room_placement WHERE object_id = :objectId LIMIT 1")
    suspend fun getPlacement(objectId: String): HabitatRoomPlacementEntity?

    @Query(
        "SELECT * FROM habitat_room_placement " +
            "WHERE room_key = :roomKey AND slot_index = :slotIndex LIMIT 1"
    )
    suspend fun findPlacement(roomKey: String, slotIndex: Int): HabitatRoomPlacementEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertObject(row: HabitatRoomObjectEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPlacement(row: HabitatRoomPlacementEntity)

    @Query("DELETE FROM habitat_room_object WHERE id = :id AND owner_actor_id = :actorId")
    suspend fun deleteObject(id: String, actorId: String): Int
}
