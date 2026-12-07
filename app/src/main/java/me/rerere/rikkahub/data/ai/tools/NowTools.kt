package me.rerere.rikkahub.data.ai.tools

import java.io.File
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.intOrNull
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
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore

object NowToolNames {
    const val POST = "infoset_now_post"
    const val INTERACT = "infoset_now_interact"
}

@Serializable
internal data class NowBatchChange(
    val actor: String,
    val action: String,
    val before: List<DynamicPostSnapshotState>,
    val after: List<DynamicPostSnapshotState>? = null,
)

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
            this text tool only creates/edits post body.
        """.trimIndent().replace("\n", " "),
        needsApproval = {
            (it.jsonObject["action"] as? JsonPrimitive)?.contentOrNull == "delete"
        },
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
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
        execute = { args ->
            home?.requireCapability(DaddyCapability.TOOL_EXECUTE)
            val obj = args.jsonObject
            val action = obj.string("action")
            val actorId = assistant.id.toString()
            val actorLabel = assistant.name.ifBlank { "Aire" }
            val post = when (action) {
                "publish" -> repository.publishNow(
                    authorId = actorId,
                    authorLabel = actorLabel,
                    body = obj.optionalString("body"),
                )
                "draft" -> repository.createDraft(
                    authorId = actorId,
                    authorLabel = actorLabel,
                    body = obj.optionalString("body"),
                )
                "schedule" -> repository.schedule(
                    authorId = actorId,
                    authorLabel = actorLabel,
                    body = obj.optionalString("body"),
                    scheduledAt = obj.long("scheduled_at_epoch_ms"),
                    originalTimeZoneId = obj.optionalString("time_zone_id")
                        ?: java.time.ZoneId.systemDefault().id,
                )
                "update_pending" -> {
                    val postId = obj.string("post_id")
                    val current = requireNotNull(repository.getPost(postId)) { "post not found" }
                    repository.updatePending(
                        postId = postId,
                        actorId = actorId,
                        body = if ("body" in obj) obj.optionalString("body") else current.body,
                        objects = null,
                        scheduledAt = if ("scheduled_at_epoch_ms" in obj) {
                            obj.optionalLong("scheduled_at_epoch_ms")
                        } else {
                            current.scheduledAt
                        },
                        timeZoneId = obj.optionalString("time_zone_id"),
                    )
                }
                "cancel_schedule" -> {
                    val postId = obj.string("post_id")
                    val current = requireNotNull(repository.getPost(postId)) { "post not found" }
                    repository.updatePending(
                        postId = postId,
                        actorId = actorId,
                        body = current.body,
                        objects = null,
                        scheduledAt = null,
                    )
                }
                "publish_pending" -> repository.publishPending(
                    postId = obj.string("post_id"),
                    actorId = actorId,
                )
                "edit_body" -> repository.editPublishedBody(
                    postId = obj.string("post_id"),
                    actorId = actorId,
                    body = obj.optionalString("body"),
                )
                "archive" -> repository.archive(
                    postId = obj.string("post_id"),
                    actorId = actorId,
                )
                "restore" -> repository.restoreArchive(
                    postId = obj.string("post_id"),
                    actorId = actorId,
                )
                "delete" -> repository.deletePost(
                    postId = obj.string("post_id"),
                    actorId = actorId,
                )
                else -> error("Unsupported now post action")
            }
            home?.recordAudit(
                action = "NOW_POST_" + action.uppercase(),
                capability = DaddyCapability.TOOL_EXECUTE,
                sourceRef = actorId,
                targetRef = post.id,
                result = "SUCCEEDED",
                executionSource = "CHAT_TOOL",
            )
            listOf(
                UIMessagePart.Text(
                    buildJsonObject {
                        put("status", post.status.lowercase())
                        put("post_id", post.id)
                        post.scheduledAt?.let { put("scheduled_at", it) }
                        post.publishedAt?.let { put("published_at", it) }
                    }.toString()
                )
            )
        },
    ),
    Tool(
        name = NowToolNames.INTERACT,
        description = """
            Interact with a published InfoSET Now post.
            reaction sets your single current reaction; omit reaction to remove it.
            favorite toggles your own favorite. comment/reply bodies are immutable after posting;
            delete_comment removes your own comment text while preserving its stable thread identity.
        """.trimIndent().replace("\n", " "),
        needsApproval = {
            (it.jsonObject["action"] as? JsonPrimitive)?.contentOrNull == "delete_comment"
        },
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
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
        execute = { args ->
            home?.requireCapability(DaddyCapability.TOOL_EXECUTE)
            val obj = args.jsonObject
            val action = obj.string("action")
            val actorId = assistant.id.toString()
            val actorLabel = assistant.name.ifBlank { "Aire" }
            val output = when (action) {
                "reaction" -> {
                    val postId = obj.string("post_id")
                    repository.setReaction(
                        postId = postId,
                        actorId = actorId,
                        actorLabel = actorLabel,
                        reaction = obj.optionalString("reaction"),
                    )
                    simpleResult("reaction", postId)
                }
                "favorite" -> {
                    val postId = obj.string("post_id")
                    repository.setFavorite(
                        postId = postId,
                        actorId = actorId,
                        actorLabel = actorLabel,
                        enabled = obj.boolean("enabled") ?: error("enabled is required"),
                    )
                    simpleResult("favorite", postId)
                }
                "comment" -> {
                    val postId = obj.string("post_id")
                    val interaction = repository.addComment(
                        postId = postId,
                        actorId = actorId,
                        actorLabel = actorLabel,
                        body = obj.string("body"),
                    )
                    interactionResult("commented", postId, interaction.id)
                }
                "reply" -> {
                    val postId = obj.string("post_id")
                    val interaction = repository.reply(
                        postId = postId,
                        parentInteractionId = obj.string("interaction_id"),
                        actorId = actorId,
                        actorLabel = actorLabel,
                        body = obj.string("body"),
                    )
                    interactionResult("replied", postId, interaction.id)
                }
                "delete_comment" -> {
                    val postId = obj.string("post_id")
                    val interactionId = obj.string("interaction_id")
                    repository.deleteComment(
                        interactionId = interactionId,
                        actorId = actorId,
                    )
                    interactionResult("deleted", postId, interactionId)
                }
                else -> error("Unsupported now interaction action")
            }
            home?.recordAudit(
                action = "NOW_INTERACT_" + action.uppercase(),
                capability = DaddyCapability.TOOL_EXECUTE,
                sourceRef = actorId,
                targetRef = obj.optionalString("post_id"),
                result = "SUCCEEDED",
                executionSource = "CHAT_TOOL",
            )
            output
        },
    ),
    Tool(
        name = "infoset_now_manage",
        description = "Read, search and batch-maintain your own InfoSET Now posts. read returns one owned post; list filters by status/query. bulk_archive, bulk_restore and bulk_delete apply atomically to 1..100 stable post ids, save an encrypted before/after receipt, and rollback restores the entire post/object/comment state only when no later changes exist. bulk_delete is destructive and requires approval.",
        needsApproval = {
            (it.jsonObject["action"] as? JsonPrimitive)?.contentOrNull == "bulk_delete"
        },
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("action", enumSchema("read", "list", "bulk_archive", "bulk_restore", "bulk_delete", "rollback"))
                    put("post_id", stringSchema("One owned post id."))
                    put("receipt", stringSchema("Rollback receipt from a bulk lifecycle mutation."))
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
        execute = { args ->
            home?.requireCapability(DaddyCapability.TOOL_EXECUTE)
            val obj = args.jsonObject
            val action = obj.string("action")
            val actorId = assistant.id.toString()
            val result = when (action) {
                "read" -> {
                    val post = requireNotNull(repository.getPost(obj.string("post_id"))) { "post not found" }
                    require(post.authorId == actorId) { "post belongs to another actor" }
                    postDetails(post)
                }
                "list" -> {
                    val limit = (obj["limit"] as? JsonPrimitive)?.intOrNull ?: 50
                    val rows = repository.listOwned(
                        authorId = actorId,
                        status = obj.optionalString("status")?.uppercase(),
                        query = obj.optionalString("query"),
                        includeDeleted = obj.boolean("include_deleted") ?: false,
                        limit = limit,
                    )
                    buildJsonObject {
                        put("count", rows.size)
                        put("posts", JsonArray(rows.map(::postDetails)))
                    }
                }
                "bulk_archive", "bulk_restore", "bulk_delete" -> {
                    val ids = obj["post_ids"]?.jsonArray?.map { it.jsonPrimitive.content }?.distinct().orEmpty()
                    require(ids.isNotEmpty() && ids.size <= 100) { "post_ids must contain 1..100 unique ids" }
                    val store = EncryptedSnapshotStore(
                        requireNotNull(revisionDirectory) { "Now rollback storage unavailable" },
                        NowBatchChange.serializer(),
                    )
                    val receipt = UUID.randomUUID()
                    val before = repository.snapshotOwned(ids, actorId)
                    store.write(receipt, NowBatchChange(actorId, action, before))
                    try {
                        val changed = when (action) {
                            "bulk_archive" -> repository.archiveBatch(ids, actorId)
                            "bulk_restore" -> repository.restoreArchiveBatch(ids, actorId)
                            else -> repository.deletePostBatch(ids, actorId)
                        }
                        val after = repository.snapshotOwned(ids, actorId)
                        store.write(receipt, NowBatchChange(actorId, action, before, after))
                        home?.recordAudit(
                            action = "NOW_" + action.uppercase(),
                            capability = DaddyCapability.TOOL_EXECUTE,
                            sourceRef = actorId,
                            targetRef = receipt.toString(),
                            result = "SUCCEEDED",
                            detail = "changed=" + changed,
                            executionSource = "CHAT_TOOL",
                        )
                        buildJsonObject {
                            put("status", action.removePrefix("bulk_"))
                            put("changed", changed)
                            put("receipt", receipt.toString())
                            put("post_ids", JsonArray(ids.map(::JsonPrimitive)))
                        }
                    } catch (failure: Throwable) {
                        runCatching { store.discard(receipt) }
                        throw failure
                    }
                }
                "rollback" -> {
                    val store = EncryptedSnapshotStore(
                        requireNotNull(revisionDirectory) { "Now rollback storage unavailable" },
                        NowBatchChange.serializer(),
                    )
                    val receipt = UUID.fromString(obj.string("receipt"))
                    val change = store.read(receipt)
                    require(change.actor == actorId) { "Now receipt belongs to another actor" }
                    val after = requireNotNull(change.after) { "Now batch did not complete" }
                    repository.restoreSnapshots(actorId, after, change.before)
                    home?.recordAudit(
                        action = "NOW_BATCH_ROLLBACK",
                        capability = DaddyCapability.TOOL_EXECUTE,
                        sourceRef = actorId,
                        targetRef = receipt.toString(),
                        result = "SUCCEEDED",
                        detail = change.action,
                        executionSource = "CHAT_TOOL",
                    )
                    buildJsonObject {
                        put("status", "restored")
                        put("receipt", receipt.toString())
                        put("post_ids", JsonArray(change.before.map { JsonPrimitive(it.post.id) }))
                    }
                }
                else -> error("Unsupported now manage action")
            }
            listOf(UIMessagePart.Text(result.toString()))
        },
    )

)

private fun postDetails(post: me.rerere.rikkahub.data.db.entity.DynamicPostEntity) = buildJsonObject {
    put("post_id", post.id)
    put("author_id", post.authorId)
    put("author", post.authorLabel)
    put("status", post.status)
    post.body?.let { put("body", it) }
    post.scheduledAt?.let { put("scheduled_at", it) }
    post.publishedAt?.let { put("published_at", it) }
    post.archivedAt?.let { put("archived_at", it) }
    post.deletedAt?.let { put("deleted_at", it) }
    put("source_kind", post.sourceKind)
    post.sourceRef?.let { put("source_ref", it) }
    post.originalCreatedAt?.let { put("original_created_at", it) }
    put("created_at", post.createdAt)
    put("updated_at", post.updatedAt)
}

private fun simpleResult(status: String, postId: String): List<UIMessagePart> =
    listOf(UIMessagePart.Text(buildJsonObject {
        put("status", status)
        put("post_id", postId)
    }.toString()))

private fun interactionResult(status: String, postId: String, interactionId: String): List<UIMessagePart> =
    listOf(UIMessagePart.Text(buildJsonObject {
        put("status", status)
        put("post_id", postId)
        put("interaction_id", interactionId)
    }.toString()))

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
