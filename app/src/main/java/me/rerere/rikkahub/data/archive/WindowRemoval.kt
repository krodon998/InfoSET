package me.rerere.rikkahub.data.archive

import java.io.File
import java.util.UUID
import kotlinx.serialization.Serializable
import me.rerere.rikkahub.data.db.entity.FavoriteEntity
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore

@Serializable
internal data class RemovedWindow(val conversation: Conversation, val favorites: List<FavoriteEntity>)

@Serializable
private data class RemovalIndex(val key: String, val owner: String, val window: String, val digest: String, val urls: List<String>)

internal class WindowRemovalStore(directory: File) :
    EncryptedSnapshotStore<RemovedWindow>(directory, RemovedWindow.serializer(), compress = true) {
    private val index = EncryptedSnapshotStore(File(directory, "attachments"), RemovalIndex.serializer())

    fun writeVerified(id: UUID, snapshot: RemovedWindow) {
        write(id, snapshot)
        check(read(id) == snapshot)
        val window = snapshot.conversation
        val record = RemovalIndex(id.toString(), window.assistantId.toString(), window.id.toString(),
            fingerprint(id), window.files.map { it.toString() }.distinct())
        index.write(id, record)
        check(index.read(id) == record)
    }

    fun attachments(id: UUID, owner: String, window: String): List<String> {
        // The encrypted index is only an accelerator. Older snapshots still use full verification.
        val entry = runCatching { index.read(id) }.getOrNull()
        if (entry != null && entry.key == id.toString() && entry.owner == owner &&
            entry.window == window && entry.digest == fingerprint(id)) return entry.urls
        val saved = read(id).conversation
        require(saved.assistantId.toString() == owner && saved.id.toString() == window)
        return saved.files.map { it.toString() }
    }

    fun discardWindow(id: UUID) {
        index.discard(id)
        discard(id)
    }

    fun member(owner: String, batch: UUID, windowId: String): UUID =
        UUID.nameUUIDFromBytes(("windows/" + owner + "/" + batch + "/" + windowId).toByteArray(Charsets.UTF_8))
}
