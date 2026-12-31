package me.rerere.rikkahub.data.db.dao

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import me.rerere.rikkahub.data.db.entity.HabitatRoomLayoutEntity
import me.rerere.rikkahub.data.db.entity.HabitatRoomObjectEntity
import me.rerere.rikkahub.data.db.entity.HabitatRoomObjectLinkEntity
import me.rerere.rikkahub.data.db.entity.HabitatRoomPlacementEntity

data class HabitatRoomObjectBundle(
    @Embedded val objectRow: HabitatRoomObjectEntity,
    @Relation(parentColumn = "id", entityColumn = "object_id")
    val placements: List<HabitatRoomPlacementEntity>,
    @Relation(parentColumn = "id", entityColumn = "object_id")
    val links: List<HabitatRoomObjectLinkEntity>,
) {
    val placement: HabitatRoomPlacementEntity?
        get() = placements.singleOrNull()
}

@Dao
interface HabitatRoomDAO {
    @Query("SELECT * FROM habitat_room_layout WHERE id = :id LIMIT 1")
    suspend fun getLayout(id: String): HabitatRoomLayoutEntity?

    @Query("SELECT * FROM habitat_room_layout WHERE owner_actor_id = :actorId ORDER BY updated_at DESC")
    fun observeLayouts(actorId: String): Flow<List<HabitatRoomLayoutEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertLayoutIfAbsent(layout: HabitatRoomLayoutEntity)

    @Transaction
    @Query(
        "SELECT * FROM habitat_room_object WHERE owner_actor_id = :actorId " +
            "ORDER BY favorite DESC, acquired_at DESC, updated_at DESC, id"
    )
    fun observeObjects(actorId: String): Flow<List<HabitatRoomObjectBundle>>

    @Query("SELECT * FROM habitat_room_object WHERE id = :id LIMIT 1")
    suspend fun getObject(id: String): HabitatRoomObjectEntity?

    @Query("SELECT * FROM habitat_room_placement WHERE object_id = :objectId LIMIT 1")
    suspend fun getPlacementForObject(objectId: String): HabitatRoomPlacementEntity?

    @Query(
        "SELECT * FROM habitat_room_placement WHERE layout_id = :layoutId " +
            "AND container_key = :containerKey AND slot_index = :slotIndex LIMIT 1"
    )
    suspend fun findPlacement(layoutId: String, containerKey: String, slotIndex: Int): HabitatRoomPlacementEntity?

    @Query(
        "SELECT * FROM habitat_room_placement WHERE layout_id = :layoutId " +
            "ORDER BY container_key, slot_index, layer, id"
    )
    suspend fun getPlacements(layoutId: String): List<HabitatRoomPlacementEntity>

    @Query("SELECT * FROM habitat_room_object_link WHERE object_id = :objectId ORDER BY created_at, id")
    suspend fun getLinks(objectId: String): List<HabitatRoomObjectLinkEntity>

    @Upsert suspend fun upsertObject(row: HabitatRoomObjectEntity)
    @Upsert suspend fun upsertPlacement(row: HabitatRoomPlacementEntity)
    @Upsert suspend fun upsertLink(row: HabitatRoomObjectLinkEntity)

    @Query("DELETE FROM habitat_room_object_link WHERE id = :id AND object_id = :objectId")
    suspend fun deleteLink(id: String, objectId: String): Int

    @Query("DELETE FROM habitat_room_object WHERE id = :id AND owner_actor_id = :actorId")
    suspend fun deleteObject(id: String, actorId: String): Int

    @Transaction
    suspend fun ensureFixedObject(row: HabitatRoomObjectEntity, placement: HabitatRoomPlacementEntity) {
        if (getObject(row.id) == null) addObject(row, placement, null)
    }

    @Transaction
    suspend fun savePrimaryLink(link: HabitatRoomObjectLinkEntity): HabitatRoomObjectLinkEntity {
        val existing = getLinks(link.objectId).firstOrNull { it.linkKind == link.linkKind }
        val saved = existing?.let { link.copy(id = it.id, createdAt = it.createdAt) } ?: link
        upsertLink(saved)
        return saved
    }

