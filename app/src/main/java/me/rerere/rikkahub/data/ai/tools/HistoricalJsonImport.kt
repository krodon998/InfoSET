package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.db.entity.DynamicPostEntity
import me.rerere.rikkahub.data.db.entity.MailboxLetterEntity
import me.rerere.rikkahub.data.gifts.HistoricalLetters
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.*

internal data class HistoricalJsonBatch(
    val collection: String,
    val posts: List<DynamicPostEntity> = emptyList(),
    val letters: List<MailboxLetterEntity> = emptyList(),
    val objects: Map<String, List<DynamicPostObjectDraft>> = emptyMap(),
) {
    fun summary() = buildJsonObject {
        put("collection", collection)
        put("posts", posts.size)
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
        val result = service.apply(assistant.id.toString(), posts, letters, objects)
        if (letters.isNotEmpty()) scheduler.reconcile(RecoveryReconcileReason.APP_START)
        return buildJsonObject {
            put("operationId", result.operationId)
            put("inserted", result.inserted)
            put("existing", result.duplicates)
            put("sourceRelocated", result.sourceRelocated)
        }
    }
}

internal fun parseHistoricalJson(text: String, assistant: Assistant): HistoricalJsonBatch {
    val obj = Json.parseToJsonElement(text).jsonObject
    val collection = obj.getValue("collection").jsonPrimitive.content
    require(collection.isNotBlank() && (("posts" in obj) xor ("letters" in obj))) { "Expected collection and either posts or letters" }
    if ("letters" in obj) {
        val letters = Json.decodeFromJsonElement<HistoricalLetters>(obj).toLetters()
        require(letters.isNotEmpty())
        return HistoricalJsonBatch(collection, letters = letters)
    }
    val rows = Json.decodeFromJsonElement<List<HistoricalPostInput>>(obj.getValue("posts"))
    require(rows.isNotEmpty() && rows.distinctBy { it.externalId }.size == rows.size) { "Expected distinct post IDs" }
    val posts = rows.map { it.toPost(collection, assistant) }
    return HistoricalJsonBatch(collection, posts = posts, objects = posts.indices
        .filter { rows[it].objects.isNotEmpty() }.associate { posts[it].id to rows[it].objects })
}
