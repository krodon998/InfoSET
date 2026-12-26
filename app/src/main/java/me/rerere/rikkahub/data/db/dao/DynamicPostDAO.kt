package me.rerere.rikkahub.data.db.dao

import androidx.room.Embedded
import androidx.room.Relation
import me.rerere.rikkahub.data.db.entity.DynamicPostInteractionTypes
import me.rerere.rikkahub.data.db.entity.DynamicPostStatuses
import me.rerere.rikkahub.data.db.entity.ActorAuditEventEntity
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow
import me.rerere.rikkahub.data.db.entity.DynamicPostEntity
import me.rerere.rikkahub.data.db.entity.DynamicPostInteractionEntity
import me.rerere.rikkahub.data.db.entity.DynamicPostObjectEntity
import me.rerere.rikkahub.data.db.entity.DynamicPostSnapshotState

data class PublishedMomentRow(
    @Embedded val post: DynamicPostEntity,
    val commentCount: Int,
    val reactionCount: Int,
    val viewerReacted: Boolean,
    @Relation(parentColumn = "id", entityColumn = "post_id")
    val objects: List<DynamicPostObjectEntity> = emptyList(),
)

data class PublishedDiscussion(
    @Embedded val post: DynamicPostEntity,
    @Relation(parentColumn = "id", entityColumn = "post_id")
    val interactions: List<DynamicPostInteractionEntity>,
    @Relation(parentColumn = "id", entityColumn = "post_id")
    val objects: List<DynamicPostObjectEntity> = emptyList(),
)

data class ChatMomentPreview(val state: String, val body: String?)

data class MomentNotificationSummary(
    val newPosts: Int,
    val comments: Int,
    val reactions: Int,
) {
    val total: Int get() = newPosts + comments + reactions
}

data class MomentNotificationRow(
    val id: String,
    val postId: String,
    val kind: String,
    val actorLabel: String,
    val createdAt: Long,
)

private const val NOTIFICATION_ROWS = """
        SELECT p.id AS id,
               p.id AS postId,
               'NEW_POST' AS kind,
               p.author_label AS actorLabel,
               COALESCE(p.published_at, p.created_at) AS createdAt
        FROM dynamic_post p
        WHERE p.status = 'PUBLISHED' AND p.deleted_at IS NULL
          AND p.author_id != :viewerId
          AND NOT EXISTS (SELECT 1 FROM object_source_state WHERE source_app_id = 'infoset.now'
            AND source_object_type = 'post' AND source_object_id = p.id)
        UNION ALL
        SELECT i.id AS id,
               i.post_id AS postId,
               CASE
                   WHEN i.type = 'REACTION' THEN 'REACTION'
                   WHEN i.type = 'REPLY' THEN 'REPLY'
                   ELSE 'COMMENT'
               END AS kind,
               i.actor_label AS actorLabel,
               i.created_at AS createdAt
        FROM dynamic_post_interaction i
        JOIN dynamic_post p ON p.id = i.post_id
        LEFT JOIN dynamic_post_interaction parent ON parent.id = i.parent_interaction_id
        WHERE i.deleted_at IS NULL
          AND i.actor_id != :viewerId
          AND NOT EXISTS (SELECT 1 FROM object_source_state WHERE source_app_id = 'infoset.now'
            AND source_object_type = 'post' AND source_object_id = p.id)
          AND p.status = 'PUBLISHED' AND p.deleted_at IS NULL
          AND (
              (i.type = 'REACTION' AND p.author_id = :viewerId)
              OR
              (i.type IN ('COMMENT','REPLY') AND (p.author_id = :viewerId OR parent.actor_id = :viewerId))
          )
"""

private const val NOTIFICATION_JOIN = """
    FROM (""" + NOTIFICATION_ROWS + """) n
    LEFT JOIN actor_audit_event r ON r.id = 'now/read/' || :viewerId || '/' || n.id
    AND r.action = 'NOW_NOTIFICATION_READ' AND r.source_ref = :viewerId
"""

