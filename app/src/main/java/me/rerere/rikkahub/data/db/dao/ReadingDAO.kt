package me.rerere.rikkahub.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import me.rerere.rikkahub.data.db.entity.*
import me.rerere.rikkahub.data.repository.REMOVED_READING_PREFIX

/** Visible chapters only. A favorite or a reorder must not change the date of the text. */
data class ReadingSeriesActivity(val seriesId: String, val chapterCount: Int, val latestAt: Long)

/** Read-only projection of the reserved shelf group, with no document bytes or private notes. */
data class ReadingTrashEntry(
    val itemId: String,
    val title: String,
    val author: String?,
    val seriesId: String?,
    val seriesTitle: String?,
    val orderIndex: Int?,
    val documentVersion: Int,
    val favorite: Boolean,
    val authoredByMe: Boolean,
)

@Dao
interface ReadingDAO {
    @Query("""SELECT EXISTS(SELECT 1 FROM reading_annotation WHERE reading_item_id=:item AND actor_id!=:actor)
        OR EXISTS(SELECT 1 FROM reading_comment WHERE actor_id!=:actor AND annotation_id IN
            (SELECT annotation_id FROM reading_annotation WHERE reading_item_id=:item))
        OR EXISTS(SELECT 1 FROM reading_progress WHERE reading_item_id=:item AND actor_id!=:actor)
        OR EXISTS(SELECT 1 FROM reading_group_membership m JOIN reading_group g ON g.group_id=m.group_id
            WHERE m.reading_item_id=:item AND g.owner_actor_id!=:actor)""")
    suspend fun hasOtherReader(item: String, actor: String): Boolean
    @Query("DELETE FROM reading_comment WHERE annotation_id IN (SELECT annotation_id FROM reading_annotation WHERE reading_item_id = :item)")
    suspend fun purgeComments(item: String)
    @Query("DELETE FROM reading_annotation WHERE reading_item_id = :item")
    suspend fun purgeAnnotations(item: String)
    @Query("DELETE FROM reading_progress WHERE reading_item_id = :item")
    suspend fun purgeProgress(item: String)
    @Query("DELETE FROM reading_group_membership WHERE reading_item_id = :item")
    suspend fun purgeGroups(item: String)
    @Query("DELETE FROM reading_series_member WHERE reading_item_id = :item")
    suspend fun purgeSeriesMembership(item: String)
    @Query("DELETE FROM reading_item WHERE reading_item_id = :item")
    suspend fun purgeItem(item: String): Int

    @Query("""DELETE FROM reading_item WHERE reading_item_id = :id
        AND last_opened_at IS NULL AND favorite = 0
        AND NOT EXISTS (SELECT 1 FROM reading_annotation WHERE reading_item_id = :id)
        AND NOT EXISTS (SELECT 1 FROM reading_progress WHERE reading_item_id = :id)
        AND NOT EXISTS (SELECT 1 FROM reading_group_membership WHERE reading_item_id = :id)""")
    suspend fun removeUnusedImport(id: String): Int

    @Query("DELETE FROM reading_series_member WHERE series_id = :series AND reading_item_id = :id")
    suspend fun removeImportMember(series: String, id: String): Int

    @Query("""DELETE FROM reading_series WHERE series_id = :series
        AND NOT EXISTS (SELECT 1 FROM reading_series_member WHERE series_id = :series)""")
    suspend fun removeEmptyImportSeries(series: String): Int

    @Query("SELECT * FROM reading_item ORDER BY CASE WHEN last_opened_at IS NULL THEN 1 ELSE 0 END, last_opened_at DESC, updated_at DESC")
    fun observeItems(): Flow<List<ReadingItemEntity>>
    @Query("SELECT * FROM reading_item ORDER BY updated_at DESC") suspend fun allItems(): List<ReadingItemEntity>
    @Query("SELECT * FROM reading_item WHERE reading_item_id = :id") suspend fun getItem(id: String): ReadingItemEntity?
    @Query("SELECT * FROM reading_item WHERE source_object_id = :sourceObjectId") suspend fun getItemBySource(sourceObjectId: String): ReadingItemEntity?
    @Query("SELECT * FROM reading_item WHERE reading_item_id = :id")
    fun observeItem(id: String): Flow<ReadingItemEntity?>

    // Query the members and the shared trash in one snapshot. Older imports may lack a member row.
    @Query("""
        SELECT i.* FROM reading_item i
        LEFT JOIN reading_series_member m
            ON m.series_id = i.series_id AND m.reading_item_id = i.reading_item_id
        WHERE i.series_id = :series AND NOT EXISTS (
            SELECT 1 FROM reading_group_membership g
            WHERE g.group_id = :trash AND g.reading_item_id = i.reading_item_id
        )
        ORDER BY COALESCE(m.order_index, i.series_order, 2147483647), i.source_path, i.reading_item_id
    """)
    fun observeChapters(series: String, trash: String): Flow<List<ReadingItemEntity>>

