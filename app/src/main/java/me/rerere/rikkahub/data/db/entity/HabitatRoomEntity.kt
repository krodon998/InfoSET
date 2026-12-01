package me.rerere.rikkahub.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "habitat_room_object",
    indices = [
        Index(value = ["owner_actor_id", "updated_at"]),
        Index(value = ["source_app_id", "source_object_type", "source_object_id"]),
    ],
)
data class HabitatRoomObjectEntity(
    @PrimaryKey val id: String,
    @ColumnInfo("owner_actor_id") val ownerActorId: String,
    val kind: String,
    val label: String,
    @ColumnInfo("source_app_id") val sourceAppId: String? = null,
    @ColumnInfo("source_object_type") val sourceObjectType: String? = null,
    @ColumnInfo("source_object_id") val sourceObjectId: String? = null,
    @ColumnInfo("created_at") val createdAt: Long,
    @ColumnInfo("updated_at") val updatedAt: Long,
)

@Entity(
    tableName = "habitat_room_placement",
    foreignKeys = [
        ForeignKey(
            entity = HabitatRoomObjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["object_id"],
            onDelete = ForeignKey.CASCADE,
        )
    ],
    indices = [
        Index(value = ["room_key", "slot_index"], unique = true),
    ],
)
data class HabitatRoomPlacementEntity(
    @PrimaryKey
    @ColumnInfo("object_id")
    val objectId: String,
    @ColumnInfo("room_key")
    val roomKey: String,
    @ColumnInfo("slot_index")
    val slotIndex: Int,
    val visible: Boolean = true,
    @ColumnInfo("updated_at")
    val updatedAt: Long,
)
