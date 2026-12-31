package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.isHiddenFromTimeline
import me.rerere.ai.ui.isPermanentlyDeleted
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.*
import kotlin.uuid.Uuid

internal fun atomCommitTool(actor: Assistant, service: AtomMergeService, archive: ConversationRepository, home: DaddyHomeRepository) = Tool(
    name = "memory_atom_commit",
    description = "一次提交一批记忆原子。commit takes a unique batchKey, rows of create, update or merge (attach new evidence to an existing fact without rewriting it). source is conversationUUID#messageUUID. For update/merge include target atom ID and version (updatedAt). One receipt. undo takes receipt.",
    needsApproval = { true },
    parameters = {
        InputSchema.Obj(buildJsonObject {
            for (key in listOf("action", "batchKey", "receipt")) put(key, buildJsonObject { put("type", "string") })
            put("rows", buildJsonObject {
                put("type", "array")
                put("items", buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject {
                        for (key in listOf(
                            "action",
                            "statement",
                            "source",
                            "target"
                        )) {
                            put(key, buildJsonObject { put("type", "string") })
                        }
                        put("version", buildJsonObject { put("type", "integer") })
                    })
                    put("required", JsonArray(listOf("action", "source", "statement").map(::JsonPrimitive)))
                })
            })
        }, listOf("action"))
    },
    execute = { raw ->
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        home.requireCapability(DaddyCapability.MEMORY_WRITE)
        val args = raw.jsonObject
        val receipt = when (args.getValue("action").jsonPrimitive.content) {
            "undo" -> service.undo(actor.memoryId, args.getValue("receipt").jsonPrimitive.content, "memory_atom_batch")
            "commit" -> {
                home.requireCapability(DaddyCapability.ARCHIVE_READ)
                val rows = Json.decodeFromJsonElement<List<AtomCandidate>>(args.getValue("rows"))
                require(rows.all { it.speaker == null && it.tags.isEmpty() && it.ledgerId == null && it.evidenceAt == null })
                val cache = mutableMapOf<Uuid, me.rerere.rikkahub.data.model.Conversation>()
                service.commitCandidates(
                    actor.memoryId,
                    rows,
                    args.getValue("batchKey").jsonPrimitive.content,
                    actorId = actor.id,
                ) { item ->
                    val id = Uuid.parse(item.source.substringBefore('#'))
                    val chat = cache.getOrPut(id) { requireNotNull(archive.getConversationById(id)) }
                    require(chat.assistantId == actor.id && chat.currentMessages.any {
                        item.source == "$id#${it.id}" && !it.isPermanentlyDeleted && !it.isHiddenFromTimeline &&
                            !it.isContextCheckpoint
                    })
                }
            }
            else -> error("Unknown batch action")
        }
        listOf(UIMessagePart.Text(buildJsonObject { put("receipt", receipt) }.toString()))
    },
)
