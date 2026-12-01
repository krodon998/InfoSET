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
const val HABITAT_VAULT_OBJECT_ID = "habitat:structural:vault"
const val HABITAT_VAULT_PLACEMENT_ID = "habitat:placement:vault"
const val HABITAT_VAULT_SOURCE_APP = "infoset.vault"
const val HABITAT_VAULT_SOURCE_TYPE = "entry"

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

    suspend fun ensureStructuralVault(
        now: Long = System.currentTimeMillis(),
    ) {
        val layout = ensurePrimaryLayout(DADDY_ACTOR_ID, now)
        if (dao.getObject(HABITAT_VAULT_OBJECT_ID) != null) return
        dao.addObject(
            row = HabitatRoomObjectEntity(
                id = HABITAT_VAULT_OBJECT_ID,
                ownerActorId = DADDY_ACTOR_ID,
                kind = "PRIVATE_VAULT",
                label = "保险箱",
                createdAt = now,
                updatedAt = now,
            ),
            placement = HabitatRoomPlacementEntity(
                id = HABITAT_VAULT_PLACEMENT_ID,
                layoutId = layout.id,
                objectId = HABITAT_VAULT_OBJECT_ID,
                slotIndex = 100,
                layer = 0,
                visible = true,
                updatedAt = now,
            ),
            link = null,
        )
    }

    suspend fun vaultSourceRef(): ObjectRef? {
        ensureStructuralVault()
        return dao.getLinks(HABITAT_VAULT_OBJECT_ID).firstOrNull { it.linkKind == "PRIMARY" }?.let {
            ObjectRef(it.sourceAppId, it.sourceObjectType, it.sourceObjectId)
        }
    }

    suspend fun bindVaultSource(entryId: String, now: Long = System.currentTimeMillis()) {
        ensureStructuralVault(now)
        linkObject(
            objectId = HABITAT_VAULT_OBJECT_ID,
            source = ObjectRef(HABITAT_VAULT_SOURCE_APP, HABITAT_VAULT_SOURCE_TYPE, entryId),
            actorId = DADDY_ACTOR_ID,
            now = now,
        )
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
        check(objectId != HABITAT_VAULT_OBJECT_ID) { "Structural Vault placement is fixed" }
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
        check(objectId != HABITAT_VAULT_OBJECT_ID) { "Structural Vault visibility is fixed" }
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
        if (objectId == HABITAT_VAULT_OBJECT_ID) {
            check(source.sourceAppId == HABITAT_VAULT_SOURCE_APP && source.objectType == HABITAT_VAULT_SOURCE_TYPE) {
                "Structural Vault may only link a protected Vault entry"
            }
        }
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
        check(objectId != HABITAT_VAULT_OBJECT_ID) { "Structural Vault link is managed by the protected reader" }
        val row = requireNotNull(dao.getObject(objectId)) { "room object not found" }
        check(row.ownerActorId == actorId) { "room object belongs to another actor" }
        check(dao.deleteLink(linkId, objectId) == 1) { "room object link not found" }
    }

    suspend fun removeObject(objectId: String, actorId: String = DADDY_ACTOR_ID) {
        requireMaintainer(actorId)
        check(objectId != HABITAT_VAULT_OBJECT_ID) { "Structural Vault cannot be removed" }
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
