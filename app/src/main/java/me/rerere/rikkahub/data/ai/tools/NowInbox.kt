package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.db.entity.DynamicPostInteractionTypes
import me.rerere.rikkahub.data.db.entity.DynamicPostSnapshotState
import me.rerere.rikkahub.data.repository.DynamicPostRepository

internal fun DynamicPostSnapshotState.hasNowFavorite(actor: String) =
    interactions.any { it.actorId == actor && it.type == DynamicPostInteractionTypes.FAVORITE && it.deletedAt == null }

internal fun String.nowPreview(limit: Int = 160): String {
    if (length <= limit) return this
    return take(if (this[limit - 1].isHighSurrogate()) limit - 1 else limit) + "…"
}

internal fun JsonObject.nowLimit(default: Int = 24): Int {
    if ("limit" !in this) return default
    return requireNotNull((this["limit"] as? JsonPrimitive)?.intOrNull?.takeIf { it in 1..100 }) {
        "limit must be an integer between 1 and 100"
    }
}

internal fun JsonObject.nowCursor(): Pair<Long?, String> {
    val cursor = (this["cursor"] as? JsonPrimitive)?.contentOrNull ?: return null to ""
    val stamp = cursor.substringBefore(':').toLongOrNull()
    val id = cursor.substringAfter(':', "")
    require(stamp != null && id.isNotBlank()) { "Invalid cursor. Reuse next_cursor unchanged." }
    return stamp to id
}

internal suspend fun DynamicPostRepository.nowNotifications(actor: String, obj: JsonObject, action: String): JsonObject {
    val id = (obj["notification_id"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    val unreadOnly = (obj["unread_only"] as? JsonPrimitive)?.booleanOrNull ?: false
    if (action == "mark_read") {
        requireNotNull(id) { "notification_id is required" }
        return nowWrite {
            val row = requireNotNull(notificationPage(actor, id, false, null, "", 1).singleOrNull()) {
                "Notification unavailable for this viewer"
            }
            if (row.unread) recordNowEvent(nowAudit(
                actor, "now/read/$actor/$id", "NOW_NOTIFICATION_READ", id, null, System.currentTimeMillis(),
            ))
            buildJsonObject {
                put("status", "read")
                put("notification_id", id)
                put("unread", false)
                put("unread_count", notificationCount(actor).unread)
            }
        }
    }
    val count = notificationCount(actor)
    val (stamp, after) = obj.nowCursor()
    val limit = obj.nowLimit(8).coerceAtMost(12)
    val rows = notificationPage(actor, id, unreadOnly, stamp, after, limit + 1)
    val page = rows.take(limit)
    return buildJsonObject {
        put("unread_count", count.unread)
        put("total", if (id != null) page.size else if (unreadOnly) count.unread else count.total)
        put("count", page.size)
        put("has_more", rows.size > limit)
        if (rows.size > limit) put("next_cursor", page.last().row.let { "${it.createdAt}:${it.id}" })
        put("items", JsonArray(page.map { notice ->
            val row = notice.row
            buildJsonObject {
                put("notification_id", row.id)
                put("post_id", row.postId)
                put("kind", row.kind)
                put("actor", row.actorLabel)
                put("created_at", row.createdAt)
                put("unread", notice.unread)
                if (row.kind == "NEW_POST") {
                    getPost(row.postId)?.takeIf { it.status == "PUBLISHED" }?.body?.let { put("preview", it.nowPreview()) }
                } else {
                    put("interaction_id", row.id)
                    notificationValue(row.id)?.let { interaction ->
                        interaction.parentInteractionId?.let { put("parent_id", it) }
                        interaction.value?.let {
                            put("preview", it.nowPreview())
                            if (id != null) put("value", it)
                        }
                    }
                }
            }
        }))
    }
}
