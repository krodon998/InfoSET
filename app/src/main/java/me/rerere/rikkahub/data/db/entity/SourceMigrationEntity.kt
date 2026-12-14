package me.rerere.rikkahub.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

@Serializable
@Entity(
    tableName = "source_object_registry",
    indices = [
        Index(value = ["source_binding_id", "current_path"]),
        Index(value = ["source_binding_id", "state"]),
        Index(value = ["content_sha256"]),
    ],
)
data class SourceObjectEntity(
    @PrimaryKey
    @ColumnInfo("object_id")
    val objectId: String,
    @ColumnInfo("source_binding_id")
    val sourceBindingId: String,
    @ColumnInfo("source_repo")
    val sourceRepo: String,
    @ColumnInfo("current_path")
    val currentPath: String,
    @ColumnInfo("previous_paths_json")
    val previousPathsJson: String = "[]",
    @ColumnInfo("identity_kind")
    val identityKind: String,
    @ColumnInfo("source_kind")
    val sourceKind: String,
    @ColumnInfo("target_kind")
    val targetKind: String,
    @ColumnInfo("git_commit")
    val gitCommit: String,
    @ColumnInfo("blob_sha")
    val blobSha: String,
    @ColumnInfo("content_sha256")
    val contentSha256: String,
    @ColumnInfo("document_version")
    val documentVersion: Int = 0,
    @ColumnInfo("import_revision")
    val importRevision: Int = 0,
    @ColumnInfo("target_ref")
    val targetRef: String? = null,
    @ColumnInfo("last_seen_commit")
    val lastSeenCommit: String,
    val state: String,
    @ColumnInfo("conflict_state")
    val conflictState: String? = null,
    @ColumnInfo("enrichment_state")
    val enrichmentState: String = "NOT_REQUESTED",
    @ColumnInfo("enrichment_error")
    val enrichmentError: String? = null,
    @ColumnInfo("updated_at")
    val updatedAt: Long,
)

@Entity(
    tableName = "source_document_version",
    primaryKeys = ["object_id", "document_version"],
    indices = [
        Index(value = ["content_sha256"]),
        Index(value = ["source_binding_id", "source_path"]),
    ],
)
data class SourceDocumentVersionEntity(
    @ColumnInfo("object_id")
    val objectId: String,
    @ColumnInfo("document_version")
    val documentVersion: Int,
    @ColumnInfo("source_binding_id")
    val sourceBindingId: String,
    @ColumnInfo("source_repo")
    val sourceRepo: String,
    @ColumnInfo("source_path")
    val sourcePath: String,
    @ColumnInfo("git_commit")
    val gitCommit: String,
    @ColumnInfo("blob_sha")
    val blobSha: String,
    @ColumnInfo("content_sha256")
    val contentSha256: String,
    @ColumnInfo("source_kind")
    val sourceKind: String,
    @ColumnInfo("target_kind")
    val targetKind: String,
    val bytes: ByteArray,
    @ColumnInfo("byte_count")
    val byteCount: Long,
    @ColumnInfo("created_at")
    val createdAt: Long,
)

@Entity(
    tableName = "source_import_receipt",
    indices = [Index(value = ["object_id", "created_at"])],
)
data class SourceImportReceiptEntity(
    @PrimaryKey
    val id: String,
    @ColumnInfo("object_id")
    val objectId: String,
    @ColumnInfo("imported_version")
    val importedVersion: Int,
    @ColumnInfo("prior_registry_json")
    val priorRegistryJson: String? = null,
    @ColumnInfo("created_at")
    val createdAt: Long,
    @ColumnInfo("rolled_back_at")
    val rolledBackAt: Long? = null,
)

object SourceObjectStates {
    const val REGISTERED = "REGISTERED"
    const val IMPORTED = "IMPORTED"
    const val UPDATE_AVAILABLE = "UPDATE_AVAILABLE"
    const val MOVED = "MOVED"
    const val SOURCE_UNAVAILABLE = "SOURCE_UNAVAILABLE"
    const val CONFLICT = "CONFLICT"
}

object SourceIdentityKinds {
    const val FRONTMATTER = "FRONTMATTER"
    const val SIDECAR = "SIDECAR"
}

object SourceEnrichmentStates {
    const val NOT_REQUESTED = "NOT_REQUESTED"
    const val SUCCEEDED = "SUCCEEDED"
    const val SKIPPED = "SKIPPED"
    const val FAILED = "FAILED"
}
