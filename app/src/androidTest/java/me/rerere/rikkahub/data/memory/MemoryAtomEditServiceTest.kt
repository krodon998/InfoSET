package me.rerere.rikkahub.data.memory
import me.rerere.ai.ui.UIMessage

import androidx.test.ext.junit.runners.AndroidJUnit4
import me.rerere.ai.ui.withLifecycleState
import me.rerere.ai.ui.MessageLifecycleState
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
import org.koin.core.context.GlobalContext
import java.util.UUID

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
    @Test
    fun recoverableDeleteChecksOwnerMembershipAndOriginalSourceVersion() = runBlocking {
        val store = koin.get<me.rerere.rikkahub.data.datastore.SettingsStore>()
        val assistant = me.rerere.rikkahub.data.model.Assistant(name = "Recycle test", enableMemory = true)
        val owner = assistant.id.toString()
        val chats = koin.get<me.rerere.rikkahub.data.repository.ConversationRepository>()
        val galaxies = koin.get<me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService>()
        val message = me.rerere.ai.ui.UIMessage.user("I visited a museum and admired the maps.")
        val chat = me.rerere.rikkahub.data.model.Conversation.ofId(kotlin.uuid.Uuid.random(), assistantId = assistant.id)
            .updateCurrentMessages(listOf(message))
        store.update { it.copy(assistants = it.assistants + assistant) }
        try {
            chats.insertConversation(chat)
            val atom = repository.create(owner, "I visited the museum", sourceKind = AtomicMemoryRepository.CHAT_SOURCE,
                sourceRef = "${chat.id}#${message.id}")
            val galaxy = requireNotNull(galaxies.create(owner,
                me.rerere.rikkahub.data.memory.universe.UniverseActor.User, "Museum").galaxyId)
            galaxies.assign(owner, me.rerere.rikkahub.data.memory.universe.UniverseActor.User, listOf(atom.id), galaxy)
            val saved = service.delete(owner, atom.id, atom.updatedAt, owner) as MemoryAtomEditResult.Success
            assertEquals(MemoryAtomState.TOMBSTONED, repository.getAtom(owner, atom.id)?.state)
            assertTrue(runCatching { service.restoreRemoved(owner, kotlin.uuid.Uuid.random().toString(), saved.operationId) }.isFailure)
            assertEquals(atom.statement, service.previewRemoved(owner, owner, saved.operationId))
            service.restoreRemoved(owner, owner, saved.operationId)
            val restored = requireNotNull(repository.getAtom(owner, atom.id))
            assertEquals(atom.statement, restored.statement)
            assertEquals(listOf(galaxy), database.memoryGalaxyDao().getMembershipsForAtom(atom.id).map { it.galaxyId })
            assertTrue(runCatching { service.restoreRemoved(owner, owner, saved.operationId) }.isFailure)
            val second = service.delete(owner, atom.id, restored.updatedAt, owner) as MemoryAtomEditResult.Success
            val hidden = message.withLifecycleState(MessageLifecycleState.HIDDEN)
            chats.updateConversation(chat.updateCurrentMessages(listOf(hidden)))
            assertTrue(runCatching { service.restoreRemoved(owner, owner, second.operationId) }.isFailure)
            assertEquals(MemoryAtomState.TOMBSTONED, repository.getAtom(owner, atom.id)?.state)
            service.finalizeRemoved(owner, owner, second.operationId)
            assertTrue(runCatching { service.restoreRemoved(owner, owner, second.operationId) }.isFailure)
        } finally {
            chats.getConversationById(chat.id)?.let { chats.deleteConversation(it) }
            koin.get<me.rerere.rikkahub.data.repository.MemoryGalaxyRepository>().deleteAll(owner)
            repository.deleteAll(owner)
            store.update { it.copy(assistants = it.assistants.filterNot { item -> item.id == assistant.id }) }
        }
    }

    @Test
    fun separateOriginalSourcesUseExactVisibleVersionsAndOwner() = runBlocking {
        val store = koin.get<me.rerere.rikkahub.data.datastore.SettingsStore>()
        val actor = me.rerere.rikkahub.data.model.Assistant(name = "Source owner", enableMemory = true)
        val other = me.rerere.rikkahub.data.model.Assistant(name = "Other owner", enableMemory = true)
        val chats = koin.get<me.rerere.rikkahub.data.repository.ConversationRepository>()
        val files = koin.get<me.rerere.rikkahub.data.repository.MemoryRepository>()
        val a = UIMessage.user("I visited the garden.")
        val b = UIMessage.user("The garden was sunny.")
        val c = UIMessage.user("This belongs to a different Agent.")
        val chat = me.rerere.rikkahub.data.model.Conversation.ofId(kotlin.uuid.Uuid.random(), assistantId = actor.id).updateCurrentMessages(listOf(a, b))
        val foreign = me.rerere.rikkahub.data.model.Conversation.ofId(kotlin.uuid.Uuid.random(), assistantId = other.id).updateCurrentMessages(listOf(c))
        val library = actor.id.toString()
        store.update { it.copy(assistants = it.assistants + actor + other) }
        try {
            chats.insertConversation(chat)
            chats.insertConversation(foreign)
            val atom = repository.create(library, "Garden visit", sourceKind = AtomicMemoryRepository.CHAT_SOURCE, sourceRef = "${chat.id}#${a.id}")
            repository.upsert(atom.copy(sourceRef = "${chat.id}#${b.id}"))
            repository.upsert(atom.copy(sourceRef = "${foreign.id}#${c.id}"))
            suspend fun read() = me.rerere.rikkahub.ui.pages.memory.universe.readAtomSourcePreviews(library, atom.id, actor.id, store, repository, chats, files)
            assertEquals(setOf(a.id.toString(), b.id.toString()), read().mapNotNull { it.messageId }.toSet())
            assertEquals(setOf("I visited the garden.", "The garden was sunny."), read().map { it.preview }.toSet())
            chats.updateConversation(chat.updateCurrentMessages(listOf(a.withLifecycleState(MessageLifecycleState.HIDDEN), b)))
            assertEquals(listOf(b.id.toString()), read().mapNotNull { it.messageId })
        } finally {
            chats.getConversationById(chat.id)?.let { chats.deleteConversation(it) }
            chats.getConversationById(foreign.id)?.let { chats.deleteConversation(it) }
            repository.deleteAll(library)
            store.update { it.copy(assistants = it.assistants.filterNot { item -> item.id == actor.id || item.id == other.id }) }
        }
        Unit
    }

    @Test
    fun manualCreationRetainsEnteredDateSourceAndMembershipThroughRecycle() = runBlocking {
        val store = koin.get<me.rerere.rikkahub.data.datastore.SettingsStore>()
        val actor = me.rerere.rikkahub.data.model.Assistant(name = "Manual memory", enableMemory = true)
        val owner = actor.id.toString()
        val galaxies = koin.get<me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService>()
        store.update { it.copy(assistants = it.assistants + actor) }
        try {
            val gid = requireNotNull(galaxies.create(owner, me.rerere.rikkahub.data.memory.universe.UniverseActor.User,
                "Handwritten").galaxyId)
            val rev = requireNotNull(database.memoryGalaxyDao().getGalaxy(gid)).revision
            // The existing privacy policy rejects private source evidence even if the
            // statement itself is harmless. Test rejection separately from the
            // successful manual creation and recycle lifecycle.
            val idsBefore = repository.getAtoms(owner).map { it.id }.toSet()
            val membersBefore = database.memoryGalaxyDao().getMembershipsForGalaxy(gid)
            val deniedNote = runCatching {
                service.createManual(owner, owner, "I remember a walk", 1_600_000_000_000L,
                    "A note I wrote privately", gid, rev, galaxies)
            }.exceptionOrNull()
            assertTrue(deniedNote is IllegalArgumentException)
            assertEquals("此内容不适合写入可召回的记忆", deniedNote?.message)
            val deniedStatement = runCatching {
                service.createManual(owner, owner, "A private journal entry", null,
                    "Travel notebook", gid, rev, galaxies)
            }.exceptionOrNull()
            assertTrue(deniedStatement is IllegalArgumentException)
            assertEquals("此内容不适合写入可召回的记忆", deniedStatement?.message)
            assertEquals(idsBefore, repository.getAtoms(owner).map { it.id }.toSet())
            assertEquals(membersBefore, database.memoryGalaxyDao().getMembershipsForGalaxy(gid))
            assertEquals(rev, requireNotNull(database.memoryGalaxyDao().getGalaxy(gid)).revision)
            val atom = service.createManual(owner, owner, "I remember a walk", 1_600_000_000_000L,
                "A note from my travel notebook", gid, rev, galaxies)
            assertEquals(1_600_000_000_000L, atom.occurredAt)
            assertEquals("MANUAL", atom.sourceKind)
            assertEquals(atom.id, atom.sourceRef)
            assertEquals("A note from my travel notebook", atom.sourceExcerpt)
            assertEquals(listOf(gid), database.memoryGalaxyDao().getMembershipsForAtom(atom.id).map { it.galaxyId })
            assertTrue(runCatching { service.createManual(owner, kotlin.uuid.Uuid.random().toString(), "Wrong owner",
                null, null, null, null, galaxies) }.isFailure)
            val deleted = service.delete(owner, atom.id, atom.updatedAt, owner) as MemoryAtomEditResult.Success
            service.restoreRemoved(owner, owner, deleted.operationId)
            val restored = requireNotNull(repository.getAtom(owner, atom.id))
            assertEquals(atom.sourceExcerpt, restored.sourceExcerpt)
            assertEquals(atom.occurredAt, restored.occurredAt)
            assertEquals(listOf(gid), database.memoryGalaxyDao().getMembershipsForAtom(atom.id).map { it.galaxyId })
        } finally {
            koin.get<me.rerere.rikkahub.data.repository.MemoryGalaxyRepository>().deleteAll(owner)
            repository.deleteAll(owner)
            store.update { it.copy(assistants = it.assistants.filterNot { entry -> entry.id == actor.id }) }
        }
        Unit
    }

    @Test
    fun galaxyDeletionRestoresExclusiveManualSourceAndProtectsSharedMembership() = runBlocking {
        val store = koin.get<me.rerere.rikkahub.data.datastore.SettingsStore>()
        val actor = me.rerere.rikkahub.data.model.Assistant(name = "Galaxy recycle", enableMemory = true)
        val owner = actor.id.toString()
        val galaxies = koin.get<me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService>()
        val removal = koin.get<me.rerere.rikkahub.data.memory.universe.GalaxyRemovalService>()
        val merge = koin.get<me.rerere.rikkahub.data.repository.AtomMergeService>()
        store.update { it.copy(assistants = it.assistants + actor) }
        try {
            val user = me.rerere.rikkahub.data.memory.universe.UniverseActor.User
            val gid = requireNotNull(galaxies.create(owner, user, "First").galaxyId)
            val second = requireNotNull(galaxies.create(owner, user, "Second").galaxyId)
            suspend fun revision() = requireNotNull(database.memoryGalaxyDao().getGalaxy(gid)).revision
            val exclusive = service.createManual(owner, owner, "Walk in the garden", 1600000000000L, "My notebook",
                gid, revision(), galaxies)
            val shared = service.createManual(owner, owner, "Blue sky", null, null, gid, revision(), galaxies)
            galaxies.assign(owner, user, listOf(shared.id), second)
            val receipt = removal.remove(owner, gid, revision(), true, owner)
            assertEquals(1, receipt.deletedCount)
            assertEquals(1, receipt.protectedCount)
            assertEquals(setOf(exclusive.id), receipt.manualSourceIds)
            assertTrue(receipt.manualSourceProofs.isEmpty())
            assertEquals(MemoryAtomState.TOMBSTONED, repository.getAtom(owner, exclusive.id)?.state)
            assertEquals(MemoryAtomState.ACTIVE, repository.getAtom(owner, shared.id)?.state)
            assertTrue(runCatching { removal.restore(owner, receipt.id, "unknown") }.isFailure)
            assertTrue(runCatching { merge.undo(owner, receipt.atomUndoIds.single(), "memory_atom_batch") }.isFailure)
            removal.restore(owner, receipt.id, owner)
            val restored = requireNotNull(repository.getAtom(owner, exclusive.id))
            assertEquals(exclusive.sourceExcerpt, restored.sourceExcerpt)
            assertEquals(exclusive.occurredAt, restored.occurredAt)
            assertEquals(listOf(gid), database.memoryGalaxyDao().getMembershipsForAtom(exclusive.id).map { it.galaxyId })
            assertEquals(setOf(gid, second), database.memoryGalaxyDao().getMembershipsForAtom(shared.id).map { it.galaxyId }.toSet())
        } finally {
            koin.get<me.rerere.rikkahub.data.repository.MemoryGalaxyRepository>().deleteAll(owner)
            repository.deleteAll(owner)
            store.update { it.copy(assistants = it.assistants.filterNot { entry -> entry.id == actor.id }) }
        }
        Unit
    }

}
