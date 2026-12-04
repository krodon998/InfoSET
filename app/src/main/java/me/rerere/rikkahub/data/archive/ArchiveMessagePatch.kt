package me.rerere.rikkahub.data.archive

import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import me.rerere.ai.ui.ArchiveTimePrecision
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.withDirectCorrection
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode

@Serializable
internal data class ArchiveMessagePatch(
    val sourceMessageId: String,
    val content: String? = null,
    val source: String? = null,
    val sequence: Long? = null,
    val metadata: JsonObject? = null,
    val timePrecision: String? = null,
    val occurredAt: Long? = null,
    val sourceTime: String? = null,
    val parentId: String? = null,
    val clearParent: Boolean = false,
    val childIds: List<String>? = null,
    val branchIds: List<String>? = null,
    val selectedBranch: Boolean? = null,
    val maintenanceGroup: String? = null,
) {
    fun apply(message: UIMessage): UIMessage {
        val origin = requireNotNull(message.archiveOrigin)
        require(source == null || source.isNotBlank())
        require(timePrecision != null || (occurredAt == null && sourceTime == null))
        val precision = timePrecision?.let { ArchiveTimePrecision.valueOf(it.uppercase()) }
        if (precision != null) {
            require((precision == ArchiveTimePrecision.UNKNOWN) == (occurredAt == null))
            require(precision == ArchiveTimePrecision.UNKNOWN || precision == ArchiveTimePrecision.EXACT || !sourceTime.isNullOrBlank())
        }
        require(maintenanceGroup == null || maintenanceGroup.isNotBlank())
        require(parentId == null || parentId.isNotBlank())
        require(!(clearParent && parentId != null)) { "Use clearParent or parentId, not both" }
        require(parentId == null || parentId != origin.sourceNodeId) { "A source node cannot parent itself" }
        childIds?.let { ids ->
            require(ids.distinct() == ids && ids.all(String::isNotBlank)) { "Child ids must be distinct and non-blank" }
            require(origin.sourceNodeId !in ids) { "A source node cannot contain itself as a child" }
        }
        branchIds?.let { ids ->
            require(ids.distinct() == ids && ids.all(String::isNotBlank)) { "Branch ids must be distinct and non-blank" }
        }
        val nextOrigin = origin.copy(
            source = source ?: origin.source,
            sourceOrder = sequence ?: origin.sourceOrder,
            sourceTimePrecision = precision ?: origin.sourceTimePrecision,
            sourceTimeEpochMillis = if (precision == null) origin.sourceTimeEpochMillis else occurredAt,
            sourceTime = if (precision == null) origin.sourceTime else sourceTime,
            sourceParentNodeId = when {
                clearParent -> null
                parentId != null -> parentId
                else -> origin.sourceParentNodeId
            },
            sourceChildNodeIds = childIds ?: origin.sourceChildNodeIds,
            sourceBranchIds = branchIds ?: origin.sourceBranchIds,
            selectedBranch = selectedBranch ?: origin.selectedBranch,
            metadata = if (metadata == null && maintenanceGroup == null) origin.metadata else buildJsonObject {
                origin.metadata?.forEach { (key, value) -> put(key, value) }
                maintenanceGroup?.let { put("maintenanceGroup", it) }
                metadata?.let { patch ->
                    val prior = origin.metadata?.get("sourceMetadata") as? JsonObject
                    put("sourceMetadata", JsonObject(prior.orEmpty() + patch))
                }
            },
        )
        val updated = if (content == null) message else {
            val text = message.parts.singleOrNull() as? UIMessagePart.Text ?: error("Expected a text message")
            if (text.text == content) message else message.withDirectCorrection(listOf(text.copy(text = content)))
        }
        return updated.copy(
            annotations = updated.annotations.map { if (it == origin) nextOrigin else it },
            createdAt = if (precision == null) updated.createdAt else kotlin.time.Instant.fromEpochMilliseconds(
                occurredAt ?: 0L
            ).toLocalDateTime(TimeZone.currentSystemDefault()),
        )
    }
}

internal fun Conversation.patchArchiveBatch(batch: String, changes: List<ArchiveMessagePatch>): Conversation {
    val pending = changes.associateBy { it.sourceMessageId }.toMutableMap()
    require(pending.isNotEmpty() && pending.size == changes.size)
    val movedIds = mutableSetOf<kotlin.uuid.Uuid>()
    val nodes = messageNodes.map { node ->
        val messages = node.messages.map { message ->
            val origin = message.archiveOrigin
            if (origin == null || (origin.metadata?.get("batch") as? JsonPrimitive)?.content != batch) message
            else pending.remove(origin.sourceMessageId)?.let { patch ->
                if (patch.sequence != null && patch.sequence != origin.sourceOrder) movedIds.add(node.id)
                patch.apply(message)
            } ?: message
        }
        if (messages == node.messages) node else node.copy(messages = messages)
    }
    require(pending.isEmpty()) { "Some source messages were not found in the import batch" }
    if (movedIds.isEmpty()) return copy(messageNodes = nodes)
    // Imported nodes can move relative to each other. Keep local chat nodes in their existing slots.
    val imported = nodes.filter { it.messages.firstOrNull()?.archiveOrigin != null }
    val ordered = imported.sortedWith(compareBy<MessageNode> { it.messages.first().archiveOrigin!!.sourceOrder }.thenBy { it.id.toString() })
    require(ordered.filterNot { it.id in movedIds } == imported.filterNot { it.id in movedIds }) {
        "Reorder conflicts with the existing window order"
    }
    val sorted = ordered.iterator()
    return copy(messageNodes = nodes.map { if (it.messages.firstOrNull()?.archiveOrigin != null) sorted.next() else it })
}
