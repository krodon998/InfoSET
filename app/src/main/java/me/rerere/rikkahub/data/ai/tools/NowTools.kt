package me.rerere.rikkahub.data.ai.tools

import me.rerere.rikkahub.data.db.entity.DynamicPostInteractionEntity
import me.rerere.rikkahub.data.db.entity.DynamicPostInteractionTypes
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.DynamicPostRepository
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.db.entity.DynamicPostSnapshotState
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID

object NowToolNames {
    const val POST = "infoset_now_post"
    const val INTERACT = "infoset_now_interact"
}

/**
 * 「此刻」动态的模型工具。
 *
 * Mood / Moment 由 infoset_shared_state 管理；这里仅管理动态帖子与互动。
 * 当前 Tool 先做纯文字帖子，媒体/跨 App 对象由 App UI 或后续 ObjectRef Tool 进入同一 Repository。
 */
fun buildNowTools(
    assistant: Assistant,
    repository: DynamicPostRepository,
    home: DaddyHomeRepository? = null,
    revisionDirectory: File? = null,
): List<Tool> = listOf(
    Tool(
        name = NowToolNames.POST,
        description = """
            Manage your own InfoSET Now dynamic posts.
            Actions: publish, draft, schedule, update_pending, cancel_schedule, publish_pending,
            edit_body, archive, restore, delete. Scheduled posts keep the planned time, while published_at
            records the actual publication time. Published media/object attachments are frozen;
            this text tool only creates/edits post body. To schedule a draft pass post_id and scheduled_at_epoch_ms.
            Reuse request_id on retries. Pass expected_revision on edits. restore recovers archives and recorded deletes.
        """.trimIndent().replace("\n", " "),
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    nowWriteParameters()
                    put("action", enumSchema(
                        "publish", "draft", "schedule", "update_pending", "cancel_schedule",
                        "publish_pending", "edit_body", "archive", "restore", "delete"
                    ))
                    put("post_id", stringSchema("Existing post id for update actions."))
                    put("body", stringSchema("Post text."))
                    put("scheduled_at_epoch_ms", integerSchema("Future scheduled publication time in epoch milliseconds. Omit on update_pending to keep the current schedule."))
                    put("time_zone_id", stringSchema("IANA time zone id captured when a post first becomes scheduled."))
                },
                required = listOf("action"),
            )
        },
        execute = { args -> nowOutput {
            home?.requireCapability(DaddyCapability.TOOL_EXECUTE)
            val obj = normalizeNowRequest(args.jsonObject)
            val action = obj.string("action")
            val actorId = assistant.id.toString()
            val actorLabel = assistant.name.ifBlank { "Aire" }
            val postId = obj.optionalString("post_id")
            val create = action in setOf("publish", "draft", "schedule") && postId == null
            if (!create) requireNotNull(postId) { "post_id is required" }
            val operations = NowMutations(actorId, revisionDirectory, repository)
            operations.write(obj, listOfNotNull(postId)) { now, before ->
                val current = before.singleOrNull()?.post
                if (current != null) {
                    val allowed = nowAllowedActions(current.status)
                    require(action in allowed) { "Invalid $action for ${current.status}. allowedActions=$allowed" }
                }
                val body = obj.optionalString("body")
                val post = when (action) {
                    "publish" -> publishNow(actorId, actorLabel, body, now = now)
                    "draft" -> createDraft(actorId, actorLabel, body, now = now)
                    "schedule", "update_pending", "cancel_schedule" -> {
                        val scheduledAt = when {
                            action == "cancel_schedule" -> null
                            action == "schedule" || "scheduled_at_epoch_ms" in obj -> obj.long("scheduled_at_epoch_ms")
                            else -> current?.scheduledAt
                        }
                        val zone = obj.optionalString("time_zone_id")?.let { java.time.ZoneId.of(it).id }
                        if (current == null) schedule(
                            actorId, actorLabel, requireNotNull(scheduledAt), body,
                            originalTimeZoneId = zone ?: java.time.ZoneId.systemDefault().id, now = now,
                        ) else updatePending(
                            current.id, actorId,
                            if (action != "cancel_schedule" && "body" in obj) body else current.body,
                            scheduledAt = scheduledAt, timeZoneId = zone, now = now,
                        )
                    }
                    "publish_pending" -> publishPending(checkNotNull(postId), actorId, now)
                    "edit_body" -> editPublishedBody(checkNotNull(postId), actorId, body, now)
                    "archive" -> archive(checkNotNull(postId), actorId, now)
                    "restore" -> {
                        operations.restore(this, before.single(), now)
                        checkNotNull(getPost(checkNotNull(postId)))
                    }
                    "delete" -> deletePost(checkNotNull(postId), actorId, now)
                    else -> error("Unsupported now post action")
                }
                buildJsonObject {
                    put("status", post.status.lowercase())
                    put("post_id", post.id)
                    post.scheduledAt?.let { put("scheduled_at", it) }
                    post.publishedAt?.let { put("published_at", it) }
                }
            }
        } },
    ),
    Tool(
        name = NowToolNames.INTERACT,
        description = """
            Interact with a published InfoSET Now post.
            reaction sets your single current reaction; omit reaction to remove it.
            favorite toggles your own favorite. comment/reply bodies are immutable after posting;
            delete_comment removes your own comment text while preserving its stable thread identity.
            Reuse request_id on retries. Use infoset_now_manage.rollback with the returned receipt to undo.
        """.trimIndent().replace("\n", " "),
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    nowWriteParameters()
                    put("action", enumSchema("reaction", "favorite", "comment", "reply", "delete_comment"))
                    put("post_id", stringSchema("Target post id."))
                    put("interaction_id", stringSchema("Parent reply id or comment/reply id to delete."))
                    put("body", stringSchema("Comment or reply text."))
                    put("reaction", stringSchema("Reaction key, e.g. LIKE or HEART. Omit to remove your reaction."))
                    put("enabled", booleanSchema("Favorite state."))
                },
                required = listOf("action"),
            )
        },
        execute = { args -> nowOutput {
            home?.requireCapability(DaddyCapability.TOOL_EXECUTE)
            val obj = normalizeNowRequest(args.jsonObject)
            val action = obj.string("action")
            val actorId = assistant.id.toString()
            val actorLabel = assistant.name.ifBlank { "Aire" }
            val postId = obj.string("post_id")
            NowMutations(actorId, revisionDirectory, repository).write(obj, listOf(postId), true) { now, before ->
                val id = when (action) {
                    "reaction" -> {
                        setReaction(postId, actorId, actorLabel, obj.optionalString("reaction"), now = now)
                        nowState(postId, actorId, true).interactions.firstOrNull {
                            it.actorId == actorId && it.type == DynamicPostInteractionTypes.REACTION
                        }?.id
                    }
                    "favorite" -> {
                        setFavorite(postId, actorId, actorLabel, obj.boolean("enabled") ?: error("enabled is required"), now = now)
                        null
                    }
                    "comment" -> addComment(postId, actorId, actorLabel, obj.string("body"), now = now).id
                    "reply" -> reply(postId, obj.string("interaction_id"), actorId, actorLabel, obj.string("body"), now = now).id
                    "delete_comment" -> obj.string("interaction_id").also { id ->
                        require(before.single().interactions.any { it.id == id && it.actorId == actorId }) {
                            "Comment does not belong to this post and actor"
                        }
                        deleteComment(id, actorId, now)
                    }
                    else -> error("Unsupported now interaction action")
                }
                buildJsonObject {
                    put("status", when (action) {
                        "comment" -> "commented"
                        "reply" -> "replied"
                        "delete_comment" -> "deleted"
                        else -> action
                    })
                    put("post_id", postId)
                    if (id != null) {
                        put("interaction_id", id)
                        put("in_user_notifications", notificationPage(INFOSET_USER_ACTOR_ID, id, false, null, "", 1).isNotEmpty())
                    }
                }
            }
        } },
    ),
    Tool(
        name = "infoset_now_manage",
        description = """
            List your posts (previews by default), read by post_id, thread and interactions. Keep filters fixed and
            pass next_cursor to cursor. notifications lists your alerts; mark_read requires notification_id.
            bulk_archive, bulk_restore, bulk_delete accept 1..100 post_ids. verify_receipt or rollback with any
            write receipt. Rollback rejects changed posts or discussions. All times are epoch milliseconds.
        """.trimIndent().replace("\n", " "),
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    nowWriteParameters()
                    put("action", enumSchema("read", "list", "thread", "interactions", "bulk_archive", "bulk_restore", "bulk_delete", "rollback", "verify_receipt", "notifications", "mark_read"))
                    put("post_id", stringSchema("Required by read and thread. Your posts or a visible partner post."))
                    put("cursor", stringSchema("Pass next_cursor unchanged for list, thread, interactions or notifications."))
                    put("notification_id", stringSchema("Read or mark a single alert."))
                    put("unread_only", booleanSchema("Only unread alerts."))
                    put("include_body", booleanSchema("Include complete post text in list."))
                    put("kind", enumSchema("all", "comments", "reactions"))
                    put("receipt", stringSchema("Receipt from a post, interaction or bulk write."))
                    put("post_ids", buildJsonObject {
                        put("type", "array")
                        put("items", buildJsonObject { put("type", "string") })
                    })
                    put("status", stringSchema("Optional post status: DRAFT, SCHEDULED, PUBLISHED, ARCHIVED or DELETED."))
                    put("query", stringSchema("Optional case-insensitive body substring."))
                    put("include_deleted", booleanSchema("Include tombstoned posts in list."))
                    put("limit", integerSchema("Maximum rows, 1..100."))
                },
                required = listOf("action"),
            )
        },
        execute = { args -> nowOutput {
            home?.requireCapability(DaddyCapability.TOOL_EXECUTE)
            val obj = normalizeNowRequest(args.jsonObject)
            val action = obj.string("action")
            val actorId = assistant.id.toString()
            val result = when (action) {
                "read" -> {
                    val snapshot = repository.readableNowPost(obj.string("post_id"), actorId)
                    val post = snapshot.post
                    postDetails(
                        snapshot, 20, recoverable = post.deletedAt == null || repository.deletionReceipt(post) != null,
                        viewer = actorId,
                    )
                }
                "thread", "interactions" -> {
                    val postId = if (action == "thread") obj.string("post_id") else obj.optionalString("post_id")
                    val kind = if (action == "thread") "comments" else obj.optionalString("kind") ?: "all"
                    val limit = obj.nowLimit()
                    val (stamp, after) = obj.nowCursor()
                    val single = postId?.let { repository.readableNowPost(it, actorId) }
                    val owner = single?.post?.authorId ?: actorId
                    require(single?.post?.deletedAt == null) { "Post unavailable" }
                    val rows = repository.ownedInteractionPage(owner, postId, kind, stamp, after, limit + 1)
                    val page = rows.take(limit)
                    val threads = (page.map { it.postId } + listOfNotNull(postId)).distinct()
                        .associateWith { id -> (single ?: repository.readableNowPost(id, actorId)).interactions.associateBy { it.id } }
                    buildJsonObject {
                        fun favorite(id: String) = threads[id]?.values?.any {
                            it.actorId == actorId && it.type == DynamicPostInteractionTypes.FAVORITE && it.deletedAt == null
                        } == true
                        if (postId != null) put("favorite", favorite(postId))
                        put("has_more", rows.size > limit)
                        put("items", JsonArray(page.map {
                            JsonObject(interactionDetails(it, owner, threads[it.postId].orEmpty()) +
                                ("favorite" to JsonPrimitive(favorite(it.postId))))
                        }))
                        put("count", page.size)
                        if (rows.size > limit) put("next_cursor", page.last().let { "${it.createdAt}:${it.id}" })
                    }
                }
                "notifications", "mark_read" -> repository.nowNotifications(actorId, obj, action)
                "list" -> {
                    val limit = obj.nowLimit()
                    val (stamp, after) = obj.nowCursor()
                    val (total, rows) = repository.ownedPage(
                        actorId, obj.optionalString("status")?.uppercase(), obj.optionalString("query"),
                        obj.boolean("include_deleted") ?: false, stamp, after, limit,
                    )
                    val page = rows.take(limit)
                    buildJsonObject {
                        put("count", page.size)
                        put("total", total)
                        put("has_more", rows.size > limit)
                        if (rows.size > limit) put("next_cursor", page.last().let { "${it.updatedAt}:${it.id}" })
                        put("posts", JsonArray(page.map { row ->
                            postDetails(
                                repository.snapshotOwned(listOf(row.id), actorId).single(), 3,
                                full = obj.boolean("include_body") == true,
                                recoverable = row.deletedAt == null || repository.deletionReceipt(row) != null,
                            )
                        }))
                    }
                }
                "bulk_archive", "bulk_restore", "bulk_delete" -> {
                    val ids = obj["post_ids"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
                    require(ids.size in 1..100 && ids.distinct().size == ids.size) { "post_ids must contain 1..100 unique ids" }
                    val operations = NowMutations(actorId, revisionDirectory, repository)
                    operations.write(obj, ids) { now, before ->
                        when (action) {
                            "bulk_archive" -> archiveBatch(ids, actorId, now)
                            "bulk_restore" -> before.forEach { operations.restore(this, it, now) }
                            else -> deletePostBatch(ids, actorId, now)
                        }
                        buildJsonObject {
                            put("status", action.removePrefix("bulk_"))
                            put("changed", ids.size)
                            put("post_ids", JsonArray(ids.map(::JsonPrimitive)))
                        }
                    }
                }
                "rollback", "verify_receipt" -> NowMutations(actorId, revisionDirectory, repository)
                    .receipt(UUID.fromString(obj.string("receipt")), action == "rollback")
                else -> error("Unsupported now manage action")
            }
            result
        } },
    )

)