data class NowNotification(
    @Embedded val row: MomentNotificationRow,
    val unread: Boolean,
)

data class NowNotificationCount(val total: Int, val unread: Int)

private const val OWNED_FILTER = """ FROM dynamic_post
    WHERE author_id = :authorId
      AND NOT EXISTS (SELECT 1 FROM object_source_state m WHERE m.source_object_id = dynamic_post.id
          AND m.source_app_id = 'infoset.now' AND m.source_object_type = 'post')
      AND (:status IS NULL OR status = :status)
      AND (:query IS NULL OR INSTR(LOWER(COALESCE(body, '')), LOWER(:query)) > 0)
      AND (:includeDeleted = 1 OR deleted_at IS NULL)
"""

private const val DISCUSSION_FILTER = """ FROM dynamic_post_interaction i
        INNER JOIN dynamic_post p ON p.id = i.post_id
        WHERE p.author_id = :owner AND p.deleted_at IS NULL
          AND NOT EXISTS (SELECT 1 FROM object_source_state m WHERE m.source_object_id=p.id
              AND m.source_app_id='infoset.now' AND m.source_object_type='post')
          AND (:post IS NULL OR p.id = :post)
          AND i.type IN ('COMMENT','REPLY','REACTION')
          AND (:kind = 'all' OR (:kind = 'comments' AND i.type != 'REACTION')
              OR (:kind = 'reactions' AND i.type = 'REACTION'))
"""

@Dao
interface DynamicPostDAO {
    /** All before/after reads and the audit commit marker share the write transaction. */
    @Transaction
    suspend fun nowTransaction(block: suspend () -> Unit) {
        block()
    }

    @Insert
    suspend fun insertNowAudit(row: ActorAuditEventEntity)

    @Query("SELECT * FROM actor_audit_event WHERE id = :id AND source_ref = :actor AND action LIKE 'NOW_%' LIMIT 1")
    suspend fun nowAudit(id: String, actor: String): ActorAuditEventEntity?

    @Query("""SELECT detail FROM actor_audit_event WHERE source_ref = :actor AND target_ref = :post
        AND occurred_at = :deletedAt AND action = 'NOW_DELETED_POST' ORDER BY rowid DESC LIMIT 1""")
    suspend fun deletionReceipt(actor: String, post: String, deletedAt: Long): String?

    @Query("SELECT n.*, r.id IS NULL AS unread " + NOTIFICATION_JOIN + """
        WHERE (:unreadOnly = 0 OR r.id IS NULL)
          AND (:notificationId IS NULL OR n.id = :notificationId)
          AND (:stamp IS NULL OR n.createdAt < :stamp OR (n.createdAt = :stamp AND n.id < :afterId))
        ORDER BY n.createdAt DESC, n.id DESC LIMIT :limit""")
    suspend fun notificationPage(
        viewerId: String, notificationId: String?, unreadOnly: Boolean, stamp: Long?, afterId: String, limit: Int,
    ): List<NowNotification>

    @Query("SELECT COUNT(*) AS total, COUNT(*) - COUNT(r.id) AS unread " + NOTIFICATION_JOIN)
    suspend fun notificationCount(viewerId: String): NowNotificationCount

    @Query("SELECT COUNT(*)" + OWNED_FILTER)
    suspend fun countOwned(authorId: String, status: String?, query: String?, includeDeleted: Boolean): Int

    @Query("SELECT *" + OWNED_FILTER + """
        AND (:stamp IS NULL OR updated_at < :stamp OR (updated_at = :stamp AND id < :afterId))
        ORDER BY updated_at DESC, id DESC LIMIT :limit""")
    suspend fun pageOwned(
        authorId: String, status: String?, query: String?, includeDeleted: Boolean,
        stamp: Long?, afterId: String, limit: Int,
    ): List<DynamicPostEntity>

