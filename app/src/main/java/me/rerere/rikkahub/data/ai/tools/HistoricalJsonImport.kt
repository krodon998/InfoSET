package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.db.entity.DynamicPostInteractionEntity
import me.rerere.rikkahub.data.db.entity.DynamicPostInteractionTypes
import me.rerere.rikkahub.data.db.entity.DynamicPostEntity
import me.rerere.rikkahub.data.db.entity.MailboxLetterEntity
import me.rerere.rikkahub.data.gifts.HistoricalLetters
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.*

internal data class HistoricalJsonBatch(
    val collection: String,
    val posts: List<DynamicPostEntity> = emptyList(),
    val comments: List<DynamicPostInteractionEntity> = emptyList(),
    val letters: List<MailboxLetterEntity> = emptyList(),
    val objects: Map<String, List<DynamicPostObjectDraft>> = emptyMap(),
) {
    fun summary() = buildJsonObject {
        put("collection", collection)
        put("posts", posts.size)
        put("comments", comments.size)
        put("letters", letters.size)
        put("objectReferences", objects.values.sumOf { it.size })
        put("sample", buildJsonArray {
            posts.take(5).forEach { add(buildJsonObject {
                put("author", it.authorLabel); put("publishedAt", it.publishedAt); put("body", it.body?.take(100))
            }) }
            letters.take(5).forEach { add(buildJsonObject {
                put("title", it.title); put("writtenAt", it.writtenAt); put("unlockAt", it.unlockAt)
            }) }
        })
    }

    suspend fun apply(assistant: Assistant, service: HistoricalImportService, scheduler: RecoverySchedulerRepository): JsonObject {
        val result = service.apply(assistant.id.toString(), posts, letters, objects, comments)
        if (letters.isNotEmpty()) scheduler.reconcile(RecoveryReconcileReason.APP_START)
        return buildJsonObject {
            put("operationId", result.operationId)
            put("inserted", result.inserted)
            put("existing", result.duplicates)
            put("sourceRelocated", result.sourceRelocated)
            put("comments", commentCounts(result.commentsInserted, result.commentsExisting, 0))
        }
    }
}

internal fun parseHistoricalJson(text: String, assistant: Assistant, userLabel: String = "我"): HistoricalJsonBatch {
    val obj = Json.parseToJsonElement(text).jsonObject
    val collection = obj.getValue("collection").jsonPrimitive.content
    require(collection.isNotBlank() && ((("posts" in obj) || ("comments" in obj)) xor ("letters" in obj))) { "Expected collection and either posts or letters" }
    if ("letters" in obj) {
        val letters = Json.decodeFromJsonElement<HistoricalLetters>(obj).toLetters()
        require(letters.isNotEmpty())
        return HistoricalJsonBatch(collection, letters = letters)
    }
    val rows = Json.decodeFromJsonElement<List<HistoricalPostInput>>(obj["posts"] ?: JsonArray(emptyList()))
    val comments = (obj["comments"]?.jsonArray ?: JsonArray(emptyList())).map {
        it.jsonObject.toHistoricalComment(collection, assistant, userLabel)
    }
    require((rows.isNotEmpty() || comments.isNotEmpty()) && rows.distinctBy { it.externalId }.size == rows.size) { "Expected distinct post IDs" }
    val posts = rows.map { it.toPost(collection, assistant) }
    return HistoricalJsonBatch(collection, posts = posts, comments = comments, objects = posts.indices
        .filter { rows[it].objects.isNotEmpty() }.associate { posts[it].id to rows[it].objects })
}

internal fun commentCounts(inserted: Int, existing: Int, failed: Int) = buildJsonObject {
    put("inserted", inserted)
    put("existing", existing)
    put("failed", failed)
}

internal fun historicalKey(kind: String, collection: String, externalId: String): String {
    val key = listOf(kind, collection, externalId).joinToString("") { "${it.length}:$it" }
    return java.util.UUID.nameUUIDFromBytes(key.toByteArray(Charsets.UTF_8)).toString()
}

private fun JsonObject.toHistoricalComment(collection: String, assistant: Assistant, userLabel: String): DynamicPostInteractionEntity {
    fun str(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString && it.content.isNotBlank() }?.content
        ?: error("COMMENT_INVALID_$key")
    val actor = (this["authorRef"] as? JsonPrimitive)?.content
    val identity = when (actor) {
        INFOSET_USER_ACTOR_ID -> INFOSET_USER_ACTOR_ID to userLabel.ifBlank { "我" }
        assistant.id.toString() -> assistant.id.toString() to assistant.name.ifBlank { "Aire" }
        else -> error("AUTHOR_MAPPING_REQUIRED")
    }
    val precision = str("timePrecision")
    require(precision.length <= 48)
    val date = getValue("createdAt").jsonPrimitive
    val time = if (!date.isString) date.long else {
        require(precision == "PART_OF_DAY")
        val label = date.content.trim()
        val hour = when (label.substringAfter(' ')) {
            "夜", "晚上" -> 21
            "早", "早上" -> 7
            "上午" -> 10
            "中午" -> 12
            "下午" -> 15
            "傍晚" -> 18
            "凌晨" -> 3
            else -> error("COMMENT_INVALID_TIME")
        }
        java.time.LocalDate.parse(label.substringBefore(' ')).atTime(hour, 0)
            .atZone(java.time.ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli()
    }
    val parent = if ("parentCommentExternalId" in this) {
        historicalKey("historical-comment", collection, str("parentCommentExternalId"))
    } else null
    val provenance = buildJsonObject {
        put("collection", collection)
        for (key in listOf("externalId","postExternalId","sourceRef","sourceType","sourceUri","contentHash","timePrecision","authorRef")) {
            put(key, str(key))
        }
        put("createdAt", date)
        if (parent != null) put("parentCommentExternalId", str("parentCommentExternalId"))
    }
    return DynamicPostInteractionEntity(
        id = historicalKey("historical-comment", collection, str("externalId")),
        postId = historicalKey("historical-post", collection, str("postExternalId")),
        parentInteractionId = parent, actorId = identity.first, actorLabel = identity.second,
        type = if (parent == null) DynamicPostInteractionTypes.COMMENT else DynamicPostInteractionTypes.REPLY,
        value = str("body"), source = "historical_comment", sourceRef = provenance.toString(),
        createdAt = time, updatedAt = time,
    )
}
