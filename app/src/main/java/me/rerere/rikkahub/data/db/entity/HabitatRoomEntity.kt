package me.rerere.rikkahub.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "habitat_room_layout",
    indices = [Index(value = ["owner_actor_id", "room_key"], unique = true)],
)
data class HabitatRoomLayoutEntity(
    @PrimaryKey val id: String,
    @ColumnInfo("owner_actor_id") val ownerActorId: String,
    @ColumnInfo("room_key") val roomKey: String,
    val label: String,
    @ColumnInfo("created_at") val createdAt: Long,
    @ColumnInfo("updated_at") val updatedAt: Long,
)

@Entity(
    tableName = "habitat_room_object",
    indices = [Index(value = ["owner_actor_id", "updated_at"])],
)
data class HabitatRoomObjectEntity(
    @PrimaryKey val id: String,
    @ColumnInfo("owner_actor_id") val ownerActorId: String,
    val kind: String,
    val label: String,
    val description: String? = null,
    @ColumnInfo(name = "acquired_at", defaultValue = "0") val acquiredAt: Long = 0,
    @ColumnInfo("aire_note") val aireNote: String? = null,
    @ColumnInfo(name = "favorite", defaultValue = "0") val favorite: Boolean = false,
    @ColumnInfo(name = "display_state", defaultValue = "'DISPLAYED'") val displayState: String = "DISPLAYED",
    @ColumnInfo("created_at") val createdAt: Long,
    @ColumnInfo("updated_at") val updatedAt: Long,
)

@Entity(
    tableName = "habitat_room_placement",
    foreignKeys = [
        ForeignKey(
            entity = HabitatRoomLayoutEntity::class,
            parentColumns = ["id"],
            childColumns = ["layout_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = HabitatRoomObjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["object_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["layout_id", "container_key", "slot_index"], unique = true),
        Index(value = ["object_id"], unique = true),
    ],
)
data class HabitatRoomPlacementEntity(
    @PrimaryKey val id: String,
    @ColumnInfo("layout_id") val layoutId: String,
    @ColumnInfo("object_id") val objectId: String,
    @ColumnInfo(name = "container_key", defaultValue = "'DISPLAY_RACK'") val containerKey: String = "DISPLAY_RACK",
    @ColumnInfo("slot_index") val slotIndex: Int,
    val layer: Int = 0,
    val visible: Boolean = true,
    @ColumnInfo("updated_at") val updatedAt: Long,
)

@Entity(
    tableName = "habitat_room_object_link",
    foreignKeys = [
        ForeignKey(
            entity = HabitatRoomObjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["object_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["object_id", "link_kind"], unique = true),
        Index(value = ["source_app_id", "source_object_type", "source_object_id"]),
    ],
)
data class HabitatRoomObjectLinkEntity(
    @PrimaryKey val id: String,
    @ColumnInfo("object_id") val objectId: String,
    @ColumnInfo("link_kind") val linkKind: String = "PRIMARY",
    @ColumnInfo("source_app_id") val sourceAppId: String,
    @ColumnInfo("source_object_type") val sourceObjectType: String,
    @ColumnInfo("source_object_id") val sourceObjectId: String,
    @ColumnInfo("created_at") val createdAt: Long,
    @ColumnInfo("updated_at") val updatedAt: Long,
)
