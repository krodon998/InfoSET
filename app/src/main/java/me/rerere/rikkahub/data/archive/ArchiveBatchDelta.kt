package me.rerere.rikkahub.data.archive

import java.security.MessageDigest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.utils.JsonInstant

/** The inverse of append only needs to know which nodes were new and whether they have changed. */
@Serializable
internal data class ArchiveBatchBaseline(
    val count: Int,
    val digest: String,
) {
    companion object {
        fun capture(nodes: List<MessageNode>): ArchiveBatchBaseline {
            val hash = MessageDigest.getInstance("SHA-256")
            // Keep relative import order. Other batches may have been inserted between these nodes.
            for (node in nodes) {
                hash.update(if (node.isFavorite) 1.toByte() else 0.toByte())
                hash.update(JsonInstant.encodeToString(node).toByteArray(Charsets.UTF_8))
                hash.update(0.toByte()) // A literal NUL cannot occur inside JSON.
            }
            return ArchiveBatchBaseline(nodes.size, android.util.Base64.encodeToString(
                hash.digest(), android.util.Base64.NO_WRAP,
            ))
        }
    }
}

internal fun Conversation.archiveBatchNodes(batchId: String): List<MessageNode> =
    messageNodes.filter { node -> node.messages.any { message ->
        (message.archiveOrigin?.metadata?.get("batch") as? JsonPrimitive)?.content == batchId
    } }

internal fun Conversation.withoutUnchangedArchiveBatch(
    batchId: String, baseline: ArchiveBatchBaseline,
): Conversation {
    val owned = archiveBatchNodes(batchId)
    check(ArchiveBatchBaseline.capture(owned) == baseline) {
        "Archive batch has changed since import"
    }
    if (owned.isEmpty()) return this
    val ids = owned.mapTo(hashSetOf()) { it.id }
    return copy(messageNodes = messageNodes.filterNot { it.id in ids })
}
