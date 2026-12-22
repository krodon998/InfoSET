package me.rerere.rikkahub.data.ai.tools

import java.io.File
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.db.entity.ActorAuditEventEntity
import me.rerere.rikkahub.data.db.entity.DynamicPostSnapshotState
import me.rerere.rikkahub.data.repository.DADDY_ACTOR_ID
import me.rerere.rikkahub.data.repository.DynamicPostRepository
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore

@Serializable
internal data class NowBatchChange(
    val actor: String,
    val action: String,
    val before: List<DynamicPostSnapshotState>,
    val after: List<DynamicPostSnapshotState>? = null,
    // Older bulk receipts do not have these fields.
    val request: JsonObject? = null,
    val result: JsonObject? = null,
    val interaction: Boolean = false,
)

internal fun nowAudit(
    actor: String, id: String, action: String, target: String?, detail: String?, time: Long,
) = ActorAuditEventEntity(
    id = id, actorId = DADDY_ACTOR_ID, action = action, capability = "TOOL_EXECUTE",
    executionSource = "CHAT_TOOL", sourceRef = actor, targetRef = target, result = "SUCCEEDED",
    detail = detail, occurredAt = time,
)

internal fun nowRequestKey(actor: String, requestId: String): UUID =
    UUID.nameUUIDFromBytes("infoset.now/$actor/$requestId".toByteArray())

internal fun normalizeNowRequest(obj: JsonObject): JsonObject {
    val values = obj.toMutableMap()
    for ((camel, snake) in listOf("requestId" to "request_id", "expectedRevision" to "expected_revision")) {
        val value = values.remove(camel) ?: continue
        require(snake !in values || values[snake] == value) { "Conflicting $camel and $snake" }
        values[snake] = value
    }
    return JsonObject(values)
}

internal fun nowAllowedActions(status: String, recoverable: Boolean = true): List<String> = when (status) {
    "DRAFT" -> listOf("update_pending", "schedule", "publish_pending", "delete")
    "SCHEDULED" -> listOf("update_pending", "cancel_schedule", "publish_pending", "delete")
    "PUBLISHED" -> listOf("edit_body", "archive", "delete")
    "ARCHIVED" -> listOf("restore", "delete")
    "DELETED" -> if (recoverable) listOf("restore") else emptyList()
    else -> emptyList()
}

internal fun nowCheckRevision(obj: JsonObject, states: List<DynamicPostSnapshotState>) {
    if ("expected_revision" !in obj) return
    val expected = requireNotNull((obj["expected_revision"] as? JsonPrimitive)?.longOrNull) {
        "expected_revision must be the integer revision from read"
    }
    require(states.size == 1) { "expected_revision requires exactly one existing post" }
    val actual = states.single().post.updatedAt
    require(expected == actual) { "revision_conflict: expected $expected, current $actual. Read again." }
}

