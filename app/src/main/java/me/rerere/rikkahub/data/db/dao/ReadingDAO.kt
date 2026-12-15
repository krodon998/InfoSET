package me.rerere.rikkahub.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import me.rerere.rikkahub.data.db.entity.*

@Dao
interface ReadingDAO {
    @Query("SELECT * FROM reading_item ORDER BY CASE WHEN last_opened_at IS NULL THEN 1 ELSE 0 END, last_opened_at DESC, updated_at DESC")
    fun observeItems(): Flow<List<ReadingItemEntity>>
    @Query("SELECT * FROM reading_item ORDER BY updated_at DESC") suspend fun allItems(): List<ReadingItemEntity>
    @Query("SELECT * FROM reading_item WHERE reading_item_id = :id") suspend fun getItem(id: String): ReadingItemEntity?
    @Query("SELECT * FROM reading_item WHERE source_object_id = :sourceObjectId") suspend fun getItemBySource(sourceObjectId: String): ReadingItemEntity?
    @Upsert suspend fun upsertItem(item: ReadingItemEntity)
    @Query("UPDATE reading_item SET favorite = :favorite, updated_at = :updatedAt WHERE reading_item_id = :id") suspend fun setFavorite(id: String, favorite: Boolean, updatedAt: Long): Int
    @Query("UPDATE reading_item SET last_opened_at = :openedAt WHERE reading_item_id = :id") suspend fun markOpened(id: String, openedAt: Long): Int

    @Query("SELECT * FROM reading_series ORDER BY updated_at DESC, title") fun observeSeries(): Flow<List<ReadingSeriesEntity>>
    @Query("SELECT * FROM reading_series WHERE series_id = :id") suspend fun getSeries(id: String): ReadingSeriesEntity?
    @Upsert suspend fun upsertSeries(series: ReadingSeriesEntity)
    @Upsert suspend fun upsertSeriesMember(member: ReadingSeriesMemberEntity)
    @Query("SELECT * FROM reading_series_member WHERE series_id = :seriesId ORDER BY order_index") suspend fun seriesMembers(seriesId: String): List<ReadingSeriesMemberEntity>

    @Query("SELECT * FROM reading_group ORDER BY owner_actor_id, sort_index, created_at") fun observeGroups(): Flow<List<ReadingGroupEntity>>
    @Query("SELECT * FROM reading_group WHERE group_id = :id") suspend fun getGroup(id: String): ReadingGroupEntity?
    @Query("SELECT COALESCE(MAX(sort_index), -1) + 1 FROM reading_group WHERE owner_actor_id = :ownerActorId") suspend fun nextGroupSortIndex(ownerActorId: String): Int
    @Upsert suspend fun upsertGroup(group: ReadingGroupEntity)
    @Query("DELETE FROM reading_group_membership WHERE group_id = :groupId") suspend fun deleteMembershipsForGroup(groupId: String)
    @Query("DELETE FROM reading_group WHERE group_id = :groupId") suspend fun deleteGroup(groupId: String): Int
    @Upsert suspend fun upsertGroupMembership(membership: ReadingGroupMembershipEntity)
    @Query("DELETE FROM reading_group_membership WHERE group_id = :groupId AND reading_item_id = :itemId") suspend fun removeGroupMembership(groupId: String, itemId: String): Int
    @Query("SELECT * FROM reading_group_membership WHERE group_id = :groupId ORDER BY sort_index") suspend fun groupMembers(groupId: String): List<ReadingGroupMembershipEntity>
    @Query("SELECT * FROM reading_group_membership WHERE reading_item_id = :itemId") suspend fun membershipsForItem(itemId: String): List<ReadingGroupMembershipEntity>

    @Query("SELECT p.* FROM reading_progress p JOIN reading_item i ON p.reading_item_id=i.reading_item_id AND p.document_version=i.document_version WHERE p.actor_id=:owner OR p.actor_id=:partner")
    fun shelfMarks(owner: String, partner: String): Flow<List<ReadingProgressEntity>>

    @Query("SELECT byte_count FROM source_document_version WHERE object_id=:source AND document_version=:version LIMIT 1")
    suspend fun volumeBytes(source: String, version: Int): Long?

    @Query("SELECT * FROM reading_progress WHERE reading_item_id=:item AND document_version=:version AND actor_id IN (:owner,:partner)")
    fun observeMarks(item: String, version: Int, owner: String, partner: String): Flow<List<ReadingProgressEntity>>

    @Upsert suspend fun upsertProgress(progress: ReadingProgressEntity)
    @Query("SELECT * FROM reading_progress WHERE actor_id = :actorId AND reading_item_id = :itemId AND document_version = :version") suspend fun getProgress(actorId: String, itemId: String, version: Int): ReadingProgressEntity?
    @Query("SELECT * FROM reading_progress WHERE actor_id = :actorId AND reading_item_id = :itemId ORDER BY document_version DESC") suspend fun progressHistory(actorId: String, itemId: String): List<ReadingProgressEntity>

    @Upsert suspend fun upsertAnnotation(annotation: ReadingAnnotationEntity)
    @Query("SELECT * FROM reading_annotation WHERE reading_item_id = :itemId AND document_version = :version ORDER BY section_id, start_offset, created_at") fun observeAnnotations(itemId: String, version: Int): Flow<List<ReadingAnnotationEntity>>
    @Query("SELECT * FROM reading_annotation WHERE reading_item_id = :itemId AND document_version = :version ORDER BY section_id, start_offset, created_at") suspend fun annotations(itemId: String, version: Int): List<ReadingAnnotationEntity>
    @Query("SELECT * FROM reading_annotation WHERE annotation_id = :id") suspend fun getAnnotation(id: String): ReadingAnnotationEntity?
    @Upsert suspend fun upsertComment(comment: ReadingCommentEntity)
    @Query("SELECT * FROM reading_comment WHERE annotation_id = :annotationId ORDER BY created_at") fun observeComments(annotationId: String): Flow<List<ReadingCommentEntity>>
    @Query("SELECT * FROM reading_comment WHERE annotation_id = :annotationId ORDER BY created_at") suspend fun comments(annotationId: String): List<ReadingCommentEntity>

    @Query("SELECT * FROM reading_preference WHERE id = :id") fun observePreference(id: String = ReadingPreferenceEntity.GLOBAL_ID): Flow<ReadingPreferenceEntity?>
    @Query("SELECT * FROM reading_preference WHERE id = :id") suspend fun getPreference(id: String = ReadingPreferenceEntity.GLOBAL_ID): ReadingPreferenceEntity?
    @Upsert suspend fun upsertPreference(preference: ReadingPreferenceEntity)
}
