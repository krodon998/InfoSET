package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.uuid.Uuid
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.isHiddenFromTimeline
import me.rerere.ai.ui.isPermanentlyDeleted
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.service.ChatService

/**
 * Gives narration the same ordinary-message maintenance path used by the chat UI.
 *
 * Search/read stays in conversation_search + conversation_read. This tool only performs
 * identity-checked inspection and mutations through ChatService so UI and Aire cannot drift.
 */
internal fun conversationMessageManageTool(
    owner: Uuid,
    service: Lazy<ChatService>,
    home: DaddyHomeRepository,
) = Tool(
    name = "conversation_message_manage",
    description = """
        Inspect or maintain selected messages in this assistant's conversations.
        Use conversation_search then conversation_read first; conversation_read returns stable message_id values.
        edit_text_part performs an optimistic versioned correction of one text part and requires expected_text.
        hide/restore keep the original message and change timeline visibility. delete is permanent and high risk.
        All writes use the same ChatService methods as the human chat UI.
    """.trimIndent().replace("\n", " "),
    needsApproval = { it.jsonObject["action"]?.jsonPrimitive?.contentOrNull == "delete" },
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                put("action", buildJsonObject {
                    put("type", "string")
                    put("enum", JsonArray(listOf("inspect", "edit_text_part", "hide", "restore", "delete").map(::JsonPrimitive)))
                })
                put("conversation_id", buildJsonObject { put("type", "string") })
                put("message_id", buildJsonObject { put("type", "string") })
                put("message_ids", buildJsonObject {
                    put("type", "array")
                    put("items", buildJsonObject { put("type", "string") })
                })
                put("part_index", buildJsonObject { put("type", "integer") })
                put("expected_text", buildJsonObject { put("type", "string") })
                put("replacement_text", buildJsonObject { put("type", "string") })
            },
            required = listOf("action", "conversation_id"),
        )
    },
    execute = { raw ->
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        home.requireCapability(DaddyCapability.ARCHIVE_READ)
        val args = raw.jsonObject
        val action = args.getValue("action").jsonPrimitive.content
        require(action in setOf("inspect", "edit_text_part", "hide", "restore", "delete"))

        val conversationId = Uuid.parse(args.getValue("conversation_id").jsonPrimitive.content)
        val conversation = requireNotNull(service.value.getConversation(conversationId)) { "Conversation not found" }
        require(conversation.assistantId == owner) { "Conversation belongs to another assistant" }

        fun selectedIds(): List<Uuid> = buildList {
            args["message_id"]?.jsonPrimitive?.contentOrNull?.let { add(Uuid.parse(it)) }
            args["message_ids"]?.jsonArray?.forEach { add(Uuid.parse(it.jsonPrimitive.content)) }
        }.distinct()

        fun currentMessage(id: Uuid) =
            conversation.currentMessages.firstOrNull { it.id == id }
                ?: error("Message not found in the selected branch: $id")

        val result = when (action) {
            "inspect" -> {
                val ids = selectedIds()
                require(ids.isNotEmpty()) { "message_id or message_ids is required" }
                buildJsonObject {
                    put("conversation_id", conversationId.toString())
                    put("messages", buildJsonArray {
                        ids.forEach { id ->
                            val message = currentMessage(id)
                            add(buildJsonObject {
                                put("message_id", message.id.toString())
                                put("role", message.role.name)
                                put("hidden", message.isHiddenFromTimeline)
                                put("deleted", message.isPermanentlyDeleted)
                                put("part_count", message.parts.size)
                                put("text", message.toText())
                                put("text_parts", buildJsonArray {
                                    message.parts.forEachIndexed { index, part ->
                                        if (part is UIMessagePart.Text) add(buildJsonObject {
                                            put("part_index", index)
                                            put("text", part.text)
                                        })
                                    }
                                })
                            })
                        }
                    })
                }
            }

            "edit_text_part" -> {
                home.requireCapability(DaddyCapability.ARCHIVE_EDIT_VERSIONED)
                val id = args["message_id"]?.jsonPrimitive?.contentOrNull?.let { Uuid.parse(it) }
                    ?: error("message_id is required")
                val index = args["part_index"]?.jsonPrimitive?.intOrNull ?: error("part_index is required")
                val expectedText = args["expected_text"]?.jsonPrimitive?.contentOrNull ?: error("expected_text is required")
                val replacement = args["replacement_text"]?.jsonPrimitive?.contentOrNull ?: error("replacement_text is required")
                val message = currentMessage(id)
                check(!message.isPermanentlyDeleted) { "Message is deleted" }
                val expected = message.parts.getOrNull(index) as? UIMessagePart.Text
                    ?: error("Selected part is not text")
                check(expected.text == expectedText) { "Message changed; inspect it again before editing" }
                check(service.value.correctTextPart(conversationId, id, index, expected, replacement)) {
                    "Message changed; inspect it again before editing"
                }
                home.recordAudit(
                    action = "conversation_message_edit",
                    capability = DaddyCapability.ARCHIVE_EDIT_VERSIONED,
                    sourceRef = owner.toString(),
                    targetRef = "${conversationId}#${id}",
                    result = "SUCCEEDED",
                    detail = "part=$index",
                    executionSource = "CHAT_TOOL",
                )
                buildJsonObject {
                    put("changed", 1)
                    put("message_id", id.toString())
                    put("part_index", index)
                }
            }

            "hide", "restore" -> {
                home.requireCapability(DaddyCapability.ARCHIVE_TOMBSTONE)
                val ids = selectedIds()
                require(ids.isNotEmpty()) { "message_id or message_ids is required" }
                ids.forEach { id -> check(!currentMessage(id).isPermanentlyDeleted) { "Message is deleted: $id" } }
                service.value.setMessagesHidden(conversationId, ids, hidden = action == "hide")
                home.recordAudit(
                    action = "conversation_message_$action",
                    capability = DaddyCapability.ARCHIVE_TOMBSTONE,
                    sourceRef = owner.toString(),
                    targetRef = conversationId.toString(),
                    result = "SUCCEEDED",
                    detail = "selected=${ids.size}",
                    executionSource = "CHAT_TOOL",
                )
                buildJsonObject {
                    put("changed", ids.size)
                    put("hidden", action == "hide")
                    put("message_ids", buildJsonArray { ids.forEach { add(JsonPrimitive(it.toString())) } })
                }
            }

            "delete" -> {
                home.requireCapability(DaddyCapability.ARCHIVE_PURGE)
                val ids = selectedIds()
                require(ids.isNotEmpty()) { "message_id or message_ids is required" }
                ids.forEach(::currentMessage)
                service.value.deleteMessages(conversationId, ids)
                home.recordAudit(
                    action = "conversation_message_delete",
                    capability = DaddyCapability.ARCHIVE_PURGE,
                    sourceRef = owner.toString(),
                    targetRef = conversationId.toString(),
                    result = "SUCCEEDED",
                    detail = "selected=${ids.size}",
                    executionSource = "CHAT_TOOL",
                )
                buildJsonObject {
                    put("changed", ids.size)
                    put("message_ids", buildJsonArray { ids.forEach { add(JsonPrimitive(it.toString())) } })
                }
            }

            else -> error("Unsupported action")
        }
        listOf(UIMessagePart.Text(result.toString()))
    },
)
