package me.rerere.rikkahub.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import me.rerere.rikkahub.data.db.entity.SourceDocumentVersionEntity
import me.rerere.rikkahub.data.db.entity.SourceImportReceiptEntity
import me.rerere.rikkahub.data.db.entity.SourceObjectEntity

@Dao
interface SourceMigrationDAO {
    @Query("SELECT EXISTS(SELECT 1 FROM source_object_registry WHERE target_ref = :ref)")
    suspend fun targetsLetter(ref: String): Boolean

    @Query("SELECT * FROM source_object_registry ORDER BY updated_at DESC, object_id")
    fun observeObjects(): Flow<List<SourceObjectEntity>>

    @Query("SELECT * FROM source_object_registry ORDER BY updated_at DESC, object_id")
    suspend fun allObjects(): List<SourceObjectEntity>

    @Query("SELECT * FROM source_object_registry WHERE object_id = :objectId")
    suspend fun getObject(objectId: String): SourceObjectEntity?

    @Query(
        "SELECT * FROM source_object_registry " +
            "WHERE source_binding_id = :bindingId ORDER BY current_path, object_id"
    )
    suspend fun objectsForBinding(bindingId: String): List<SourceObjectEntity>

    @Query(
        "SELECT * FROM source_object_registry " +
            "WHERE source_binding_id = :bindingId AND current_path = :path LIMIT 1"
    )
    suspend fun objectAtPath(bindingId: String, path: String): SourceObjectEntity?

    @Query("SELECT * FROM source_object_registry WHERE source_binding_id = :bindingId AND current_path = :path LIMIT 2")
    suspend fun letterSources(bindingId: String, path: String): List<SourceObjectEntity>

    @Query("""SELECT * FROM source_object_registry WHERE source_binding_id = :bindingId
        AND blob_sha = :blob AND previous_paths_json != '[]'""")
    suspend fun movedLetterSources(bindingId: String, blob: String): List<SourceObjectEntity>

    @Upsert
    suspend fun upsertObject(entity: SourceObjectEntity)

    @Query("DELETE FROM source_object_registry WHERE object_id = :objectId")
    suspend fun deleteObject(objectId: String): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertVersion(entity: SourceDocumentVersionEntity)

    @Query(
        "SELECT * FROM source_document_version " +
            "WHERE object_id = :objectId AND document_version = :version"
    )
    suspend fun getVersion(objectId: String, version: Int): SourceDocumentVersionEntity?

    @Query(
        "SELECT * FROM source_document_version " +
            "WHERE object_id = :objectId ORDER BY document_version DESC"
    )
    suspend fun versions(objectId: String): List<SourceDocumentVersionEntity>

    @Query("SELECT content_sha256 FROM source_document_version WHERE object_id = :objectId AND document_version = :version")
    suspend fun versionHash(objectId: String, version: Int): String?

    // Compare inside SQLite. Avoid materializing a second large document in a CursorWindow.
    @Query(
        "SELECT EXISTS(SELECT 1 FROM source_document_version WHERE object_id = :objectId " +
            "AND document_version = :version AND content_sha256 = :hash COLLATE NOCASE AND bytes = :expected)"
    )
    suspend fun matchesSnapshot(objectId: String, version: Int, hash: String, expected: ByteArray): Boolean

    @Query("SELECT COUNT(*) FROM source_document_version WHERE object_id = :objectId")
    suspend fun versionCount(objectId: String): Int

    @Query(
        "DELETE FROM source_document_version " +
            "WHERE object_id = :objectId AND document_version = :version"
    )
    suspend fun deleteVersion(objectId: String, version: Int): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertReceipt(entity: SourceImportReceiptEntity)

    @Query("SELECT * FROM source_import_receipt WHERE id = :id")
    suspend fun getReceipt(id: String): SourceImportReceiptEntity?

    @Query(
        "SELECT * FROM source_import_receipt " +
            "WHERE object_id = :objectId AND rolled_back_at IS NULL " +
            "ORDER BY created_at DESC LIMIT 1"
    )
    suspend fun latestActiveReceipt(objectId: String): SourceImportReceiptEntity?

    @Query("UPDATE source_import_receipt SET rolled_back_at = :time WHERE id = :id AND rolled_back_at IS NULL")
    suspend fun markReceiptRolledBack(id: String, time: Long): Int

    @Query(
        "UPDATE source_object_registry SET target_kind = :targetKind, target_ref = :targetRef, " +
            "updated_at = :updatedAt WHERE object_id = :objectId"
    )
    suspend fun setTarget(
        objectId: String,
        targetKind: String,
        targetRef: String?,
        updatedAt: Long,
    ): Int

    @Query(
        "UPDATE source_object_registry SET enrichment_state = :state, enrichment_error = :error, " +
            "updated_at = :updatedAt WHERE object_id = :objectId"
    )
    suspend fun setEnrichmentState(objectId: String, state: String, error: String?, updatedAt: Long): Int
}
