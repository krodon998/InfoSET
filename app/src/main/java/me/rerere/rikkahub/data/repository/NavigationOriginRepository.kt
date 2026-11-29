package me.rerere.rikkahub.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import me.rerere.rikkahub.data.db.dao.NavigationOriginDAO
import me.rerere.rikkahub.data.db.entity.NavigationOriginEntity
import me.rerere.rikkahub.data.db.entity.NavigationOriginStatuses
import java.util.UUID

@Serializable
data class NavigationTarget(
    val appId: String,
    val route: String,
    val objectType: String? = null,
    val objectId: String? = null,
    val arguments: Map<String, String> = emptyMap(),
) {
    init {
        require(appId.isNotBlank()) { "appId must not be blank" }
        require(route.isNotBlank()) { "route must not be blank" }
        require(objectType == null || objectType.isNotBlank()) { "objectType must not be blank" }
        require(objectId == null || objectId.isNotBlank()) { "objectId must not be blank" }
    }
}

/** Stable state needed to reconstruct a source screen after process death or whole-house restore. */
@Serializable
data class NavigationSourceState(
    val selectedTab: String? = null,
    val filter: String? = null,
    val scrollIndex: Int = 0,
    val scrollOffset: Int = 0,
    val anchor: String? = null,
) {
    init {
        require(scrollIndex >= 0) { "scrollIndex must not be negative" }
        require(scrollOffset >= 0) { "scrollOffset must not be negative" }
    }
}

data class NavigationOriginRecord(
    val entity: NavigationOriginEntity,
    val source: NavigationTarget,
    val sourceState: NavigationSourceState,
    val destination: NavigationTarget,
)

class NavigationOriginRepository(
    private val dao: NavigationOriginDAO,
    private val json: Json,
) {
    fun observeActorOrigins(actorId: String): Flow<List<NavigationOriginRecord>> =
        dao.observeForActor(actorId.required("actorId")).map { origins -> origins.map(::decode) }

    suspend fun listActorOrigins(actorId: String): List<NavigationOriginRecord> =
        dao.listForActor(actorId.required("actorId")).map(::decode)

    suspend fun create(
        actorId: String,
        source: NavigationTarget,
        sourceState: NavigationSourceState,
        destination: NavigationTarget,
        parentOriginId: String? = null,
        requestingActorId: String,
        now: Long = System.currentTimeMillis(),
    ): NavigationOriginRecord {
        val owner = actorId.required("actorId")
        requireOwner(owner, requestingActorId)
        require(source.appId != destination.appId) {
            "Cross-app navigation must cross an app boundary"
        }
        if (parentOriginId != null) {
            val parent = get(parentOriginId, requestingActorId)
                ?: throw IllegalArgumentException("Parent navigation origin not found")
            check(parent.destination == source) {
                "Child navigation source must match the parent destination"
            }
            check(pathTo(parentOriginId, requestingActorId).size < MAX_PATH_DEPTH) {
                "Navigation path is too deep"
            }
        }
        val entity = NavigationOriginEntity(
            id = UUID.randomUUID().toString(),
            actorId = owner,
            parentOriginId = parentOriginId,
            sourceTargetJson = json.encodeToString(source),
            sourceStateJson = json.encodeToString(sourceState),
            destinationTargetJson = json.encodeToString(destination),
            status = NavigationOriginStatuses.ACTIVE,
            createdAt = now,
            updatedAt = now,
        )
        dao.insert(entity)
        return decode(entity)
    }

    suspend fun get(id: String, requestingActorId: String): NavigationOriginRecord? {
        val entity = dao.get(id.required("id")) ?: return null
        requireOwner(entity.actorId, requestingActorId)
        return decode(entity)
    }

    suspend fun updateSourceState(
        id: String,
        sourceState: NavigationSourceState,
        requestingActorId: String,
        now: Long = System.currentTimeMillis(),
    ): NavigationOriginRecord {
        val current = get(id, requestingActorId) ?: throw IllegalArgumentException("Navigation origin not found")
        check(dao.updateSourceState(id, json.encodeToString(sourceState), now) == 1) {
            "Navigation origin disappeared while updating source state"
        }
        return current.copy(
            entity = current.entity.copy(sourceStateJson = json.encodeToString(sourceState), updatedAt = now),
            sourceState = sourceState,
        )
    }

    suspend fun complete(
        id: String,
        requestingActorId: String,
        now: Long = System.currentTimeMillis(),
    ): Boolean {
        val current = get(id, requestingActorId) ?: return false
        if (current.entity.status == NavigationOriginStatuses.COMPLETED) return true
        check(dao.updateStatus(id, NavigationOriginStatuses.COMPLETED, now) == 1)
        return true
    }

    /** Returns the root-to-leaf path and rejects corrupted parent cycles. */
    suspend fun pathTo(id: String, requestingActorId: String): List<NavigationOriginRecord> {
        val reversed = mutableListOf<NavigationOriginRecord>()
        val visited = mutableSetOf<String>()
        var currentId: String? = id.required("id")
        while (currentId != null) {
            check(visited.add(currentId)) { "Navigation origin cycle detected" }
            check(reversed.size < MAX_PATH_DEPTH) { "Navigation path is too deep" }
            val current = get(currentId, requestingActorId)
                ?: throw IllegalArgumentException("Navigation origin not found: $currentId")
            reversed += current
            currentId = current.entity.parentOriginId
        }
        return reversed.asReversed()
    }

    private fun decode(entity: NavigationOriginEntity): NavigationOriginRecord {
        require(entity.status in NavigationOriginStatuses.ALL) { "Unknown navigation status: ${entity.status}" }
        return NavigationOriginRecord(
            entity = entity,
            source = json.decodeFromString(entity.sourceTargetJson),
            sourceState = json.decodeFromString(entity.sourceStateJson),
            destination = json.decodeFromString(entity.destinationTargetJson),
        )
    }

    private fun requireOwner(ownerActorId: String, requestingActorId: String) {
        check(ownerActorId == requestingActorId.required("requestingActorId")) {
            "Actor cannot access another actor's navigation path"
        }
    }

    private fun String.required(name: String): String = trim().also {
        require(it.isNotEmpty()) { "$name must not be blank" }
    }

    private companion object {
        const val MAX_PATH_DEPTH = 32
    }
}
