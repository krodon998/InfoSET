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
        Index(value = ["memory_id", "status"]),
        Index(value = ["memory_id", "seed_key"], unique = true),
    ],
)
@kotlinx.serialization.Serializable
data class MemoryGalaxyEntity(
    val id: String,
    @ColumnInfo("memory_id") val memoryId: String,
    val name: String,
    val description: String? = null,
    @ColumnInfo("color_key") val colorKey: String? = null,
    @ColumnInfo("created_by_actor_id") val createdByActorId: String,
    @ColumnInfo("created_at") val createdAt: Long,
    @ColumnInfo("updated_at") val updatedAt: Long,
    @ColumnInfo("seed_key") val seedKey: String? = null,
    @ColumnInfo(defaultValue = "'MANUAL'") val origin: String = "MANUAL",
    @ColumnInfo(defaultValue = "'ACTIVE'") val status: String = "ACTIVE",
    @ColumnInfo("redirect_to_id") val redirectToId: String? = null,
    @ColumnInfo("archived_at") val archivedAt: Long? = null,
    @ColumnInfo(name = "lock_level", defaultValue = "'OPEN'") val lockLevel: String = "OPEN",
    @ColumnInfo("locked_by_actor_id") val lockedByActorId: String? = null,
    @ColumnInfo("locked_at") val lockedAt: Long? = null,
    @ColumnInfo("manual_hold_until") val manualHoldUntil: Long? = null,
    @ColumnInfo("form_hint") val formHint: String? = null,
    @ColumnInfo(defaultValue = "0") val revision: Int = 0,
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
        Index(value = ["atom_id", "role"]),
    ],
)
@kotlinx.serialization.Serializable
data class MemoryGalaxyMembershipEntity(
    @ColumnInfo("galaxy_id") val galaxyId: String,
    @ColumnInfo("atom_id") val atomId: String,
    @ColumnInfo("added_by_actor_id") val addedByActorId: String,
    @ColumnInfo("created_at") val createdAt: Long,
    @ColumnInfo(defaultValue = "'MEMBER'") val role: String = "MEMBER",
    @ColumnInfo(defaultValue = "'LEGACY'") val origin: String = "LEGACY",
    @ColumnInfo(defaultValue = "0") val locked: Boolean = false,
    val confidence: Double? = null,
    @ColumnInfo(name = "updated_at", defaultValue = "0") val updatedAt: Long = 0,
)
