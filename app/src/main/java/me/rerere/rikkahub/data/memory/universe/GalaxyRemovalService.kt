package me.rerere.rikkahub.data.memory.universe

import androidx.room.withTransaction
import java.util.UUID
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.getAssistantById
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.ActorAuditEventEntity
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.utils.JsonInstant

@Serializable
internal data class GalaxyRemovalReceipt(
    val id: String,
    val galaxyId: String,
    val galaxyName: String,
    val changeId: String,
    val deletedCount: Int,
    val protectedCount: Int,
    val dissolvedCount: Int,
    val deletedAt: Long,
    val deleteExclusiveAtoms: Boolean,
    internal val atomUndoIds: List<String> = emptyList(),
)

/** User-only local operation. All organization and atom mutations share one Room transaction. */
internal class GalaxyRemovalService(
    private val db: AppDatabase,
    private val galaxies: MemoryGalaxyService,
    private val atoms: AtomicMemoryRepository,
    private val merges: AtomMergeService,
    private val chats: ConversationRepository,
    private val settings: SettingsStore,
) {
    private val audit get() = db.daddyHomeDao()

    fun removed(library: String): Flow<List<GalaxyRemovalReceipt>> =
        audit.removedGalaxyReceipts(library).map { rows ->
            rows.mapNotNull { row -> row.detail?.let { runCatching {
                JsonInstant.decodeFromString(GalaxyRemovalReceipt.serializer(), it)
            }.getOrNull() } }
        }

    /** UI must show effect and final confirmation. The pre-confirmation revision
     * prevents an intervening membership change from silently deleting new facts. */
    suspend fun remove(
        library: String, galaxyId: String, expectedRevision: Int, deleteExclusiveAtoms: Boolean,
    ): GalaxyRemovalReceipt = db.withTransaction {
        val row = requireNotNull(db.memoryGalaxyDao().getGalaxy(galaxyId))
        check(row.memoryId == library && row.revision == expectedRevision && row.status in setOf("ACTIVE", "REVIEW"))
        val dao = db.memoryGalaxyDao()
        val members = dao.getMembershipsForGalaxy(galaxyId).map { it.atomId }.distinct()
        val live = members.mapNotNull { atoms.getAtom(library, it) }.filter { it.state != MemoryAtomState.TOMBSTONED }
        val exclusive = live.filter { atom ->
            val revision = atoms.revision(library, atom.id)
            // Any other membership is protected, even if that galaxy is archived.
            dao.getMembershipsForAtom(atom.id).all { it.galaxyId == galaxyId } &&
                atom.sourceKind != AtomicMemoryRepository.MARKDOWN_SOURCE && revision.scope == "library" &&
                revision.sources.all { (kind, _) -> kind == AtomicMemoryRepository.CHAT_SOURCE }
        }
        val toDelete = if (deleteExclusiveAtoms) exclusive else emptyList()
        val sharedOrProtected = live.size - exclusive.size
        val change = galaxies.archiveAndDetach(library, galaxyId, expectedRevision,
            if (deleteExclusiveAtoms) "删除星系并将独占原子收入最近删除" else "解散星系")
        val undo = toDelete.map { it.id }.chunked(500).map { ids ->
            merges.editSelection(library, ids) { id -> check(atoms.delete(id)) }
        }
        val receipt = GalaxyRemovalReceipt(UUID.randomUUID().toString(), row.id, row.name,
            change.changeId, toDelete.size, sharedOrProtected, exclusive.size - toDelete.size,
            System.currentTimeMillis(), deleteExclusiveAtoms, undo)
        audit.upsertAuditEvent(ActorAuditEventEntity(
            id = receipt.id, actorId = "user:self", action = "galaxy_remove",
            capability = DaddyCapability.MEMORY_WRITE.name, executionSource = "GALAXY_REMOVAL",
            sourceRef = library, targetRef = row.id, result = "SUCCEEDED",
            detail = JsonInstant.encodeToString(GalaxyRemovalReceipt.serializer(), receipt),
            occurredAt = receipt.deletedAt,
        ))
        receipt
    }

    private suspend fun read(library: String, id: String): Pair<ActorAuditEventEntity, GalaxyRemovalReceipt> {
        val row = requireNotNull(audit.removedGalaxyReceipt(library, id))
        val receipt = JsonInstant.decodeFromString(GalaxyRemovalReceipt.serializer(), requireNotNull(row.detail))
        check(receipt.id == id && row.targetRef == receipt.galaxyId)
        return row to receipt
    }

    suspend fun restore(library: String, receiptId: String) = db.withTransaction {
        val (event, receipt) = read(library, receiptId)
        for (operation in receipt.atomUndoIds.asReversed()) {
            merges.undo(library, operation, "memory_atom_batch") { kind, ref ->
                check(kind == AtomicMemoryRepository.CHAT_SOURCE)
                val chat = requireNotNull(chats.getConversationById(Uuid.parse(ref.substringBefore('#')))) { "原文已删除" }
                val owner = requireNotNull(settings.awaitLoaded().getAssistantById(chat.assistantId))
                check(owner.enableMemory && owner.memoryId == library && AtomQueue.sourceText(chat, ref) != null) {
                    "原文已撤回或不再属于此记忆库"
                }
            }
        }
        galaxies.undo(library, UniverseActor.User, receipt.changeId)
        audit.upsertAuditEvent(event.copy(result = "UNDONE"))
        Unit
    }

    /** The permanent tombstones preserve stable IDs; original chat stays untouched.
     * Mark receipts unusable before removing their encrypted recovery snapshots. */
    suspend fun finalize(library: String, receiptId: String) {
        val undoIds = db.withTransaction {
            val (event, receipt) = read(library, receiptId)
            require(receipt.deleteExclusiveAtoms) { "解散记录可恢复，不需要再次删除" }
            for (id in receipt.atomUndoIds) merges.finalizeRecycleBatch(library, id)
            audit.upsertAuditEvent(event.copy(result = "FINALIZED"))
            receipt.atomUndoIds
        }
        undoIds.forEach(merges::discardRecycleSnapshot)
    }
}
