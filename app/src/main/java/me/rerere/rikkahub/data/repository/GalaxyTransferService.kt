package me.rerere.rikkahub.data.repository

import kotlinx.serialization.Serializable
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.UniverseActor
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore
import java.io.File
import java.util.UUID

@Serializable
internal data class LegacyGalaxyTransferState(
    val galaxy: MemoryGalaxyEntity,
    val members: List<MemoryGalaxyMembershipEntity>,
)

@Serializable
internal data class LegacyGalaxyTransferChange(
    val library: String,
    val actor: String,
    val source: String,
    val target: String,
    val before: List<LegacyGalaxyTransferState>,
    val after: List<LegacyGalaxyTransferState>,
    val affected: List<String> = emptyList(),
)

/**
 * P2 retired this service as a writer. It remains only to read and undo pre-P2 encrypted
 * galaxy-transfer receipts from noBackupFilesDir/galaxy-transfers.
 */
internal class GalaxyTransferService(
    private val db: AppDatabase,
    private val service: MemoryGalaxyService,
    directory: File,
) {
    private val snapshots = EncryptedSnapshotStore(directory, LegacyGalaxyTransferChange.serializer())

    suspend fun undo(library: String, actor: String, receipt: String) {
        val id = UUID.fromString(receipt).toString()
        if (db.daddyHomeDao().hasGalaxyReceipt("undo/$id", actor, library, "galaxy_transfer_undo")) return
        val change = snapshots.read(UUID.fromString(id))
        check(change.library == library && change.actor == actor)
        check(db.daddyHomeDao().hasGalaxyReceipt(id, actor, library, "galaxy_transfer"))
        val universeActor =
            if (actor == INFOSET_USER_ACTOR_ID) {
                UniverseActor.User
            } else {
                UniverseActor.Aire(actor)
            }
        service.undoLegacyTransfer(
            library = library,
            actor = universeActor,
            receipt = id,
            beforeGalaxies = change.before.map { it.galaxy },
            beforeMemberships = change.before.flatMap { it.members },
            afterGalaxies = change.after.map { it.galaxy },
            afterMemberships = change.after.flatMap { it.members },
        )
    }
}
