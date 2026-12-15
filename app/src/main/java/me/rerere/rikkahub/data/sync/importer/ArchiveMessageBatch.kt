package me.rerere.rikkahub.data.sync.importer

import java.time.Instant
import java.util.UUID
import kotlin.uuid.Uuid
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.ArchiveTimePrecision
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessageAnnotation
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.withStablePartIds
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode

@Serializable
internal data class ArchiveInputMessage(
    val sequence: Long,
    val role: String,
    val content: String,
    val sourceMessageId: String? = null,
    val occurredAt: Long? = null,
    val timePrecision: String? = null,
    val sourceTime: String? = null,
    val parentId: String? = null,
    val branchId: String? = null,
    val model: String? = null,
    val author: String? = null,
    val metadata: JsonObject? = null,
    val attachmentRefs: List<String> = emptyList(),
    val toolRefs: List<String> = emptyList(),
    val parts: List<UIMessagePart> = emptyList(),
)

internal fun archiveInputWindow(
    assistantId: Uuid, source: String, window: String, title: String,
    rows: List<ArchiveInputMessage>, operationId: String, importedAt: Long,
): Conversation {
    require(source.isNotBlank() && window.isNotBlank() && rows.isNotEmpty())
    val id = archiveConversationId(assistantId, source, window)
    val ordered = rows.sortedBy { it.sequence }
    val nodes = ordered.map { row ->
        val role = MessageRole.valueOf(row.role.uppercase())
        val precision = row.timePrecision?.let { ArchiveTimePrecision.valueOf(it.uppercase()) }
            ?: if (row.occurredAt == null) ArchiveTimePrecision.UNKNOWN else ArchiveTimePrecision.EXACT
        require((precision == ArchiveTimePrecision.UNKNOWN) == (row.occurredAt == null)) {
            "Supply occurredAt for a known time or anchor and omit it for UNKNOWN"
        }
        if (precision in setOf(ArchiveTimePrecision.DATE, ArchiveTimePrecision.RANGE, ArchiveTimePrecision.WINDOW_ANCHOR)) {
            require(!row.sourceTime.isNullOrBlank()) { "An approximate time needs its original date, range or window label" }
        }
        val key = row.sourceMessageId?.also { require(it.isNotBlank()) }
            ?: archiveKey("fingerprint", row.sequence.toString(), role.name, row.content).toString()
        val origin = UIMessageAnnotation.ArchiveOrigin(
            source = source, frontend = source, sourceConversationId = window, sourceConversationTitle = title,
            sourceNodeId = key, sourceMessageId = key, sourceOrder = row.sequence,
            sourceParentNodeId = row.parentId, sourceBranchIds = listOfNotNull(row.branchId),
            sourceTimeEpochMillis = row.occurredAt, sourceTime = row.sourceTime,
            sourceTimePrecision = precision, model = row.model,
            metadata = buildJsonObject {
                row.metadata?.let { put("sourceMetadata", it) }
                row.author?.let { put("author", it) }
                put("batch", operationId)
                put("importedAt", importedAt)
                put("attachmentRefs", JsonArray(row.attachmentRefs.map(::JsonPrimitive)))
                put("toolRefs", JsonArray(row.toolRefs.map(::JsonPrimitive)))
            },
        )
        val message = UIMessage(
            id = archiveKey(id.toString(), "message", key),
            role = role,
            parts = row.parts.ifEmpty { listOf(UIMessagePart.Text(row.content)) },
            createdAt = kotlin.time.Instant.fromEpochMilliseconds(row.occurredAt ?: 0L).toLocalDateTime(TimeZone.currentSystemDefault()),
            annotations = listOf(origin),
        ).withStablePartIds()
        MessageNode(id = archiveKey(id.toString(), "node", key), messages = listOf(message))
    }
    require(nodes.distinctBy { it.id }.size == nodes.size) { "Duplicate source message in batch" }
    val times = rows.mapNotNull { it.occurredAt }
    return Conversation(id = id, assistantId = assistantId, title = title, messageNodes = nodes,
        createAt = Instant.ofEpochMilli(times.minOrNull() ?: 0L), updateAt = Instant.ofEpochMilli(times.maxOrNull() ?: 0L))
}

internal fun archiveConversationId(assistantId: Uuid, source: String, window: String): Uuid =
    archiveKey("infoset/chat-tool/archive", assistantId.toString(), source, window)

private fun archiveKey(vararg fields: String): Uuid {
    val encoded = fields.joinToString("") { it.length.toString() + ":" + it }
    return Uuid.parse(UUID.nameUUIDFromBytes(encoded.toByteArray(Charsets.UTF_8)).toString())
}
