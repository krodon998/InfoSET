package me.rerere.rikkahub.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import me.rerere.rikkahub.data.db.dao.ObjectReferenceDAO
import me.rerere.rikkahub.data.db.entity.ObjectReferenceEdgeEntity
import me.rerere.rikkahub.data.db.entity.ObjectSourceStateEntity
import me.rerere.rikkahub.data.db.entity.ObjectSourceStates
import java.util.UUID

data class ObjectRef(
    val sourceAppId: String,
    val objectType: String,
    val objectId: String,
) {
    init {
        require(sourceAppId.isNotBlank()) { "sourceAppId must not be blank" }
        require(objectType.isNotBlank()) { "objectType must not be blank" }
        require(objectId.isNotBlank()) { "objectId must not be blank" }
    }

    val stableKey: String get() = "$sourceAppId/$objectType/$objectId"
}

enum class ObjectAvailability {
    AVAILABLE,
    UNRESTORED,
    DELETED,
    RESTRICTED,
    UNSUPPORTED,
}

data class ObjectResolution(
    val ref: ObjectRef,
    val availability: ObjectAvailability,
    val title: String,
    val summary: String? = null,
    val updatedAt: Long? = null,
)

interface ObjectSourceResolver {
    val sourceAppId: String
    val objectType: String

    /** Null means this known source is absent from the restored local data set. */
    suspend fun resolve(ref: ObjectRef, requestingActorId: String): ObjectResolution?
}

class ObjectSourceResolverRegistry(
    resolvers: List<ObjectSourceResolver>,
) {
    private val resolvers = resolvers.associateBy { it.sourceAppId to it.objectType }

    suspend fun resolve(ref: ObjectRef, requestingActorId: String): ObjectResolution {
        val resolver = resolvers[ref.sourceAppId to ref.objectType]
            ?: return ObjectResolution(
                ref = ref,
                availability = ObjectAvailability.UNSUPPORTED,
                title = "暂不支持的对象",
            )
        return resolver.resolve(ref, requestingActorId) ?: ObjectResolution(
            ref = ref,
            availability = ObjectAvailability.UNRESTORED,
            title = "尚未恢复",
        )
    }
}