    @Query("""SELECT EXISTS(SELECT 1 FROM object_source_state WHERE source_object_id = :id
        AND source_app_id = 'infoset.now' AND source_object_type = 'post')""")
    suspend fun isPostUnavailable(id: String): Boolean

    @Query("DELETE FROM dynamic_post_interaction WHERE id = :id AND post_id = :postId")
    suspend fun removeInteraction(id: String, postId: String): Int

    @Update
    suspend fun updateInteraction(row: DynamicPostInteractionEntity): Int

    @Query("""DELETE FROM dynamic_post WHERE id = :id
        AND NOT EXISTS (SELECT 1 FROM dynamic_post_interaction WHERE post_id = :id)
        AND NOT EXISTS (SELECT 1 FROM dynamic_post_object WHERE post_id = :id)""")
    suspend fun removeUnreferencedImport(id: String): Int

    @Transaction
    @Query("""
        SELECT p.*, (
            SELECT COUNT(*) FROM dynamic_post_interaction i
            WHERE i.post_id = p.id AND i.type IN ('COMMENT', 'REPLY') AND i.deleted_at IS NULL
        ) AS commentCount,
        (SELECT COUNT(*) FROM dynamic_post_interaction i
         WHERE i.post_id = p.id AND i.type = 'REACTION') AS reactionCount,
        EXISTS(SELECT 1 FROM dynamic_post_interaction i
               WHERE i.post_id = p.id AND i.type = 'REACTION' AND i.actor_id = :viewerId) AS viewerReacted
        FROM dynamic_post p WHERE p.status = 'PUBLISHED' AND p.deleted_at IS NULL
        AND NOT EXISTS (SELECT 1 FROM object_source_state m WHERE m.source_object_id = p.id
            AND m.source_app_id = 'infoset.now' AND m.source_object_type = 'post')
        ORDER BY p.published_at DESC, p.created_at DESC, p.id DESC LIMIT :limit
    """)
    fun observePublishedRows(limit: Int, viewerId: String): Flow<List<PublishedMomentRow>>

    @Query("""
        SELECT CASE WHEN marker.state = 'DELETED' OR p.deleted_at IS NOT NULL OR p.status = 'DELETED' THEN 'DELETED'
                    WHEN marker.state IS NOT NULL OR p.id IS NULL THEN 'UNAVAILABLE'
                    WHEN p.status = 'PUBLISHED' THEN 'AVAILABLE' ELSE 'RESTRICTED' END AS state,
               CASE WHEN marker.state IS NULL AND p.status = 'PUBLISHED' AND p.deleted_at IS NULL
                    THEN substr(p.body, 1, 160) END AS body
        FROM (SELECT :postId AS id) target
        LEFT JOIN dynamic_post p ON p.id = target.id
        LEFT JOIN object_source_state marker ON marker.source_object_id = target.id
            AND marker.source_app_id = 'infoset.now' AND marker.source_object_type = 'post'
    """)
    fun observeChatMoment(postId: String): Flow<ChatMomentPreview>

    @Transaction
    @Query("""SELECT * FROM dynamic_post WHERE id = :postId AND status = 'PUBLISHED' AND deleted_at IS NULL
        AND NOT EXISTS (SELECT 1 FROM object_source_state WHERE source_object_id = :postId
            AND source_app_id = 'infoset.now' AND source_object_type = 'post')""")
    fun observePublishedDiscussion(postId: String): Flow<PublishedDiscussion?>

    @Insert
    suspend fun insertPost(post: DynamicPostEntity)

    @Update
    suspend fun updatePost(post: DynamicPostEntity): Int

    @Insert
    suspend fun insertObjects(objects: List<DynamicPostObjectEntity>)

    @Insert
    suspend fun insertInteraction(interaction: DynamicPostInteractionEntity)

    @Query("SELECT * FROM dynamic_post WHERE id = :id LIMIT 1")
    suspend fun getPost(id: String): DynamicPostEntity?

