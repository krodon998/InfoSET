package me.rerere.rikkahub.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import me.rerere.rikkahub.data.db.entity.ObjectReferenceEdgeEntity
import me.rerere.rikkahub.data.db.entity.ObjectSourceStateEntity

@Dao
interface ObjectReferenceDAO {
    @Query(
        "SELECT * FROM object_reference_edge WHERE owner_actor_id = :library AND owner_app_id = 'infoset.memory' " +
            "AND owner_object_type = 'memory_atom' AND slot_key = 'recall_scope' ORDER BY owner_object_id"
    )
    suspend fun atomRecallScopes(library: String): List<ObjectReferenceEdgeEntity>

    @Query("SELECT * FROM object_reference_edge WHERE owner_actor_id = :library AND owner_app_id = 'infoset.memory' AND owner_object_type = 'memory_atom' AND slot_key = 'recall_scope' AND owner_object_id IN (:ids)")
    suspend fun atomRecallScopesByIds(library: String, ids: List<String>): List<ObjectReferenceEdgeEntity>

    @Query(
        """
        SELECT owner_object_id AS atomId, COUNT(*) AS sourceEdgeCount
        FROM object_reference_edge
        WHERE owner_actor_id = :library
          AND owner_app_id = 'infoset.memory'
          AND owner_object_type = 'memory_atom'
          AND slot_key LIKE 'source_%'
          AND owner_object_id IN (:atomIds)
        GROUP BY owner_object_id
        ORDER BY owner_object_id
        """
    )
    suspend fun countAtomSourceEdges(
        library: String,
        atomIds: List<String>,
    ): List<AtomSourceEdgeCount>

    @Query(
        "SELECT * FROM object_reference_edge WHERE owner_actor_id = :library " +
            "AND owner_app_id = 'infoset.memory' AND owner_object_type = 'memory_atom' " +
            "AND slot_key GLOB 'source_*' ORDER BY owner_object_id, id"
    )
    suspend fun libraryAtomSourceEdges(library: String): List<ObjectReferenceEdgeEntity>

    @Query(
        "SELECT * FROM object_reference_edge WHERE owner_actor_id = :library " +
            "AND owner_app_id = 'infoset.memory' AND owner_object_type = 'memory_atom' " +
            "AND slot_key GLOB 'source_*' AND owner_object_id IN (:atomIds) ORDER BY owner_object_id, id"
    )
    suspend fun libraryAtomSourceEdgesByIds(library: String, atomIds: List<String>): List<ObjectReferenceEdgeEntity>

    @Query(
        "SELECT * FROM object_reference_edge WHERE owner_actor_id = :library " +
            "AND owner_app_id = 'infoset.memory' AND owner_object_type = 'memory_atom' " +
            "AND (slot_key GLOB 'source_*' OR slot_key = 'recall_scope') ORDER BY owner_object_id, id"
    )
    fun observeLibraryAtomLedgerEdges(library: String): Flow<List<ObjectReferenceEdgeEntity>>

    @Query("""SELECT EXISTS(SELECT 1 FROM object_reference_edge WHERE
        (source_app_id = :app AND source_object_id = :id) OR (owner_app_id = :app AND owner_object_id = :id))
        OR EXISTS(SELECT 1 FROM object_source_state WHERE source_app_id = :app AND source_object_id = :id)""")
    suspend fun referencesImportedObject(app: String, id: String): Boolean

    @Query("SELECT * FROM object_reference_edge ORDER BY created_at DESC, id")
    fun observeAllEdges(): Flow<List<ObjectReferenceEdgeEntity>>

    @Query(
        """
        SELECT owner_object_id AS atomId, COUNT(*) AS sourceEdgeCount
        FROM object_reference_edge
        WHERE owner_actor_id = :library
          AND owner_app_id = 'infoset.memory'
          AND owner_object_type = 'memory_atom'
          AND slot_key LIKE 'source_%'
        GROUP BY owner_object_id
        ORDER BY owner_object_id
        """
    )
    suspend fun countLibraryAtomSourceEdges(library: String): List<AtomSourceEdgeCount>

    @Query(
        "SELECT * FROM object_reference_edge WHERE owner_actor_id = :ownerActorId " +
            "ORDER BY created_at DESC, id"
    )
    fun observeActorEdges(ownerActorId: String): Flow<List<ObjectReferenceEdgeEntity>>

    @Query(
        "SELECT * FROM object_reference_edge WHERE owner_app_id = :ownerAppId " +
            "AND owner_object_type = :ownerObjectType AND owner_object_id = :ownerObjectId " +
            "ORDER BY created_at DESC, id"
    )
    fun observeOwnerEdges(
        ownerAppId: String,
        ownerObjectType: String,
        ownerObjectId: String,
    ): Flow<List<ObjectReferenceEdgeEntity>>

    @Query(
        "SELECT * FROM object_reference_edge WHERE owner_app_id = :ownerAppId " +
            "AND owner_object_type = :ownerObjectType AND owner_object_id = :ownerObjectId " +
            "ORDER BY created_at, id"
    )
    suspend fun getOwnerEdges(
        ownerAppId: String,
        ownerObjectType: String,
        ownerObjectId: String,
    ): List<ObjectReferenceEdgeEntity>