internal class NowMutations(
    private val actor: String,
    directory: File?,
    private val repository: DynamicPostRepository,
) {
    private val store = EncryptedSnapshotStore(
        requireNotNull(directory) { "Now receipt storage unavailable" },
        NowBatchChange.serializer(),
        compress = true,
    )

    private suspend fun DynamicPostRepository.load(id: UUID): NowBatchChange {
        val saved = try {
            store.read(id)
        } catch (_: Exception) {
            error("Now receipt missing or unreadable on this device")
        }
        require(saved.actor == actor && saved.after != null) { "Invalid or unfinished receipt for this actor" }
        // A crash before Room commits may leave a file; it has no authority without the commit marker.
        if (saved.request != null) require(nowReceipt("now/write/$id", actor) != null) { "Uncommitted receipt" }
        return saved
    }

    suspend fun write(
        obj: JsonObject,
        ids: List<String>,
        interaction: Boolean = false,
        apply: suspend DynamicPostRepository.(Long, List<DynamicPostSnapshotState>) -> JsonObject,
    ): JsonObject = repository.nowWrite(reconcile = !interaction) {
        val action = obj.getValue("action").jsonPrimitive.content
        val request = if ("request_id" in obj) {
            requireNotNull((obj["request_id"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf {
                it.isNotBlank() && it.length <= 200
            }) { "request_id must be 1..200 characters" }
        } else UUID.randomUUID().toString()
        val id = nowRequestKey(actor, request)
        val marker = "now/write/$id"
        if (nowReceipt(marker, actor) != null) {
            val prior = load(id)
            require(prior.request == obj && prior.interaction == interaction) {
                "request_id was already used for different arguments"
            }
            return@nowWrite JsonObject(checkNotNull(prior.result) + mapOf(
                "replayed" to JsonPrimitive(true),
                "rolled_back" to JsonPrimitive(nowReceipt("now/undo/$id", actor) != null),
            ))
        }

        val before = ids.map { nowState(it, actor, interaction) }
        nowCheckRevision(obj, before)
        val time = maxOf(System.currentTimeMillis(), (before.maxOfOrNull { it.post.updatedAt } ?: 0L) + 1)
        val output = apply(time, before)
        val affected = ids.ifEmpty { listOf(output.getValue("post_id").jsonPrimitive.content) }
        val after = affected.map { nowState(it, actor, interaction) }
        val result = buildJsonObject {
            output.forEach { (k, v) -> put(k, v) }
            put("request_id", request)
            put("receipt", id.toString())
            after.singleOrNull()?.let {
                put("revision", it.post.updatedAt)
                put("favorite", it.hasNowFavorite(actor))
                if (!interaction) put("allowedActions", JsonArray(nowAllowedActions(it.post.status).map(::JsonPrimitive)))
            }
        }
        val change = NowBatchChange(actor, action, before, after, obj, result, interaction)
        store.write(id, change)
        check(store.read(id) == change) { "Now receipt verification failed" }
        recordNowEvent(nowAudit(actor, marker, "NOW_" + action.uppercase(), affected.singleOrNull(), id.toString(), time))
        for (state in after) {
            val deleted = state.post.deletedAt ?: continue
            recordNowEvent(nowAudit(
                actor, "now/deleted/$id/" + state.post.id, "NOW_DELETED_POST", state.post.id, id.toString(), deleted,
            ))
        }
        result
    }

    suspend fun restore(writer: DynamicPostRepository, state: DynamicPostSnapshotState, time: Long) {
        val post = state.post
        if (post.status == "ARCHIVED") {
            writer.restoreArchive(post.id, actor, time)
            return
        }
        require(post.status == "DELETED") { "restore requires an archived or deleted post" }
        val receipt = requireNotNull(writer.deletionReceipt(post)) {
            "No deletion snapshot for this post. Legacy bulk deletes require the original rollback receipt."
        }
        val saved = writer.load(UUID.fromString(receipt))
        require(saved.after?.singleOrNull { it.post.id == post.id } == state) { "Deleted post changed after receipt" }
        val prior = saved.before.single { it.post.id == post.id }
        val restored = prior.copy(post = prior.post.copy(updatedAt = time))
        writer.restoreSnapshots(actor, listOf(state), listOf(restored))
    }

    suspend fun receipt(id: UUID, undo: Boolean): JsonObject = repository.nowWrite(reconcile = undo) {
        val saved = load(id)
        val after = checkNotNull(saved.after)
        val undone = nowReceipt("now/undo/$id", actor) != null
        val current = after.all { nowState(it.post.id, actor, saved.interaction) == it }
        if (undo && !undone) {
            require(current) { "Post or discussion changed since this receipt. Read again before editing." }
            when {
                saved.interaction -> rollbackNowInteraction(actor, after.single(), saved.before.single())
                saved.before.isEmpty() -> deletePost(after.single().post.id, actor)
                else -> restoreSnapshots(actor, after, saved.before)
            }
            recordNowEvent(nowAudit(
                actor, "now/undo/$id", "NOW_ROLLBACK", id.toString(), saved.action, System.currentTimeMillis(),
            ))
        }
        buildJsonObject {
            put("status", when {
                undo || undone -> "restored"
                current -> "verified"
                else -> "changed"
            })
            put("rolled_back", undo || undone)
            put("can_rollback", !undo && !undone && current)
            put("action", saved.action)
            put("receipt", id.toString())
            put("post_ids", JsonArray(after.map { JsonPrimitive(it.post.id) }))
            saved.result?.let { put("original_result", it) }
        }
    }
}