class ObjectReferenceRepository(
    private val dao: ObjectReferenceDAO,
    private val resolverRegistry: ObjectSourceResolverRegistry,
) {
    fun observeAllEdges(): Flow<List<ObjectReferenceEdgeEntity>> = dao.observeAllEdges()

    fun observeActorEdges(actorId: String): Flow<List<ObjectReferenceEdgeEntity>> =
        if (actorId == INFOSET_USER_ACTOR_ID) dao.observeAllEdges() else dao.observeActorEdges(actorId)

    fun observeOwnerEdges(
        owner: ObjectRef,
        requestingActorId: String,
    ): Flow<List<ObjectReferenceEdgeEntity>> = dao.observeOwnerEdges(
        ownerAppId = owner.sourceAppId,
        ownerObjectType = owner.objectType,
        ownerObjectId = owner.objectId,
    ).map { edges ->
        edges.onEach { requireOwnerAccess(it.ownerActorId, requestingActorId) }
    }

    suspend fun listActorEdges(actorId: String): List<ObjectReferenceEdgeEntity> =
        if (actorId == INFOSET_USER_ACTOR_ID) {
            throw IllegalArgumentException("The user-wide list is available as a Flow only")
        } else {
            dao.getActorEdges(actorId)
        }

    suspend fun getEdge(edgeId: String, requestingActorId: String): ObjectReferenceEdgeEntity? {
        val edge = dao.getEdge(edgeId) ?: return null
        requireOwnerAccess(edge.ownerActorId, requestingActorId)
        return edge
    }

    suspend fun link(
        ownerActorId: String,
        ownerAppId: String,
        ownerObjectType: String,
        ownerObjectId: String,
        slotKey: String,
        source: ObjectRef,
        requestingActorId: String,
        now: Long = System.currentTimeMillis(),
    ): ObjectReferenceEdgeEntity {
        requireOwnerAccess(ownerActorId, requestingActorId)
        val edge = ObjectReferenceEdgeEntity(
            id = UUID.randomUUID().toString(),
            ownerActorId = ownerActorId.required("ownerActorId"),
            ownerAppId = ownerAppId.required("ownerAppId"),
            ownerObjectType = ownerObjectType.required("ownerObjectType"),
            ownerObjectId = ownerObjectId.required("ownerObjectId"),
            slotKey = slotKey.required("slotKey"),
            sourceAppId = source.sourceAppId,
            sourceObjectType = source.objectType,
            sourceObjectId = source.objectId,
            createdByActorId = requestingActorId.required("requestingActorId"),
            createdAt = now,
        )
        dao.replaceOwnerSlot(edge)
        return edge
    }

    /** Removes only the reference edge; source data is never touched. */
    suspend fun unlink(edgeId: String, requestingActorId: String): Boolean {
        val edge = dao.getEdge(edgeId) ?: return false
        requireOwnerAccess(edge.ownerActorId, requestingActorId)
        return dao.deleteEdge(edgeId) == 1
    }

    suspend fun resolve(edge: ObjectReferenceEdgeEntity, requestingActorId: String): ObjectResolution =
        resolve(edge.sourceRef(), requestingActorId)

    suspend fun resolve(ref: ObjectRef, requestingActorId: String): ObjectResolution {
        val state = dao.getSourceState(ref.sourceAppId, ref.objectType, ref.objectId)
        return when (state?.state) {
            ObjectSourceStates.DELETED -> ObjectResolution(
                ref = ref,
                availability = ObjectAvailability.DELETED,
                title = "已删除",
                updatedAt = state.updatedAt,
            )
            ObjectSourceStates.UNRESTORED -> ObjectResolution(
                ref = ref,
                availability = ObjectAvailability.UNRESTORED,
                title = "尚未恢复",
                updatedAt = state.updatedAt,
            )
            null -> resolverRegistry.resolve(ref, requestingActorId)
            else -> error("Unknown object source state: ${state.state}")
        }
    }

    suspend fun markUnrestored(
        ref: ObjectRef,
        reasonCode: String? = null,
        now: Long = System.currentTimeMillis(),
    ) = markState(ref, ObjectSourceStates.UNRESTORED, reasonCode, now)

    suspend fun markDeleted(
        ref: ObjectRef,
        reasonCode: String? = null,
        now: Long = System.currentTimeMillis(),
    ) = markState(ref, ObjectSourceStates.DELETED, reasonCode, now)

    suspend fun markAvailable(ref: ObjectRef) {
        dao.deleteSourceState(ref.sourceAppId, ref.objectType, ref.objectId)
    }

    private suspend fun markState(ref: ObjectRef, state: String, reasonCode: String?, now: Long) {
        require(state in ObjectSourceStates.ALL)
        dao.upsertSourceState(
            ObjectSourceStateEntity(
                sourceAppId = ref.sourceAppId,
                sourceObjectType = ref.objectType,
                sourceObjectId = ref.objectId,
                state = state,
                reasonCode = reasonCode?.trim()?.takeIf(String::isNotEmpty),
                updatedAt = now,
            )
        )
    }

    private fun requireOwnerAccess(ownerActorId: String, requestingActorId: String) {
        require(requestingActorId.isNotBlank()) { "requestingActorId must not be blank" }
        check(requestingActorId == INFOSET_USER_ACTOR_ID || requestingActorId == ownerActorId) {
            "Actor cannot modify another actor's reference edge"
        }
    }
}

fun ObjectReferenceEdgeEntity.sourceRef() = ObjectRef(
    sourceAppId = sourceAppId,
    objectType = sourceObjectType,
    objectId = sourceObjectId,
)

private fun String.required(name: String): String = trim().also {
    require(it.isNotEmpty()) { "$name must not be blank" }
}
