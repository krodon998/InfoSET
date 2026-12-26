package me.rerere.rikkahub.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import me.rerere.rikkahub.data.db.dao.DynamicPostDAO
import me.rerere.rikkahub.data.db.entity.ActorAuditEventEntity
import me.rerere.rikkahub.data.db.entity.DynamicPostEntity
import me.rerere.rikkahub.data.db.entity.DynamicPostInteractionEntity
import me.rerere.rikkahub.data.db.entity.DynamicPostInteractionTypes
import me.rerere.rikkahub.data.db.entity.DynamicPostObjectEntity
import me.rerere.rikkahub.data.db.entity.DynamicPostStatuses
import me.rerere.rikkahub.data.db.entity.DynamicPostSnapshotState
import java.time.ZoneId
import kotlin.time.Clock
import kotlin.uuid.Uuid

const val DYNAMIC_POST_SOURCE_NATIVE = "NATIVE"

enum class DynamicPostNotificationKind {
    NEW_POST,
    COMMENT,
    REACTION,
}

fun interface DynamicPostNotifier {
    fun notify(kind: DynamicPostNotificationKind, actorLabel: String): Boolean
}

@kotlinx.serialization.Serializable
data class DynamicPostObjectDraft(
    val kind: String,
    val ref: String,
    val label: String? = null,
    val payloadJson: String? = null,
)

