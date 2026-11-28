package me.rerere.rikkahub.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index

/**
 * One cross-app reference edge. Only stable identity is stored here; source content always stays in
 * the source app and is resolved when the reference is displayed.
 */
@Entity(
    tableName = "object_reference_edge",
    primaryKeys = ["id"],
    indices = [
        Index(
            value = [
                "owner_actor_id",
                "owner_app_id",
                "owner_object_type",
                "owner_object_id",
                "slot_key",
            ],
            unique = true,
        ),
        Index(value = ["source_app_id", "source_object_type", "source_object_id"]),
        Index(value = ["owner_actor_id", "created_at"]),
    ],
)
data class ObjectReferenceEdgeEntity(
    val id: String,
    @ColumnInfo("owner_actor_id") val ownerActorId: String,
    @ColumnInfo("owner_app_id") val ownerAppId: String,
    @ColumnInfo("owner_object_type") val ownerObjectType: String,
    @ColumnInfo("owner_object_id") val ownerObjectId: String,
    @ColumnInfo("slot_key") val slotKey: String,
    @ColumnInfo("source_app_id") val sourceAppId: String,
    @ColumnInfo("source_object_type") val sourceObjectType: String,
    @ColumnInfo("source_object_id") val sourceObjectId: String,
    @ColumnInfo("created_by_actor_id") val createdByActorId: String,
    @ColumnInfo("created_at") val createdAt: Long,
)

/**
 * Persisted source lifecycle metadata. It deliberately contains no title, body, media or secrets.
 * AVAILABLE has no row: removing this marker lets the live source resolver become authoritative.
 */
@Entity(
    tableName = "object_source_state",
    primaryKeys = ["source_app_id", "source_object_type", "source_object_id"],
    indices = [Index(value = ["state", "updated_at"])],
)
data class ObjectSourceStateEntity(
    @ColumnInfo("source_app_id") val sourceAppId: String,
    @ColumnInfo("source_object_type") val sourceObjectType: String,
    @ColumnInfo("source_object_id") val sourceObjectId: String,
    val state: String,
    @ColumnInfo("reason_code") val reasonCode: String? = null,
    @ColumnInfo("updated_at") val updatedAt: Long,
)

object ObjectSourceStates {
    const val UNRESTORED = "UNRESTORED"
    const val DELETED = "DELETED"
    val ALL = setOf(UNRESTORED, DELETED)
}