    @Transaction
    suspend fun addObject(
        row: HabitatRoomObjectEntity,
        placement: HabitatRoomPlacementEntity,
        link: HabitatRoomObjectLinkEntity?,
    ) {
        check(findPlacement(placement.layoutId, placement.containerKey, placement.slotIndex) == null) {
            "room container slot is occupied"
        }
        upsertObject(row)
        upsertPlacement(placement)
        if (link != null) upsertLink(link)
    }

    @Transaction
    suspend fun movePlacement(
        objectId: String,
        actorId: String,
        layoutId: String,
        containerKey: String,
        slotIndex: Int,
        layer: Int,
        updatedAt: Long,
    ) {
        val row = requireNotNull(getObject(objectId)) { "room object not found" }
        check(row.ownerActorId == actorId) { "room object belongs to another actor" }
        val occupied = findPlacement(layoutId, containerKey, slotIndex)
        check(occupied == null || occupied.objectId == objectId) { "room container slot is occupied" }
        val current = requireNotNull(getPlacementForObject(objectId)) { "room object has no placement" }
        upsertPlacement(current.copy(layoutId = layoutId, containerKey = containerKey, slotIndex = slotIndex, layer = layer, updatedAt = updatedAt))
        upsertObject(row.copy(updatedAt = updatedAt))
    }

    @Transaction
    suspend fun setVisible(objectId: String, actorId: String, visible: Boolean, updatedAt: Long) {
        val row = requireNotNull(getObject(objectId)) { "room object not found" }
        check(row.ownerActorId == actorId) { "room object belongs to another actor" }
        val current = requireNotNull(getPlacementForObject(objectId)) { "room object has no placement" }
        upsertPlacement(current.copy(visible = visible, updatedAt = updatedAt))
        upsertObject(row.copy(updatedAt = updatedAt))
    }

    @Transaction
    suspend fun setCollectionState(
        objectId: String,
        actorId: String,
        layoutId: String,
        containerKey: String,
        slotIndex: Int,
        layer: Int,
        visible: Boolean,
        displayState: String,
        updatedAt: Long,
    ) {
        val row = requireNotNull(getObject(objectId)) { "room object not found" }
        check(row.ownerActorId == actorId) { "room object belongs to another actor" }
        val occupied = findPlacement(layoutId, containerKey, slotIndex)
        check(occupied == null || occupied.objectId == objectId) { "room container slot is occupied" }
        val current = requireNotNull(getPlacementForObject(objectId)) { "room object has no placement" }
        upsertPlacement(current.copy(layoutId = layoutId, containerKey = containerKey, slotIndex = slotIndex, layer = layer, visible = visible, updatedAt = updatedAt))
        upsertObject(row.copy(displayState = displayState, updatedAt = updatedAt))
    }

    @Transaction
    suspend fun setFavorite(objectId: String, actorId: String, favorite: Boolean, updatedAt: Long) {
        val row = requireNotNull(getObject(objectId)) { "room object not found" }
        check(row.ownerActorId == actorId) { "room object belongs to another actor" }
        upsertObject(row.copy(favorite = favorite, updatedAt = updatedAt))
    }

    @Transaction
    suspend fun setNote(objectId: String, actorId: String, note: String?, updatedAt: Long) {
        val row = requireNotNull(getObject(objectId)) { "room object not found" }
        check(row.ownerActorId == actorId) { "room object belongs to another actor" }
        upsertObject(row.copy(aireNote = note, updatedAt = updatedAt))
    }

    @Transaction
    suspend fun setDescription(objectId: String, actorId: String, description: String?, updatedAt: Long) {
        val row = requireNotNull(getObject(objectId)) { "room object not found" }
        check(row.ownerActorId == actorId) { "room object belongs to another actor" }
        upsertObject(row.copy(description = description, updatedAt = updatedAt))
    }
}
