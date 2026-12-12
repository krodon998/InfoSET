package me.rerere.rikkahub.data.archive

import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore
import java.io.File
import kotlinx.serialization.Serializable
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import kotlin.uuid.Uuid

@Serializable
internal data class ArchiveRollbackSnapshot(
    val owner: Uuid,
    val conversationId: Uuid,
    val batchId: String,
    val layout: List<Uuid>,
    val removed: List<MessageNode>,
    val patchedLayout: List<Uuid>? = null,
    val patchedBaseline: ArchiveBatchBaseline? = null,
    val destinationId: Uuid? = null,
    val priorSuggestions: List<String>? = null,
) {
    fun restore(current: Conversation): Conversation {
        check(current.assistantId == owner && current.id == conversationId)
        val originals = removed.associateBy { it.id }
        if (patchedLayout != null) {
            check(current.messageNodes.map { it.id } == patchedLayout) { "Window layout changed after patch" }
            val patched = current.messageNodes.filter { it.id in originals }
            check(ArchiveBatchBaseline.capture(patched) == patchedBaseline) { "Patched messages changed again" }
            val live = current.messageNodes.associateBy { it.id }
            check(priorSuggestions == null || current.chatSuggestions.isEmpty()) { "Suggestions changed after purge" }
            return current.copy(chatSuggestions = priorSuggestions ?: current.chatSuggestions, messageNodes = layout.map { id ->
                originals[id]?.copy(isFavorite = live.getValue(id).isFavorite) ?: live.getValue(id)
            })
        }
        val survivors = layout.filterNot(originals::containsKey)
        check(current.messageNodes.map { it.id } == survivors) {
            "The window layout changed after rollback"
        }
        val live = current.messageNodes.associateBy { it.id }
        return current.copy(messageNodes = layout.map { originals[it] ?: live.getValue(it) })
    }
}

internal class ArchiveSnapshotStore(directory: File) :
    EncryptedSnapshotStore<ArchiveRollbackSnapshot>(directory, ArchiveRollbackSnapshot.serializer())
