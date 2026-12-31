package me.rerere.rikkahub.data.repository

import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import androidx.work.WorkManager
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.memory.MemoryAtomEditService
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class V85ReviewHistoryReceiptTest {
    @Test(timeout = 90_000)
    fun historicalAtomEditsRestoreActualRoomRevisionAndRejectRevokedOriginal() = runBlocking {
        val koin = GlobalContext.get()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val settings = koin.get<SettingsStore>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val service = koin.get<MemoryGalaxyService>()
        val db = koin.get<AppDatabase>()
        val merge = koin.get<AtomMergeService>()
        val editor = koin.get<MemoryAtomEditService>()
        val conversations = koin.get<ConversationRepository>()
        val previous = settings.awaitLoaded()
        val owner = Assistant(name = "V85 history synthetic", enableMemory = true,
            atomizationModelEnabled = true, atomizationEnabled = true)
        val library = owner.memoryId
        val message = UIMessage.user("我喜欢纸质书和清楚的目录")
        val window = Conversation.ofId(Uuid.random(), assistantId = owner.id)
            .copy(title = "V85 synthetic history source").updateCurrentMessages(listOf(message))
        try {
            settings.update { it.copy(assistants = it.assistants + owner) }
            conversations.insertConversation(window)
            val ref = AtomicMemoryRepository.chatSourceRef(window.id.toString(), message.id.toString())
            val id = UUID.randomUUID().toString()
            val initial = MemoryAtom(id, library, "隐偏好纸质书",
                sourceKind = "CHAT", sourceRef = ref, sourceExcerpt = message.toText(),
                tags = listOf("偏好"), createdAt = 1L, updatedAt = 1L)
            atoms.insertRevision(AtomRevision(initial, setOf("CHAT" to ref)))
            val galaxy = galaxies.create(library, "阅读", "v85 history synthetic")
            assertTrue(assignReviewFixture(service, galaxies, library, owner.id.toString(), id, galaxy.id, "history synthetic"))
            val session = GalaxyReviews(context, owner.id, library, galaxy.id)
            for (action in listOf("已更新标签", "已改写", "已移除")) {
                val row = galaxies.observeAll(library).first().single { it.id == galaxy.id }
                val before = atoms.revision(library, id)
                val homes = db.memoryGalaxyDao().getMembershipsForAtom(id)
                val members = setOf(galaxy.id)
                val proof = session.liveSources(listOf(before.atom), mapOf(id to before.sources))
                assertTrue(id in proof)
                val p = ReviewProgress(UUID.randomUUID().toString(), row.id, row.revision, listOf(id), 0, 1,
                    completed = 1, paused = true, fullReview = true, pageEnds = listOf(1), processedCursor = 1,
                    frozenMembers = mapOf(id to members), versions = mapOf(id to before.atom.updatedAt),
                    stamps = mapOf(id to reviewIdentity(before.atom, row.id, members, before.sources).stamp),
                    originalStamps = proof)
                val edited = db.withTransaction {
                    val stamp = reviewAtomEditProof(session, p, before.atom, atoms, library)
                    val receipt = when (action) {
                        "已更新标签" -> merge.reviewAtomEdit(library, before.atom, editor,
                            tags = listOf("偏好", "阅读"), reviewActor = DADDY_ACTOR_ID)
                        "已改写" -> merge.reviewAtomEdit(library, before.atom, editor, rewrite = "隐偏好清楚的目录")
                        else -> merge.reviewAtomEdit(library, before.atom, editor, retire = true)
                    }
                    p.recordReviewAtomEdit(id, action, receipt, stamp)
                        .afterOwnMutation(before.atom, before.sources, atoms, service, library, session,
                            retired = action == "已移除")
                }
                // Reload the exact history the production screen consumes.
                session.save(edited)
                val persisted = requireNotNull(session.read())
                val item = persisted.changes.single()
                assertTrue(item.canUndo && item.isAtomEdit)
                assertEquals("memory_atom_batch", item.undoAction)
                val audit = requireNotNull(db.daddyHomeDao().atomOperationReceipt(library, DADDY_ACTOR_ID, item.receipt))
                assertEquals(item.undoAction, audit.action)
                assertEquals("SUCCEEDED", audit.result)
                val changed = atoms.revision(library, id)
                when (action) {
                    "已更新标签" -> assertEquals(listOf("偏好", "阅读"), changed.atom.tags)
                    "已改写" -> assertEquals("隐偏好清楚的目录", changed.atom.statement)
                    else -> assertEquals(MemoryAtomState.TOMBSTONED, changed.atom.state)
                }
                if (action == "已移除") {
                    val revised = message.copy(parts = listOf(UIMessagePart.Text("我不再喜欢纸质书")))
                    conversations.updateConversation(window.updateCurrentMessages(listOf(revised)))
                    try {
                        db.withTransaction { persisted.undoReviewedAtomEdit(item, session, merge, atoms, service, db, library) }
                        fail("A source change must not be undone into a stale fact")
                    } catch (_: IllegalStateException) {
                        assertEquals(changed, atoms.revision(library, id))
                    }
                    conversations.updateConversation(window)
                }
                val undone = db.withTransaction {
                    persisted.undoReviewedAtomEdit(item, session, merge, atoms, service, db, library)
                }
                session.save(undone)
                val restored = atoms.revision(library, id)
                assertEquals(before, restored.copy(atom = restored.atom.copy(updatedAt = before.atom.updatedAt)))
                assertEquals(homes, db.memoryGalaxyDao().getMembershipsForAtom(id))
                assertEquals(0, undone.rewritten + undone.retired + undone.tagged)
                assertFalse(requireNotNull(session.read()).changes.single().canUndo)
                assertEquals(proof[id], undone.originalStamps[id])
            }
        } finally {
            try {
                conversations.getConversationById(window.id)?.let { conversations.deleteConversation(it) }
                atoms.deleteAll(library)
                galaxies.deleteAll(library)
            } finally { settings.update { previous } }
        }
    }
    @Test(timeout = 90_000)
    fun oldRewriteUndoConsumesOnlyOldReceiptAndInvalidatesOverlappingNewReport() = runBlocking {
        val koin = GlobalContext.get()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val settings = koin.get<SettingsStore>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val service = koin.get<MemoryGalaxyService>()
        val db = koin.get<AppDatabase>()
        val merge = koin.get<AtomMergeService>()
        val editor = koin.get<MemoryAtomEditService>()
        val conversations = koin.get<ConversationRepository>()
        val previous = settings.awaitLoaded()
        val owner = Assistant(name = "V85 past history synthetic", enableMemory = true,
            atomizationModelEnabled = true, atomizationEnabled = true)
        val library = owner.memoryId
        val messages = listOf(UIMessage.user("我喜欢纸质书和清楚的目录"), UIMessage.user("我喜欢蓝色封面和圆角"))
        val window = Conversation.ofId(Uuid.random(), assistantId = owner.id).updateCurrentMessages(messages)
        try {
            settings.update { it.copy(assistants = it.assistants + owner) }
            conversations.insertConversation(window)
            val ids = List(2) { UUID.randomUUID().toString() }
            val oldTexts = listOf("隐偏好纸质书", "隐偏好蓝色封面")
            val newTexts = listOf("隐偏好清楚的目录", "隐偏好圆角")
            val home = galaxies.create(library, "阅读与封面", "synthetic")
            for ((i, id) in ids.withIndex()) {
                val ref = AtomicMemoryRepository.chatSourceRef(window.id.toString(), messages[i].id.toString())
                val row = MemoryAtom(id, library, oldTexts[i], sourceKind = "CHAT", sourceRef = ref,
                    sourceExcerpt = messages[i].toText(), createdAt = 1, updatedAt = 1)
                atoms.insertRevision(AtomRevision(row, setOf("CHAT" to ref)))
                service.assign(library, me.rerere.rikkahub.data.memory.universe.UniverseActor.User, listOf(id), home.id, reason = "synthetic human assignment")
                assertTrue(db.memoryGalaxyDao().getMembershipsForAtom(id).single().locked)
            }
            val row = galaxies.observeAll(library).first().single { it.id == home.id }
            val session = GalaxyReviews(context, owner.id, library, row.id)
            val originals = ids.associateWith { atoms.revision(library, it) }
            suspend fun report(selected: List<String>): ReviewProgress {
                val revisions = selected.associateWith { atoms.revision(library, it) }
                val proof = session.liveSources(revisions.values.map { it.atom }, revisions.mapValues { it.value.sources })
                assertEquals(selected.toSet(), proof.keys)
                return ReviewProgress(UUID.randomUUID().toString(), row.id, row.revision, selected, 0, selected.size,
                    completed = 1, fullReview = true, pageEnds = listOf(selected.size), processedCursor = selected.size,
                    verified = selected.toSet(), frozenMembers = selected.associateWith { setOf(row.id) },
                    versions = revisions.mapValues { it.value.atom.updatedAt },
                    stamps = revisions.mapValues { (_, rev) -> reviewIdentity(rev.atom, row.id, setOf(row.id), rev.sources).stamp },
                    originalStamps = proof, ledgerIds = selected, ledgerCursor = selected.size,
                    ledgerVerifiedCount = selected.size, decisionSteps = 1, retainedReasons = selected.associateWith { "no_change" })
            }
            var older = report(ids)
            for ((i, id) in ids.withIndex()) {
                val before = atoms.revision(library, id)
                older = db.withTransaction {
                    val proof = reviewAtomEditProof(session, older, before.atom, atoms, library)
                    val receipt = merge.reviewAtomEdit(library, before.atom, editor, rewrite = newTexts[i])
                    older.recordReviewAtomEdit(id, "已改写", receipt, proof)
                        .afterOwnMutation(before.atom, before.sources, atoms, service, library, session)
                }
            }
            older = older.copy(ledgerCursor = older.ledgerIds.size, ledgerVerifiedCount = older.ledgerIds.size)
            assertTrue(older.done)
            session.save(older)
            // The second report genuinely reviewed only A; old B is unrelated.
            val second = report(listOf(ids[0]))
            session.storePast(older)
            session.save(second)
            assertTrue(second.isCompletedScopedDecisionInput())
            val oldB = requireNotNull(session.readRun(older.run)).changes.single { it.atomId == ids[1] }
            GalaxyReviews.lock.withLock {
                session.undoPastRun(requireNotNull(session.readRun(older.run)), oldB, merge, atoms, service, db)
            }
            assertEquals(second, session.read())
            assertEquals(oldTexts[1], atoms.revision(library, ids[1]).atom.statement)
            assertFalse(requireNotNull(session.readRun(older.run)).changes.single { it.atomId == ids[1] }.canUndo)

            // A running overlapping report may not be rewritten underneath its worker.
            val running = second.copy(completed = 0, processedCursor = 0, pendingDecision = true)
            session.save(running)
            val oldA = requireNotNull(session.readRun(older.run)).changes.single { it.atomId == ids[0] }
            try {
                GalaxyReviews.lock.withLock {
                    session.undoPastRun(requireNotNull(session.readRun(older.run)), oldA, merge, atoms, service, db)
                }
                fail("Running report must be paused before historical undo")
            } catch (_: IllegalStateException) {
                assertEquals(newTexts[0], atoms.revision(library, ids[0]).atom.statement)
                assertTrue(requireNotNull(session.readRun(older.run)).changes.single { it.atomId == ids[0] }.canUndo)
            }
            session.save(second)
            GalaxyReviews.lock.withLock {
                session.undoPastRun(requireNotNull(session.readRun(older.run)), oldA, merge, atoms, service, db)
            }
            val after = requireNotNull(session.read())
            val restored = atoms.revision(library, ids[0])
            val original = originals.getValue(ids[0])
            assertEquals(original, restored.copy(atom = restored.atom.copy(updatedAt = original.atom.updatedAt)))
            assertEquals(setOf(ids[0]), after.historyInvalidatedIds)
            assertTrue(after.done)
            assertFalse(after.isCompletedScopedDecisionInput())
            assertEquals("账本待核", after.stageLabels[1])
            assertEquals("整理待核", after.stageLabels[2])
            assertTrue(after.stageLabels.none { it.contains("更新决策") })
            assertTrue(after.verified.isEmpty())
            val historical = requireNotNull(session.readRun(older.run))
            assertTrue(historical.changes.none { it.canUndo })
            assertEquals(0, historical.rewritten)
            assertNull(db.daddyHomeDao().findActiveGrant(DADDY_ACTOR_ID, DaddyCapability.MEMORY_WRITE.name,
                "GALAXY_REVIEW", after.run, System.currentTimeMillis()))
            assertTrue(WorkManager.getInstance(context).getWorkInfosByTagFlow(session.name).first().all { it.state.isFinished })
        } finally {
            try {
                conversations.getConversationById(window.id)?.let { conversations.deleteConversation(it) }
                atoms.deleteAll(library)
                galaxies.deleteAll(library)
            } finally { settings.update { previous } }
        }
    }

}
