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
const val HABITAT_DISPLAY_SLOTS = 12
const val HABITAT_COLLECTION_SLOTS = 48
const val HABITAT_VAULT_OBJECT_ID = "habitat:structural:vault"
const val HABITAT_VAULT_PLACEMENT_ID = "habitat:placement:vault"
const val HABITAT_VAULT_SOURCE_APP = "infoset.vault"
const val HABITAT_VAULT_SOURCE_TYPE = "entry"

object HabitatContainers {
    const val DISPLAY_RACK = "DISPLAY_RACK"
    const val DRAWER = "DRAWER"
    const val CABINET = "CABINET"
    const val WORKBENCH = "WORKBENCH"
    const val ARCHIVE = "ARCHIVE"
    const val STRUCTURE = "STRUCTURE"
    val collection = setOf(DISPLAY_RACK, DRAWER, CABINET, WORKBENCH, ARCHIVE)
}

object HabitatDisplayStates {
    const val DISPLAYED = "DISPLAYED"
    const val STORED = "STORED"
    const val ARCHIVED = "ARCHIVED"
    val all = setOf(DISPLAYED, STORED, ARCHIVED)
}

class HabitatRoomRepository(private val dao: HabitatRoomDAO) {
    fun observeRoom(actorId: String = DADDY_ACTOR_ID): Flow<List<HabitatRoomObjectBundle>> = dao.observeObjects(actorId)
    suspend fun snapshot(actorId: String = DADDY_ACTOR_ID): List<HabitatRoomObjectBundle> = observeRoom(actorId).first()

    suspend fun ensurePrimaryLayout(actorId: String = DADDY_ACTOR_ID, now: Long = System.currentTimeMillis()): HabitatRoomLayoutEntity {
        requireMaintainer(actorId)
        dao.getLayout(HABITAT_PRIMARY_LAYOUT_ID)?.let { return it }
        val layout = HabitatRoomLayoutEntity(HABITAT_PRIMARY_LAYOUT_ID, DADDY_ACTOR_ID, HABITAT_PRIMARY_ROOM_KEY, "Aire 的房间", now, now)
        dao.insertLayoutIfAbsent(layout)
        return checkNotNull(dao.getLayout(layout.id))
    }