class DynamicPostRepository(
    private val dao: DynamicPostDAO,
    private val recoveryScheduler: RecoverySchedulerRepository? = null,
    private val notifier: DynamicPostNotifier = DynamicPostNotifier { _, _ -> true },
) {
    /** Keep Android notifications and scheduler reconciliation outside the Room transaction. */
    internal suspend fun <T> nowWrite(reconcile: Boolean = false, block: suspend DynamicPostRepository.() -> T): T {
        val pending = mutableListOf<Pair<DynamicPostNotificationKind, String>>()
        val writer = DynamicPostRepository(dao, null, DynamicPostNotifier { kind, label ->
            pending.add(kind to label)
        })
        var result: Result<T>? = null
        dao.nowTransaction { result = Result.success(writer.block()) }
        for ((kind, label) in pending) runCatching { notifier.notify(kind, label) }
        if (reconcile) recoveryScheduler?.reconcile(RecoveryReconcileReason.APP_START)
        return checkNotNull(result).getOrThrow()
    }

    internal suspend fun nowState(id: String, actor: String, interactive: Boolean = false): DynamicPostSnapshotState {
        val state = requireNotNull(dao.snapshotPost(id)) { "post not found: $id" }
        require(!dao.isPostUnavailable(id)) { "post unavailable: $id" }
        if (interactive) {
            require(state.post.status == DynamicPostStatuses.PUBLISHED && state.post.deletedAt == null) {
                "interactions require a published post"
            }
        } else require(state.post.authorId == actor) { "post belongs to another actor: $id" }
        return state
    }

    /** Reads by stable ref may follow partner notifications; never expose their drafts or archived posts. */
    internal suspend fun readableNowPost(id: String, actor: String): DynamicPostSnapshotState {
        val state = requireNotNull(dao.snapshotPost(id)) { "post not found: $id" }
        val post = state.post
        require(!dao.isPostUnavailable(id) && (post.authorId == actor ||
            (post.authorId == INFOSET_USER_ACTOR_ID && post.status == DynamicPostStatuses.PUBLISHED && post.deletedAt == null)
        )) { "post unavailable: $id" }
        return state
    }

    internal suspend fun nowReceipt(id: String, actor: String) = dao.nowAudit(id, actor)

    internal suspend fun recordNowEvent(row: ActorAuditEventEntity) = dao.insertNowAudit(row)

    internal suspend fun deletionReceipt(post: DynamicPostEntity) =
        post.deletedAt?.let { dao.deletionReceipt(post.authorId, post.id, it) }

    internal suspend fun rollbackNowInteraction(
        actor: String, expected: DynamicPostSnapshotState, before: DynamicPostSnapshotState,
    ) {
        require(before.post == expected.post && before.objects == expected.objects)
        require(before.interactions.filterNot { it.actorId == actor } == expected.interactions.filterNot { it.actorId == actor })
        dao.restoreSnapshots(listOf(expected), listOf(before))
    }

    internal suspend fun notificationPage(
        viewer: String, id: String?, unreadOnly: Boolean, stamp: Long?, after: String, limit: Int,
    ) = dao.notificationPage(viewer, id, unreadOnly, stamp, after, limit)

    internal suspend fun notificationCount(viewer: String) = dao.notificationCount(viewer)

    internal suspend fun notificationValue(id: String) = dao.getInteraction(id)?.takeIf { it.deletedAt == null }

    internal suspend fun ownedPage(
        authorId: String, status: String?, query: String?, includeDeleted: Boolean,
        stamp: Long?, after: String, limit: Int,
    ): Pair<Int, List<DynamicPostEntity>> {
        require(limit in 1..100) { "limit must be 1..100" }
        require(status == null || status in DynamicPostStatuses.ALL) { "Unknown post status: $status" }
        val include = includeDeleted || status == DynamicPostStatuses.DELETED
        return dao.countOwned(authorId, status, query, include) to
            dao.pageOwned(authorId, status, query, include, stamp, after, limit + 1)
    }

    fun observePublishedRows(limit: Int = 100) = dao.observePublishedRows(limit, INFOSET_USER_ACTOR_ID)

    fun observePublishedDiscussion(postId: String) = dao.observePublishedDiscussion(postId)

    fun observeTimeline(limit: Int = 100): Flow<List<DynamicPostEntity>> =
        dao.observeTimeline(limit)

    fun observeNotificationSummary(
        viewerId: String = INFOSET_USER_ACTOR_ID,
        since: Long,
    ) = dao.observeNotificationSummary(viewerId, since)

    fun observeNotificationRows(
        viewerId: String = INFOSET_USER_ACTOR_ID,
        limit: Int = 100,
    ) = dao.observeNotificationRows(viewerId, limit)

    fun observeChatMoment(postId: String) = dao.observeChatMoment(postId)

    /** Only the local user's native, currently visible post can expose a managed video member. */
    suspend fun publishedVideo(postId: String, memberId: String, files: me.rerere.rikkahub.data.files.FilesManager): java.io.File? {
        val visible = observePublishedDiscussion(postId).first() ?: return null
        if (visible.post.authorId != INFOSET_USER_ACTOR_ID || visible.post.sourceKind != DYNAMIC_POST_SOURCE_NATIVE) return null
        val member = visible.objects.singleOrNull { it.id == memberId && it.kind == "VIDEO" } ?: return null
        return files.storedMomentVideo(member.ref)
    }

    fun observeDrafts(authorId: String, limit: Int = 100): Flow<List<DynamicPostEntity>> =
        dao.observeDrafts(authorId, limit)

    fun observeScheduled(authorId: String, limit: Int = 100): Flow<List<DynamicPostEntity>> =
        dao.observeScheduled(authorId, limit)

    fun observeArchived(authorId: String, limit: Int = 100): Flow<List<DynamicPostEntity>> =
        dao.observeArchived(authorId, limit)

    fun observeObjects(postId: String): Flow<List<DynamicPostObjectEntity>> =
        dao.observeObjects(postId)

    fun observeInteractions(postId: String): Flow<List<DynamicPostInteractionEntity>> =
        dao.observeInteractions(postId)

    suspend fun getPost(postId: String): DynamicPostEntity? = dao.getPost(postId)

    suspend fun snapshotOwned(postIds: List<String>, actorId: String): List<DynamicPostSnapshotState> {
        require(postIds.isNotEmpty() && postIds.size <= 100 && postIds.distinct().size == postIds.size)
        return postIds.map { id ->
            requireNotNull(dao.snapshotPost(id)) { "post not found: " + id }.also {
                require(it.post.authorId == actorId) { "post belongs to another actor: " + id }
            }
        }
    }

    suspend fun restoreSnapshots(
        actorId: String,
        expected: List<DynamicPostSnapshotState>,
        before: List<DynamicPostSnapshotState>,
    ) {
        require(expected.all { it.post.authorId == actorId } && before.all { it.post.authorId == actorId })
        dao.restoreSnapshots(expected, before)
        recoveryScheduler?.reconcile(RecoveryReconcileReason.APP_START)
    }

    suspend fun listOwned(
        authorId: String,
        status: String? = null,
        query: String? = null,
        includeDeleted: Boolean = false,
        limit: Int = 50,
    ): List<DynamicPostEntity> {
        require(limit in 1..100)
        status?.let { require(it in DynamicPostStatuses.ALL) { "Unknown post status: " + it } }
        return dao.listOwned(authorId, status, query?.trim()?.takeIf(String::isNotEmpty), includeDeleted, limit)
    }

    suspend fun ownedInteractionPage(
        owner: String, post: String?, kind: String, stamp: Long?, afterId: String, limit: Int,
    ): List<DynamicPostInteractionEntity> {
        require(kind in setOf("all", "comments", "reactions") && limit in 1..101)
        return dao.ownedInteractions(owner, post, kind, stamp, afterId, limit)
    }

    internal suspend fun interactionTotal(owner: String, post: String?, kind: String) =
        dao.countInteractions(owner, post, kind)

    suspend fun archiveBatch(postIds: List<String>, actorId: String, now: Long = Clock.System.now().toEpochMilliseconds()): Int =
        dao.archiveBatch(postIds, actorId, now)

    suspend fun restoreArchiveBatch(postIds: List<String>, actorId: String, now: Long = Clock.System.now().toEpochMilliseconds()): Int =
        dao.restoreArchiveBatch(postIds, actorId, now)

    suspend fun deletePostBatch(postIds: List<String>, actorId: String, now: Long = Clock.System.now().toEpochMilliseconds()): Int {
        val changed = dao.deletePostBatch(postIds, actorId, now)
        recoveryScheduler?.reconcile(RecoveryReconcileReason.APP_START, now)
        return changed
    }

    suspend fun createDraft(
        authorId: String,
        authorLabel: String,
        body: String? = null,
        objects: List<DynamicPostObjectDraft> = emptyList(),
        sourceKind: String = DYNAMIC_POST_SOURCE_NATIVE,
        sourceRef: String? = null,
        now: Long = Clock.System.now().toEpochMilliseconds(),
        id: String = Uuid.random().toString(),
    ): DynamicPostEntity = createPost(
        id = id,
        authorId = authorId,
        authorLabel = authorLabel,
        body = body,
        objects = objects,
        status = DynamicPostStatuses.DRAFT,
        sourceKind = sourceKind,
        sourceRef = sourceRef,
        now = now,
    )

    suspend fun schedule(
        authorId: String,
        authorLabel: String,
        scheduledAt: Long,
        body: String? = null,
        objects: List<DynamicPostObjectDraft> = emptyList(),
        sourceKind: String = DYNAMIC_POST_SOURCE_NATIVE,
        sourceRef: String? = null,
        originalTimeZoneId: String = ZoneId.systemDefault().id,
        now: Long = Clock.System.now().toEpochMilliseconds(),
        id: String = Uuid.random().toString(),
    ): DynamicPostEntity {
        require(originalTimeZoneId.isNotBlank()) { "originalTimeZoneId must not be blank" }
        require(scheduledAt > now) { "scheduledAt must be in the future" }
        val post = createPost(
            id = id,
            authorId = authorId,
            authorLabel = authorLabel,
            body = body,
            objects = objects,
            status = DynamicPostStatuses.SCHEDULED,
            scheduledAt = scheduledAt,
            originalTimeZoneId = originalTimeZoneId,
            sourceKind = sourceKind,
            sourceRef = sourceRef,
            now = now,
        )
        recoveryScheduler?.reconcile(RecoveryReconcileReason.APP_START, now)
        return post
    }

    suspend fun publishNow(
        authorId: String,
        authorLabel: String,
        body: String? = null,
        objects: List<DynamicPostObjectDraft> = emptyList(),
        sourceKind: String = DYNAMIC_POST_SOURCE_NATIVE,
        sourceRef: String? = null,
        now: Long = Clock.System.now().toEpochMilliseconds(),
        id: String = Uuid.random().toString(),
    ): DynamicPostEntity = createPost(
        id = id,
        authorId = authorId,
        authorLabel = authorLabel,
        body = body,
        objects = objects,
        status = DynamicPostStatuses.PUBLISHED,
        publishedAt = now,
        sourceKind = sourceKind,
        sourceRef = sourceRef,
        now = now,
    )

    suspend fun updatePending(
        postId: String,
        actorId: String,
        body: String?,
        objects: List<DynamicPostObjectDraft>? = null,
        scheduledAt: Long?,
        timeZoneId: String? = null,
        now: Long = Clock.System.now().toEpochMilliseconds(),
    ): DynamicPostEntity {
        val current = requireOwnedPost(postId, actorId)
        require(current.status == DynamicPostStatuses.DRAFT || current.status == DynamicPostStatuses.SCHEDULED) {
            "Only draft or scheduled posts can change pending content"
        }
        if (scheduledAt != null) {
            require(scheduledAt > now) { "scheduledAt must be in the future" }
        }
        val normalizedBody = body.normalized()
        objects?.let(::validateObjects)
        val effectiveObjects = objects ?: dao.getObjects(postId).map {
            DynamicPostObjectDraft(
                kind = it.kind,
                ref = it.ref,
                label = it.label,
                payloadJson = it.payloadJson,
            )
        }
        require(normalizedBody != null || effectiveObjects.isNotEmpty()) {
            "post must contain text or an object"
        }
        val status = if (scheduledAt == null) DynamicPostStatuses.DRAFT else DynamicPostStatuses.SCHEDULED
        val originalTimeZoneId = when {
            current.originalTimeZoneId != null -> current.originalTimeZoneId
            scheduledAt != null -> timeZoneId?.takeIf(String::isNotBlank) ?: ZoneId.systemDefault().id
            else -> null
        }
        check(
            dao.updatePendingWithObjects(
                id = postId,
                authorId = actorId,
                body = normalizedBody,
                status = status,
                scheduledAt = scheduledAt,
                originalTimeZoneId = originalTimeZoneId,
                updatedAt = now,
                objects = objects?.toRows(postId, now),
            ) == 1
        ) { "pending post could not be updated" }
        recoveryScheduler?.reconcile(RecoveryReconcileReason.APP_START, now)
        return requireNotNull(dao.getPost(postId))
    }

    suspend fun publishPending(
        postId: String,
        actorId: String,
        now: Long = Clock.System.now().toEpochMilliseconds(),
    ): DynamicPostEntity {
        check(dao.publish(postId, actorId, now, now) == 1) {
            "Only your draft or scheduled post can be published"
        }
        recoveryScheduler?.reconcile(RecoveryReconcileReason.APP_START, now)
        return requireNotNull(dao.getPost(postId)).also { post ->
            if (post.authorId != INFOSET_USER_ACTOR_ID) {
                notifier.notify(DynamicPostNotificationKind.NEW_POST, post.authorLabel)
            }
        }
    }

    suspend fun publishScheduledIfDue(
        postId: String,
        now: Long = Clock.System.now().toEpochMilliseconds(),
    ): Boolean {
        val changed = dao.publishDue(postId, now, now) == 1
        if (changed) {
            dao.getPost(postId)?.takeIf { it.authorId != INFOSET_USER_ACTOR_ID }?.let {
                notifier.notify(DynamicPostNotificationKind.NEW_POST, it.authorLabel)
            }
        }
        return changed
    }

    suspend fun editPublishedBody(
        postId: String,
        actorId: String,
        body: String?,
        now: Long = Clock.System.now().toEpochMilliseconds(),
    ): DynamicPostEntity {
        val post = requireOwnedPost(postId, actorId)
        require(post.status == DynamicPostStatuses.PUBLISHED) {
            "Only a published post can edit its body"
        }
        val normalizedBody = body.normalized()
        val objects = dao.getObjects(postId)
        require(normalizedBody != null || objects.isNotEmpty()) {
            "published post cannot become empty"
        }
        check(dao.editPublishedBody(postId, actorId, normalizedBody, now) == 1) {
            "published post could not be edited"
        }
        return requireNotNull(dao.getPost(postId))
    }

    suspend fun archive(
        postId: String,
        actorId: String,
        now: Long = Clock.System.now().toEpochMilliseconds(),
    ): DynamicPostEntity {
        check(dao.archive(postId, actorId, now, now) == 1) {
            "Only your published post can be archived"
        }
        return requireNotNull(dao.getPost(postId))
    }

    suspend fun restoreArchive(
        postId: String,
        actorId: String,
        now: Long = Clock.System.now().toEpochMilliseconds(),
    ): DynamicPostEntity {
        check(dao.restoreArchive(postId, actorId, now) == 1) {
            "Only your archived post can be restored"
        }
        return requireNotNull(dao.getPost(postId))
    }

    suspend fun deletePost(
        postId: String,
        actorId: String,
        now: Long = Clock.System.now().toEpochMilliseconds(),
    ): DynamicPostEntity {
        check(dao.deletePostContent(postId, actorId, now)) {
            "Only your existing post can be deleted"
        }
        recoveryScheduler?.reconcile(RecoveryReconcileReason.APP_START, now)
        return requireNotNull(dao.getPost(postId))
    }

    suspend fun setReaction(
        postId: String,
        actorId: String,
        actorLabel: String,
        reaction: String?,
        source: String = DYNAMIC_POST_SOURCE_NATIVE,
        sourceRef: String? = null,
        now: Long = Clock.System.now().toEpochMilliseconds(),
        toggleIfCurrent: Boolean = false,
    ) {
        val post = requireInteractivePost(postId)
        require(actorId.isNotBlank()) { "actorId must not be blank" }
        require(actorLabel.isNotBlank()) { "actorLabel must not be blank" }
        val previous = dao.getReaction(postId, actorId)?.value
        val normalized = reaction.normalized()?.uppercase()
        val row = normalized?.let {
            DynamicPostInteractionEntity(
                id = Uuid.random().toString(),
                postId = postId,
                actorId = actorId,
                actorLabel = actorLabel,
                type = DynamicPostInteractionTypes.REACTION,
                value = it,
                source = source,
                sourceRef = sourceRef,
                createdAt = now,
                updatedAt = now,
            )
        }
        dao.replaceActorInteraction(
            interaction = row,
            toggleIfCurrent = toggleIfCurrent,
            postId = postId,
            actorId = actorId,
            type = DynamicPostInteractionTypes.REACTION,
        )
        val current = dao.getReaction(postId, actorId)
        if (
            actorId != INFOSET_USER_ACTOR_ID &&
            post.authorId == INFOSET_USER_ACTOR_ID &&
            current != null &&
            current.value != previous
        ) {
            notifier.notify(DynamicPostNotificationKind.REACTION, actorLabel)
        }
    }

    suspend fun setFavorite(
        postId: String,
        actorId: String,
        actorLabel: String,
        enabled: Boolean,
        source: String = DYNAMIC_POST_SOURCE_NATIVE,
        sourceRef: String? = null,
        now: Long = Clock.System.now().toEpochMilliseconds(),
        toggleIfCurrent: Boolean = false,
    ) {
        requireInteractivePost(postId)
        require(actorId.isNotBlank()) { "actorId must not be blank" }
        require(actorLabel.isNotBlank()) { "actorLabel must not be blank" }
        val row = if (enabled) {
            DynamicPostInteractionEntity(
                id = Uuid.random().toString(),
                postId = postId,
                actorId = actorId,
                actorLabel = actorLabel,
                type = DynamicPostInteractionTypes.FAVORITE,
                source = source,
                sourceRef = sourceRef,
                createdAt = now,
                updatedAt = now,
            )
        } else {
            null
        }
        dao.replaceActorInteraction(
            interaction = row,
            toggleIfCurrent = toggleIfCurrent,
            postId = postId,
            actorId = actorId,
            type = DynamicPostInteractionTypes.FAVORITE,
        )
    }

    suspend fun addComment(
        postId: String,
        actorId: String,
        actorLabel: String,
        body: String,
        source: String = DYNAMIC_POST_SOURCE_NATIVE,
        sourceRef: String? = null,
        now: Long = Clock.System.now().toEpochMilliseconds(),
        id: String = Uuid.random().toString(),
    ): DynamicPostInteractionEntity {
        return createCommentLike(
            id = id,
            postId = postId,
            parentInteractionId = null,
            actorId = actorId,
            actorLabel = actorLabel,
            type = DynamicPostInteractionTypes.COMMENT,
            body = body,
            source = source,
            sourceRef = sourceRef,
            now = now,
        )
    }

    suspend fun reply(
        postId: String,
        parentInteractionId: String,
        actorId: String,
        actorLabel: String,
        body: String,
        source: String = DYNAMIC_POST_SOURCE_NATIVE,
        sourceRef: String? = null,
        now: Long = Clock.System.now().toEpochMilliseconds(),
        id: String = Uuid.random().toString(),
    ): DynamicPostInteractionEntity {
        return createCommentLike(
            id = id,
            postId = postId,
            parentInteractionId = parentInteractionId,
            actorId = actorId,
            actorLabel = actorLabel,
            type = DynamicPostInteractionTypes.REPLY,
            body = body,
            source = source,
            sourceRef = sourceRef,
            now = now,
        )
    }

    suspend fun deleteComment(
        interactionId: String,
        actorId: String,
        now: Long = Clock.System.now().toEpochMilliseconds(),
    ) {
        check(dao.tombstoneComment(interactionId, actorId, now, now) == 1) {
            "Only your active comment or reply can be deleted"
        }
    }

    private suspend fun createPost(
        id: String,
        authorId: String,
        authorLabel: String,
        body: String?,
        objects: List<DynamicPostObjectDraft>,
        status: String,
        scheduledAt: Long? = null,
        originalTimeZoneId: String? = null,
        publishedAt: Long? = null,
        sourceKind: String,
        sourceRef: String?,
        originalText: String? = null,
        originalCreatedAt: Long? = null,
        now: Long,
    ): DynamicPostEntity {
        require(authorId.isNotBlank()) { "authorId must not be blank" }
        require(authorLabel.isNotBlank()) { "authorLabel must not be blank" }
        require(status in DynamicPostStatuses.ALL) { "Unknown post status: $status" }
        require(sourceKind.isNotBlank()) { "sourceKind must not be blank" }
        val normalizedBody = body.normalized()
        validateObjects(objects)
        require(normalizedBody != null || objects.isNotEmpty()) {
            "post must contain text or an object"
        }
        val post = DynamicPostEntity(
            id = id,
            authorId = authorId,
            authorLabel = authorLabel,
            body = normalizedBody,
            status = status,
            scheduledAt = scheduledAt,
            originalTimeZoneId = originalTimeZoneId,
            publishedAt = publishedAt,
            sourceKind = sourceKind,
            sourceRef = sourceRef,
            originalText = originalText,
            originalCreatedAt = originalCreatedAt,
            createdAt = now,
            updatedAt = now,
        )
        dao.insertPostWithObjects(post, objects.toRows(id, now))
        if (status == DynamicPostStatuses.PUBLISHED && authorId != INFOSET_USER_ACTOR_ID) {
            notifier.notify(DynamicPostNotificationKind.NEW_POST, authorLabel)
        }
        return post
    }

    private suspend fun createCommentLike(
        id: String,
        postId: String,
        parentInteractionId: String?,
        actorId: String,
        actorLabel: String,
        type: String,
        body: String,
        source: String,
        sourceRef: String?,
        now: Long,
    ): DynamicPostInteractionEntity {
        require(actorId.isNotBlank()) { "actorId must not be blank" }
        require(actorLabel.isNotBlank()) { "actorLabel must not be blank" }
        require(source.isNotBlank()) { "source must not be blank" }
        val normalizedBody = body.normalized()
            ?: error("$type body must not be blank")
        val row = DynamicPostInteractionEntity(
            id = id,
            postId = postId,
            parentInteractionId = parentInteractionId,
            actorId = actorId,
            actorLabel = actorLabel,
            type = type,
            value = normalizedBody,
            source = source,
            sourceRef = sourceRef,
            createdAt = now,
            updatedAt = now,
        )
        dao.insertPublishedComment(row)
        if (actorId != INFOSET_USER_ACTOR_ID) {
            val post = dao.getPost(postId)
            val parentActor = parentInteractionId?.let { dao.getInteraction(it)?.actorId }
            if (post?.authorId == INFOSET_USER_ACTOR_ID || parentActor == INFOSET_USER_ACTOR_ID) {
                notifier.notify(DynamicPostNotificationKind.COMMENT, actorLabel)
            }
        }
        return row
    }

    private suspend fun requireOwnedPost(postId: String, actorId: String): DynamicPostEntity {
        val post = requireNotNull(dao.getPost(postId)) { "post not found" }
        require(post.authorId == actorId) { "post belongs to another actor" }
        require(post.deletedAt == null) { "post has been deleted" }
        return post
    }

    private suspend fun requireInteractivePost(postId: String): DynamicPostEntity {
        val post = requireNotNull(dao.getPost(postId)) { "post not found" }
        require(post.status == DynamicPostStatuses.PUBLISHED && post.deletedAt == null) {
            "interactions require a published post"
        }
        return post
    }

    private fun validateObjects(objects: List<DynamicPostObjectDraft>) {
        require(objects.all { it.kind.isNotBlank() && it.ref.isNotBlank() }) {
            "post objects require kind and ref"
        }
    }

    private fun List<DynamicPostObjectDraft>.toRows(postId: String, now: Long) =
        mapIndexed { index, objectRef ->
            DynamicPostObjectEntity(
                id = Uuid.random().toString(),
                postId = postId,
                kind = objectRef.kind.trim(),
                ref = objectRef.ref.trim(),
                label = objectRef.label?.trim()?.takeIf(String::isNotEmpty),
                payloadJson = objectRef.payloadJson,
                position = index,
                createdAt = now,
            )
        }

    private fun String?.normalized(): String? =
        this?.trim()?.takeIf(String::isNotEmpty)
}