    @Query("""SELECT * FROM dynamic_post
        WHERE author_id = :authorId
          AND (:status IS NULL OR status = :status)
          AND (:query IS NULL OR LOWER(COALESCE(body, '')) LIKE '%' || LOWER(:query) || '%')
          AND (:includeDeleted = 1 OR deleted_at IS NULL)
        ORDER BY updated_at DESC, id DESC LIMIT :limit""")
    suspend fun listOwned(
        authorId: String,
        status: String?,
        query: String?,
        includeDeleted: Boolean,
        limit: Int,
    ): List<DynamicPostEntity>

    @Query(
        "SELECT * FROM dynamic_post WHERE status = 'SCHEDULED' AND scheduled_at IS NOT NULL " +
            "AND deleted_at IS NULL ORDER BY scheduled_at, id"
    )
    suspend fun getAllScheduled(): List<DynamicPostEntity>

    @Query(
        "SELECT * FROM dynamic_post WHERE status = 'PUBLISHED' AND deleted_at IS NULL " +
            "ORDER BY published_at DESC, created_at DESC LIMIT :limit"
    )
    fun observeTimeline(limit: Int = 100): Flow<List<DynamicPostEntity>>

    @Query("""
        SELECT
            (
                SELECT COUNT(*) FROM dynamic_post p
                WHERE p.status = 'PUBLISHED' AND p.deleted_at IS NULL
                  AND p.author_id != :viewerId
                  AND COALESCE(p.published_at, p.created_at) > :since
            ) AS newPosts,
            (
                SELECT COUNT(*) FROM dynamic_post_interaction i
                JOIN dynamic_post p ON p.id = i.post_id
                LEFT JOIN dynamic_post_interaction parent ON parent.id = i.parent_interaction_id
                WHERE i.type IN ('COMMENT','REPLY')
                  AND i.deleted_at IS NULL
                  AND i.actor_id != :viewerId
                  AND i.created_at > :since
                  AND p.status = 'PUBLISHED' AND p.deleted_at IS NULL
                  AND (p.author_id = :viewerId OR parent.actor_id = :viewerId)
            ) AS comments,
            (
                SELECT COUNT(*) FROM dynamic_post_interaction i
                JOIN dynamic_post p ON p.id = i.post_id
                WHERE i.type = 'REACTION'
                  AND i.actor_id != :viewerId
                  AND i.created_at > :since
                  AND p.status = 'PUBLISHED' AND p.deleted_at IS NULL
                  AND p.author_id = :viewerId
            ) AS reactions
    """)
    fun observeNotificationSummary(viewerId: String, since: Long): Flow<MomentNotificationSummary>

    @Query(NOTIFICATION_ROWS + " ORDER BY createdAt DESC, id DESC LIMIT :limit")
    fun observeNotificationRows(viewerId: String, limit: Int = 100): Flow<List<MomentNotificationRow>>

    @Query(
        "SELECT * FROM dynamic_post WHERE status = 'DRAFT' AND author_id = :authorId " +
            "ORDER BY updated_at DESC LIMIT :limit"
    )
    fun observeDrafts(authorId: String, limit: Int = 100): Flow<List<DynamicPostEntity>>

    @Query(
        "SELECT * FROM dynamic_post WHERE status = 'SCHEDULED' AND author_id = :authorId " +
            "ORDER BY scheduled_at, created_at LIMIT :limit"
    )
    fun observeScheduled(authorId: String, limit: Int = 100): Flow<List<DynamicPostEntity>>

    @Query(
        "SELECT * FROM dynamic_post WHERE status = 'ARCHIVED' AND author_id = :authorId " +
            "ORDER BY archived_at DESC, published_at DESC LIMIT :limit"
    )
    fun observeArchived(authorId: String, limit: Int = 100): Flow<List<DynamicPostEntity>>

    @Query("SELECT * FROM dynamic_post_object WHERE post_id = :postId ORDER BY position, created_at, id")
    fun observeObjects(postId: String): Flow<List<DynamicPostObjectEntity>>

