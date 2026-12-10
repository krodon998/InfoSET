package me.rerere.rikkahub.data.memory

import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.repository.AtomSnapshotStore
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class MemoryAtomEditServiceTest {
    private val koin get() = GlobalContext.get()
    private val repository get() = koin.get<AtomicMemoryRepository>()
    private val service get() = koin.get<MemoryAtomEditService>()
    private val snapshots get() = koin.get<AtomSnapshotStore>()
    private val database get() = koin.get<AppDatabase>()

    @Test
    fun u5_normalEditUsesSharedRoomFactAndWritesSnapshotAndUiAudit() = runBlocking {
        val memoryId = "test:p9-edit:" + UUID.randomUUID()
        try {
            val created =
                repository.create(
                    memoryId = memoryId,
                    statement = "before",
                    topic = "topic",
                    sourceKind = AtomicMemoryRepository.CHAT_SOURCE,
                    sourceRef = "conversation#message",
                    importance = .7,
                    pinned = false,
                )
            val result =
                service.update(
                    memoryId = memoryId,
                    atomId = created.id,
                    expectedUpdatedAt = created.updatedAt,
                    draft =
                        MemoryAtomEditDraft.from(created).copy(
                            statement = "after",
                            topic = "edited",
                            pinned = true,
                        ),
                )
            assertTrue(result is MemoryAtomEditResult.Success)
            val success = result as MemoryAtomEditResult.Success
            val stored = requireNotNull(repository.getAtom(memoryId, created.id))
            assertEquals("after", stored.statement)
            assertEquals("edited", stored.topic)
            assertTrue(stored.pinned)
            assertEquals(created.sourceKind, stored.sourceKind)
            assertEquals(created.sourceRef, stored.sourceRef)

            val observed =
                withTimeout(5_000) {
                    repository.observeAtoms(memoryId).first { atoms ->
                        atoms.any { it.id == created.id && it.statement == "after" }
                    }
                }
            assertEquals("after", observed.single { it.id == created.id }.statement)

            val snapshot = snapshots.read(UUID.fromString(success.operationId))
            assertEquals("before", snapshot.before.atom.statement)
            assertEquals("after", snapshot.after.atom.statement)
            assertEquals(snapshot.before.sources, snapshot.after.sources)

            val audit =
                withTimeout(5_000) {
                    database
                        .daddyHomeDao()
                        .observeRecentAudit(MemoryAtomEditService.USER_ACTOR_ID, 100)
                        .first { rows -> rows.any { it.id == success.operationId } }
                        .first { it.id == success.operationId }
                }
            assertEquals(MemoryAtomEditService.ACTION_UPDATE, audit.action)
            assertEquals(MemoryAtomEditService.EXECUTION_SOURCE, audit.executionSource)
            assertEquals(created.id, audit.targetRef)
        } finally {
            repository.deleteAll(memoryId)
        }
    }

    @Test
    fun u5_staleEditReturnsBothVersionsAndNeverOverwritesExternalChange() = runBlocking {
        val memoryId = "test:p9-conflict:" + UUID.randomUUID()
        try {
            val opened = repository.create(memoryId = memoryId, statement = "opened")
            val external =
                opened.copy(
                    statement = "external version",
                    updatedAt = opened.updatedAt + 10_000L,
                )
            repository.upsert(external)

            val result =
                service.update(
                    memoryId = memoryId,
                    atomId = opened.id,
                    expectedUpdatedAt = opened.updatedAt,
                    draft =
                        MemoryAtomEditDraft.from(opened).copy(
                            statement = "my draft",
                        ),
                )

            assertTrue(result is MemoryAtomEditResult.Conflict)
            val conflict = result as MemoryAtomEditResult.Conflict
            assertEquals("external version", conflict.current.statement)
            assertEquals("my draft", conflict.attempted.statement)
            assertEquals(
                "external version",
                requireNotNull(repository.getAtom(memoryId, opened.id)).statement,
            )
        } finally {
            repository.deleteAll(memoryId)
        }
    }

    @Test
    fun deleteUsesExpectedRevisionAndProducesRealTombstoneEvidence() = runBlocking {
        val memoryId = "test:p9-delete:" + UUID.randomUUID()
        try {
            val atom =
                repository.create(
                    memoryId = memoryId,
                    statement = "delete me",
                    sourceKind = AtomicMemoryRepository.CHAT_SOURCE,
                    sourceRef = "conversation#message",
                )
            val result =
                service.delete(
                    memoryId = memoryId,
                    atomId = atom.id,
                    expectedUpdatedAt = atom.updatedAt,
                )
            assertTrue(result is MemoryAtomEditResult.Success)
            val success = result as MemoryAtomEditResult.Success
            val stored = requireNotNull(repository.getAtom(memoryId, atom.id))
            assertEquals(MemoryAtomState.TOMBSTONED, stored.state)
            assertTrue(stored.sourceKind == null && stored.sourceRef == null)

            val snapshot = snapshots.read(UUID.fromString(success.operationId))
            assertEquals("delete me", snapshot.before.atom.statement)
            assertEquals(MemoryAtomState.TOMBSTONED, snapshot.after.atom.state)
        } finally {
            repository.deleteAll(memoryId)
        }
    }
}
