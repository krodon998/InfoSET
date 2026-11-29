package me.rerere.rikkahub.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index

/**
 * One durable edge in a cross-app navigation path.
 *
 * Screens are projections of this record. The source and destination payloads contain stable route
 * identities only; source content remains owned by the source app.
 */
@Entity(
    tableName = "navigation_origin",
    primaryKeys = ["id"],
    indices = [
        Index(value = ["actor_id", "created_at"]),
        Index(value = ["parent_origin_id"]),
        Index(value = ["actor_id", "status", "updated_at"]),
    ],
)
data class NavigationOriginEntity(
    val id: String,
    @ColumnInfo("actor_id") val actorId: String,
    @ColumnInfo("parent_origin_id") val parentOriginId: String? = null,
    @ColumnInfo("source_target_json") val sourceTargetJson: String,
    @ColumnInfo("source_state_json") val sourceStateJson: String,
    @ColumnInfo("destination_target_json") val destinationTargetJson: String,
    val status: String,
    @ColumnInfo("created_at") val createdAt: Long,
    @ColumnInfo("updated_at") val updatedAt: Long,
)

object NavigationOriginStatuses {
    const val ACTIVE = "ACTIVE"
    const val COMPLETED = "COMPLETED"
    const val BROKEN = "BROKEN"
    val ALL = setOf(ACTIVE, COMPLETED, BROKEN)
}
