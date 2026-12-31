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
    val externalId: String,
    val sourceRef: String,
    val author: String,
    val body: String,
    val publishedAt: Long,
    val originalCreatedAt: Long = publishedAt,
    val originalText: String = body,
    val authorId: String? = null,
    val sourceType: String? = null,
    val sourceUri: String? = null,
    val repository: String? = null,
    val branch: String? = null,
    val contentHash: String? = null,
    val metadata: Map<String, String> = emptyMap(),
    val objects: List<DynamicPostObjectDraft> = emptyList(),
) {
    fun toPost(collection: String, assistant: Assistant): DynamicPostEntity {
        require(listOf(collection, externalId, sourceRef, author).all(String::isNotBlank))
        require(body.isNotBlank() || objects.isNotEmpty())
        require(objects.all { it.kind.isNotBlank() && it.ref.isNotBlank() })
        val id = historicalKey("historical-post", collection, externalId)
        return DynamicPostEntity(id = id, authorId = authorId ?: assistant.id.toString(), authorLabel = author,
            body = body, status = DynamicPostStatuses.PUBLISHED, publishedAt = publishedAt,
            sourceKind = collection, sourceRef = buildJsonObject {
                put("externalId", externalId)
                put("location", sourceRef)
                sourceType?.takeIf(String::isNotBlank)?.let { put("sourceType", it) }
                sourceUri?.takeIf(String::isNotBlank)?.let { put("sourceUri", it) }
                repository?.takeIf(String::isNotBlank)?.let { put("repository", it) }
                branch?.takeIf(String::isNotBlank)?.let { put("branch", it) }
                contentHash?.takeIf(String::isNotBlank)?.let { put("contentHash", it) }
                if (metadata.isNotEmpty()) {
                    put("metadata", buildJsonObject {
                        metadata.toSortedMap().forEach { (key, value) ->
                            if (key.isNotBlank() && value.isNotBlank()) put(key, value)
                        }
                    })
                }
            }.toString(), originalText = originalText, originalCreatedAt = originalCreatedAt,
            createdAt = originalCreatedAt, updatedAt = publishedAt)
    }
}

internal fun historicalPostTool(
    assistant: Assistant, history: HistoricalImportService, home: DaddyHomeRepository,
    scheduler: RecoverySchedulerRepository, userLabel: String = "我",
) = Tool(
    name = "historical_import",
    description = "导入旧动态与历史评论。scan/import 可只传 comments，沿用目标动态的 collection。authorRef 仅接受 user:self 或当前助手 UUID，无法确认时停止。createdAt 用原始毫秒或 2026-12-09 夜 配 PART_OF_DAY。按导入回执 list_letters 取得信件 ID，以 edit_letter 修正历史元数据，或用 undo_letter_edit 撤销。Scan or import historical posts from authorized sources into Now. collection + externalId is stable identity; sourceRef is only the observed location. Optional sourceType/sourceUri/repository/branch/contentHash/metadata form source-agnostic provenance and may change without creating a new post. Timestamps are original epoch milliseconds. rollback accepts an operationId and restores source relocation too.",
    needsApproval = { it.jsonObject["action"]?.jsonPrimitive?.content in setOf("import", "rollback", "edit_letter", "undo_letter_edit") },
    parameters = {
        fun type(value: String) = buildJsonObject { put("type", value) }
        InputSchema.Obj(properties = buildJsonObject {
            put("action", buildJsonObject { put("type", "string"); put("enum", JsonArray(listOf("scan", "import", "rollback", "list_letters", "edit_letter", "undo_letter_edit").map(::JsonPrimitive))) })
            put("operationId", type("string"))
            for (key in listOf("letterId", "title", "location", "author")) put(key, type("string"))
            for (key in listOf("writtenAt", "unlockAt")) put(key, type("integer"))
            put("collection", type("string"))
            put("comments", buildJsonObject {
                put("type", "array")
                put("items", buildJsonObject {
                    val keys = listOf("externalId", "postExternalId", "authorRef", "body", "timePrecision",
                        "sourceRef", "sourceType", "sourceUri", "contentHash")
                    put("type", "object")
                    put("properties", buildJsonObject {
                        for (key in keys + "parentCommentExternalId") put(key, type("string"))
                        put("createdAt", buildJsonObject { put("anyOf", JsonArray(listOf(type("integer"), type("string")))) })
                    })
                    put("required", JsonArray((keys + "createdAt").map(::JsonPrimitive)))
                })
            })
            put("posts", buildJsonObject {
                put("type", "array")
                put("items", buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject {
                        for (key in listOf("externalId", "sourceRef", "author", "authorId", "body", "originalText",
                            "sourceType", "sourceUri", "repository", "branch", "contentHash")) put(key, type("string"))
                        put("metadata", buildJsonObject {
                            put("type", "object")
                            put("additionalProperties", buildJsonObject { put("type", "string") })
                        })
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
                "list_letters" -> put("letterIds", JsonArray(history.listImportedLetters(actor, obj.getValue("operationId").jsonPrimitive.content).map(::JsonPrimitive)))
                "edit_letter" -> {
                    fun str(key: String) = obj[key]?.jsonPrimitive?.content
                    put("receipt", history.editLetter(actor, requireNotNull(str("operationId")), requireNotNull(str("letterId")),
                        str("title"), obj["writtenAt"]?.jsonPrimitive?.long, obj["unlockAt"]?.jsonPrimitive?.long, str("location"), str("author")))
                    scheduler.reconcile(RecoveryReconcileReason.APP_START)
                }
                "undo_letter_edit" -> {
                    history.undoLetterEdit(actor, obj.getValue("operationId").jsonPrimitive.content)
                    put("status", "restored")
                    scheduler.reconcile(RecoveryReconcileReason.APP_START)
                }
                "rollback" -> {
                    val id = obj.getValue("operationId").jsonPrimitive.content
                    put("removed", history.rollback(actor, id))
                    put("operationId", id)
                    scheduler.reconcile(RecoveryReconcileReason.APP_START)
                }
                "scan", "import" -> {
                    val count = (obj["comments"] as? JsonArray)?.size ?: 0
                    try {
                        require("letters" !in obj)
                        val batch = parseHistoricalJson(obj.toString(), assistant, userLabel)
                        put("posts", batch.posts.size)
                        batch.posts.mapNotNull { it.publishedAt }.takeIf { it.isNotEmpty() }?.let {
                            put("firstPublishedAt", it.min())
                            put("lastPublishedAt", it.max())
                        }
                        if (action == "import") {
                            home.requireCapability(DaddyCapability.TOOL_EXECUTE)
                            batch.apply(assistant, history, scheduler).forEach { (key, value) -> put(key, value) }
                        } else {
                            val fresh = history.scanComments(batch.posts, batch.comments)
                            put("wouldInsertComments", fresh)
                            put("comments", commentCounts(0, count - fresh, 0))
                        }
                    } catch (cancel: kotlinx.coroutines.CancellationException) {
                        throw cancel
                    } catch (e: Exception) {
                        if (count == 0) throw e
                        put("error", e.message?.takeIf { it.matches(Regex("[A-Z_]+")) } ?: "COMMENT_BATCH_FAILED")
                        put("comments", commentCounts(0, 0, count))
                    }
                }
                else -> error("Unknown historical import action")
            }
        }
        listOf(UIMessagePart.Text(receipt.toString()))
    },
)