    @Query("SELECT * FROM dynamic_post_object WHERE post_id = :postId ORDER BY position, created_at, id")
    suspend fun getObjects(postId: String): List<DynamicPostObjectEntity>

    @Query(
        "SELECT * FROM dynamic_post_interaction WHERE post_id = :postId " +
            "ORDER BY created_at, id"
    )
    fun observeInteractions(postId: String): Flow<List<DynamicPostInteractionEntity>>

    @Query(
        "SELECT * FROM dynamic_post_interaction WHERE post_id = :postId " +
            "ORDER BY created_at, id"
    )
    suspend fun getInteractions(postId: String): List<DynamicPostInteractionEntity>

    @Query("SELECT COUNT(*)" + DISCUSSION_FILTER)
    suspend fun countInteractions(owner: String, post: String?, kind: String): Int

    @Query("SELECT i.*" + DISCUSSION_FILTER + """
          AND (:stamp IS NULL OR i.created_at > :stamp OR (i.created_at = :stamp AND i.id > :afterId))
        ORDER BY i.created_at, i.id LIMIT :limit""")
    suspend fun ownedInteractions(
        owner: String, post: String?, kind: String, stamp: Long?, afterId: String, limit: Int,
    ): List<DynamicPostInteractionEntity>

    @Query("SELECT * FROM dynamic_post_interaction WHERE id = :id LIMIT 1")
    suspend fun getInteraction(id: String): DynamicPostInteractionEntity?

    @Query("DELETE FROM dynamic_post_interaction WHERE id = :id AND source = 'historical_comment' " +
        "AND NOT EXISTS (SELECT 1 FROM dynamic_post_interaction WHERE parent_interaction_id = :id)")
    suspend fun removeHistoricalComment(id: String): Int

    @Query(
        "SELECT * FROM dynamic_post_interaction WHERE post_id = :postId AND actor_id = :actorId " +
            "AND type = 'REACTION' LIMIT 1"
    )
    suspend fun getReaction(postId: String, actorId: String): DynamicPostInteractionEntity?

    @Query(
        "SELECT EXISTS(SELECT 1 FROM dynamic_post_interaction WHERE post_id = :postId " +
            "AND actor_id = :actorId AND type = 'FAVORITE' LIMIT 1)"
    )
    suspend fun hasFavorite(postId: String, actorId: String): Boolean

    @Query("DELETE FROM dynamic_post_object WHERE post_id = :postId")
    suspend fun deleteObjects(postId: String): Int

    @Query(
        "DELETE FROM dynamic_post_interaction WHERE post_id = :postId " +
            "AND actor_id = :actorId AND type = :type"
    )
    suspend fun deleteActorInteraction(postId: String, actorId: String, type: String): Int

    @Query("DELETE FROM dynamic_post_interaction WHERE post_id = :postId")
    suspend fun deleteAllInteractions(postId: String): Int

    @Query(
        "UPDATE dynamic_post SET body = :body, status = :status, scheduled_at = :scheduledAt, " +
            "original_time_zone_id = COALESCE(original_time_zone_id, :originalTimeZoneId), " +
            "updated_at = :updatedAt WHERE id = :id AND author_id = :authorId " +
            "AND status IN ('DRAFT','SCHEDULED')"
    )
    suspend fun updatePending(
        id: String,
        authorId: String,
        body: String?,
        status: String,
        scheduledAt: Long?,
        originalTimeZoneId: String?,
        updatedAt: Long,
    ): Int

    @Query(
        "UPDATE dynamic_post SET status = 'PUBLISHED', published_at = :publishedAt, " +
            "updated_at = :updatedAt WHERE id = :id AND author_id = :authorId " +
            "AND status IN ('DRAFT','SCHEDULED') AND deleted_at IS NULL"
    )
    suspend fun publish(
        id: String,
        authorId: String,
        publishedAt: Long,
        updatedAt: Long,
    ): Int

