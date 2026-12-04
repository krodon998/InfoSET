package me.rerere.rikkahub.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index

@Entity(
    tableName = "memory_galaxy",
    primaryKeys = ["id"],
    indices = [
        Index(value = ["memory_id"]),
        Index(value = ["memory_id", "updated_at"]),
    ],
)
@kotlinx.serialization.Serializable
data class MemoryGalaxyEntity(
    val id: String,
    @ColumnInfo("memory_id")
    val memoryId: String,
    val name: String,
    val description: String? = null,
    @ColumnInfo("color_key")
    val colorKey: String? = null,
    @ColumnInfo("created_by_actor_id")
    val createdByActorId: String,
    @ColumnInfo("created_at")
    val createdAt: Long,
    @ColumnInfo("updated_at")
    val updatedAt: Long,
)

@Entity(
    tableName = "memory_galaxy_membership",
    primaryKeys = ["galaxy_id", "atom_id"],
    foreignKeys = [
        ForeignKey(
            entity = MemoryGalaxyEntity::class,
            parentColumns = ["id"],
            childColumns = ["galaxy_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = MemoryAtomEntity::class,
            parentColumns = ["id"],
            childColumns = ["atom_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["galaxy_id"]),
        Index(value = ["atom_id"]),
    ],
)
@kotlinx.serialization.Serializable
data class MemoryGalaxyMembershipEntity(
    @ColumnInfo("galaxy_id")
    val galaxyId: String,
    @ColumnInfo("atom_id")
    val atomId: String,
    @ColumnInfo("added_by_actor_id")
    val addedByActorId: String,
    @ColumnInfo("created_at")
    val createdAt: Long,
)
