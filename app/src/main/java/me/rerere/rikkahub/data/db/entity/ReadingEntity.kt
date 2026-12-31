package me.rerere.rikkahub.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "reading_item", indices = [
    Index(value = ["source_object_id"], unique = true),
    Index(value = ["series_id", "series_order"]),
    Index(value = ["last_opened_at"]),
])
@kotlinx.serialization.Serializable
data class ReadingItemEntity(
    @PrimaryKey @ColumnInfo("reading_item_id") val readingItemId: String,
    @ColumnInfo("source_object_id") val sourceObjectId: String,
    @ColumnInfo("source_ref") val sourceRef: String,
    @ColumnInfo("document_version") val documentVersion: Int,
    val title: String,
    val author: String? = null,
    @ColumnInfo("source_kind") val sourceKind: String,
    @ColumnInfo("source_path") val sourcePath: String,
    @ColumnInfo("series_id") val seriesId: String? = null,
    @ColumnInfo("series_order") val seriesOrder: Int? = null,
    val favorite: Boolean = false,
    @ColumnInfo("created_at") val createdAt: Long,
    @ColumnInfo("updated_at") val updatedAt: Long,
    @ColumnInfo("last_opened_at") val lastOpenedAt: Long? = null,
)

@Entity(tableName = "reading_series", indices = [Index(value = ["owner_actor_id", "updated_at"])])
@kotlinx.serialization.Serializable
data class ReadingSeriesEntity(
    @PrimaryKey @ColumnInfo("series_id") val seriesId: String,
    val title: String,
    @ColumnInfo("owner_actor_id") val ownerActorId: String,
    val status: String = ReadingSeriesStates.ONGOING,
    @ColumnInfo("created_at") val createdAt: Long,
    @ColumnInfo("updated_at") val updatedAt: Long,
)

@Entity(tableName = "reading_series_member", primaryKeys = ["series_id", "reading_item_id"], indices = [Index(value = ["reading_item_id"])])
@kotlinx.serialization.Serializable
data class ReadingSeriesMemberEntity(
    @ColumnInfo("series_id") val seriesId: String,
    @ColumnInfo("reading_item_id") val readingItemId: String,
    @ColumnInfo("order_index") val orderIndex: Int,
)

@Entity(tableName = "reading_group", indices = [Index(value = ["owner_actor_id", "sort_index"])])
data class ReadingGroupEntity(
    @PrimaryKey @ColumnInfo("group_id") val groupId: String,
    @ColumnInfo("owner_actor_id") val ownerActorId: String,
    val name: String,
    @ColumnInfo("sort_index") val sortIndex: Int,
    @ColumnInfo("created_at") val createdAt: Long,
    @ColumnInfo("updated_at") val updatedAt: Long,
)

@Entity(tableName = "reading_group_membership", primaryKeys = ["group_id", "reading_item_id"], indices = [Index(value = ["reading_item_id"])])
data class ReadingGroupMembershipEntity(
    @ColumnInfo("group_id") val groupId: String,
    @ColumnInfo("reading_item_id") val readingItemId: String,
    @ColumnInfo("sort_index") val sortIndex: Int,
)

@Entity(tableName = "reading_progress", primaryKeys = ["actor_id", "reading_item_id", "document_version"], indices = [Index(value = ["reading_item_id", "updated_at"])])
data class ReadingProgressEntity(
    @ColumnInfo("actor_id") val actorId: String,
    @ColumnInfo("reading_item_id") val readingItemId: String,
    @ColumnInfo("document_version") val documentVersion: Int,
    @ColumnInfo("section_id") val sectionId: String,
    @ColumnInfo("anchor_offset") val anchorOffset: Int,
    val progress: Float,
    @ColumnInfo("updated_at") val updatedAt: Long,
)

@Entity(tableName = "reading_annotation", indices = [
    Index(value = ["reading_item_id", "document_version", "section_id"]),
    Index(value = ["actor_id", "updated_at"]),
])
data class ReadingAnnotationEntity(
    @PrimaryKey @ColumnInfo("annotation_id") val annotationId: String,
    @ColumnInfo("actor_id") val actorId: String,
    @ColumnInfo("reading_item_id") val readingItemId: String,
    @ColumnInfo("document_version") val documentVersion: Int,
    @ColumnInfo("section_id") val sectionId: String,
    @ColumnInfo("start_offset") val startOffset: Int,
    @ColumnInfo("end_offset") val endOffset: Int,
    val quote: String,
    val note: String? = null,
    @ColumnInfo("created_at") val createdAt: Long,
    @ColumnInfo("updated_at") val updatedAt: Long,
)

@Entity(tableName = "reading_comment", indices = [Index(value = ["annotation_id", "created_at"])])
data class ReadingCommentEntity(
    @PrimaryKey @ColumnInfo("comment_id") val commentId: String,
    @ColumnInfo("annotation_id") val annotationId: String,
    @ColumnInfo("actor_id") val actorId: String,
    val body: String,
    @ColumnInfo("created_at") val createdAt: Long,
)

@Entity(tableName = "reading_preference")
data class ReadingPreferenceEntity(
    @PrimaryKey val id: String = GLOBAL_ID,
    @ColumnInfo("font_scale") val fontScale: Float = 1f,
    @ColumnInfo("line_spacing") val lineSpacing: Float = 1.55f,
    @ColumnInfo("paragraph_spacing") val paragraphSpacing: Float = 1f,
    val theme: String = "SYSTEM",
    val brightness: Float = 1f,
    @ColumnInfo("page_mode") val pageMode: String = "PAGED",
    @ColumnInfo("progress_visible") val progressVisible: Boolean = true,
    @ColumnInfo("auto_page_enabled") val autoPageEnabled: Boolean = false,
    @ColumnInfo("auto_page_interval_ms") val autoPageIntervalMs: Long = 12000L,
    @ColumnInfo("updated_at") val updatedAt: Long = 0L,
) {
    companion object { const val GLOBAL_ID = "global" }
}
object ReadingSeriesStates { const val ONGOING = "ONGOING" }