    @Query(
        "UPDATE dynamic_post SET status = 'PUBLISHED', published_at = :publishedAt, " +
            "updated_at = :updatedAt WHERE id = :id AND status = 'SCHEDULED' " +
            "AND scheduled_at IS NOT NULL AND scheduled_at <= :publishedAt " +
            "AND published_at IS NULL AND deleted_at IS NULL"
    )
    suspend fun publishDue(
        id: String,
        publishedAt: Long,
        updatedAt: Long,
    ): Int

    @Query(
        "UPDATE dynamic_post SET body = :body, updated_at = :updatedAt " +
            "WHERE id = :id AND author_id = :authorId AND status = 'PUBLISHED' AND deleted_at IS NULL"
    )
    suspend fun editPublishedBody(id: String, authorId: String, body: String?, updatedAt: Long): Int

    @Query(
        "UPDATE dynamic_post SET status = 'ARCHIVED', archived_at = :archivedAt, updated_at = :updatedAt " +
            "WHERE id = :id AND author_id = :authorId AND status = 'PUBLISHED' AND deleted_at IS NULL"
    )
    suspend fun archive(id: String, authorId: String, archivedAt: Long, updatedAt: Long): Int

    @Query(
        "UPDATE dynamic_post SET status = 'PUBLISHED', archived_at = NULL, updated_at = :updatedAt " +
            "WHERE id = :id AND author_id = :authorId AND status = 'ARCHIVED' AND deleted_at IS NULL"
    )
    suspend fun restoreArchive(id: String, authorId: String, updatedAt: Long): Int

    @Query(
        "UPDATE dynamic_post SET status = 'DELETED', body = NULL, deleted_at = :deletedAt, " +
            "updated_at = :updatedAt WHERE id = :id AND author_id = :authorId " +
            "AND status != 'DELETED'"
    )
    suspend fun tombstonePost(id: String, authorId: String, deletedAt: Long, updatedAt: Long): Int

    @Query(
        "UPDATE dynamic_post_interaction SET value = NULL, deleted_at = :deletedAt, updated_at = :updatedAt " +
            "WHERE id = :id AND actor_id = :actorId AND type IN ('COMMENT','REPLY') AND deleted_at IS NULL"
    )
    suspend fun tombstoneComment(id: String, actorId: String, deletedAt: Long, updatedAt: Long): Int

    @Transaction
    suspend fun insertPublishedComment(row: DynamicPostInteractionEntity) {
        val post = requireNotNull(getPost(row.postId)) { "post not found" }
        require(post.status == DynamicPostStatuses.PUBLISHED && post.deletedAt == null) {
            "interactions require a published post"
        }
        row.parentInteractionId?.let { id ->
            val parent = requireNotNull(getInteraction(id)) { "reply parent not found" }
            require(parent.postId == row.postId && parent.deletedAt == null) { "reply parent unavailable" }
            require(parent.type == DynamicPostInteractionTypes.COMMENT || parent.type == DynamicPostInteractionTypes.REPLY) {
                "reply parent must be a comment or reply"
            }
        }
        insertInteraction(row)
    }

    @Transaction
    suspend fun insertPostWithObjects(
        post: DynamicPostEntity,
        objects: List<DynamicPostObjectEntity>,
    ) {
        insertPost(post)
        if (objects.isNotEmpty()) insertObjects(objects)
    }

    @Transaction
    suspend fun replacePendingObjects(
        postId: String,
        objects: List<DynamicPostObjectEntity>,
    ) {
        deleteObjects(postId)
        if (objects.isNotEmpty()) insertObjects(objects)
    }

    @Transaction
    suspend fun updatePendingWithObjects(
        id: String,
        authorId: String,
        body: String?,
        status: String,
        scheduledAt: Long?,
        originalTimeZoneId: String?,
        updatedAt: Long,
        objects: List<DynamicPostObjectEntity>?,
    ): Int {
        val changed = updatePending(
            id,
            authorId,
            body,
            status,
            scheduledAt,
            originalTimeZoneId,
            updatedAt,
        )
        if (changed == 1 && objects != null) {
            deleteObjects(id)
            if (objects.isNotEmpty()) insertObjects(objects)
        }
        return changed
    }

