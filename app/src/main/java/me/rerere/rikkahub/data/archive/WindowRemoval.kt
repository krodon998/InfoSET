package me.rerere.rikkahub.data.archive

import java.io.File
import java.util.UUID
import kotlinx.serialization.Serializable
import me.rerere.rikkahub.data.db.entity.FavoriteEntity
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore

@Serializable
internal data class RemovedWindow(val conversation: Conversation, val favorites: List<FavoriteEntity>)

internal class WindowRemovalStore(directory: File) :
    EncryptedSnapshotStore<RemovedWindow>(directory, RemovedWindow.serializer()) {
    fun member(owner: String, batch: UUID, windowId: String): UUID =
        UUID.nameUUIDFromBytes(("windows/" + owner + "/" + batch + "/" + windowId).toByteArray(Charsets.UTF_8))
}
