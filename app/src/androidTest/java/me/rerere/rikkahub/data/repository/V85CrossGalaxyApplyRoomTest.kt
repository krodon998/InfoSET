package me.rerere.rikkahub.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import kotlinx.coroutines.runBlocking
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.AppDatabase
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
class V85CrossGalaxyApplyRoomTest {
    @Test(timeout = 90_000)
    fun onlySelectedScopedDuplicatesAreMergedAndHistoryIsSourceVerified() = runJourney(false)
    @Test(timeout = 90_000)
    fun complementaryOriginalsInTwoGalaxiesKeepBothFactsAndUndo() = runJourney(true)
    @Test(timeout = 90_000)
    fun keepingComplementaryOriginalsNeverMergesOrAsksAgain() = runJourney(true, true)

    @Test(timeout = 90_000)
    fun nonliteralRelatedClaimsCanBeInspectedAndKeptButNeverBecomeAWriteGrant() = runJourney(false, true, true)

    private fun runJourney(complementary: Boolean, keep: Boolean = false, hints: Boolean = false) = runBlocking {
        val koin = GlobalContext.get()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val settings = koin.get<SettingsStore>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val archive = koin.get<ConversationRepository>()
        val db = koin.get<AppDatabase>()
        val service = koin.get<MemoryGalaxyService>()
        val apply = koin.get<CrossGalaxyDecisionApplyService>()
        val prior = settings.awaitLoaded()
        val owner = Assistant(name = "V85 cross galaxy synthetic", useGlobalMemory = false, enableMemory = true,
            atomizationModelEnabled = true, atomizationEnabled = true)
        val library = owner.memoryId
        val messages = if (hints) listOf(UIMessage.user("以后工作坊制卡都选粗纹纸。"), UIMessage.user("下次去工作坊做明信片，我还是想用粗纹纸。"))
            else if (complementary) listOf(UIMessage.user("我读纸书时会在页边写批注"), UIMessage.user("我读电子书时会导出批注"))
            else listOf(UIMessage.user("我喜欢阅读纸质书"))
        val message = messages.first()
        val window = Conversation.ofId(Uuid.random(), assistantId = owner.id).updateCurrentMessages(messages)
        try {
            settings.update { it.copy(assistants = it.assistants + owner) }
            archive.insertConversation(window)
            val parents = if (complementary) {
                // Native extraction-format response → parsed candidate → real batch writer.
                // No test MemoryAtom ever supplies the persisted topic.
                val evidence = messages.mapIndexed { i,m -> i to m.toText() }.toMap()
                val response = buildJsonObject { put("quotes", buildJsonArray {
                    messages.forEachIndexed { i,m -> add(buildJsonObject {
                        put("n",i); put("quote",m.toText()); put("topic","偏好"); put("confidence",.99)
                    }) }
                }) }
                val parsed = parseWindowDigest(response.toString(),evidence)
                val extraction = AtomizationPlan(emptyList())
                val proposals = messages.mapIndexed { i,m ->
                    val ref = AtomicMemoryRepository.chatSourceRef(window.id.toString(),m.id.toString())
                    val entry = parsed.evidenceEntries(i).single()
                    extraction.candidates(ref, entry.quote, selected=true, label=entry.label).single()
                }
                assertTrue(proposals.all { it.action == "create" })
                val expected = proposals.mapTo(hashSetOf()) { it.source }
                koin.get<AtomMergeService>().commitCandidates(library,proposals,"cross-theme-from-chat",actorId=owner.id) {
                    check(it.source in expected)
                }
                val created = atoms.getAtoms(library).filter { it.sourceRef in expected }
                assertEquals(2,created.size)
                assertTrue(created.all { it.topic == "偏好" })
                created
            } else if (hints) messages.mapIndexed { index, m ->
                val ref = AtomicMemoryRepository.chatSourceRef(window.id.toString(),m.id.toString())
                MemoryAtom(UUID.randomUUID().toString(), library, listOf("隐希望工作坊以粗纹纸制卡","隐希望工作坊以粗纹纸做明信片")[index],
                    sourceKind="CHAT",sourceRef=ref,sourceExcerpt=m.toText(),topic="工作坊用纸",tags=listOf("约定"),createdAt=1,updatedAt=1)
                    .also { atoms.insertRevision(AtomRevision(it,setOf("CHAT" to ref))) }
            } else List(2) {
                val ref = AtomicMemoryRepository.chatSourceRef(window.id.toString(),message.id.toString())
                MemoryAtom(UUID.randomUUID().toString(), library, message.toText(), sourceKind = "CHAT", sourceRef = ref,
                    sourceExcerpt = message.toText(), tags = listOf("偏好"), createdAt = 1, updatedAt = 1)
                    .also { atoms.insertRevision(AtomRevision(it, setOf("CHAT" to ref))) }
            }
            val ids = parents.map { it.id }
            val homes = listOf(galaxies.create(library, "阅读", "test"), galaxies.create(library, "书目", "test"))
            ids.zip(homes).forEach { (id, home) ->
                assertTrue(assignReviewFixture(service, galaxies, library, owner.id.toString(), id, home.id, "test"))
                for (oldHome in galaxies.galaxyIdsForAtom(id) - home.id)
                    service.unassign(library, me.rerere.rikkahub.data.memory.universe.UniverseActor.User,
                        listOf(id), oldHome, reason = "独立合成数据只保留被测归属")
                assertEquals(setOf(home.id), galaxies.galaxyIdsForAtom(id))
            }
            suspend fun completed(atom: MemoryAtom, homeId:String) {
                val row = galaxies.observeAll(library).first().single { it.id == homeId }
                val session = GalaxyReviews(context, owner.id, library, row.id)
                val revision = atoms.revision(library, atom.id)
                val proof = session.liveSources(listOf(revision.atom), mapOf(atom.id to revision.sources))
                assertEquals(setOf(atom.id), proof.keys)
                val progress = ReviewProgress(UUID.randomUUID().toString(), row.id, row.revision, listOf(atom.id),
                    0, 1, completed = 1, fullReview = true, pageEnds = listOf(1), processedCursor = 1,
                    verified = setOf(atom.id), retainedReasons = mapOf(atom.id to "no_change"),
                    versions = mapOf(atom.id to revision.atom.updatedAt), frozenMembers = mapOf(atom.id to setOf(row.id)),
                    originalStamps = proof,
                    stamps = mapOf(atom.id to reviewIdentity(revision.atom, row.id, setOf(row.id), revision.sources).stamp))
                session.save(progress)
            }
            for ((atom,home) in parents.zip(homes)) completed(atom,home.id)
            val planner = CrossGalaxyDecisionPlanner(context, owner.id, library)
            val plan = planner.scan()
            val group = plan.groups.single { it.memberIds == ids.toSet() }
            assertEquals(complementary, group.complementary)
            assertEquals(hints,group.hintOnly)
            val before = ids.associateWith { atoms.revision(library, it) }
            val none = apply.apply(library, owner.id, plan, emptySet())
            assertEquals(0, none.applied)
            assertEquals(before, ids.associateWith { atoms.revision(library, it) })
            val bad = apply.apply(library, owner.id, plan, setOf("not-selected"))
            assertEquals(0, bad.applied)
            assertTrue(apply.history(library, owner.id).isEmpty())
            if (keep) {
                if (hints) {
                    assertEquals(group.memberIds, requireNotNull(planner.verify(plan,setOf(group.id))).memberIds)
                    assertEquals(0,apply.apply(library,owner.id,plan,setOf(group.id)).applied)
                    assertEquals(before,ids.associateWith { atoms.revision(library,it) })
                }
                assertEquals(1, apply.retain(library,owner.id,plan,setOf(group.id)))
                assertTrue(planner.scan().groups.none { it.memberIds == ids.toSet() })
                assertEquals(before, ids.associateWith { atoms.revision(library,it) })
                assertTrue(apply.history(library,owner.id).isEmpty())
                if (!hints) {
                    val a = parents.first()
                    val c = a.copy(id=UUID.randomUUID().toString())
                    atoms.insertRevision(AtomRevision(c,before.getValue(a.id).sources))
                    val extra = galaxies.create(library,"阅读回声","test")
                    assertTrue(assignReviewFixture(service,galaxies,library,owner.id.toString(),c.id,extra.id,"later scope"))
                    completed(c,extra.id)
                    val later=CrossGalaxyDecisionPlanner(context,owner.id,library).scan()
                    assertTrue(later.groups.none { it.memberIds == ids.toSet() })
                    assertTrue(later.groups.any { it.memberIds == setOf(a.id,c.id) && !it.hintOnly && !it.complementary })
                    // Protect a real manual placement; no fresh review can use this membership as an automatic grant.
                    service.assign(library,me.rerere.rikkahub.data.memory.universe.UniverseActor.User,
                        listOf(c.id),extra.id,reason="用户明确固定")
                    assertTrue(service.memberships(library,c.id).any { it.locked })
                    completed(c,extra.id)
                    assertTrue(CrossGalaxyDecisionPlanner(context,owner.id,library).scan().groups.none { c.id in it.memberIds })
                }
                return@runBlocking
            }
            val result = apply.apply(library, owner.id, plan, setOf(group.id))
            assertEquals(1, result.applied)
            assertEquals(0, result.skipped)
            assertEquals(1, result.historyIds.size)
            val target = ids.min()
            val donor = ids.single { it != target }
            if (complementary) {
                val surviving = atoms.revision(library,target)
                assertEquals(parents.sortedBy { it.id }.joinToString("\n") { it.statement }, surviving.atom.statement)
                assertEquals(before.values.flatMap { it.sources }.toSet(), surviving.sources)
                assertEquals(2, surviving.sources.size)
            }
            assertEquals(MemoryAtomState.TOMBSTONED, atoms.revision(library, donor).atom.state)
            assertEquals(homes.map { it.id }.toSet(), service.memberships(library, target).map { it.galaxyId }.toSet())
            val repeat = apply.apply(library, owner.id, plan, setOf(group.id))
            assertEquals(0, repeat.applied)
            val journal = apply.history(library, owner.id).single()
            assertEquals(result.historyIds.single(), journal.id)
            assertFalse(journal.undone)
            val committed = ids.associateWith { atoms.revision(library, it) }
            archive.updateConversation(window.updateCurrentMessages(listOf(
                message.copy(parts = listOf(UIMessagePart.Text("我不喜欢阅读纸质书"))))))
            try {
                apply.undo(library, owner.id, journal.id)
                fail("Source revocation must prevent old fact restoration")
            } catch (_: IllegalStateException) {
                assertEquals(committed, ids.associateWith { atoms.revision(library, it) })
            }
            archive.updateConversation(window)
            assertTrue(apply.undo(library, owner.id, journal.id).isNotBlank())
            assertTrue(apply.history(library, owner.id).single().undone)
            for (id in ids) {
                val restored = atoms.revision(library, id)
                assertEquals(before.getValue(id), restored.copy(atom = restored.atom.copy(updatedAt = before.getValue(id).atom.updatedAt)))
            }
            assertEquals(setOf(homes[0].id), service.memberships(library, ids[0]).map { it.galaxyId }.toSet())
            assertEquals(setOf(homes[1].id), service.memberships(library, ids[1]).map { it.galaxyId }.toSet())
        } finally {
            try {
                archive.getConversationById(window.id)?.let { archive.deleteConversation(it) }
                atoms.deleteAll(library)
                galaxies.deleteAll(library)
            } finally { settings.update { prior } }
        }
    }
}
