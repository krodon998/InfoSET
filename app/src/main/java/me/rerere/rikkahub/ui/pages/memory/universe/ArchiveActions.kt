package me.rerere.rikkahub.ui.pages.memory.universe

import me.rerere.rikkahub.data.memory.universe.ChangeReceipt
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.UniverseActor
import me.rerere.rikkahub.data.repository.AtomMergeService
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository

internal data class ArchiveAtomBatchReceipt(
    val operationId: String,
    val affectedAtomCount: Int,
)

internal class ArchiveActions(
    private val galaxies: MemoryGalaxyService,
    private val atomMerges: AtomMergeService,
    private val atoms: AtomicMemoryRepository,
) {
    suspend fun assign(
        memoryId: String,
        atomIds: Collection<String>,
        galaxyId: String,
    ): ChangeReceipt =
        galaxies.assign(
            library = memoryId,
            actor = UniverseActor.User,
            atomIds = stableSelection(atomIds),
            galaxyId = galaxyId,
            reason = "archive_batch_assign",
        )

    suspend fun unassign(
        memoryId: String,
        atomIds: Collection<String>,
        galaxyId: String,
    ): ChangeReceipt =
        galaxies.unassign(
            library = memoryId,
            actor = UniverseActor.User,
            atomIds = stableSelection(atomIds),
            galaxyId = galaxyId,
            reason = "archive_batch_unassign",
        )

    suspend fun setPrimary(
        memoryId: String,
        atomIds: Collection<String>,
        galaxyId: String,
    ): ChangeReceipt =
        galaxies.assign(
            library = memoryId,
            actor = UniverseActor.User,
            atomIds = stableSelection(atomIds),
            galaxyId = galaxyId,
            anchor = true,
            reason = "archive_batch_primary",
        )

    suspend fun createGalaxy(
        memoryId: String,
        atomIds: Collection<String>,
        name: String,
        description: String?,
        reason: String?,
    ): ChangeReceipt {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty()) { "Galaxy 名称不能为空" }
        return galaxies.create(
            library = memoryId,
            actor = UniverseActor.User,
            name = cleanName,
            description = description?.trim()?.takeIf(String::isNotEmpty),
            atomIds = stableSelection(atomIds),
            reason = reason?.trim()?.takeIf(String::isNotEmpty) ?: "archive_selection_create",
        )
    }

    suspend fun pin(
        memoryId: String,
        atomIds: Collection<String>,
    ): ArchiveAtomBatchReceipt {
        val ids = editableSelection(memoryId, atomIds)
        val operation =
            atomMerges.editSelection(memoryId, ids) { atomId ->
                val current =
                    requireNotNull(atoms.getAtom(memoryId, atomId)) {
                        "记忆已不存在：$atomId"
                    }
                atoms.upsert(
                    current.copy(
                        pinned = true,
                        updatedAt =
                            maxOf(
                                System.currentTimeMillis(),
                                current.updatedAt + 1L,
                            ),
                    )
                )
            }
        return ArchiveAtomBatchReceipt(operation, ids.size)
    }

    suspend fun delete(
        memoryId: String,
        atomIds: Collection<String>,
    ): ArchiveAtomBatchReceipt {
        val ids = editableSelection(memoryId, atomIds)
        val operation =
            atomMerges.editSelection(memoryId, ids) { atomId ->
                check(atoms.delete(atomId)) { "记忆已不存在：$atomId" }
            }
        return ArchiveAtomBatchReceipt(operation, ids.size)
    }

    suspend fun restoreGalaxy(
        memoryId: String,
        galaxyId: String,
        expectedRevision: Int,
    ): ChangeReceipt =
        galaxies.restore(
            library = memoryId,
            actor = UniverseActor.User,
            galaxyId = galaxyId,
            expectedRevision = expectedRevision,
            reason = "archive_restore",
        )

    suspend fun undoAtomBatch(
        memoryId: String,
        operationId: String,
    ): String =
        atomMerges.undo(
            memoryId = memoryId,
            reference = operationId,
            expectedAction = "memory_atom_batch",
        )

    suspend fun undoGalaxyChange(
        memoryId: String,
        changeId: String,
    ): ChangeReceipt =
        galaxies.undo(
            library = memoryId,
            actor = UniverseActor.User,
            changeId = changeId,
        )

    private fun stableSelection(atomIds: Collection<String>): List<String> =
        atomIds
            .asSequence()
            .filter(String::isNotBlank)
            .distinct()
            .toList()
            .also { require(it.isNotEmpty()) { "至少选择一颗记忆星" } }

    private suspend fun editableSelection(
        memoryId: String,
        atomIds: Collection<String>,
    ): List<String> {
        val ids = stableSelection(atomIds)
        ids.forEach { atomId ->
            val atom =
                requireNotNull(atoms.getAtom(memoryId, atomId)) {
                    "记忆已不存在：$atomId"
                }
            require(!atom.sourceKind.equals("MARKDOWN", ignoreCase = true)) {
                "所选记忆包含 Markdown 投影；请在来源文档中编辑"
            }
        }
        return ids
    }
}