    // The reserved membership is authoritative. Legacy imports may lack a series or member row.
    @Query("""
        SELECT i.reading_item_id AS itemId, i.title, i.author, i.series_id AS seriesId,
               s.title AS seriesTitle, COALESCE(m.order_index, i.series_order) AS orderIndex,
               i.document_version AS documentVersion, i.favorite,
               CASE WHEN (s.owner_actor_id = :actor OR s.owner_actor_id = :owner) AND m.reading_item_id IS NOT NULL
                    AND o.source_binding_id = :binding THEN 1 ELSE 0 END AS authoredByMe
        FROM reading_group_membership t
        JOIN reading_group g ON g.group_id = t.group_id
        JOIN reading_item i ON i.reading_item_id = t.reading_item_id
        LEFT JOIN reading_series s ON s.series_id = i.series_id
        LEFT JOIN reading_series_member m
            ON m.series_id = i.series_id AND m.reading_item_id = i.reading_item_id
        LEFT JOIN source_object_registry o ON o.object_id = i.source_object_id
        WHERE g.group_id = :trash AND g.owner_actor_id = :owner
        ORDER BY s.title, i.series_id, COALESCE(m.order_index, i.series_order, 2147483647),
                 i.source_path, i.reading_item_id
        LIMIT :limit OFFSET :offset
    """)
    suspend fun sharedRemoved(
        trash: String, owner: String, actor: String, binding: String, limit: Int, offset: Int,
    ): List<ReadingTrashEntry>

    @Upsert suspend fun upsertItem(item: ReadingItemEntity)
    @Query("UPDATE reading_item SET favorite = :favorite, updated_at = :updatedAt WHERE reading_item_id = :id") suspend fun setFavorite(id: String, favorite: Boolean, updatedAt: Long): Int
    @Query("UPDATE reading_item SET last_opened_at = :openedAt WHERE reading_item_id = :id") suspend fun markOpened(id: String, openedAt: Long): Int

    @Query("""
        SELECT i.series_id AS seriesId, COUNT(*) AS chapterCount,
               MAX(COALESCE(v.created_at, i.created_at)) AS latestAt
        FROM reading_item i
        LEFT JOIN source_document_version v
            ON v.object_id = i.source_object_id AND v.document_version = i.document_version
        WHERE i.series_id IS NOT NULL AND TRIM(i.series_id) != '' AND NOT EXISTS (
            SELECT 1 FROM reading_group_membership g
            WHERE g.group_id = :trash AND g.reading_item_id = i.reading_item_id
        )
        GROUP BY i.series_id
    """)
    fun observeSeriesActivity(trash: String): Flow<List<ReadingSeriesActivity>>

    @Query("SELECT * FROM reading_series")
    suspend fun importSeriesSnapshot(): List<ReadingSeriesEntity>

    @Query("SELECT * FROM reading_series ORDER BY updated_at DESC, title") fun observeSeries(): Flow<List<ReadingSeriesEntity>>
    @Query("SELECT * FROM reading_series WHERE series_id = :id") suspend fun getSeries(id: String): ReadingSeriesEntity?
    @Upsert suspend fun upsertSeries(series: ReadingSeriesEntity)
    @Query("SELECT reading_item_id FROM reading_item WHERE series_id = 'novel:' || source_object_id")
    suspend fun authoredRoots(): List<String>

    @Query("SELECT * FROM reading_series_member WHERE reading_item_id = :id")
    suspend fun membershipsForChapter(id: String): List<ReadingSeriesMemberEntity>

    @Query("SELECT * FROM reading_item WHERE series_id = :series ORDER BY series_order, reading_item_id")
    suspend fun seriesItems(series: String): List<ReadingItemEntity>

    @Query("""UPDATE reading_item SET series_id = :series, series_order = :position
        WHERE reading_item_id = :id""")
    suspend fun assignChapter(id: String, series: String, position: Int): Int

    @Upsert suspend fun upsertSeriesMember(member: ReadingSeriesMemberEntity)
    @Query("SELECT COUNT(*) FROM reading_item WHERE series_id = :seriesId")
    suspend fun countSeriesItems(seriesId: String): Int

    @Query("SELECT * FROM reading_series_member WHERE series_id = :seriesId ORDER BY order_index") suspend fun seriesMembers(seriesId: String): List<ReadingSeriesMemberEntity>

    @Query("SELECT * FROM reading_group WHERE group_id NOT GLOB '${REMOVED_READING_PREFIX}*' ORDER BY owner_actor_id, sort_index, created_at") fun observeGroups(): Flow<List<ReadingGroupEntity>>
    @Query("SELECT * FROM reading_group WHERE group_id NOT GLOB '${REMOVED_READING_PREFIX}*' ORDER BY owner_actor_id, sort_index, created_at")
    suspend fun groupsNow(): List<ReadingGroupEntity>

    @Query("""
        SELECT m.* FROM reading_group_membership m
        JOIN reading_group g ON g.group_id = m.group_id
        WHERE g.owner_actor_id = :actor AND g.group_id NOT GLOB '${REMOVED_READING_PREFIX}*'
    """)
    fun observeOwnedGroupMemberships(actor: String): Flow<List<ReadingGroupMembershipEntity>>

