package me.rerere.rikkahub.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "life_random_pool")
data class LifeRandomPoolEntity(
    @PrimaryKey @ColumnInfo("pool_id") val poolId: String,
    val label: String,
    val kind: String,
    @ColumnInfo("adult_only") val adultOnly: Boolean = false,
    @ColumnInfo("created_at") val createdAt: Long,
    @ColumnInfo("updated_at") val updatedAt: Long,
)

@Entity(
    tableName = "life_random_pool_member",
    primaryKeys = ["pool_id", "source_object_id"],
    indices = [Index(value = ["source_object_id"])],
)
@kotlinx.serialization.Serializable
data class LifeRandomPoolMemberEntity(
    @ColumnInfo("pool_id") val poolId: String,
    @ColumnInfo("source_object_id") val sourceObjectId: String,
    val enabled: Boolean = true,
    @ColumnInfo("added_at") val addedAt: Long,
)

@Entity(
    tableName = "life_random_draw",
    indices = [
        Index(value = ["drawn_at"]),
        Index(value = ["source_object_id", "drawn_at"]),
    ],
)
data class LifeRandomDrawEntity(
    @PrimaryKey @ColumnInfo("draw_id") val drawId: String,
    @ColumnInfo("source_object_id") val sourceObjectId: String,
    @ColumnInfo("document_version") val documentVersion: Int,
    @ColumnInfo("pool_ids_json") val poolIdsJson: String,
    val favorite: Boolean = false,
    @ColumnInfo("drawn_at") val drawnAt: Long,
)

object LifeRandomPoolIds {
    const val LOTTERY = "life:lottery"
    const val NOTES = "life:notes"
    const val REWARDS = "life:rewards"
    const val ADULT = "life:adult"
}

object LifeRandomPoolKinds {
    const val LOTTERY = "LOTTERY"
    const val NOTES = "NOTES"
    const val REWARDS = "REWARDS"
    const val ADULT = "ADULT"
}