    suspend fun ensureStructuralVault(now: Long = System.currentTimeMillis()) {
        val layout = ensurePrimaryLayout(DADDY_ACTOR_ID, now)
        dao.ensureFixedObject(
            HabitatRoomObjectEntity(
                id = HABITAT_VAULT_OBJECT_ID,
                ownerActorId = DADDY_ACTOR_ID,
                kind = "PRIVATE_VAULT",
                label = "保险箱",
                acquiredAt = now,
                displayState = HabitatDisplayStates.DISPLAYED,
                createdAt = now,
                updatedAt = now,
            ),
            HabitatRoomPlacementEntity(
                id = HABITAT_VAULT_PLACEMENT_ID,
                layoutId = layout.id,
                objectId = HABITAT_VAULT_OBJECT_ID,
                containerKey = HabitatContainers.STRUCTURE,
                slotIndex = 0,
                updatedAt = now,
            ),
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
        dao.savePrimaryLink(
            HabitatRoomObjectLinkEntity(
                id = UUID.randomUUID().toString(),
                objectId = HABITAT_VAULT_OBJECT_ID,
                sourceAppId = HABITAT_VAULT_SOURCE_APP,
                sourceObjectType = HABITAT_VAULT_SOURCE_TYPE,
                sourceObjectId = entryId,
                createdAt = now,
                updatedAt = now,
            )
        )
    }

    suspend fun addObject(
        label: String,
        kind: String,
        source: ObjectRef? = null,
        description: String? = null,
        aireNote: String? = null,
        favorite: Boolean = false,
        actorId: String = DADDY_ACTOR_ID,
        containerKey: String = HabitatContainers.DISPLAY_RACK,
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
        val container = requireCollectionContainer(containerKey)
        val slot = slotIndex ?: firstFreeSlot(layout.id, container)
        requireSlot(container, slot)
        val state = when (container) {
            HabitatContainers.ARCHIVE -> HabitatDisplayStates.ARCHIVED
            HabitatContainers.DRAWER, HabitatContainers.CABINET -> HabitatDisplayStates.STORED
            else -> HabitatDisplayStates.DISPLAYED
        }
        val row = HabitatRoomObjectEntity(
            id = id,
            ownerActorId = DADDY_ACTOR_ID,
            kind = kind.trim().uppercase(),
            label = label.trim(),
            description = description.cleanOptional(),
            acquiredAt = now,
            aireNote = aireNote.cleanOptional(),
            favorite = favorite,
            displayState = state,
            createdAt = now,
            updatedAt = now,
        )
        val placement = HabitatRoomPlacementEntity(
            id = placementId,
            layoutId = layout.id,
            objectId = id,
            containerKey = container,
            slotIndex = slot,
            layer = layer,
            visible = state == HabitatDisplayStates.DISPLAYED,
            updatedAt = now,
        )
        val link = source?.let {
            HabitatRoomObjectLinkEntity(linkId, id, sourceAppId = it.sourceAppId, sourceObjectType = it.objectType, sourceObjectId = it.objectId, createdAt = now, updatedAt = now)
        }
        dao.addObject(row, placement, link)
        return row
    }

    suspend fun moveObject(
        objectId: String,
        slotIndex: Int,
        containerKey: String? = null,
        layer: Int = 0,
        actorId: String = DADDY_ACTOR_ID,
        now: Long = System.currentTimeMillis(),
    ) {
        requireMaintainer(actorId)
        check(objectId != HABITAT_VAULT_OBJECT_ID) { "Structural Vault placement is fixed" }
        val current = requireNotNull(dao.getPlacementForObject(objectId)) { "room object has no placement" }
        val container = requireCollectionContainer(containerKey ?: current.containerKey)
        requireSlot(container, slotIndex)
        ensurePrimaryLayout(actorId, now)
        dao.movePlacement(objectId, actorId, HABITAT_PRIMARY_LAYOUT_ID, container, slotIndex, layer, now)
    }

    suspend fun setCollectionState(
        objectId: String,
        containerKey: String,
        displayState: String,
        visible: Boolean,
        actorId: String = DADDY_ACTOR_ID,
        now: Long = System.currentTimeMillis(),
    ) {
        requireMaintainer(actorId)
        check(objectId != HABITAT_VAULT_OBJECT_ID) { "Structural Vault state is fixed" }
        val container = requireCollectionContainer(containerKey)
        val state = displayState.trim().uppercase().also { require(it in HabitatDisplayStates.all) { "unsupported display state" } }
        val current = requireNotNull(dao.getPlacementForObject(objectId)) { "room object has no placement" }
        val keepSlot = current.containerKey == container && current.slotIndex in 0 until capacity(container)
        val slot = if (keepSlot) current.slotIndex else firstFreeSlot(HABITAT_PRIMARY_LAYOUT_ID, container, objectId)
        dao.setCollectionState(objectId, actorId, HABITAT_PRIMARY_LAYOUT_ID, container, slot, current.layer, visible, state, now)
    }

    suspend fun setVisible(objectId: String, visible: Boolean, actorId: String = DADDY_ACTOR_ID, now: Long = System.currentTimeMillis()) {
        requireMaintainer(actorId)
        check(objectId != HABITAT_VAULT_OBJECT_ID) { "Structural Vault visibility is fixed" }
        dao.setVisible(objectId, actorId, visible, now)
    }

    suspend fun setFavorite(objectId: String, favorite: Boolean, actorId: String = DADDY_ACTOR_ID, now: Long = System.currentTimeMillis()) {
        requireMaintainer(actorId)
        check(objectId != HABITAT_VAULT_OBJECT_ID) { "Structural Vault cannot be favorited" }
        dao.setFavorite(objectId, actorId, favorite, now)
    }

    suspend fun setNote(objectId: String, note: String?, actorId: String = DADDY_ACTOR_ID, now: Long = System.currentTimeMillis()) {
        requireMaintainer(actorId)
        check(objectId != HABITAT_VAULT_OBJECT_ID) { "Structural Vault note is managed separately" }
        dao.setNote(objectId, actorId, note.cleanOptional(), now)
    }

    suspend fun setDescription(objectId: String, description: String?, actorId: String = DADDY_ACTOR_ID, now: Long = System.currentTimeMillis()) {
        requireMaintainer(actorId)
        check(objectId != HABITAT_VAULT_OBJECT_ID) { "Structural Vault description is fixed" }
        dao.setDescription(objectId, actorId, description.cleanOptional(), now)
    }

    suspend fun linkObject(objectId: String, source: ObjectRef, actorId: String = DADDY_ACTOR_ID, now: Long = System.currentTimeMillis(), newLinkId: String = UUID.randomUUID().toString()): HabitatRoomObjectLinkEntity {
        requireMaintainer(actorId)
        val row = requireNotNull(dao.getObject(objectId)) { "room object not found" }
        check(row.ownerActorId == actorId) { "room object belongs to another actor" }
        check(objectId != HABITAT_VAULT_OBJECT_ID) { "Structural Vault link is managed by the protected reader" }
        return dao.savePrimaryLink(
            HabitatRoomObjectLinkEntity(newLinkId, objectId, sourceAppId = source.sourceAppId, sourceObjectType = source.objectType, sourceObjectId = source.objectId, createdAt = now, updatedAt = now)
        )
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

    private suspend fun firstFreeSlot(layoutId: String, containerKey: String, excludingObjectId: String? = null): Int {
        val occupied = dao.getPlacements(layoutId).filter { it.containerKey == containerKey && it.objectId != excludingObjectId }.mapTo(mutableSetOf()) { it.slotIndex }
        return (0 until capacity(containerKey)).firstOrNull { it !in occupied } ?: error("collection container is full")
    }

    private fun capacity(containerKey: String): Int = when (containerKey) {
        HabitatContainers.DISPLAY_RACK -> HABITAT_DISPLAY_SLOTS
        HabitatContainers.WORKBENCH -> 12
        else -> HABITAT_COLLECTION_SLOTS
    }

    private fun requireSlot(containerKey: String, slotIndex: Int) {
        require(slotIndex in 0 until capacity(containerKey)) { "slot out of range for $containerKey" }
    }

    private fun requireCollectionContainer(value: String): String = value.trim().uppercase().also {
        require(it in HabitatContainers.collection) { "unsupported collection container" }
    }

    private fun requireMaintainer(actorId: String) {
        check(actorId == DADDY_ACTOR_ID) { "Only Aire/Daddy may maintain Habitat room layout" }
    }
}

private fun String?.cleanOptional(): String? = this?.trim()?.takeIf { it.isNotEmpty() }