    @Query("SELECT DISTINCT reading_item_id FROM reading_group_membership WHERE group_id NOT GLOB '${REMOVED_READING_PREFIX}*'")
    fun observeGroupedItems(): Flow<List<String>>
    @Query("SELECT * FROM reading_group WHERE group_id = :id") suspend fun getGroup(id: String): ReadingGroupEntity?
    @Query("SELECT COALESCE(MAX(sort_index), -1) + 1 FROM reading_group WHERE owner_actor_id = :ownerActorId") suspend fun nextGroupSortIndex(ownerActorId: String): Int
    @Upsert suspend fun upsertGroup(group: ReadingGroupEntity)
    @Query("DELETE FROM reading_group_membership WHERE group_id = :groupId") suspend fun deleteMembershipsForGroup(groupId: String)
    @Query("DELETE FROM reading_group WHERE group_id = :groupId") suspend fun deleteGroup(groupId: String): Int
    @Upsert suspend fun upsertGroupMembership(membership: ReadingGroupMembershipEntity)
    @Query("DELETE FROM reading_group_membership WHERE group_id = :groupId AND reading_item_id = :itemId") suspend fun removeGroupMembership(groupId: String, itemId: String): Int
    @Query("SELECT * FROM reading_group_membership WHERE group_id = :groupId ORDER BY sort_index") suspend fun groupMembers(groupId: String): List<ReadingGroupMembershipEntity>
    @Query("SELECT * FROM reading_group_membership WHERE reading_item_id = :itemId AND group_id NOT GLOB '${REMOVED_READING_PREFIX}*'") suspend fun membershipsForItem(itemId: String): List<ReadingGroupMembershipEntity>

    @Query("SELECT COUNT(*) FROM reading_item WHERE reading_item_id IN (:ids)")
    suspend fun countItems(ids: List<String>): Int

    @Query("""
        SELECT m.reading_item_id FROM reading_group_membership m
        JOIN reading_group g ON g.group_id=m.group_id
        WHERE g.group_id=:groupId AND (:owner IS NULL OR g.owner_actor_id=:owner)
        ORDER BY m.sort_index, m.reading_item_id
    """)
    fun observeGroupItemIds(groupId: String, owner: String?): Flow<List<String>>

    @Upsert
    suspend fun upsertMemberships(rows: List<ReadingGroupMembershipEntity>)

    @Query("DELETE FROM reading_group_membership WHERE group_id=:groupId AND reading_item_id IN (:ids)")
    suspend fun removeMemberships(groupId: String, ids: List<String>): Int

    @Query("""
        SELECT a.* FROM reading_annotation a
        JOIN reading_item b ON b.reading_item_id=a.reading_item_id
        JOIN source_document_version v ON v.object_id=b.source_object_id AND v.document_version=a.document_version
        WHERE a.actor_id IN (:owner, :partner)
          AND NOT EXISTS (
            SELECT 1 FROM reading_group_membership m
            WHERE m.group_id=:removedId AND m.reading_item_id=b.reading_item_id
          )
        ORDER BY a.created_at DESC, a.annotation_id
    """)
    fun observeShelfNotes(owner: String, partner: String, removedId: String): Flow<List<ReadingAnnotationEntity>>

    @Query("SELECT p.* FROM reading_progress p JOIN reading_item i ON p.reading_item_id=i.reading_item_id AND p.document_version=i.document_version WHERE p.actor_id=:owner OR p.actor_id=:partner")
    fun shelfMarks(owner: String, partner: String): Flow<List<ReadingProgressEntity>>

    @Query("SELECT byte_count FROM source_document_version WHERE object_id=:source AND document_version=:version LIMIT 1")
    suspend fun volumeBytes(source: String, version: Int): Long?

    @Query("SELECT * FROM reading_progress WHERE reading_item_id=:item AND document_version=:version AND actor_id IN (:owner,:partner)")
    fun observeMarks(item: String, version: Int, owner: String, partner: String): Flow<List<ReadingProgressEntity>>

    @Upsert suspend fun upsertProgress(progress: ReadingProgressEntity)
    @Query("SELECT * FROM reading_progress WHERE actor_id = :actorId AND reading_item_id = :itemId AND document_version = :version") suspend fun getProgress(actorId: String, itemId: String, version: Int): ReadingProgressEntity?
    @Query("SELECT * FROM reading_progress WHERE actor_id = :actorId AND reading_item_id = :itemId ORDER BY document_version DESC") suspend fun progressHistory(actorId: String, itemId: String): List<ReadingProgressEntity>

    @Query("DELETE FROM reading_comment WHERE annotation_id=:id")
    suspend fun clearThread(id:String)

    @Query("DELETE FROM reading_annotation WHERE annotation_id=:id AND actor_id=:actor")
    suspend fun deleteOwnedMark(id:String,actor:String):Int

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
