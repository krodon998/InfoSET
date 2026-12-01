package me.rerere.rikkahub.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import me.rerere.rikkahub.data.db.dao.HabitatRoomDAO
import me.rerere.rikkahub.data.db.dao.HabitatRoomObjectBundle
import me.rerere.rikkahub.data.db.entity.HabitatRoomLayoutEntity
import me.rerere.rikkahub.data.db.entity.HabitatRoomObjectEntity
import me.rerere.rikkahub.data.db.entity.HabitatRoomObjectLinkEntity
import me.rerere.rikkahub.data.db.entity.HabitatRoomPlacementEntity
import java.util.UUID

const val HABITAT_PRIMARY_LAYOUT_ID = "habitat:aire:primary"
const val HABITAT_PRIMARY_ROOM_KEY = "aire-room"
const val HABITAT_COLLECTION_SLOTS = 12

class HabitatRoomRepository(
    private val dao: HabitatRoomDAO,
) {
    fun observeRoom(actorId: String = DADDY_ACTOR_ID): Flow<List<HabitatRoomObjectBundle>> =
        dao.observeObjects(actorId)

    suspend fun snapshot(actorId: String = DADDY_ACTOR_ID): List<HabitatRoomObjectBundle> =
        observeRoom(actorId).first()

    suspend fun ensurePrimaryLayout(
        actorId: String = DADDY_ACTOR_ID,
        now: Long = System.currentTimeMillis(),
    ): HabitatRoomLayoutEntity {
        requireMaintainer(actorId)
        dao.getLayout(HABITAT_PRIMARY_LAYOUT_ID)?.let { return it }
        return HabitatRoomLayoutEntity(
            id = HABITAT_PRIMARY_LAYOUT_ID,
            ownerActorId = DADDY_ACTOR_ID,
            roomKey = HABITAT_PRIMARY_ROOM_KEY,
            label = "Aire 的房间",
            createdAt = now,
            updatedAt = now,
        ).also(dao::upsertLayout)
    }

    suspend fun addObject(
        label: String,
        kind: String,
        source: ObjectRef? = null,
        actorId: String = DADDY_ACTOR_ID,
        slotIndex: Int? = null,
        layer: Int = 0,
        now: Long = System.currentTimeMillis(),
        id: String = UUID.randomUUID().toString(),
        placementId: String = UUID.randomUUID().toString(),
        linkId: String = UUID.randomUUID().toString(),
    ): HabitatRoomObjectEntity {
        requireMaintainer(actorId)
        require(label.isNotBlank()) { "label must not be blank" }
        require(kind.isNotBlank()) { "kind must not be blank" }
        val layout = ensurePrimaryLayout(actorId, now)
        val slot = slotIndex ?: firstFreeSlot(layout.id)
        require(slot in 0 until HABITAT_COLLECTION_SLOTS) { "slot must be 0..11" }
        val row = HabitatRoomObjectEntity(
            id = id,
            ownerActorId = DADDY_ACTOR_ID,
            kind = kind.trim().uppercase(),
            label = label.trim(),
            createdAt = now,
            updatedAt = now,
        )
        val placement = HabitatRoomPlacementEntity(
            id = placementId,
            layoutId = layout.id,
            objectId = id,
            slotIndex = slot,
            layer = layer,
            visible = true,
            updatedAt = now,
        )
        val link = source?.let {
            HabitatRoomObjectLinkEntity(
                id = linkId,
                objectId = id,
                sourceAppId = it.sourceAppId,
                sourceObjectType = it.objectType,
                sourceObjectId = it.objectId,
                createdAt = now,
                updatedAt = now,
            )
        }
        dao.addObject(row, placement, link)
        return row
    }

    suspend fun moveObject(
        objectId: String,
        slotIndex: Int,
        layer: Int = 0,
        actorId: String = DADDY_ACTOR_ID,
        now: Long = System.currentTimeMillis(),
    ) {
        requireMaintainer(actorId)
        require(slotIndex in 0 until HABITAT_COLLECTION_SLOTS)
        ensurePrimaryLayout(actorId, now)
        dao.movePlacement(objectId, actorId, HABITAT_PRIMARY_LAYOUT_ID, slotIndex, layer, now)
    }

    suspend fun setVisible(
        objectId: String,
        visible: Boolean,
        actorId: String = DADDY_ACTOR_ID,
        now: Long = System.currentTimeMillis(),
    ) {
        requireMaintainer(actorId)
        dao.setVisible(objectId, actorId, visible, now)
    }

    suspend fun linkObject(
        objectId: String,
        source: ObjectRef,
        actorId: String = DADDY_ACTOR_ID,
        now: Long = System.currentTimeMillis(),
        newLinkId: String = UUID.randomUUID().toString(),
    ): HabitatRoomObjectLinkEntity {
        requireMaintainer(actorId)
        val row = requireNotNull(dao.getObject(objectId)) { "room object not found" }
        check(row.ownerActorId == actorId) { "room object belongs to another actor" }
        val existing = dao.getLinks(objectId).firstOrNull { it.linkKind == "PRIMARY" }
        return HabitatRoomObjectLinkEntity(
            id = existing?.id ?: newLinkId,
            objectId = objectId,
            sourceAppId = source.sourceAppId,
            sourceObjectType = source.objectType,
            sourceObjectId = source.objectId,
            createdAt = existing?.createdAt ?: now,
            updatedAt = now,
        ).also(dao::upsertLink)
    }

    suspend fun unlinkObject(objectId: String, linkId: String, actorId: String = DADDY_ACTOR_ID) {
        requireMaintainer(actorId)
        val row = requireNotNull(dao.getObject(objectId)) { "room object not found" }
        check(row.ownerActorId == actorId) { "room object belongs to another actor" }
        check(dao.deleteLink(linkId, objectId) == 1) { "room object link not found" }
    }

    suspend fun removeObject(objectId: String, actorId: String = DADDY_ACTOR_ID) {
        requireMaintainer(actorId)
        check(dao.deleteObject(objectId, actorId) == 1) { "room object not found" }
    }

    private suspend fun firstFreeSlot(layoutId: String): Int {
        val occupied = dao.getPlacements(layoutId).mapTo(mutableSetOf()) { it.slotIndex }
        return (0 until HABITAT_COLLECTION_SLOTS).firstOrNull { it !in occupied }
            ?: error("collection room is full")
    }

    private fun requireMaintainer(actorId: String) {
        check(actorId == DADDY_ACTOR_ID) { "Only Aire/Daddy may maintain Habitat room layout" }
    }
}
