package me.rerere.rikkahub.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import me.rerere.rikkahub.data.db.dao.HabitatRoomDAO
import me.rerere.rikkahub.data.db.dao.HabitatRoomObjectWithPlacement
import me.rerere.rikkahub.data.db.entity.HabitatRoomObjectEntity
import me.rerere.rikkahub.data.db.entity.HabitatRoomPlacementEntity
import java.util.UUID

const val HABITAT_COLLECTION_ROOM = "COLLECTION"
const val HABITAT_COLLECTION_SLOTS = 12

class HabitatRoomRepository(
    private val dao: HabitatRoomDAO,
) {
    fun observeObjects(actorId: String = DADDY_ACTOR_ID): Flow<List<HabitatRoomObjectWithPlacement>> =
        dao.observeObjects(actorId)

    suspend fun snapshot(actorId: String = DADDY_ACTOR_ID): List<HabitatRoomObjectWithPlacement> =
        observeObjects(actorId).first()

    suspend fun addObject(
        label: String,
        kind: String,
        source: ObjectRef? = null,
        slotIndex: Int? = null,
        actorId: String = DADDY_ACTOR_ID,
        now: Long = System.currentTimeMillis(),
        id: String = UUID.randomUUID().toString(),
    ): HabitatRoomObjectEntity {
        requireMaintainer(actorId)
        val normalizedLabel = label.trim()
        val normalizedKind = kind.trim().uppercase()
        require(normalizedLabel.isNotEmpty()) { "room object label must not be blank" }
        require(normalizedKind.isNotEmpty()) { "room object kind must not be blank" }

        val slot = slotIndex ?: firstFreeCollectionSlot()
        require(slot in 0 until HABITAT_COLLECTION_SLOTS) { "collection slot must be 0..11" }

        val row = HabitatRoomObjectEntity(
            id = id,
            ownerActorId = actorId,
            kind = normalizedKind,
            label = normalizedLabel,
            sourceAppId = source?.sourceAppId,
            sourceObjectType = source?.objectType,
            sourceObjectId = source?.objectId,
            createdAt = now,
            updatedAt = now,
        )
        dao.addObject(
            row,
            HabitatRoomPlacementEntity(
                objectId = id,
                roomKey = HABITAT_COLLECTION_ROOM,
                slotIndex = slot,
                visible = true,
                updatedAt = now,
            )
        )
        return row
    }

    suspend fun moveObject(
        objectId: String,
        slotIndex: Int,
        actorId: String = DADDY_ACTOR_ID,
        now: Long = System.currentTimeMillis(),
    ) {
        requireMaintainer(actorId)
        require(slotIndex in 0 until HABITAT_COLLECTION_SLOTS) { "collection slot must be 0..11" }
        dao.moveObject(
            objectId = objectId,
            actorId = actorId,
            roomKey = HABITAT_COLLECTION_ROOM,
            slotIndex = slotIndex,
            updatedAt = now,
        )
    }

    suspend fun setVisible(
        objectId: String,
        visible: Boolean,
        actorId: String = DADDY_ACTOR_ID,
        now: Long = System.currentTimeMillis(),
    ) {
        requireMaintainer(actorId)
        dao.setObjectVisible(objectId, actorId, visible, now)
    }

    suspend fun removeObject(
        objectId: String,
        actorId: String = DADDY_ACTOR_ID,
    ) {
        requireMaintainer(actorId)
        check(dao.deleteObject(objectId, actorId) == 1) { "room object not found" }
    }

    private suspend fun firstFreeCollectionSlot(): Int {
        val occupied = dao.getPlacements(HABITAT_COLLECTION_ROOM).mapTo(mutableSetOf()) { it.slotIndex }
        return (0 until HABITAT_COLLECTION_SLOTS).firstOrNull { it !in occupied }
            ?: error("collection room is full")
    }

    private fun requireMaintainer(actorId: String) {
        check(actorId == DADDY_ACTOR_ID) { "Only Aire/Daddy may maintain Habitat room layout" }
    }
}

fun HabitatRoomObjectEntity.sourceRefOrNull(): ObjectRef? {
    val app = sourceAppId ?: return null
    val type = sourceObjectType ?: return null
    val id = sourceObjectId ?: return null
    return ObjectRef(app, type, id)
}