internal fun interactionDetails(
    row: DynamicPostInteractionEntity,
    author: String,
    index: Map<String, DynamicPostInteractionEntity>,
) = buildJsonObject {
    put("id", row.id)
    put("post_id", row.postId)
    put("type", row.type)
    put("actor_id", row.actorId)
    put("actor", row.actorLabel)
    put("is_author", row.actorId == author)
    put("created_at", row.createdAt)
    put("deleted", row.deletedAt != null)
    if (row.deletedAt == null) row.value?.let { put("value", it) }
    row.parentInteractionId?.let { put("parent_id", it) }
    var current = row
    val visited = mutableSetOf(row.id)
    while (true) {
        val parent = index[current.parentInteractionId ?: break] ?: break
        if (parent.postId != row.postId || !visited.add(parent.id)) break
        current = parent
    }
    put("depth", visited.size - 1)
    put("root_id", current.id)
}

internal fun postDetails(
    snapshot: DynamicPostSnapshotState, preview: Int, full: Boolean = true, recoverable: Boolean = true,
    viewer: String = snapshot.post.authorId,
) = buildJsonObject {
    val post = snapshot.post
    val rows = snapshot.interactions.filter { it.type in setOf(
        DynamicPostInteractionTypes.COMMENT, DynamicPostInteractionTypes.REPLY, DynamicPostInteractionTypes.REACTION,
    ) }
    val index = rows.associateBy { it.id }
    val active = rows.filter { it.deletedAt == null }
    put("comments", active.count { it.type == DynamicPostInteractionTypes.COMMENT })
    put("replies", active.count { it.type == DynamicPostInteractionTypes.REPLY })
    put("reactions", active.count { it.type == DynamicPostInteractionTypes.REACTION })
    put("interactions", JsonArray(rows.takeLast(preview).map { row ->
        val detail = interactionDetails(row, post.authorId, index)
        if (full || row.value == null || row.deletedAt != null) detail
        else JsonObject(detail + ("value" to JsonPrimitive(row.value.nowPreview(100))))
    }))
    put("favorite", snapshot.hasNowFavorite(viewer))
    put("revision", post.updatedAt)
    val actions = if (viewer == post.authorId) nowAllowedActions(post.status, recoverable)
        else listOf("reaction", "favorite", "comment", "reply")
    put("allowedActions", JsonArray(actions.map(::JsonPrimitive)))
    put("has_more", rows.size > preview)
    put("is_author", viewer == post.authorId)
    put("post_id", post.id)
    put("author_id", post.authorId)
    put("author", post.authorLabel)
    put("status", post.status)
    post.body?.let {
        if (full) put("body", it) else {
            put("preview", it.nowPreview())
            put("body_length", it.length)
        }
    }
    post.scheduledAt?.let { put("scheduled_at", it) }
    post.publishedAt?.let { put("published_at", it) }
    post.archivedAt?.let { put("archived_at", it) }
    post.deletedAt?.let { put("deleted_at", it) }
    put("source_kind", post.sourceKind)
    if (viewer == post.authorId) post.sourceRef?.let { put("source_ref", it) }
    post.originalCreatedAt?.let { put("original_created_at", it) }
    put("created_at", post.createdAt)
    put("updated_at", post.updatedAt)
}