    @Transaction
    suspend fun replaceActorInteraction(
        interaction: DynamicPostInteractionEntity?,
        postId: String,
        actorId: String,
        type: String,
        toggleIfCurrent: Boolean,
    ) {
        val post = getPost(postId)
        check(post?.status == DynamicPostStatuses.PUBLISHED && post.deletedAt == null)
        val remove = toggleIfCurrent && when (type) {
            DynamicPostInteractionTypes.REACTION -> getReaction(postId, actorId)?.value == interaction?.value
            DynamicPostInteractionTypes.FAVORITE -> hasFavorite(postId, actorId)
            else -> error("Unsupported toggle")
        }
        deleteActorInteraction(postId, actorId, type)
        if (!remove && interaction != null) insertInteraction(interaction)
    }

    @Transaction
    suspend fun snapshotPost(postId: String): DynamicPostSnapshotState? {
        val post = getPost(postId) ?: return null
        return DynamicPostSnapshotState(
            post = post,
            objects = getObjects(postId),
            interactions = getInteractions(postId),
        )
    }

    @Transaction
    suspend fun restoreSnapshots(
        expected: List<DynamicPostSnapshotState>,
        before: List<DynamicPostSnapshotState>,
    ) {
        require(expected.isNotEmpty() && expected.size == before.size)
        require(expected.map { it.post.id } == before.map { it.post.id })
        for (state in expected) {
            check(snapshotPost(state.post.id) == state) {
                "Now post changed after rollback receipt: " + state.post.id
            }
        }
        for ((index, state) in before.withIndex()) {
            val current = expected[index]
            if (state.post != current.post) {
                check(updatePost(state.post) == 1) { "Now post disappeared: " + state.post.id }
            }
            if (state.objects != current.objects) {
                deleteObjects(state.post.id)
                if (state.objects.isNotEmpty()) insertObjects(state.objects)
            }
            // Unchanged partner activity must not re-fire insert/delete notifications on rollback.
            val old = current.interactions.associateBy { it.id }
            val target = state.interactions.associateBy { it.id }
            for (id in old.keys - target.keys) check(removeInteraction(id, state.post.id) == 1)
            for (row in state.interactions) {
                when (old[row.id]) {
                    null -> insertInteraction(row)
                    row -> Unit
                    else -> check(updateInteraction(row) == 1)
                }
            }
        }
    }

    @Transaction
    suspend fun archiveBatch(postIds: List<String>, authorId: String, now: Long): Int {
        require(postIds.isNotEmpty() && postIds.size <= 100 && postIds.distinct().size == postIds.size)
        for (id in postIds) check(archive(id, authorId, now, now) == 1) { "Post cannot be archived: " + id }
        return postIds.size
    }

    @Transaction
    suspend fun restoreArchiveBatch(postIds: List<String>, authorId: String, now: Long): Int {
        require(postIds.isNotEmpty() && postIds.size <= 100 && postIds.distinct().size == postIds.size)
        for (id in postIds) check(restoreArchive(id, authorId, now) == 1) { "Post cannot be restored: " + id }
        return postIds.size
    }

    @Transaction
    suspend fun deletePostBatch(postIds: List<String>, authorId: String, now: Long): Int {
        require(postIds.isNotEmpty() && postIds.size <= 100 && postIds.distinct().size == postIds.size)
        for (id in postIds) check(deletePostContent(id, authorId, now)) { "Post cannot be deleted: " + id }
        return postIds.size
    }

    @Transaction
    suspend fun deletePostContent(
        postId: String,
        authorId: String,
        deletedAt: Long,
    ): Boolean {
        val changed = tombstonePost(postId, authorId, deletedAt, deletedAt) == 1
        if (!changed) return false
        deleteObjects(postId)
        deleteAllInteractions(postId)
        return true
    }
}
