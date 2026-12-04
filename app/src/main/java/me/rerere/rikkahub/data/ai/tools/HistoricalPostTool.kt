package me.rerere.rikkahub.data.ai.tools

import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.db.entity.DynamicPostEntity
import me.rerere.rikkahub.data.db.entity.DynamicPostStatuses
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.*

@Serializable
internal data class HistoricalPostInput(
    val externalId: String, val sourceRef: String, val author: String,
    val body: String, val publishedAt: Long, val originalCreatedAt: Long = publishedAt,
    val originalText: String = body, val authorId: String? = null,
    val objects: List<DynamicPostObjectDraft> = emptyList(),
) {
    fun toPost(collection: String, assistant: Assistant): DynamicPostEntity {
        require(listOf(collection, externalId, sourceRef, author).all(String::isNotBlank))
        require(body.isNotBlank() || objects.isNotEmpty())
        require(objects.all { it.kind.isNotBlank() && it.ref.isNotBlank() })
        val key = listOf("historical-post", collection, externalId).joinToString("") { "${it.length}:$it" }
        val id = UUID.nameUUIDFromBytes(key.toByteArray(Charsets.UTF_8)).toString()
        return DynamicPostEntity(id = id, authorId = authorId ?: assistant.id.toString(), authorLabel = author,
            body = body, status = DynamicPostStatuses.PUBLISHED, publishedAt = publishedAt,
            sourceKind = collection, sourceRef = buildJsonObject {
                put("externalId", externalId)
                put("location", sourceRef)
            }.toString(), originalText = originalText, originalCreatedAt = originalCreatedAt,
            createdAt = originalCreatedAt, updatedAt = publishedAt)
    }
}

internal fun historicalPostTool(
    assistant: Assistant, history: HistoricalImportService, home: DaddyHomeRepository,
    scheduler: RecoverySchedulerRepository,
) = Tool(
    name = "historical_import",
    description = "Scan or import historical text posts from authorized sources into Now. Use a stable collection name and source externalId independent of filename; sourceRef holds the observed location. Timestamps are original epoch milliseconds. rollback accepts an operationId from this tool or a mailbox attachment import. It only removes new unchanged objects in that batch.",
    needsApproval = { it.jsonObject["action"]?.jsonPrimitive?.content in setOf("import", "rollback") },
    parameters = {
        fun type(value: String) = buildJsonObject { put("type", value) }
        InputSchema.Obj(properties = buildJsonObject {
            put("action", buildJsonObject { put("type", "string"); put("enum", JsonArray(listOf("scan", "import", "rollback").map(::JsonPrimitive))) })
            put("operationId", type("string"))
            put("collection", type("string"))
            put("posts", buildJsonObject {
                put("type", "array")
                put("items", buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject {
                        for (key in listOf("externalId", "sourceRef", "author", "authorId", "body", "originalText")) put(key, type("string"))
                        put("objects", buildJsonObject {
                            put("type", "array")
                            put("items", buildJsonObject {
                                put("type", "object")
                                put("properties", buildJsonObject {
                                    for (key in listOf("kind", "ref", "label", "payloadJson")) put(key, type("string"))
                                })
                                put("required", JsonArray(listOf("kind", "ref").map(::JsonPrimitive)))
                            })
                        })
                        for (key in listOf("publishedAt", "originalCreatedAt")) put(key, type("integer"))
                    })
                    put("required", JsonArray(listOf("externalId", "sourceRef", "author", "body", "publishedAt").map(::JsonPrimitive)))
                })
            })
        }, required = listOf("action"))
    },
    execute = { args ->
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        val obj = args.jsonObject
        val action = obj.getValue("action").jsonPrimitive.content
        val actor = assistant.id.toString()
        val receipt = buildJsonObject {
            when (action) {
                "rollback" -> {
                    val id = obj.getValue("operationId").jsonPrimitive.content
                    put("removed", history.rollback(actor, id))
                    put("operationId", id)
                    scheduler.reconcile(RecoveryReconcileReason.APP_START)
                }
                "scan", "import" -> {
                    val batch = parseHistoricalJson(JsonObject(obj.filterKeys { it in setOf("collection", "posts") }).toString(), assistant)
                    val posts = batch.posts
                    put("posts", posts.size)
                    put("firstPublishedAt", posts.minOf { requireNotNull(it.publishedAt) })
                    put("lastPublishedAt", posts.maxOf { requireNotNull(it.publishedAt) })
                    if (action == "import") {
                        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
                        batch.apply(assistant, history, scheduler).forEach { (key, value) -> put(key, value) }
                    }
                }
                else -> error("Unknown historical import action")
            }
        }
        listOf(UIMessagePart.Text(receipt.toString()))
    },
)