private fun JsonObjectBuilder.nowWriteParameters() {
    put("request_id", stringSchema("Stable unique ID per write. Use identical arguments to retry."))
    put("expected_revision", integerSchema("Read revision to compare before changing a post."))
}

private suspend fun nowOutput(block: suspend () -> JsonObject): List<UIMessagePart> {
    val result = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        buildJsonObject {
            put("status", "error")
            put("reason", when (failure) {
                is IllegalArgumentException, is IllegalStateException -> failure.message ?: "Invalid Now action or state"
                else -> "Now storage unavailable. Retry with the same request_id."
            })
        }
    }
    return listOf(UIMessagePart.Text(result.toString()))
}

private fun JsonObject.string(key: String): String =
    optionalString(key) ?: error("$key is required")

private fun JsonObject.optionalString(key: String): String? =
    (get(key) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)

private fun JsonObject.long(key: String): Long =
    optionalLong(key) ?: error("$key is required")

private fun JsonObject.optionalLong(key: String): Long? =
    (get(key) as? JsonPrimitive)?.longOrNull

private fun JsonObject.boolean(key: String): Boolean? =
    (get(key) as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull()

private fun stringSchema(description: String) = buildJsonObject {
    put("type", "string")
    put("description", description)
}

private fun integerSchema(description: String) = buildJsonObject {
    put("type", "integer")
    put("description", description)
}

private fun booleanSchema(description: String) = buildJsonObject {
    put("type", "boolean")
    put("description", description)
}

private fun enumSchema(vararg values: String) = buildJsonObject {
    put("type", "string")
    put("enum", kotlinx.serialization.json.JsonArray(values.map(::JsonPrimitive)))
}