    @Query(
        "SELECT * FROM object_reference_edge WHERE owner_app_id = :ownerAppId " +
            "AND owner_object_type = :ownerObjectType AND source_app_id = :sourceAppId " +
            "AND source_object_type = :sourceObjectType AND source_object_id IN (:sourceObjectIds) " +
            "ORDER BY owner_object_id, created_at, id"
    )
    suspend fun getOwnerEdgesBySources(
        ownerAppId: String,
        ownerObjectType: String,
        sourceAppId: String,
        sourceObjectType: String,
        sourceObjectIds: List<String>,
    ): List<ObjectReferenceEdgeEntity>

    @Query(
        "DELETE FROM object_reference_edge WHERE owner_app_id = :ownerAppId " +
            "AND owner_object_type = :ownerObjectType AND owner_object_id = :ownerObjectId " +
            "AND source_app_id = :sourceAppId AND source_object_type = :sourceObjectType " +
            "AND source_object_id IN (:sourceObjectIds)"
    )
    suspend fun deleteOwnerSourceEdges(
        ownerAppId: String,
        ownerObjectType: String,
        ownerObjectId: String,
        sourceAppId: String,
        sourceObjectType: String,
        sourceObjectIds: List<String>,
    ): Int

    @Query(
        "DELETE FROM object_reference_edge WHERE owner_app_id = :ownerAppId " +
            "AND owner_object_type = :ownerObjectType AND owner_object_id = :ownerObjectId"
    )
    suspend fun deleteOwnerEdges(
        ownerAppId: String,
        ownerObjectType: String,
        ownerObjectId: String,
    ): Int

    @Query(
        "SELECT * FROM object_reference_edge WHERE owner_actor_id = :ownerActorId " +
            "ORDER BY created_at DESC, id"
    )
    suspend fun getActorEdges(ownerActorId: String): List<ObjectReferenceEdgeEntity>

    @Query(
        "SELECT EXISTS(SELECT 1 FROM object_reference_edge WHERE source_app_id = 'infoset.chat' AND source_object_id IN (:refs))"
    )
    suspend fun referencesArchiveBatch(refs: List<String>): Boolean

    @Query(
        "SELECT EXISTS(SELECT 1 FROM object_reference_edge WHERE source_app_id = 'infoset.memory' " +
            "AND source_object_type = 'memory_atom' AND source_object_id IN (:ids))"
    )
    suspend fun referencesMemoryAtoms(ids: List<String>): Boolean

    @Query("SELECT DISTINCT source_object_id FROM object_reference_edge WHERE source_app_id = 'infoset.memory' " +
        "AND source_object_type = 'memory_atom' AND source_object_id IN (:ids)")
    suspend fun referencedMemoryAtomIds(ids: List<String>): List<String>

    @Query("SELECT * FROM object_reference_edge WHERE id = :id LIMIT 1")
    suspend fun getEdge(id: String): ObjectReferenceEdgeEntity?

    @Query(
        "DELETE FROM object_reference_edge WHERE owner_actor_id = :ownerActorId " +
            "AND owner_app_id = :ownerAppId AND owner_object_type = :ownerObjectType " +
            "AND owner_object_id = :ownerObjectId AND slot_key = :slotKey"
    )
    suspend fun deleteOwnerSlot(
        ownerActorId: String,
        ownerAppId: String,
        ownerObjectType: String,
        ownerObjectId: String,
        slotKey: String,
    ): Int

    @Insert
    suspend fun insertEdge(edge: ObjectReferenceEdgeEntity)

    @Transaction
    suspend fun replaceOwnerSlot(edge: ObjectReferenceEdgeEntity) {
        deleteOwnerSlot(
            ownerActorId = edge.ownerActorId,
            ownerAppId = edge.ownerAppId,
            ownerObjectType = edge.ownerObjectType,
            ownerObjectId = edge.ownerObjectId,
            slotKey = edge.slotKey,
        )
        insertEdge(edge)
    }

    @Query("DELETE FROM object_reference_edge WHERE id = :id")
    suspend fun deleteEdge(id: String): Int

    @Query(
        "SELECT * FROM object_source_state WHERE source_app_id = :sourceAppId " +
            "AND source_object_type = :sourceObjectType AND source_object_id = :sourceObjectId LIMIT 1"
    )
    suspend fun getSourceState(
        sourceAppId: String,
        sourceObjectType: String,
        sourceObjectId: String,
    ): ObjectSourceStateEntity?

    @Upsert
    suspend fun upsertSourceState(state: ObjectSourceStateEntity)

    @Query(
        "DELETE FROM object_source_state WHERE source_app_id = :sourceAppId " +
            "AND source_object_type = :sourceObjectType AND source_object_id = :sourceObjectId"
    )
    suspend fun deleteSourceState(
        sourceAppId: String,
        sourceObjectType: String,
        sourceObjectId: String,
    ): Int
}

data class AtomSourceEdgeCount(
    val atomId: String,
    val sourceEdgeCount: Int,
)
